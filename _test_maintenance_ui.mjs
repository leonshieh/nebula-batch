// 链路维护 UI 自动化测试（Chrome CDP，Node 内置 WebSocket）
const CDP_BASE = 'http://127.0.0.1:9222';
const APP_URL = 'http://localhost:8083/';

// ---------- CDP 客户端 ----------
let msgId = 0;
const pending = new Map();

function getTarget() {
  return fetch(`${CDP_BASE}/json`).then((r) => r.json()).then((list) => {
    const page = list.find((t) => t.type === 'page');
    if (!page) throw new Error('未找到 page target');
    return page.webSocketDebuggerUrl;
  });
}

class CDP {
  constructor(ws) {
    this.ws = ws;
    ws.addEventListener('message', (ev) => {
      const msg = JSON.parse(ev.data);
      if (msg.id && pending.has(msg.id)) {
        const { resolve, reject } = pending.get(msg.id);
        pending.delete(msg.id);
        if (msg.error) reject(new Error(JSON.stringify(msg.error)));
        else resolve(msg.result);
      }
    });
  }
  send(method, params = {}) {
    const id = ++msgId;
    return new Promise((resolve, reject) => {
      pending.set(id, { resolve, reject });
      this.ws.send(JSON.stringify({ id, method, params }));
    });
  }
  async eval(expression, awaitPromise = true) {
    const r = await this.send('Runtime.evaluate', {
      expression, awaitPromise, returnByValue: true,
    });
    if (r.exceptionDetails) {
      throw new Error('页面脚本异常: ' + JSON.stringify(r.exceptionDetails.exception?.description || r.exceptionDetails.text));
    }
    return r.result?.value;
  }
}

// ---------- 页面操作辅助 ----------
// 用 CDP Input 模拟真实键入（受控输入对合成事件不响应）
async function typeInto(cdp, selector, text) {
  const rect = await cdp.eval(`
    (function(){
      const el = document.querySelector(${JSON.stringify(selector)});
      el.focus();
      const r = el.getBoundingClientRect();
      return { x: r.x + r.width / 2, y: r.y + r.height / 2 };
    })()
  `);
  await cdp.send('Input.dispatchMouseEvent', { type: 'mousePressed', x: rect.x, y: rect.y, button: 'left', clickCount: 1 });
  await cdp.send('Input.dispatchMouseEvent', { type: 'mouseReleased', x: rect.x, y: rect.y, button: 'left', clickCount: 1 });
  // insertText 触发真实的输入事件，受控组件能正确更新状态
  await cdp.send('Input.insertText', { text });
}

const helpers = `
window.__t = {
  waitFor: async (fn, timeout = 8000, interval = 150) => {
    const start = Date.now();
    while (Date.now() - start < timeout) {
      try { if (fn()) return true; } catch (e) {}
      await new Promise(r => setTimeout(r, interval));
    }
    return false;
  },
  clickByText: (sel, text) => {
    const els = document.querySelectorAll(sel);
    for (const el of els) {
      if ((el.textContent || '').includes(text)) { el.click(); return true; }
    }
    return false;
  },
  setInputByLabel: (labelText, value) => {
    const labels = document.querySelectorAll('label.form-row');
    for (const l of labels) {
      const span = l.querySelector('span');
      if (span && span.textContent.includes(labelText)) {
        const input = l.querySelector('input');
        if (input) {
          const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
          setter.call(input, value);
          input.dispatchEvent(new Event('input', { bubbles: true }));
          return true;
        }
      }
    }
    return false;
  },
  text: (sel) => {
    const el = document.querySelector(sel);
    return el ? el.textContent : null;
  },
  bodyText: () => document.body.innerText,
};
true;
`;

// ---------- 测试主流程 ----------
const results = [];
function check(name, ok, detail = '') {
  results.push({ name, ok, detail });
  console.log(`${ok ? '[PASS]' : '[FAIL]'} ${name}${detail ? '  -> ' + detail : ''}`);
}

async function run() {
  const wsUrl = await getTarget();
  const ws = new WebSocket(wsUrl);
  await new Promise((resolve, reject) => {
    ws.addEventListener('open', resolve);
    ws.addEventListener('error', reject);
  });
  const cdp = new CDP(ws);

  await cdp.send('Page.enable');
  await cdp.send('Runtime.enable');

  // 1. 导航
  await cdp.send('Page.navigate', { url: APP_URL });
  // 等待侧边栏渲染（先用无依赖的轮询，此时尚未注入辅助函数）
  await cdp.eval(`new Promise(r => { const t0=Date.now(); const iv=setInterval(()=>{ if(document.querySelector('.sidebar')){clearInterval(iv);r(true);} else if(Date.now()-t0>10000){clearInterval(iv);r(false);} },150); })`);
  // 注入辅助函数
  await cdp.eval(helpers);
  const loaded = await cdp.eval(`window.__t.waitFor(() => document.querySelector('.sidebar'))`);
  check('1. 应用加载（侧边栏渲染）', loaded);

  // 2. 打开链路维护页签
  const opened = await cdp.eval(`
    window.__t.clickByText('button.nav-item', '链路维护') &&
    window.__t.waitFor(() => document.querySelector('.maintenance'))
  `);
  check('2. 打开「链路维护」页签', opened);

  // 3. 节点列表加载
  const listLoaded = await cdp.eval(`
    window.__t.waitFor(() => document.querySelector('.maint-table') || document.querySelector('.empty'))
  `);
  check('3. 节点列表渲染', listLoaded);

  // 4. 新增节点
  const addOpened = await cdp.eval(`
    window.__t.clickByText('button', '+ 新增节点') &&
    window.__t.waitFor(() => document.querySelector('.modal'))
  `);
  check('4. 打开新增节点弹窗', addOpened);

  const filled = await cdp.eval(`
    window.__t.setInputByLabel('节点标识', '0_ui_test') &&
    window.__t.setInputByLabel('project_name', 'UI_PROJ') &&
    window.__t.setInputByLabel('script_name', 'ui_script') &&
    window.__t.setInputByLabel('script_id', 'ui_id')
  `);
  check('5. 填写新增节点表单', filled);

  const saved = await cdp.eval(`
    window.__t.clickByText('button', '保存') &&
    window.__t.waitFor(() => document.body.innerText.includes('节点创建成功'), 8000)
  `);
  check('6. 保存节点成功（提示出现）', saved);

  // 5. 验证新增节点出现在列表（VID '0_ui_test' 按 vid 升序排首位，直接检查首行）
  await cdp.eval(`window.__t.waitFor(() => !document.body.innerText.includes('加载中'), 8000)`);
  const listInfo = await cdp.eval(`
    (function(){
      const rows = document.querySelectorAll('.maint-table tbody tr');
      const firstRow = rows[0] ? rows[0].textContent.replace(/\\s+/g,' ').trim() : '';
      return { rowCount: rows.length, firstRow, hasUiTest: firstRow.includes('0_ui_test') };
    })()
  `);
  const found = listInfo.hasUiTest;
  check('7. 新增节点出现在列表（首行）', found, `首行=${listInfo.firstRow.slice(0, 40)}`);

  // 6. 删除节点（影响预览）
  const delOpened = await cdp.eval(`
    window.__t.clickByText('button.op-danger', '删除') &&
    window.__t.waitFor(() => document.body.innerText.includes('确认删除节点'), 8000)
  `);
  check('8. 删除触发影响预览弹窗', delOpened);

  const impactMsg = await cdp.eval(`window.__t.text('.impact-box')`);
  check('9. 影响预览内容展示', !!impactMsg, impactMsg || '');

  const deleted = await cdp.eval(`
    window.__t.clickByText('button', '确认删除') &&
    window.__t.waitFor(() => document.body.innerText.includes('节点已删除'), 8000)
  `);
  check('10. 确认删除成功', deleted);

  // 7. 路径管理视图
  const pathView = await cdp.eval(`
    window.__t.clickByText('.maintenance-tabs button', '路径管理') &&
    window.__t.waitFor(() => document.querySelector('.filter-bar') && document.body.innerText.includes('关系类型'), 8000)
  `);
  check('11. 切换到路径管理视图', pathView);

  const pathList = await cdp.eval(`
    window.__t.waitFor(() => document.querySelector('.maint-table') || document.querySelector('.empty'), 8000)
  `);
  check('12. 路径列表渲染', pathList);

  // 8. 打开新增路径弹窗
  const pathAdd = await cdp.eval(`
    window.__t.clickByText('button', '+ 新增路径') &&
    window.__t.waitFor(() => document.querySelector('.modal'), 8000)
  `);
  check('13. 打开新增路径弹窗', pathAdd);

  const hasSelect = await cdp.eval(`!!document.querySelector('.node-select')`);
  check('14. 路径表单含节点选择器', hasSelect);

  ws.close();

  // 汇总
  const pass = results.filter((r) => r.ok).length;
  const fail = results.length - pass;
  console.log(`\n===== 汇总：${pass} 通过 / ${fail} 失败 / 共 ${results.length} 项 =====`);
  if (fail > 0) process.exit(1);
}

run().catch((e) => {
  console.error('测试执行异常:', e);
  process.exit(2);
});

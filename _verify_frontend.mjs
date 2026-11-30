// 前端验证：作业检索 + 链路检索（cross_jobs/files 重新导入后）
const CDP_BASE = 'http://127.0.0.1:9222';
const APP_URL = 'http://localhost:8083/';

let msgId = 0;
const pending = new Map();
async function getTarget() {
  const list = await (await fetch(`${CDP_BASE}/json`)).json();
  return list.find((t) => t.type === 'page').webSocketDebuggerUrl;
}
class CDP {
  constructor(ws) {
    this.ws = ws;
    ws.addEventListener('message', (ev) => {
      const m = JSON.parse(ev.data);
      if (m.id && pending.has(m.id)) {
        const { resolve, reject } = pending.get(m.id);
        pending.delete(m.id);
        m.error ? reject(new Error(JSON.stringify(m.error))) : resolve(m.result);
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
    const r = await this.send('Runtime.evaluate', { expression, awaitPromise, returnByValue: true });
    if (r.exceptionDetails) throw new Error(JSON.stringify(r.exceptionDetails.exception?.description || r.exceptionDetails.text));
    return r.result?.value;
  }
}

const results = [];
function check(name, ok, detail = '') {
  results.push({ name, ok, detail });
  console.log(`${ok ? '[PASS]' : '[FAIL]'} ${name}${detail ? '  -> ' + detail : ''}`);
}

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
  await cdp.send('Input.insertText', { text });
}

async function run() {
  const ws = new WebSocket(await getTarget());
  await new Promise((r) => ws.addEventListener('open', r));
  const cdp = new CDP(ws);
  await cdp.send('Page.enable');
  await cdp.send('Runtime.enable');
  await cdp.send('Page.navigate', { url: APP_URL });
  await cdp.eval(`new Promise(r => { const t0=Date.now(); const iv=setInterval(()=>{ if(document.querySelector('.sidebar')){clearInterval(iv);r(true);} else if(Date.now()-t0>10000){clearInterval(iv);r(false);} },150); })`);

  // 取一个存在的作业名
  const resp = await fetch('http://127.0.0.1:8081/api/jobs/search', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ projectName: 'ENGINEER_A', page: 1, pageSize: 1 }),
  });
  const jobData = await resp.json();
  const jobName = jobData.jobs[0].jobName;
  console.log('测试作业:', jobName);

  // ===== 作业检索 =====
  const searchTab = await cdp.eval(`
    (function(){
      const btns = document.querySelectorAll('button.nav-item');
      for (const b of btns) if (b.textContent.includes('作业检索')) { b.click(); return true; }
      return false;
    })()
  `);
  check('1. 打开作业检索页签', searchTab);
  await new Promise((r) => setTimeout(r, 800));

  await typeInto(cdp, 'input[name="projectName"]', 'ENGINEER_A');
  await new Promise((r) => setTimeout(r, 400));
  await cdp.eval(`
    (function(){
      const btns = document.querySelectorAll('button[type="submit"]');
      for (const b of btns) if (b.textContent.includes('检索')) { b.click(); return true; }
      return false;
    })()
  `);
  await new Promise((r) => setTimeout(r, 1500));
  const searchResult = await cdp.eval(`
    (function(){
      const txt = document.body.innerText;
      const m = txt.match(/共\\s*(\\d+)\\s*条/);
      return { hasResult: /检索结果/.test(txt), total: m ? m[1] : '0' };
    })()
  `);
  check('2. 作业检索返回结果', searchResult.hasResult && parseInt(searchResult.total) > 0, `共 ${searchResult.total} 条`);

  // ===== 链路检索 =====
  const traceTab = await cdp.eval(`
    (function(){
      const btns = document.querySelectorAll('button.nav-item');
      for (const b of btns) if (b.textContent.includes('链路溯源')) { b.click(); return true; }
      return false;
    })()
  `);
  check('3. 打开链路溯源页签', traceTab);
  await new Promise((r) => setTimeout(r, 800));

  await typeInto(cdp, 'input[name="jobName"]', jobName);
  await new Promise((r) => setTimeout(r, 300));
  await typeInto(cdp, 'input[name="projectName"]', 'ENGINEER_A');
  await new Promise((r) => setTimeout(r, 300));
  await cdp.eval(`
    (function(){
      const btns = document.querySelectorAll('button[type="submit"]');
      for (const b of btns) if (b.textContent.includes('查询链路')) { b.click(); return true; }
      return false;
    })()
  `);
  await new Promise((r) => setTimeout(r, 2000));
  const traceResult = await cdp.eval(`
    (function(){
      const txt = document.body.innerText;
      const hasUp = /上游/.test(txt);
      const hasDown = /下游/.test(txt);
      const hasErr = txt.includes('查询失败') || txt.includes('错误');
      return { hasUp, hasDown, hasErr, sample: txt.replace(/\\s+/g,' ').slice(0, 120) };
    })()
  `);
  check('4. 链路检索返回上下游结果', traceResult.hasUp && traceResult.hasDown && !traceResult.hasErr, traceResult.sample);

  ws.close();
  const pass = results.filter((r) => r.ok).length;
  console.log(`\n===== 汇总：${pass} 通过 / ${results.length - pass} 失败 / 共 ${results.length} 项 =====`);
  if (results.length - pass > 0) process.exit(1);
}

run().catch((e) => { console.error('验证异常:', e); process.exit(2); });

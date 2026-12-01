import React, { useCallback, useEffect, useState } from 'react';
import JobTrace from './components/JobTrace';
import JobSearch from './components/JobSearch';
import FileSearch from './components/FileSearch';
import SubsystemTopology from './components/SubsystemTopology';
import AiChat from './components/AiChat';
import ErrorStats from './components/ErrorStats';
import Maintenance from './components/Maintenance';
import tabConfig from './config/tabs.json';
import './App.css';

const ICON_PATHS = {
  search: (
    <>
      <circle cx="11" cy="11" r="6.5" />
      <path d="M16 16l4 4" />
    </>
  ),
  fileSearch: (
    <>
      <path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z" />
      <path d="M14 3v5h5" />
      <path d="M9 13h6M9 17h4" />
    </>
  ),
  trace: (
    <>
      <circle cx="6" cy="6" r="2.5" />
      <circle cx="18" cy="18" r="2.5" />
      <circle cx="6" cy="18" r="2.5" />
      <path d="M8.5 6H14a3 3 0 0 1 3 3v6.5" />
      <path d="M6 8.5V15" />
    </>
  ),
  errors: (
    <>
      <path d="M12 3.5 21 19H3z" />
      <path d="M12 9.5v4.5" />
      <circle cx="12" cy="16.6" r="0.9" fill="currentColor" stroke="none" />
    </>
  ),
  maintenance: (
    <>
      <path d="M14.7 6.3a4 4 0 0 0-5.2 5.2L4 17v3h3l5.5-5.5a4 4 0 0 0 5.2-5.2l-2.3 2.3-2.1-2.1z" />
    </>
  ),
  ai: (
    <>
      <path d="M12 3.5l1.9 5.1 5.1 1.9-5.1 1.9L12 17.5l-1.9-5.1L5 10.5l5.1-1.9z" />
      <path d="M18.5 15.5l.8 2.2 2.2.8-2.2.8-.8 2.2-.8-2.2-2.2-.8 2.2-.8z" />
    </>
  ),
  topology: (
    <>
      <circle cx="12" cy="5" r="2.5" />
      <circle cx="5" cy="18" r="2.5" />
      <circle cx="19" cy="18" r="2.5" />
      <path d="M12 7.5v3.5M10.4 13l-3.6 3.2M13.6 13l3.6 3.2" />
      <path d="M12 11H5.5M12 11h6.5" opacity=".45" />
    </>
  ),
};

function Icon({ name }) {
  return (
    <svg
      className="nav-icon"
      viewBox="0 0 24 24"
      width="18"
      height="18"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.6"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      {ICON_PATHS[name] || null}
    </svg>
  );
}

const TAB_HINTS = {
  search: '按子系统与作业名检索批量作业，支持排序、分页与 CSV 导出',
  fileSearch: '按文件名与分类检索数据文件，并查看文件关联的上下游作业',
  trace: '沿依赖边枚举上下游链路，生成拓扑图，可让 AI 解读影响面',
  errors: '历史异常处置记录聚合：报错趋势、高频错误类型与处置方案',
  maintenance: '维护链路节点与路径（关系），支持增删改查与删除影响预览',
  ai: '用自然语言提问，模型调用只读工具查询图库后作答',
  topology: '单个子系统的全局作业拓扑',
};

const DEFAULT_TAB = () => {
  const firstVisible = tabConfig.find((t) => t.visible);
  return firstVisible ? firstVisible.key : tabConfig[0]?.key || 'search';
};

// 页签写进 URL hash：#trace / #ai …… 刷新或分享链接都能回到同一页
const readTabFromHash = () => {
  if (typeof window === 'undefined') return DEFAULT_TAB();
  const key = window.location.hash.replace(/^#/, '');
  const match = tabConfig.find((t) => t.key === key && t.visible);
  return match ? match.key : DEFAULT_TAB();
};

function App() {
  const [activeTab, setActiveTab] = useState(readTabFromHash);

  // 从「异常统计」跳到「链路溯源」时携带的作业（一次性消费）
  const [pendingTrace, setPendingTrace] = useState(null);

  const visibleTabs = tabConfig.filter((t) => t.visible);

  useEffect(() => {
    const onHashChange = () => setActiveTab(readTabFromHash());
    window.addEventListener('hashchange', onHashChange);
    // 首次进入时把当前页签写进地址栏，方便刷新/分享
    if (!window.location.hash) {
      window.history.replaceState(null, '', `#${readTabFromHash()}`);
    }
    return () => window.removeEventListener('hashchange', onHashChange);
  }, []);

  const switchTab = useCallback((key) => {
    setActiveTab(key);
    if (window.location.hash !== `#${key}`) {
      // replaceState 不会触发 hashchange，避免重复 setState
      window.history.replaceState(null, '', `#${key}`);
    }
    // 其他页签只是 display:none，cytoscape 等按容器尺寸渲染的组件
    // 需要在重新可见后收到一次 resize 才会正确重排。
    requestAnimationFrame(() => {
      window.dispatchEvent(new Event('resize'));
    });
  }, []);

  const openTrace = useCallback(
    (jobName, projectName) => {
      setPendingTrace({ jobName, projectName, ts: Date.now() });
      switchTab('trace');
    },
    [switchTab]
  );

  // 所有页签都保持挂载，只是隐藏未激活的那几个：
  // 这样输入内容、查询结果、拓扑图、AI 对话在切换页签后都会原样保留。
  const panes = [
    { key: 'search', node: <JobSearch /> },
    { key: 'fileSearch', node: <FileSearch /> },
    { key: 'trace', node: <JobTrace pendingTrace={pendingTrace} onConsumed={() => setPendingTrace(null)} /> },
    { key: 'errors', node: <ErrorStats onOpenTrace={openTrace} onOpenImport={() => window.location.assign('/backend')} /> },
    { key: 'ai', node: <AiChat /> },
    { key: 'topology', node: <SubsystemTopology /> },
  ];

  return (
    <div className="app">
      <aside className="sidebar">
        <div className="brand">
          <span className="brand-logo">N</span>
          <span className="brand-text">
            <span className="brand-name">Nebula</span>
            <span className="brand-sub">批量作业管理系统</span>
          </span>
        </div>

        <nav className="nav" aria-label="功能导航">
          {visibleTabs.map((tab) => (
            <button
              key={tab.key}
              type="button"
              className={`nav-item${activeTab === tab.key ? ' active' : ''}`}
              onClick={() => switchTab(tab.key)}
              aria-current={activeTab === tab.key ? 'page' : undefined}
              title={TAB_HINTS[tab.key] || tab.label}
            >
              <Icon name={tab.key} />
              <span className="nav-label">{tab.label}</span>
            </button>
          ))}
        </nav>

        <div className="sidebar-foot">
          <span className="foot-dot" />
          <span>NebulaGraph · 本地部署</span>
        </div>
      </aside>

      <div className="content">
        <main className="main">
          {panes.map((pane) => (
            <section
              key={pane.key}
              className="pane"
              style={{ display: activeTab === pane.key ? 'block' : 'none' }}
              aria-hidden={activeTab !== pane.key}
            >
              {pane.node}
            </section>
          ))}
        </main>
      </div>
    </div>
  );
}

export default App;

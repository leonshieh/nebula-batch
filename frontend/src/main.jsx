import React from 'react';
import ReactDOM from 'react-dom/client';
import App from './App';
import AdminApp from './admin/AdminApp';
import './index.css';

// 两个入口共用一套构建产物：
//   /backend  → 后台管理（数据导入 / 异常记录 / 链路维护，需要管理员 token）
//   其它路径  → 主应用（只读查询 + AI 助手）
const path = window.location.pathname.replace(/\/+$/, '');
const isAdmin = path === '/backend';

ReactDOM.createRoot(document.getElementById('root')).render(
  <React.StrictMode>{isAdmin ? <AdminApp /> : <App />}</React.StrictMode>
);

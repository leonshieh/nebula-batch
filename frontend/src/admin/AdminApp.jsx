import React, { useCallback, useEffect, useState } from 'react';
import Admin from '../components/Admin';
import { adminApi } from '../services/api';
import { getAdminToken, setAdminToken, clearAdminToken } from './token';
import './AdminApp.css';

/**
 * 后台管理独立入口（/backend）。
 *
 * 与主应用完全分开：主应用只读查询，后台管理（导入 / 异常记录 / 链路维护）在这里，
 * 全部接口都要管理员 token。token 只存 sessionStorage，关标签页即失效。
 */
export default function AdminApp() {
  const [authed, setAuthed] = useState(false);
  const [checking, setChecking] = useState(() => Boolean(getAdminToken()));
  const [input, setInput] = useState('');
  const [error, setError] = useState(null);
  const [notice, setNotice] = useState(null);

  const verify = useCallback(async (candidate) => {
    if (!candidate) return false;
    setChecking(true);
    setError(null);
    try {
      setAdminToken(candidate);
      await adminApi.verifyToken();
      setAuthed(true);
      setNotice(null);
      setInput('');
      return true;
    } catch (e) {
      clearAdminToken();
      const status = e.response?.status;
      if (status === 401) setError('管理员 token 不正确');
      else if (status === 503) setError('服务端未配置 ADMIN_TOKEN，后台已关闭');
      else setError(e.response?.data?.error || e.message || '校验失败，请稍后重试');
      return false;
    } finally {
      setChecking(false);
    }
  }, []);

  // 带着已有 token 进来时先静默校验一次
  useEffect(() => {
    const stored = getAdminToken();
    if (stored) verify(stored);
  }, [verify]);

  // 任何后台接口返回 401/503 就退回登录页
  useEffect(() => {
    const onUnauthorized = (e) => {
      clearAdminToken();
      setAuthed(false);
      setNotice('登录已失效，请重新输入管理员 token');
      setError(e.detail?.status === 503 ? '服务端未配置 ADMIN_TOKEN，后台已关闭' : null);
    };
    window.addEventListener('admin-unauthorized', onUnauthorized);
    return () => window.removeEventListener('admin-unauthorized', onUnauthorized);
  }, []);

  const submit = async (e) => {
    e.preventDefault();
    await verify(input.trim());
  };

  const logout = () => {
    clearAdminToken();
    setAuthed(false);
    setInput('');
    setError(null);
    setNotice('已退出登录');
  };

  if (!authed) {
    return (
      <div className="gate">
        <div className="gate-card">
          <div className="gate-brand">
            <span className="gate-logo">N</span>
            <div>
              <h1>后台管理</h1>
              <p>Nebula 批量作业管理系统</p>
            </div>
          </div>

          <p className="gate-desc">
            数据导入、异常记录维护、链路节点与路径维护都在这里。
            这些操作会直接改写图库，需要管理员 token 才能进入。
          </p>

          <form onSubmit={submit}>
            <label htmlFor="adminToken">管理员 token</label>
            <input
              id="adminToken"
              type="password"
              autoComplete="off"
              placeholder="粘贴 ADMIN_TOKEN"
              value={input}
              onChange={(e) => setInput(e.target.value)}
              disabled={checking}
              autoFocus
            />
            <button type="submit" className="gate-submit" disabled={checking || !input.trim()}>
              {checking ? '校验中…' : '进入后台'}
            </button>
          </form>

          {error && <div className="gate-error">{error}</div>}
          {!error && notice && <div className="gate-notice">{notice}</div>}

          <div className="gate-foot">
            <span>
              token 在部署目录的 <code>.env</code> 里（<code>ADMIN_TOKEN=</code>），改完重启 backend 生效。
            </span>
            <a href="/">← 返回主界面</a>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="admin-shell">
      <header className="admin-topbar">
        <div className="admin-topbar-brand">
          <span className="admin-topbar-logo">N</span>
          <strong>后台管理</strong>
          <span className="admin-topbar-sub">数据导入 · 异常记录 · 节点路径维护</span>
        </div>
        <div className="admin-topbar-ops">
          <a href="/" className="admin-topbar-link">
            返回主界面
          </a>
          <button type="button" className="admin-topbar-btn" onClick={logout}>
            退出登录
          </button>
        </div>
      </header>

      <main className="admin-main">
        <Admin />
      </main>
    </div>
  );
}

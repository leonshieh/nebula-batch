import React, { useState, useRef, useEffect } from 'react';
import { batchJobApi } from '../services/api';
import MarkdownMessage from './MarkdownMessage';
import './AiChat.css';

const SUGGESTIONS = [
  'ENGINEER_A 里有多少个作业？按子系统统计一下',
  'job_A_cd_IFM_AA_264 的上游来自哪里？有没有跨子系统？',
  '查出 ENGINEER_B 中名字带 PRF 的作业，举 5 个',
  '有多少个文件关联到 job_A_cd_IFM_AA_264？',
];

function AiChat() {
  const [messages, setMessages] = useState([]);
  const [input, setInput] = useState('');
  const [loading, setLoading] = useState(false);
  const [status, setStatus] = useState(null);
  const [error, setError] = useState(null);
  const listRef = useRef(null);

  useEffect(() => {
    batchJobApi
      .aiStatus()
      .then(setStatus)
      .catch(() => setStatus(null));
  }, []);

  useEffect(() => {
    if (listRef.current) {
      listRef.current.scrollTop = listRef.current.scrollHeight;
    }
  }, [messages, loading]);

  const notConfigured = status && (!status.configured || !status.enabled);

  const send = async (text) => {
    const question = (text !== undefined ? text : input).trim();
    if (!question || loading) return;

    setError(null);
    setInput('');

    const history = messages
      .filter((m) => m.role === 'user' || m.role === 'assistant')
      .slice(-8)
      .map((m) => ({ role: m.role, content: m.content }));

    setMessages((prev) => [...prev, { role: 'user', content: question }]);
    setLoading(true);

    try {
      const data = await batchJobApi.aiChat({ message: question, history });
      setMessages((prev) => [
        ...prev,
        { role: 'assistant', content: data.reply, toolCalls: data.toolCalls || [] },
      ]);
    } catch (err) {
      const msg = err.response?.data?.message || err.message || '请求失败';
      setError(msg);
    } finally {
      setLoading(false);
    }
  };

  const onKeyDown = (e) => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      send();
    }
  };

  const clearChat = () => {
    setMessages([]);
    setError(null);
  };

  return (
    <div className="ai-chat">
      <div className="ai-header">
        <div>
          <h2>AI 助手</h2>
          <p className="ai-sub">
            用自然语言查作业链路、依赖和文件。助手会自己调用检索/溯源工具，不会凭空编造作业名。
          </p>
        </div>
        <div className="ai-status">
          {status && (
            <span className={`ai-badge ${status.configured ? 'ok' : 'warn'}`}>
              {status.mock ? '模拟模式' : status.configured ? `模型 ${status.model}` : '未配置 Key'}
            </span>
          )}
          {messages.length > 0 && (
            <button type="button" className="ai-clear" onClick={clearChat}>
              清空对话
            </button>
          )}
        </div>
      </div>

      {notConfigured && (
        <div className="ai-notice">
          还没有配置 AI Key。在 <code>nebula-deploy/.env</code> 里填写{' '}
          <code>AI_API_KEY</code>（以及可选的 <code>AI_BASE_URL</code>、<code>AI_MODEL</code>）后执行{' '}
          <code>docker compose up -d backend</code> 即可启用。
        </div>
      )}

      <div className="ai-list" ref={listRef}>
        {messages.length === 0 && (
          <div className="ai-empty">
            <p>试试这些问题：</p>
            <div className="ai-suggestions">
              {SUGGESTIONS.map((s) => (
                <button key={s} type="button" onClick={() => send(s)} disabled={loading}>
                  {s}
                </button>
              ))}
            </div>
          </div>
        )}

        {messages.map((m, i) => (
          <div key={i} className={`ai-msg ${m.role}`}>
            <div className="ai-role">{m.role === 'user' ? '我' : 'AI'}</div>
            <div className="ai-bubble">
              {m.role === 'assistant' ? (
                <MarkdownMessage content={m.content} />
              ) : (
                <div className="ai-text">{m.content}</div>
              )}
              {m.toolCalls && m.toolCalls.length > 0 && (
                <details className="ai-tools">
                  <summary>调用了 {m.toolCalls.length} 次工具</summary>
                  <ul>
                    {m.toolCalls.map((t, idx) => (
                      <li key={idx}>
                        <code>{t.name}</code>
                        <span className="ai-tool-args">{t.arguments}</span>
                      </li>
                    ))}
                  </ul>
                </details>
              )}
            </div>
          </div>
        ))}

        {loading && (
          <div className="ai-msg assistant">
            <div className="ai-role">AI</div>
            <div className="ai-bubble ai-thinking">正在查询图库并思考…</div>
          </div>
        )}

        {error && <div className="ai-error">{error}</div>}
      </div>

      <div className="ai-input">
        <textarea
          value={input}
          onChange={(e) => setInput(e.target.value)}
          onKeyDown={onKeyDown}
          placeholder="用中文提问，例如：job_A_cd_IFM_AA_264 的下游会影响哪些子系统？"
          rows={2}
          disabled={loading}
        />
        <button type="button" onClick={() => send()} disabled={loading || !input.trim()}>
          {loading ? '查询中…' : '发送'}
        </button>
      </div>
    </div>
  );
}

export default AiChat;

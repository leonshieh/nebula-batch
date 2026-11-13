import React, { useEffect, useRef, useState } from 'react';
import mermaid from 'mermaid';

let initialized = false;

function ensureInit() {
  if (initialized) return;
  mermaid.initialize({
    startOnLoad: false,
    securityLevel: 'strict',
    theme: 'base',
    themeVariables: {
      primaryColor: '#eff6ff',
      primaryBorderColor: '#93c5fd',
      primaryTextColor: '#1e293b',
      lineColor: '#94a3b8',
      fontSize: '12px',
    },
    flowchart: { htmlLabels: false, curve: 'basis', useMaxWidth: true },
  });
  initialized = true;
}

/**
 * 把模型输出的 ```mermaid 代码块渲染成 SVG。
 * 渲染失败时退回展示源码，不让整个回答崩掉。
 */
export default function MermaidChart({ code }) {
  const containerRef = useRef(null);
  const [error, setError] = useState(null);
  const [svg, setSvg] = useState('');

  useEffect(() => {
    let cancelled = false;
    setError(null);
    setSvg('');
    try {
      ensureInit();
      const id = 'mmd-' + Math.random().toString(36).slice(2, 10);
      Promise.resolve(mermaid.render(id, code))
        .then((result) => {
          if (!cancelled) setSvg(result.svg || '');
        })
        .catch((e) => {
          if (!cancelled) setError(e?.message || 'Mermaid 渲染失败');
        });
    } catch (e) {
      setError(e?.message || 'Mermaid 初始化失败');
    }
    return () => {
      cancelled = true;
    };
  }, [code]);

  if (error) {
    return (
      <div className="mermaid-error">
        <div className="mermaid-error-title">图渲染失败（下面为原始定义）</div>
        <pre>{code}</pre>
      </div>
    );
  }

  return (
    <div className="mermaid-chart" ref={containerRef}>
      {svg ? (
        <div dangerouslySetInnerHTML={{ __html: svg }} />
      ) : (
        <div className="mermaid-loading">正在渲染链路图…</div>
      )}
    </div>
  );
}

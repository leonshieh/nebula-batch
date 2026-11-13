import React from 'react';
import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import MermaidChart from './MermaidChart';

/**
 * 渲染模型输出：Markdown -> HTML，其中 ```mermaid 代码块交给 MermaidChart。
 */
export default function MarkdownMessage({ content }) {
  return (
    <div className="md">
      <ReactMarkdown
        remarkPlugins={[remarkGfm]}
        components={{
          // 拦截 <pre><code class="language-mermaid">，替换成图
          pre({ children }) {
            const child = Array.isArray(children) ? children[0] : children;
            const className = child?.props?.className || '';
            if (typeof className === 'string' && className.includes('language-mermaid')) {
              const raw = child.props.children;
              const code = (Array.isArray(raw) ? raw.join('') : String(raw ?? '')).replace(/\n$/, '');
              return <MermaidChart code={code} />;
            }
            return <pre>{children}</pre>;
          },
          a({ children, ...props }) {
            return (
              <a {...props} target="_blank" rel="noreferrer">
                {children}
              </a>
            );
          },
        }}
      >
        {content || ''}
      </ReactMarkdown>
    </div>
  );
}

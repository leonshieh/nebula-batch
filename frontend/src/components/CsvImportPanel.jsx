import React, { useRef, useState } from 'react';
import * as XLSX from 'xlsx';
import { adminApi } from '../services/api';

const MAX_MB = 100;

const WRITE_LABELS = {
  vertices: '写入节点',
  deletedVertices: '删除作业',
  removedEdges: '重建依赖边',
  projectsCreated: '新建工程',
  belongsTo: '归属边',
  dependencies: '依赖边',
  edges: '依赖边',
  inputEdges: '输入文件边',
  outputEdges: '输出文件边',
  nebula: '图库 job_error',
  sqlite: '本地 sqlite',
  failed: '失败',
  durationMs: '耗时',
  missingUpstream: '未找到的上游',
  nebulaError: '图库写入错误',
  sqliteError: 'sqlite 写入错误',
  error: '错误',
};

const fmtBytes = (n) => (n < 1024 ? `${n} B` : n < 1024 * 1024 ? `${(n / 1024).toFixed(1)} KB` : `${(n / 1024 / 1024).toFixed(2)} MB`);

/**
 * 通用的「选文件 → 预览校验 → 确认导入」面板。
 * jobs / edges / errors 三种导入的交互完全一致，差异只在文案和后端 type。
 */
export default function CsvImportPanel({ type, title, description, columns, note, allowSync = false }) {
  const inputRef = useRef(null);
  const [file, setFile] = useState(null);
  const [originName, setOriginName] = useState('');
  const [sync, setSync] = useState(false);
  const [dragOver, setDragOver] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);
  const [preview, setPreview] = useState(null);
  const [committed, setCommitted] = useState(null);

  const downloadTemplate = async () => {
    try {
      const res = await adminApi.downloadTemplate(type);
      const blob = new Blob([res.data], { type: 'text/csv;charset=utf-8' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `template_${type}.csv`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      URL.revokeObjectURL(url);
    } catch (e) {
      setError(e.response?.data?.error || '模板下载失败，请确认已登录后台');
    }
  };

  const reset = () => {
    setFile(null);
    setOriginName('');
    setPreview(null);
    setCommitted(null);
    setError(null);
    if (inputRef.current) inputRef.current.value = '';
  };

  const pick = async (f) => {
    if (!f) return;
    const isCsv = /\.csv$/i.test(f.name);
    const isExcel = /\.(xlsx|xls)$/i.test(f.name);
    if (!isCsv && !isExcel) {
      setError('只支持 .csv / .xlsx / .xls');
      return;
    }
    if (f.size > MAX_MB * 1024 * 1024) {
      setError(`文件超过 ${MAX_MB}MB，请拆分后再传`);
      return;
    }
    setError(null);
    setPreview(null);
    setCommitted(null);

    if (isCsv) {
      setFile(f);
      setOriginName('');
      return;
    }

    // Excel：读第一个工作表转成 CSV，后端只认 CSV，这里统一格式
    try {
      const buf = await f.arrayBuffer();
      const wb = XLSX.read(buf, { type: 'array' });
      const sheetName = wb.SheetNames[0];
      if (!sheetName) {
        setError('这个 Excel 里没有工作表');
        return;
      }
      const csv = XLSX.utils.sheet_to_csv(wb.Sheets[sheetName], { blankrows: false });
      if (!csv.trim()) {
        setError(`工作表「${sheetName}」是空的`);
        return;
      }
      const csvFile = new File(
        [csv],
        f.name.replace(/\.(xlsx|xls)$/i, '.csv'),
        { type: 'text/csv' }
      );
      setFile(csvFile);
      setOriginName(`${f.name}（读取工作表：${sheetName}）`);
    } catch (e) {
      setError(`Excel 解析失败：${e.message || e}`);
    }
  };

  const run = async (dryRun) => {
    if (!file) return;
    setBusy(true);
    setError(null);
    if (dryRun) setCommitted(null);
    try {
      const data = await adminApi.importCsv(type, file, dryRun, sync ? 'sync' : undefined);
      if (dryRun) {
        setPreview(data);
      } else {
        setCommitted(data);
        setPreview(data);
      }
    } catch (e) {
      const msg = e.response?.data?.error || e.message || '导入失败';
      setError(msg);
    } finally {
      setBusy(false);
    }
  };

  const previewColumns = preview?.preview?.length ? Object.keys(preview.preview[0]) : [];
  const errors = preview?.errors || [];

  return (
    <section className="admin-card">
      <header className="admin-card-head">
        <div>
          <h3>{title}</h3>
          <p>{description}</p>
        </div>
        <button type="button" className="admin-link" onClick={() => downloadTemplate()}>
          下载模板
        </button>
      </header>

      <div className="admin-cols">
        {columns.map((c) => (
          <span key={c.name} className={`admin-col ${c.required ? 'req' : ''}`}>
            {c.name}
            <em>{c.required ? '必填' : '可选'}</em>
          </span>
        ))}
      </div>
      {note && <p className="admin-note">{note}</p>}

      <div
        className={`admin-drop${dragOver ? ' over' : ''}${file ? ' has-file' : ''}`}
        onClick={() => inputRef.current?.click()}
        onDragOver={(e) => {
          e.preventDefault();
          setDragOver(true);
        }}
        onDragLeave={() => setDragOver(false)}
        onDrop={(e) => {
          e.preventDefault();
          setDragOver(false);
          pick(e.dataTransfer.files?.[0]);
        }}
      >
        <input
          ref={inputRef}
          type="file"
          accept=".csv,.xlsx,.xls,text/csv,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
          className="admin-file-input"
          onChange={(e) => pick(e.target.files?.[0])}
        />
        {file ? (
          <div className="admin-file">
            <span className="admin-file-name">{originName || file.name}</span>
            <span className="admin-file-size">{fmtBytes(file.size)}</span>
            <button
              type="button"
              className="admin-file-clear"
              onClick={(e) => {
                e.stopPropagation();
                reset();
              }}
            >
              移除
            </button>
          </div>
        ) : (
          <div className="admin-drop-hint">
            <strong>点击选择文件</strong>
            <span>支持 .csv / .xlsx / .xls（Excel 读第一个工作表）· 最大 {MAX_MB}MB · 20 万行</span>
          </div>
        )}
      </div>

      {allowSync && (
        <label className={`admin-sync${sync ? ' on' : ''}`}>
          <input
            type="checkbox"
            checked={sync}
            onChange={(e) => {
              setSync(e.target.checked);
              setPreview(null);
              setCommitted(null);
            }}
          />
          <span>
            <b>按表对齐（全量同步）</b>
            <em>本文件涉及的子系统里，表里已经没有的作业会被删除，依赖边按新表重建。不勾选则只增改不删除。</em>
          </span>
        </label>
      )}

      <div className="admin-actions">
        <button type="button" className="btn-plain" disabled={!file || busy} onClick={() => run(true)}>
          {busy ? '处理中…' : '预览校验'}
        </button>
        <button
          type="button"
          className="btn-primary"
          disabled={!file || busy || !preview || preview.validRows === 0}
          onClick={() => run(false)}
        >
          确认导入
        </button>
        {(file || preview) && (
          <button type="button" className="btn-plain" disabled={busy} onClick={reset}>
            清空
          </button>
        )}
        {preview?.dryRun && preview.validRows > 0 && !committed && (
          <span className="admin-hint">预览通过后点「确认导入」才会真正写入</span>
        )}
      </div>

      {error && <div className="admin-error">{error}</div>}

      {preview?.syncPlan && (
        <div className={`admin-sync-plan${preview.syncPlan.toDelete > 0 ? ' danger' : ''}`}>
          <div className="admin-sync-plan-head">
            同步模式：该批子系统现有 <b>{preview.syncPlan.existing}</b> 个作业，
            将<b>删除 {preview.syncPlan.toDelete}</b> 个、<b>新建 {preview.syncPlan.toCreate}</b> 个
          </div>
          {preview.syncPlan.sample?.length > 0 && (
            <details>
              <summary>查看将被删除的作业（前 {preview.syncPlan.sample.length} 个）</summary>
              <code>{preview.syncPlan.sample.join('、')}</code>
            </details>
          )}
        </div>
      )}

      {preview && (
        <div className="admin-preview">
          <div className="admin-stats">
            <span className="stat">
              <b>{preview.totalRows}</b>总行数
            </span>
            <span className="stat ok">
              <b>{preview.validRows}</b>可导入
            </span>
            <span className={`stat ${preview.errorCount ? 'warn' : ''}`}>
              <b>{preview.errorCount}</b>问题
            </span>
            {preview.stats &&
              Object.entries(preview.stats).map(([k, v]) => (
                <span key={k} className="stat muted">
                  <b>{Array.isArray(v) ? v.length : v}</b>
                  {STAT_LABELS[k] || k}
                </span>
              ))}
          </div>

          {errors.length > 0 && (
            <div className="admin-issues">
              <div className="admin-issues-head">
                问题明细（前 {Math.min(errors.length, 50)} 条，共 {errors.length} 条）
              </div>
              <ul>
                {errors.slice(0, 50).map((e, i) => (
                  <li key={i}>
                    {e.line ? <span className="issue-line">第 {e.line} 行</span> : <span className="issue-line">全局</span>}
                    {e.message}
                  </li>
                ))}
              </ul>
            </div>
          )}

          {previewColumns.length > 0 && (
            <div className="admin-table-wrap">
              <table className="admin-table">
                <thead>
                  <tr>
                    <th className="idx">#</th>
                    {previewColumns.map((c) => (
                      <th key={c}>{c}</th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {preview.preview.map((row, i) => (
                    <tr key={i}>
                      <td className="idx">{i + 1}</td>
                      {previewColumns.map((c) => (
                        <td key={c} title={String(row[c] ?? '')}>
                          {String(row[c] ?? '') || <span className="dim">—</span>}
                        </td>
                      ))}
                    </tr>
                  ))}
                </tbody>
              </table>
              {preview.validRows > preview.preview.length && (
                <p className="admin-more">仅展示前 {preview.preview.length} 行，其余 {preview.validRows - preview.preview.length} 行同样会被导入</p>
              )}
            </div>
          )}

          {committed?.write && <WriteResult write={committed.write} />}
          {committed && !committed.write && (
            <div className="admin-ok">导入完成，但后端未返回写入统计（请刷新页面确认）</div>
          )}
        </div>
      )}
    </section>
  );
}

const STAT_LABELS = {
  files: '文件',
  inputLinks: '输入文件边',
  outputLinks: '输出文件边',
  jobs: '作业',
  projects: '工程',
  dependencies: '依赖边',
  edges: '依赖边',
  inputEdges: '输入文件边',
  outputEdges: '输出文件边',
  external: '跨系统',
  records: '记录',
  unknownProject: '未匹配子系统',
};

function WriteResult({ write }) {
  const entries = Object.entries(write).filter(([k]) => k !== 'durationMs');
  return (
    <div className="admin-write">
      <div className="admin-write-title">写入结果</div>
      <div className="admin-write-grid">
        {entries.map(([k, v]) => {
          const long = Array.isArray(v) || String(v ?? '').length > 28;
          const bad = k.endsWith('Error') || k === 'error';
          return (
          <div key={k} className={`admin-write-item${bad ? ' bad' : ''}${long ? ' long' : ''}`}>
            <span>{WRITE_LABELS[k] || k}</span>
            {Array.isArray(v) ? (
              <b>{v.length ? v.slice(0, 5).join('、') + (v.length > 5 ? ` 等 ${v.length} 个` : '') : '无'}</b>
            ) : (
              <b>{String(v)}</b>
            )}
          </div>
          );
        })}
        {write.durationMs !== undefined && (
          <div className="admin-write-item">
            <span>耗时</span>
            <b>{write.durationMs} ms</b>
          </div>
        )}
      </div>
    </div>
  );
}

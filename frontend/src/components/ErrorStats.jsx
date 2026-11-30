import React, { useState, useEffect, useMemo } from 'react';
import { batchJobApi } from '../services/api';
import './ErrorStats.css';

const TOP_N_OPTIONS = [3, 5, 10];
const SUBSYSTEM_COLORS = ['#3b82f6', '#10b981', '#f59e0b', '#ef4444', '#8b5cf6', '#06b6d4', '#94a3b8'];

function ErrorStats({ onOpenTrace, onOpenImport }) {
  const [topN, setTopN] = useState(5);
  const [granularity, setGranularity] = useState('week');
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [activeType, setActiveType] = useState(null);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(null);
    batchJobApi
      .errorStats(topN)
      .then((d) => {
        if (!cancelled) setData(d);
      })
      .catch((e) => {
        if (!cancelled) setError(e.response?.data?.message || e.message || '统计失败');
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [topN]);

  const subsystems = useMemo(() => (data?.subsystems || []).map((s) => s.subsystem), [data]);

  const colorOf = (name) => {
    const idx = subsystems.indexOf(name);
    return SUBSYSTEM_COLORS[(idx >= 0 ? idx : subsystems.length) % SUBSYSTEM_COLORS.length];
  };

  const trend = granularity === 'week' ? data?.weekTrend || [] : data?.monthTrend || [];
  const trendMax = Math.max(1, ...trend.map((b) => b.count));

  const pct = (ratio) => `${Math.round((ratio || 0) * 100)}%`;

  const jumpToTrace = (job) => {
    if (onOpenTrace) {
      onOpenTrace(job.jobName, job.projectName || activeType?.subsystem);
    }
    setActiveType(null);
  };

  return (
    <div className="err-stats">
      <div className="err-stats-head">
        <div>
          <h2>异常统计</h2>
          <p className="err-stats-sub">
            按子系统聚合历史处置记录：报错趋势、高频报错类型与处置方案（数据来自 job_error 表）
          </p>
        </div>
        <div className="err-stats-actions">
          <label>
            Top N
            <select value={topN} onChange={(e) => setTopN(Number(e.target.value))}>
              {TOP_N_OPTIONS.map((n) => (
                <option key={n} value={n}>
                  {n}
                </option>
              ))}
            </select>
          </label>
          {data?.generatedAt && <span className="err-stats-time">统计于 {data.generatedAt}</span>}
          {onOpenImport && (
            <button type="button" className="err-import-btn" onClick={onOpenImport}>
              导入 CSV
            </button>
          )}
        </div>
      </div>

      {loading && <div className="err-stats-tip">统计中…</div>}
      {error && <div className="err-stats-error">{error}</div>}

      {data && !loading && (
        <>
          <div className="err-stat-cards">
            <div className="err-stat-card">
              <div className="err-stat-value">{data.totalRecords}</div>
              <div className="err-stat-label">处置记录</div>
            </div>
            <div className="err-stat-card">
              <div className="err-stat-value">{data.totalJobs}</div>
              <div className="err-stat-label">涉及作业</div>
            </div>
            <div className="err-stat-card">
              <div className="err-stat-value">{data.totalSubsystems}</div>
              <div className="err-stat-label">覆盖子系统</div>
            </div>
          </div>

          <div className="err-trend-card">
            <div className="err-trend-head">
              <h3>报错趋势</h3>
              <div className="err-trend-toggle">
                <button
                  type="button"
                  className={granularity === 'week' ? 'active' : ''}
                  onClick={() => setGranularity('week')}
                >
                  按周
                </button>
                <button
                  type="button"
                  className={granularity === 'month' ? 'active' : ''}
                  onClick={() => setGranularity('month')}
                >
                  按月
                </button>
              </div>
            </div>

            <div className="err-trend-legend">
              {subsystems.map((s) => (
                <span key={s} className="err-legend-item">
                  <i style={{ background: colorOf(s) }} />
                  {s}
                </span>
              ))}
            </div>

            <div className="err-trend-chart">
              {trend.length === 0 && <div className="err-empty">暂无时间数据</div>}
              {trend.map((b) => (
                <div key={b.key} className="err-trend-col" title={`${b.key}：${b.count} 条`}>
                  <div className="err-trend-bar-wrap">
                    <div
                      className="err-trend-bar"
                      style={{ height: `${Math.max((b.count / trendMax) * 100, b.count ? 6 : 0)}%` }}
                    >
                      {Object.entries(b.bySubsystem || {}).map(([name, count]) => (
                        <div
                          key={name}
                          className="err-trend-seg"
                          style={{
                            background: colorOf(name),
                            height: b.count ? `${(count / b.count) * 100}%` : 0,
                          }}
                          title={`${name}：${count} 条`}
                        />
                      ))}
                    </div>
                  </div>
                  <div className="err-trend-count">{b.count || ''}</div>
                  <div className="err-trend-label">{b.label}</div>
                </div>
              ))}
            </div>
          </div>

          {data.subsystems.map((sub) => (
            <div key={sub.subsystem} className="err-sub-card">
              <div className="err-sub-head">
                <h3>{sub.subsystem}</h3>
                <span className="err-sub-badge">{sub.totalRecords} 条记录</span>
                <span className="err-sub-badge light">{sub.affectedJobs} 个作业</span>
              </div>

              <div className="err-sub-body">
                <div className="err-col">
                  <h4>高频报错类型（点击查看涉及作业）</h4>
                  {sub.topErrorTypes.length === 0 && <div className="err-empty">暂无数据</div>}
                  {sub.topErrorTypes.map((t) => (
                    <div key={t.errorType} className="err-type-row">
                      <button
                        type="button"
                        className="err-type-line err-type-btn"
                        onClick={() => setActiveType({ ...t, subsystem: sub.subsystem })}
                        title="查看该类型涉及的所有作业"
                      >
                        <span className="err-type-name">{t.errorType}</span>
                        <span className="err-type-num">
                          {t.count} 次 · {pct(t.ratio)} <span className="err-type-arrow">›</span>
                        </span>
                      </button>
                      <div className="err-bar">
                        <div className="err-bar-fill" style={{ width: `${Math.max(t.ratio * 100, 4)}%` }} />
                      </div>
                      <div className="err-type-meta">
                        最近 {t.lastErrorTime || '-'} · {t.sampleJob || '-'} · 涉及 {t.jobs?.length || 0} 个作业
                      </div>
                    </div>
                  ))}
                </div>

                <div className="err-col">
                  <h4>高频处置方案 Top {data.topN}</h4>
                  {sub.topSolutions.length === 0 && <div className="err-empty">暂无数据</div>}
                  {sub.topSolutions.map((s, idx) => (
                    <div key={idx} className="err-solution-row">
                      <div className="err-solution-top">
                        <span className="err-rank">{idx + 1}</span>
                        <span className="err-solution-count">{s.count} 次</span>
                        <span className="err-solution-meta">
                          {s.errorType || '-'} · {s.sampleJob || '-'} · {s.lastErrorTime || '-'}
                        </span>
                      </div>
                      <div className="err-solution-text">{s.solution}</div>
                    </div>
                  ))}
                </div>
              </div>
            </div>
          ))}

          {data.subsystems.length === 0 && (
            <div className="err-stats-tip">
              还没有任何异常处置记录。
              {onOpenImport && (
                <button type="button" className="err-import-link" onClick={onOpenImport}>
                  去后台管理导入 CSV
                </button>
              )}
            </div>
          )}
        </>
      )}

      {activeType && (
        <div className="err-modal-mask" onClick={() => setActiveType(null)}>
          <div className="err-modal" onClick={(e) => e.stopPropagation()}>
            <div className="err-modal-head">
              <div>
                <h3>{activeType.errorType}</h3>
                <p>
                  {activeType.subsystem} · {activeType.count} 次 · 涉及 {activeType.jobs?.length || 0} 个作业
                  {activeType.lastErrorTime ? ` · 最近 ${activeType.lastErrorTime}` : ''}
                </p>
              </div>
              <button type="button" className="err-modal-close" onClick={() => setActiveType(null)}>
                ×
              </button>
            </div>

            {activeType.sampleSolution && (
              <div className="err-modal-solution">
                <span className="err-modal-label">典型处置</span>
                {activeType.sampleSolution}
              </div>
            )}

            <div className="err-modal-list">
              {(activeType.jobs || []).map((job) => (
                <div key={job.jobName} className="err-modal-job">
                  <div className="err-modal-job-main">
                    <span className="err-modal-job-name">{job.jobName}</span>
                    <span className="err-modal-job-meta">{job.lastErrorTime || '-'}</span>
                  </div>
                  <button type="button" className="err-modal-jump" onClick={() => jumpToTrace(job)}>
                    查看链路 →
                  </button>
                </div>
              ))}
              {(!activeType.jobs || activeType.jobs.length === 0) && (
                <div className="err-empty">该类型暂无关联作业</div>
              )}
            </div>
          </div>
        </div>
      )}
    </div>
  );
}

export default ErrorStats;

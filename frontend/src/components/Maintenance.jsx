import React, { useState, useEffect, useCallback } from 'react';
import { batchJobApi } from '../services/api';
import './Maintenance.css';

const NODE_LABEL = { job: '作业', project: '工程', file: '文件' };
const EDGE_LABEL = {
  BELONGS_TO: '属于工程',
  DEPENDS_ON_JOB: '作业依赖',
  INPUT_FILE: '输入文件',
  OUTPUT_FILE: '输出文件',
};

// 表格展示的关键属性
const NODE_DISPLAY_PROPS = {
  job: ['job_name', 'project_name', 'script_name'],
  project: ['project_name', 'application_system'],
  file: ['file_name', 'file_type', 'file_category'],
};
const EDGE_DISPLAY_PROPS = {
  BELONGS_TO: [],
  DEPENDS_ON_JOB: ['dependency_type', 'upstream_file_name'],
  INPUT_FILE: [],
  OUTPUT_FILE: [],
};

const fmtVal = (v) => (v === null || v === undefined || v === '' ? '—' : String(v));

/** 可搜索的节点选择器（用于路径维护的源/目标节点） */
function NodeSelect({ value, onChange, placeholder, type }) {
  const [keyword, setKeyword] = useState('');
  const [options, setOptions] = useState([]);
  const [open, setOpen] = useState(false);

  const search = useCallback(async (kw) => {
    try {
      const data = await batchJobApi.nodeOptions({ keyword: kw, type });
      setOptions(data || []);
    } catch (e) {
      setOptions([]);
    }
  }, [type]);

  useEffect(() => {
    if (open) search(keyword);
  }, [open, keyword, search]);

  const pick = (opt) => {
    onChange(opt.vid);
    setOpen(false);
    setKeyword('');
  };

  return (
    <div className="node-select">
      <input
        className="node-select-input"
        value={value || keyword}
        placeholder={placeholder}
        onFocus={() => setOpen(true)}
        onChange={(e) => {
          setKeyword(e.target.value);
          if (!value) onChange(e.target.value);
        }}
      />
      {open && (
        <div className="node-select-dropdown">
          {options.length === 0 && <div className="node-select-empty">无匹配节点</div>}
          {options.map((o) => (
            <div key={`${o.type}-${o.vid}`} className="node-select-item" onClick={() => pick(o)}>
              <span className={`tag tag-${o.type}`}>{NODE_LABEL[o.type]}</span>
              <span className="node-select-name">{o.name}</span>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}

function Maintenance({ embedded = false }) {
  const [view, setView] = useState('node');
  const [schema, setSchema] = useState(null);
  const [error, setError] = useState(null);
  const [toast, setToast] = useState(null);

  const showToast = (msg, ok = true) => {
    setToast({ msg, ok });
    setTimeout(() => setToast(null), 2600);
  };

  // 加载 schema 元数据
  useEffect(() => {
    batchJobApi.maintenanceSchema().then(setSchema).catch((e) =>
      setError(e.response?.data?.message || e.message || '加载元数据失败')
    );
  }, []);

  // ---------------- 节点管理 ----------------
  const [nodeFilter, setNodeFilter] = useState({ type: 'job', project: '', keyword: '', page: 1, pageSize: 15 });
  const [nodeResult, setNodeResult] = useState({ items: [], total: 0 });
  const [nodeLoading, setNodeLoading] = useState(false);
  const [nodeModal, setNodeModal] = useState(null); // { mode, type, vid, values }
  const [nodeDetail, setNodeDetail] = useState(null);
  const [impact, setImpact] = useState(null); // 删除影响预览

  const loadNodes = useCallback(async (filter = nodeFilter) => {
    setNodeLoading(true);
    setError(null);
    try {
      const data = await batchJobApi.listNodes(filter);
      setNodeResult(data);
    } catch (e) {
      setError(e.response?.data?.message || e.message || '查询节点失败');
    } finally {
      setNodeLoading(false);
    }
  }, [nodeFilter]);

  useEffect(() => {
    if (view === 'node' && schema) loadNodes(nodeFilter);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [view, schema, nodeFilter.type, nodeFilter.page]);

  const openNodeAdd = () => {
    const type = nodeFilter.type;
    const props = schema?.nodes?.[type]?.properties || [];
    const vidProp = schema?.nodes?.[type]?.vidProperty;
    const fields = props.filter((p) => p !== vidProp);
    setNodeModal({ mode: 'add', type, vid: '', fields, vidProp, values: {} });
  };

  const openNodeEdit = (item) => {
    const type = item.type;
    const props = schema?.nodes?.[type]?.properties || [];
    const vidProp = schema?.nodes?.[type]?.vidProperty;
    const fields = props.filter((p) => p !== vidProp);
    const values = {};
    fields.forEach((p) => (values[p] = item.properties?.[p] ?? ''));
    setNodeModal({ mode: 'edit', type, vid: item.vid, fields, vidProp, values });
  };

  const submitNode = async () => {
    const { mode, type, vid, fields, vidProp, values } = nodeModal;
    if (mode === 'add' && (!vid || !vid.trim())) {
      setError('节点标识(vid)不能为空');
      return;
    }
    const properties = { ...values };
    if (vidProp) properties[vidProp] = vid;
    try {
      if (mode === 'add') {
        const r = await batchJobApi.createNode({ type, vid, properties });
        showToast(r.message || '创建成功');
      } else {
        const r = await batchJobApi.updateNode(type, vid, properties);
        showToast(r.message || '更新成功');
      }
      setNodeModal(null);
      loadNodes(nodeFilter);
    } catch (e) {
      setError(e.response?.data?.message || e.message || '操作失败');
    }
  };

  const askDeleteNode = async (item) => {
    try {
      const data = await batchJobApi.nodeImpact(item.type, item.vid);
      setImpact({ item, data });
    } catch (e) {
      setError(e.response?.data?.message || e.message || '影响分析失败');
    }
  };

  const confirmDeleteNode = async () => {
    const { item } = impact;
    try {
      const r = await batchJobApi.deleteNode(item.type, item.vid);
      showToast(r.message || '已删除');
      setImpact(null);
      loadNodes(nodeFilter);
    } catch (e) {
      setError(e.response?.data?.message || e.message || '删除失败');
    }
  };

  const openNodeDetail = async (item) => {
    try {
      const data = await batchJobApi.getNode(item.type, item.vid);
      setNodeDetail({ ...data, impact: await batchJobApi.nodeImpact(item.type, item.vid) });
    } catch (e) {
      setError(e.response?.data?.message || e.message || '查询详情失败');
    }
  };

  // ---------------- 路径管理 ----------------
  const [edgeFilter, setEdgeFilter] = useState({ type: 'DEPENDS_ON_JOB', source: '', target: '', page: 1, pageSize: 15 });
  const [edgeResult, setEdgeResult] = useState({ items: [], total: 0 });
  const [edgeLoading, setEdgeLoading] = useState(false);
  const [edgeModal, setEdgeModal] = useState(null); // { type, source, target, fields, values }

  const loadEdges = useCallback(async (filter = edgeFilter) => {
    setEdgeLoading(true);
    setError(null);
    try {
      const data = await batchJobApi.listEdges(filter);
      setEdgeResult(data);
    } catch (e) {
      setError(e.response?.data?.message || e.message || '查询路径失败');
    } finally {
      setEdgeLoading(false);
    }
  }, [edgeFilter]);

  useEffect(() => {
    if (view === 'edge' && schema) loadEdges(edgeFilter);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [view, schema, edgeFilter.type, edgeFilter.page]);

  const openEdgeAdd = () => {
    const type = edgeFilter.type;
    const fields = schema?.edges?.[type]?.properties || [];
    const srcType = schema?.edges?.[type]?.sourceType;
    const dstType = schema?.edges?.[type]?.targetType;
    setEdgeModal({ type, source: '', target: '', fields, srcType, dstType, values: {} });
  };

  const submitEdge = async () => {
    const { type, source, target, fields, values } = edgeModal;
    if (!source || !target) {
      setError('源节点与目标节点不能为空');
      return;
    }
    try {
      const r = await batchJobApi.createEdge({ type, source, target, properties: values });
      showToast(r.message || '创建成功');
      setEdgeModal(null);
      loadEdges(edgeFilter);
    } catch (e) {
      setError(e.response?.data?.message || e.message || '操作失败');
    }
  };

  const deleteEdge = async (item) => {
    if (!window.confirm(`确认删除路径：${item.source} → ${item.target}（${EDGE_LABEL[item.type]}）？`)) return;
    try {
      const r = await batchJobApi.deleteEdge(item.type, item.source, item.target);
      showToast(r.message || '已删除');
      loadEdges(edgeFilter);
    } catch (e) {
      setError(e.response?.data?.message || e.message || '删除失败');
    }
  };

  const nodeTotalPages = Math.max(1, Math.ceil(nodeResult.total / nodeFilter.pageSize));
  const edgeTotalPages = Math.max(1, Math.ceil(edgeResult.total / edgeFilter.pageSize));

  return (
    <div className={`maintenance${embedded ? ' embedded' : ''}`}>
      {!embedded && (
        <div className="maintenance-head">
          <h2>链路维护</h2>
          <p className="maintenance-sub">维护图谱节点与路径（关系），支持增删改查；删除节点前可预览影响范围。基于现有图库结构，不改动 schema。</p>
        </div>
      )}

      <div className="maintenance-tabs">
        <button className={view === 'node' ? 'active' : ''} onClick={() => setView('node')}>节点管理</button>
        <button className={view === 'edge' ? 'active' : ''} onClick={() => setView('edge')}>路径管理</button>
      </div>

      {error && <div className="maintenance-error">{error} <button onClick={() => setError(null)}>关闭</button></div>}
      {toast && <div className={`maintenance-toast ${toast.ok ? 'ok' : 'err'}`}>{toast.msg}</div>}

      {/* ---------------- 节点管理 ---------------- */}
      {view === 'node' && (
        <div className="maintenance-panel">
          <div className="filter-bar">
            <label>
              类型
              <select value={nodeFilter.type} onChange={(e) => setNodeFilter((f) => ({ ...f, type: e.target.value, page: 1 }))}>
                <option value="job">作业</option>
                <option value="project">工程</option>
                <option value="file">文件</option>
              </select>
            </label>
            <label>
              工程
              <input value={nodeFilter.project} onChange={(e) => setNodeFilter((f) => ({ ...f, project: e.target.value, page: 1 }))} placeholder="按工程筛选" />
            </label>
            <label>
              关键字
              <input value={nodeFilter.keyword} onChange={(e) => setNodeFilter((f) => ({ ...f, keyword: e.target.value, page: 1 }))} placeholder="按标识搜索" />
            </label>
            <button className="btn-primary" onClick={() => loadNodes(nodeFilter)}>查询</button>
            <button className="btn-add" onClick={openNodeAdd}>+ 新增节点</button>
          </div>

          <div className="table-wrap">
            <table className="maint-table">
              <thead>
                <tr>
                  <th>标识 (VID)</th>
                  <th>类型</th>
                  {(NODE_DISPLAY_PROPS[nodeFilter.type] || []).map((p) => <th key={p}>{p}</th>)}
                  <th className="op-col">操作</th>
                </tr>
              </thead>
              <tbody>
                {nodeLoading && <tr><td colSpan={6} className="empty">加载中…</td></tr>}
                {!nodeLoading && nodeResult.items.length === 0 && (
                  <tr><td colSpan={6} className="empty">暂无数据</td></tr>
                )}
                {nodeResult.items.map((item) => (
                  <tr key={item.vid}>
                    <td className="vid-cell">{item.vid}</td>
                    <td><span className={`tag tag-${item.type}`}>{NODE_LABEL[item.type]}</span></td>
                    {(NODE_DISPLAY_PROPS[item.type] || []).map((p) => (
                      <td key={p}>{fmtVal(item.properties?.[p])}</td>
                    ))}
                    <td className="op-col">
                      <button className="op-btn" onClick={() => openNodeDetail(item)}>查看</button>
                      <button className="op-btn" onClick={() => openNodeEdit(item)}>编辑</button>
                      <button className="op-btn op-danger" onClick={() => askDeleteNode(item)}>删除</button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="pager">
            <span>共 {nodeResult.total} 条</span>
            <button disabled={nodeFilter.page <= 1} onClick={() => setNodeFilter((f) => ({ ...f, page: f.page - 1 }))}>上一页</button>
            <span>{nodeFilter.page} / {nodeTotalPages}</span>
            <button disabled={nodeFilter.page >= nodeTotalPages} onClick={() => setNodeFilter((f) => ({ ...f, page: f.page + 1 }))}>下一页</button>
          </div>
        </div>
      )}

      {/* ---------------- 路径管理 ---------------- */}
      {view === 'edge' && (
        <div className="maintenance-panel">
          <div className="filter-bar">
            <label>
              关系类型
              <select value={edgeFilter.type} onChange={(e) => setEdgeFilter((f) => ({ ...f, type: e.target.value, page: 1 }))}>
                {Object.keys(EDGE_LABEL).map((t) => <option key={t} value={t}>{EDGE_LABEL[t]}（{t}）</option>)}
              </select>
            </label>
            <label>
              源节点
              <input value={edgeFilter.source} onChange={(e) => setEdgeFilter((f) => ({ ...f, source: e.target.value, page: 1 }))} placeholder="按源标识筛选" />
            </label>
            <label>
              目标节点
              <input value={edgeFilter.target} onChange={(e) => setEdgeFilter((f) => ({ ...f, target: e.target.value, page: 1 }))} placeholder="按目标标识筛选" />
            </label>
            <button className="btn-primary" onClick={() => loadEdges(edgeFilter)}>查询</button>
            <button className="btn-add" onClick={openEdgeAdd}>+ 新增路径</button>
          </div>

          <div className="table-wrap">
            <table className="maint-table">
              <thead>
                <tr>
                  <th>源节点</th>
                  <th>关系</th>
                  <th>目标节点</th>
                  {(EDGE_DISPLAY_PROPS[edgeFilter.type] || []).map((p) => <th key={p}>{p}</th>)}
                  <th className="op-col">操作</th>
                </tr>
              </thead>
              <tbody>
                {edgeLoading && <tr><td colSpan={5} className="empty">加载中…</td></tr>}
                {!edgeLoading && edgeResult.items.length === 0 && (
                  <tr><td colSpan={5} className="empty">暂无数据</td></tr>
                )}
                {edgeResult.items.map((item) => (
                  <tr key={`${item.source}-${item.type}-${item.target}`}>
                    <td className="vid-cell">{item.source}</td>
                    <td><span className="tag tag-edge">{EDGE_LABEL[item.type]}</span></td>
                    <td className="vid-cell">{item.target}</td>
                    {(EDGE_DISPLAY_PROPS[item.type] || []).map((p) => (
                      <td key={p}>{fmtVal(item.properties?.[p])}</td>
                    ))}
                    <td className="op-col">
                      <button className="op-btn op-danger" onClick={() => deleteEdge(item)}>删除</button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="pager">
            <span>共 {edgeResult.total} 条</span>
            <button disabled={edgeFilter.page <= 1} onClick={() => setEdgeFilter((f) => ({ ...f, page: f.page - 1 }))}>上一页</button>
            <span>{edgeFilter.page} / {edgeTotalPages}</span>
            <button disabled={edgeFilter.page >= edgeTotalPages} onClick={() => setEdgeFilter((f) => ({ ...f, page: f.page + 1 }))}>下一页</button>
          </div>
        </div>
      )}

      {/* ---------------- 节点新增/编辑弹窗 ---------------- */}
      {nodeModal && (
        <div className="modal-overlay" onClick={() => setNodeModal(null)}>
          <div className="modal" onClick={(e) => e.stopPropagation()}>
            <div className="modal-head">
              <h3>{nodeModal.mode === 'add' ? '新增节点' : '编辑节点'} · {NODE_LABEL[nodeModal.type]}</h3>
              <button className="modal-close" onClick={() => setNodeModal(null)}>×</button>
            </div>
            <div className="modal-body">
              <label className="form-row">
                <span>节点标识 (VID)</span>
                <input
                  value={nodeModal.vid}
                  disabled={nodeModal.mode === 'edit'}
                  onChange={(e) => setNodeModal((m) => ({ ...m, vid: e.target.value }))}
                  placeholder="如 job_A_x / ENGINEER_A / file_x"
                />
              </label>
              {nodeModal.fields.map((f) => (
                <label className="form-row" key={f}>
                  <span>{f}</span>
                  <input
                    value={nodeModal.values[f] ?? ''}
                    onChange={(e) => setNodeModal((m) => ({ ...m, values: { ...m.values, [f]: e.target.value } }))}
                  />
                </label>
              ))}
            </div>
            <div className="modal-foot">
              <button className="btn-plain" onClick={() => setNodeModal(null)}>取消</button>
              <button className="btn-primary" onClick={submitNode}>保存</button>
            </div>
          </div>
        </div>
      )}

      {/* ---------------- 路径新增弹窗 ---------------- */}
      {edgeModal && (
        <div className="modal-overlay" onClick={() => setEdgeModal(null)}>
          <div className="modal" onClick={(e) => e.stopPropagation()}>
            <div className="modal-head">
              <h3>新增路径 · {EDGE_LABEL[edgeModal.type]}</h3>
              <button className="modal-close" onClick={() => setEdgeModal(null)}>×</button>
            </div>
            <div className="modal-body">
              <label className="form-row">
                <span>源节点{edgeModal.srcType ? `（${NODE_LABEL[edgeModal.srcType]}）` : ''}</span>
                <NodeSelect
                  value={edgeModal.source}
                  type={edgeModal.srcType}
                  placeholder="输入关键字搜索并选择"
                  onChange={(v) => setEdgeModal((m) => ({ ...m, source: v }))}
                />
              </label>
              <label className="form-row">
                <span>目标节点{edgeModal.dstType ? `（${NODE_LABEL[edgeModal.dstType]}）` : ''}</span>
                <NodeSelect
                  value={edgeModal.target}
                  type={edgeModal.dstType}
                  placeholder="输入关键字搜索并选择"
                  onChange={(v) => setEdgeModal((m) => ({ ...m, target: v }))}
                />
              </label>
              {edgeModal.fields.map((f) => (
                <label className="form-row" key={f}>
                  <span>{f}</span>
                  <input
                    value={edgeModal.values[f] ?? ''}
                    onChange={(e) => setEdgeModal((m) => ({ ...m, values: { ...m.values, [f]: e.target.value } }))}
                  />
                </label>
              ))}
            </div>
            <div className="modal-foot">
              <button className="btn-plain" onClick={() => setEdgeModal(null)}>取消</button>
              <button className="btn-primary" onClick={submitEdge}>保存</button>
            </div>
          </div>
        </div>
      )}

      {/* ---------------- 节点详情弹窗 ---------------- */}
      {nodeDetail && (
        <div className="modal-overlay" onClick={() => setNodeDetail(null)}>
          <div className="modal" onClick={(e) => e.stopPropagation()}>
            <div className="modal-head">
              <h3>节点详情 · {nodeDetail.vid}</h3>
              <button className="modal-close" onClick={() => setNodeDetail(null)}>×</button>
            </div>
            <div className="modal-body">
              <div className="detail-props">
                {Object.entries(nodeDetail.properties || {}).map(([k, v]) => (
                  <div className="detail-row" key={k}><span>{k}</span><b>{fmtVal(v)}</b></div>
                ))}
              </div>
              <h4>关联关系（影响）</h4>
              <p className="impact-msg">{nodeDetail.impact?.message}</p>
              {nodeDetail.impact?.relatedEdges?.length > 0 ? (
                <table className="maint-table small">
                  <thead><tr><th>关系</th><th>源</th><th>目标</th></tr></thead>
                  <tbody>
                    {nodeDetail.impact.relatedEdges.map((e, i) => (
                      <tr key={i}><td>{EDGE_LABEL[e.type]}</td><td>{e.source}</td><td>{e.target}</td></tr>
                    ))}
                  </tbody>
                </table>
              ) : (
                <p className="empty">无关联关系</p>
              )}
            </div>
            <div className="modal-foot">
              <button className="btn-primary" onClick={() => setNodeDetail(null)}>关闭</button>
            </div>
          </div>
        </div>
      )}

      {/* ---------------- 删除影响确认弹窗 ---------------- */}
      {impact && (
        <div className="modal-overlay" onClick={() => setImpact(null)}>
          <div className="modal" onClick={(e) => e.stopPropagation()}>
            <div className="modal-head">
              <h3>确认删除节点</h3>
              <button className="modal-close" onClick={() => setImpact(null)}>×</button>
            </div>
            <div className="modal-body">
              <p className="impact-target">
                将删除节点 <b>{impact.item.vid}</b>（{NODE_LABEL[impact.item.type]}）
              </p>
              <div className={`impact-box ${impact.data.edgeCount > 0 ? 'warn' : 'safe'}`}>
                {impact.data.message}
              </div>
              {impact.data.relatedEdges?.length > 0 && (
                <table className="maint-table small">
                  <thead><tr><th>关系</th><th>源</th><th>目标</th></tr></thead>
                  <tbody>
                    {impact.data.relatedEdges.slice(0, 50).map((e, i) => (
                      <tr key={i}><td>{EDGE_LABEL[e.type]}</td><td>{e.source}</td><td>{e.target}</td></tr>
                    ))}
                  </tbody>
                </table>
              )}
              <p className="impact-tip">提示：删除节点会级联删除其全部关联边，请确认影响范围后再操作。</p>
            </div>
            <div className="modal-foot">
              <button className="btn-plain" onClick={() => setImpact(null)}>取消</button>
              <button className="btn-danger" onClick={confirmDeleteNode}>确认删除</button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}

export default Maintenance;

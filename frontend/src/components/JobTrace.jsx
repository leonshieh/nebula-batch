import React, { useState, useRef, useEffect } from 'react';
import { batchJobApi } from '../services/api';
import cytoscape from 'cytoscape';
import MarkdownMessage from './MarkdownMessage';
import './JobTrace.css';

function JobTrace({ pendingTrace, onConsumed }) {
  const [formData, setFormData] = useState({
    jobName: '',
    projectName: '',
    upstreamMaxLength: 10,
    downstreamMaxLength: 10,
  });
  const [result, setResult] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [graphData, setGraphData] = useState(null);
  const [filteredGraphData, setFilteredGraphData] = useState(null);
  const [aiText, setAiText] = useState(null);
  const [aiLoading, setAiLoading] = useState(false);
  const [aiError, setAiError] = useState(null);

  const [upstreamFilterInput, setUpstreamFilterInput] = useState('');
  const [downstreamFilterInput, setDownstreamFilterInput] = useState('');
  const [upstreamFilterNodes, setUpstreamFilterNodes] = useState([]);
  const [downstreamFilterNodes, setDownstreamFilterNodes] = useState([]);
  const [availableNodes, setAvailableNodes] = useState([]);
  const [showUpstreamDropdown, setShowUpstreamDropdown] = useState(false);
  const [showDownstreamDropdown, setShowDownstreamDropdown] = useState(false);

  const [tooltip, setTooltip] = useState({ visible: false, x: 0, y: 0, content: null });

  const cyContainerRef = useRef(null);
  const cyRef = useRef(null);
  const upstreamInputRef = useRef(null);
  const downstreamInputRef = useRef(null);
  const tooltipTimeoutRef = useRef(null);

  const handleInputChange = (e) => {
    const { name, value, type } = e.target;
    setFormData((prev) => ({
      ...prev,
      [name]: type === 'number' ? parseInt(value) : value,
    }));
  };

  const runTrace = async (payload) => {
    setLoading(true);
    setError(null);
    setResult(null);
    setGraphData(null);
    setFilteredGraphData(null);
    setUpstreamFilterNodes([]);
    setDownstreamFilterNodes([]);
    setAvailableNodes([]);

    try {
      const data = await batchJobApi.traceJob(payload);
      setResult(data);

      const nodes = new Set();
      nodes.add(data.targetJob.jobName);
      data.upstreamPaths?.forEach(path => {
        path.forEach(node => nodes.add(node.jobName));
      });
      data.downstreamPaths?.forEach(path => {
        path.forEach(node => nodes.add(node.jobName));
      });
      setAvailableNodes(Array.from(nodes));
    } catch (err) {
      setError(err.response?.data?.message || err.message || '查询失败');
    } finally {
      setLoading(false);
    }
  };

  const handleSubmit = (e) => {
    e.preventDefault();
    runTrace(formData);
  };

  const handleGenerateGraph = async () => {
    setLoading(true);
    setError(null);

    try {
      const data = await batchJobApi.getJobTopologyGraph(formData);
      setGraphData(data);
      setFilteredGraphData(data);
    } catch (err) {
      setError(err.response?.data?.message || err.message || '生成拓扑图失败');
    } finally {
      setLoading(false);
    }
  };

  const handleExplain = async () => {
    if (!formData.jobName || !formData.projectName) return;
    setAiLoading(true);
    setAiError(null);
    setAiText(null);
    try {
      const data = await batchJobApi.aiExplainTrace(formData);
      setAiText(data.explanation);
    } catch (err) {
      setAiError(err.response?.data?.message || err.message || 'AI 解读失败');
    } finally {
      setAiLoading(false);
    }
  };

  // 从「异常统计」页点某个作业跳转过来：自动填表并查询
  useEffect(() => {
    if (!pendingTrace || !pendingTrace.jobName) return;
    const payload = {
      jobName: pendingTrace.jobName,
      projectName: pendingTrace.projectName,
      upstreamMaxLength: 3,
      downstreamMaxLength: 3,
    };
    setFormData(payload);
    runTrace(payload);
    if (onConsumed) onConsumed();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [pendingTrace]);

  const handleAddUpstreamFilter = (node) => {
    if (!upstreamFilterNodes.includes(node)) {
      setUpstreamFilterNodes([...upstreamFilterNodes, node]);
    }
    setUpstreamFilterInput('');
    setShowUpstreamDropdown(false);
  };

  const handleRemoveUpstreamFilter = (node) => {
    setUpstreamFilterNodes(upstreamFilterNodes.filter(n => n !== node));
  };

  const handleAddDownstreamFilter = (node) => {
    if (!downstreamFilterNodes.includes(node)) {
      setDownstreamFilterNodes([...downstreamFilterNodes, node]);
    }
    setDownstreamFilterInput('');
    setShowDownstreamDropdown(false);
  };

  const handleRemoveDownstreamFilter = (node) => {
    setDownstreamFilterNodes(downstreamFilterNodes.filter(n => n !== node));
  };

  const getFilteredUpstreamPaths = () => {
    if (!result) return [];
    if (upstreamFilterNodes.length === 0) return result.upstreamPaths;

    return result.upstreamPaths.filter(path =>
      upstreamFilterNodes.some(filterNode =>
        path.some(node => node.jobName === filterNode)
      )
    );
  };

  const getFilteredDownstreamPaths = () => {
    if (!result) return [];
    if (downstreamFilterNodes.length === 0) return result.downstreamPaths;

    return result.downstreamPaths.filter(path =>
      downstreamFilterNodes.some(filterNode =>
        path.some(node => node.jobName === filterNode)
      )
    );
  };

  const handleApplyFilter = () => {
    if (!graphData) return;

    const keepNodes = new Set();
    keepNodes.add(formData.jobName);

    if (result) {
      const filteredUpstream = getFilteredUpstreamPaths();
      const filteredDownstream = getFilteredDownstreamPaths();

      filteredUpstream.forEach(path => {
        path.forEach(node => keepNodes.add(node.jobName));
      });
      filteredDownstream.forEach(path => {
        path.forEach(node => keepNodes.add(node.jobName));
      });
    } else {
      graphData.nodes.forEach(node => keepNodes.add(node.id));
    }

    const nodes = graphData.nodes.filter(node => keepNodes.has(node.id));
    const edges = graphData.edges.filter(edge =>
      keepNodes.has(edge.source) && keepNodes.has(edge.target)
    );

    setFilteredGraphData({ nodes, edges });
  };

  const handleResetFilter = () => {
    setUpstreamFilterNodes([]);
    setDownstreamFilterNodes([]);
    setUpstreamFilterInput('');
    setDownstreamFilterInput('');
    setFilteredGraphData(graphData);
  };

  const filteredUpstreamOptions = availableNodes.filter(node =>
    !upstreamFilterNodes.includes(node) &&
    (upstreamFilterInput === '' || node.toLowerCase().includes(upstreamFilterInput.toLowerCase()))
  );

  const filteredDownstreamOptions = availableNodes.filter(node =>
    !downstreamFilterNodes.includes(node) &&
    (downstreamFilterInput === '' || node.toLowerCase().includes(downstreamFilterInput.toLowerCase()))
  );

  const showNodeTooltip = (event, nodeData) => {
    if (tooltipTimeoutRef.current) {
      clearTimeout(tooltipTimeoutRef.current);
    }
    const rect = event.currentTarget.getBoundingClientRect();
    setTooltip({
      visible: true,
      x: rect.left + rect.width / 2,
      y: rect.top - 8,
      content: nodeData,
    });
  };

  const hideNodeTooltip = () => {
    tooltipTimeoutRef.current = setTimeout(() => {
      setTooltip(prev => ({ ...prev, visible: false }));
    }, 150);
  };

  useEffect(() => {
    const handleClickOutside = (event) => {
      if (
        upstreamInputRef.current &&
        !upstreamInputRef.current.contains(event.target)
      ) {
        setShowUpstreamDropdown(false);
      }
      if (
        downstreamInputRef.current &&
        !downstreamInputRef.current.contains(event.target)
      ) {
        setShowDownstreamDropdown(false);
      }
    };

    document.addEventListener('mousedown', handleClickOutside);
    return () => {
      document.removeEventListener('mousedown', handleClickOutside);
    };
  }, []);

  useEffect(() => {
    if (filteredGraphData && cyContainerRef.current) {
      if (cyRef.current) {
        cyRef.current.destroy();
      }

      const nodeMap = {};
      filteredGraphData.nodes.forEach(node => {
        nodeMap[node.id] = node;
      });

      const elements = [
        ...filteredGraphData.nodes.map(node => ({
          data: {
            id: node.id,
            label: node.type === 'file' ? (node.label || node.id) : node.label,
            type: node.type,
            properties: node.properties,
            fileProperties: node.fileProperties,
          }
        })),
        ...filteredGraphData.edges.map(edge => ({
          data: {
            source: edge.source,
            target: edge.target,
            type: edge.type,
            sourceFile: edge.sourceFile,
            receivedFile: edge.receivedFile,
          }
        }))
      ];

      cyRef.current = cytoscape({
        container: cyContainerRef.current,
        elements: elements,
        style: [
          {
            selector: 'node[type="job"]',
            style: {
              'background-color': '#3B82F6',
              'label': 'data(label)',
              'text-valign': 'center',
              'text-halign': 'center',
              'color': '#fff',
              'font-size': '10px',
              'shape': 'roundrectangle',
              'width': 'label',
              'height': 'label',
              'padding': '10px',
              'text-wrap': 'ellipsis',
              'text-max-width': '120px',
            }
          },
          {
            selector: 'node[type="file"]',
            style: {
              'background-color': '#F59E0B',
              'label': 'data(label)',
              'text-valign': 'center',
              'text-halign': 'center',
              'color': '#fff',
              'font-size': '8px',
              'shape': 'roundrectangle',
              'width': 'label',
              'height': 'label',
              'padding': '6px',
              'text-wrap': 'ellipsis',
              'text-max-width': '100px',
            }
          },
          {
            selector: 'edge[type="DEPENDS_ON_JOB"]',
            style: {
              'width': 2,
              'line-color': '#94A3B8',
              'target-arrow-color': '#94A3B8',
              'target-arrow-shape': 'triangle',
              'curve-style': 'bezier',
            }
          },
          {
            selector: 'edge[type="OUTPUT_FILE"]',
            style: {
              'width': 1.5,
              'line-color': '#F59E0B',
              'target-arrow-color': '#F59E0B',
              'target-arrow-shape': 'triangle',
              'curve-style': 'bezier',
              'line-style': 'dashed',
            }
          },
          {
            selector: 'edge[type="FILE_TRANSFER"]',
            style: {
              'width': 2,
              'line-color': '#EF4444',
              'target-arrow-color': '#EF4444',
              'target-arrow-shape': 'triangle',
              'curve-style': 'bezier',
            }
          },
          {
            selector: 'edge[type="INPUT_FILE"]',
            style: {
              'width': 1.5,
              'line-color': '#10B981',
              'target-arrow-color': '#10B981',
              'target-arrow-shape': 'triangle',
              'curve-style': 'bezier',
              'line-style': 'dashed',
            }
          },
          {
            selector: 'node:selected',
            style: {
              'background-color': '#EF4444',
              'border-width': 3,
              'border-color': '#991B1B'
            }
          }
        ],
        layout: {
          name: 'cose',
          animate: true,
          animationDuration: 1000,
          nodeOverlap: 20,
          idealEdgeLength: 100,
          nodeRepulsion: 400000
        }
      });

      let cyTooltipEl = null;

      const removeCyTooltip = () => {
        if (cyTooltipEl) {
          cyTooltipEl.remove();
          cyTooltipEl = null;
        }
      };

      cyRef.current.on('mouseover', 'node', (event) => {
        const node = event.target;
        const nodeData = node.data();
        let html = '';

        if (nodeData.type === 'job' && nodeData.properties) {
          const p = nodeData.properties;
          html = `<div class="cy-tooltip"><div class="cy-tooltip-title">作业信息</div>`;
          html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">作业名称</span><span>${p.jobName || '-'}</span></div>`;
          html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">子系统</span><span>${p.projectName || '-'}</span></div>`;
          html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">脚本名称</span><span>${p.scriptName || '-'}</span></div>`;
          // 关联文件信息
          const outputFiles = nodeData.outputFiles || [];
          const inputFiles = nodeData.inputFiles || [];
          if (outputFiles.length > 0) {
            html += `<div class="cy-tooltip-section"><span class="cy-tooltip-label">输出文件</span></div>`;
            outputFiles.forEach(f => {
              html += `<div class="cy-tooltip-row cy-tooltip-file"><span>${f}</span></div>`;
            });
          }
          if (inputFiles.length > 0) {
            html += `<div class="cy-tooltip-section"><span class="cy-tooltip-label">输入文件</span></div>`;
            inputFiles.forEach(f => {
              html += `<div class="cy-tooltip-row cy-tooltip-file"><span>${f}</span></div>`;
            });
          }
          html += `</div>`;
        } else if (nodeData.type === 'file') {
          const fp = nodeData.fileProperties || {};
          html = `<div class="cy-tooltip"><div class="cy-tooltip-title">文件信息</div>`;
          html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">文件名称</span><span>${fp.fileName || nodeData.label || '-'}</span></div>`;
          if (fp.fileType) html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">文件类型</span><span>${fp.fileType}</span></div>`;
          if (fp.fileCategory) html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">文件分类</span><span>${fp.fileCategory}</span></div>`;
          if (fp.projectName) html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">子系统</span><span>${fp.projectName}</span></div>`;
          if (fp.description) html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">描述</span><span>${fp.description}</span></div>`;
          html += `</div>`;
        }

        if (html) {
          removeCyTooltip();
          const containerRect = cyContainerRef.current.getBoundingClientRect();
          const renderedPos = node.renderedPosition();
          cyTooltipEl = document.createElement('div');
          cyTooltipEl.className = 'cy-tooltip-container';
          cyTooltipEl.innerHTML = html;
          cyTooltipEl.style.position = 'fixed';
          cyTooltipEl.style.left = `${containerRect.left + renderedPos.x}px`;
          cyTooltipEl.style.top = `${containerRect.top + renderedPos.y - 10}px`;
          cyTooltipEl.style.transform = 'translate(-50%, -100%)';
          cyTooltipEl.style.zIndex = '10000';
          document.body.appendChild(cyTooltipEl);
        }
      });

      cyRef.current.on('mouseover', 'edge', (event) => {
        const edge = event.target;
        const edgeData = edge.data();
        let html = '';

        if (edgeData.type === 'DEPENDS_ON_JOB') {
          html = `<div class="cy-tooltip"><div class="cy-tooltip-title">内部依赖</div>`;
          html += `</div>`;
        } else if (edgeData.type === 'OUTPUT_FILE') {
          html = `<div class="cy-tooltip"><div class="cy-tooltip-title">输出文件</div>`;
          html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">作业</span><span>${edgeData.source}</span></div>`;
          html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">输出文件</span><span>${edgeData.target}</span></div>`;
          html += `</div>`;
        } else if (edgeData.type === 'FILE_TRANSFER') {
          html = `<div class="cy-tooltip"><div class="cy-tooltip-title">跨系统文件传递</div>`;
          html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">源文件</span><span>${edgeData.source}</span></div>`;
          html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">目标文件</span><span>${edgeData.target}</span></div>`;
          html += `</div>`;
        } else if (edgeData.type === 'INPUT_FILE') {
          html = `<div class="cy-tooltip"><div class="cy-tooltip-title">输入文件</div>`;
          html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">输入文件</span><span>${edgeData.source}</span></div>`;
          html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">作业</span><span>${edgeData.target}</span></div>`;
          html += `</div>`;
        } else if (edgeData.sourceFile || edgeData.receivedFile) {
          html = `<div class="cy-tooltip"><div class="cy-tooltip-title">文件传递信息</div>`;
          if (edgeData.sourceFile) {
            html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">源文件</span><span>${edgeData.sourceFile}</span></div>`;
          }
          if (edgeData.receivedFile) {
            html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">目标文件</span><span>${edgeData.receivedFile}</span></div>`;
          }
          html += `</div>`;
        }

        if (html) {
          removeCyTooltip();
          const containerRect = cyContainerRef.current.getBoundingClientRect();
          const midPoint = edge.midpoint();
          const renderedPos = edge.cy().zoom() * midPoint;
          cyTooltipEl = document.createElement('div');
          cyTooltipEl.className = 'cy-tooltip-container';
          cyTooltipEl.innerHTML = html;
          cyTooltipEl.style.position = 'fixed';
          cyTooltipEl.style.left = `${containerRect.left + renderedPos.x}px`;
          cyTooltipEl.style.top = `${containerRect.top + renderedPos.y - 10}px`;
          cyTooltipEl.style.transform = 'translate(-50%, -100%)';
          cyTooltipEl.style.zIndex = '10000';
          document.body.appendChild(cyTooltipEl);
        }
      });

      cyRef.current.on('mouseout', 'node', () => {
        removeCyTooltip();
      });

      cyRef.current.on('mouseout', 'edge', () => {
        removeCyTooltip();
      });

      return () => {
        removeCyTooltip();
      };
    }
  }, [filteredGraphData]);

  // 有历史异常处置记录的作业集合（用于在链路节点上打标）
  const errorJobSet = new Set((result?.errorSolutions || []).map((r) => r.jobName));

  return (
    <div className="job-trace">
      <div className="form-card">
        <h2>批量作业链路关系查询</h2>
        <form onSubmit={handleSubmit}>
          <div className="form-row">
            <div className="form-group">
              <label htmlFor="traceProjectName">子系统名称</label>
              <input
                type="text"
                id="traceProjectName"
                name="projectName"
                value={formData.projectName}
                onChange={handleInputChange}
                placeholder="请输入子系统名称"
                required
              />
            </div>
            <div className="form-group">
              <label htmlFor="traceJobName">作业名称</label>
              <input
                type="text"
                id="traceJobName"
                name="jobName"
                value={formData.jobName}
                onChange={handleInputChange}
                placeholder="请输入作业名称"
                required
              />
            </div>
          </div>
          <div className="form-row">
            <div className="form-group">
              <label htmlFor="traceUpstreamMaxLength">上游链路最大长度</label>
              <input
                type="number"
                id="traceUpstreamMaxLength"
                name="upstreamMaxLength"
                min="1"
                max="20"
                value={formData.upstreamMaxLength}
                onChange={handleInputChange}
                required
              />
            </div>
            <div className="form-group">
              <label htmlFor="traceDownstreamMaxLength">下游链路最大长度</label>
              <input
                type="number"
                id="traceDownstreamMaxLength"
                name="downstreamMaxLength"
                min="1"
                max="20"
                value={formData.downstreamMaxLength}
                onChange={handleInputChange}
                required
              />
            </div>
          </div>
          <div className="button-group">
            <button type="submit" disabled={loading}>
              {loading ? '查询中...' : '查询链路'}
            </button>
            <button
              type="button"
              onClick={handleGenerateGraph}
              disabled={loading}
            >
              生成拓扑图
            </button>
          </div>
        </form>

        {error && <div className="error-message">{error}</div>}
      </div>

      {result && (
        <div className="filter-card">
          <h3>链路筛选</h3>
          <div className="filter-row">
            <div className="filter-group">
              <label>上游节点筛选</label>
              <div className="dropdown-container" ref={upstreamInputRef}>
                <input
                  type="text"
                  value={upstreamFilterInput}
                  onChange={(e) => {
                    setUpstreamFilterInput(e.target.value);
                    setShowUpstreamDropdown(true);
                  }}
                  onFocus={() => setShowUpstreamDropdown(true)}
                  placeholder="搜索或选择节点"
                />
                {showUpstreamDropdown && filteredUpstreamOptions.length > 0 && (
                  <div className="dropdown-menu">
                    {filteredUpstreamOptions.map((node, index) => (
                      <div
                        key={index}
                        className="dropdown-item"
                        onClick={() => handleAddUpstreamFilter(node)}
                      >
                        {node}
                      </div>
                    ))}
                  </div>
                )}
              </div>
              <div className="filter-tags">
                {upstreamFilterNodes.map((node, index) => (
                  <span key={index} className="filter-tag">
                    {node}
                    <button
                      type="button"
                      onClick={() => handleRemoveUpstreamFilter(node)}
                      className="remove-tag"
                    >
                      ×
                    </button>
                  </span>
                ))}
              </div>
            </div>
            <div className="filter-group">
              <label>下游节点筛选</label>
              <div className="dropdown-container" ref={downstreamInputRef}>
                <input
                  type="text"
                  value={downstreamFilterInput}
                  onChange={(e) => {
                    setDownstreamFilterInput(e.target.value);
                    setShowDownstreamDropdown(true);
                  }}
                  onFocus={() => setShowDownstreamDropdown(true)}
                  placeholder="搜索或选择节点"
                />
                {showDownstreamDropdown && filteredDownstreamOptions.length > 0 && (
                  <div className="dropdown-menu">
                    {filteredDownstreamOptions.map((node, index) => (
                      <div
                        key={index}
                        className="dropdown-item"
                        onClick={() => handleAddDownstreamFilter(node)}
                      >
                        {node}
                      </div>
                    ))}
                  </div>
                )}
              </div>
              <div className="filter-tags">
                {downstreamFilterNodes.map((node, index) => (
                  <span key={index} className="filter-tag">
                    {node}
                    <button
                      type="button"
                      onClick={() => handleRemoveDownstreamFilter(node)}
                      className="remove-tag"
                    >
                      ×
                    </button>
                  </span>
                ))}
              </div>
            </div>
          </div>
          <div className="filter-buttons">
            <button
              type="button"
              onClick={handleApplyFilter}
              className="apply-filter"
              disabled={!graphData}
            >
              应用筛选到拓扑图
            </button>
            <button
              type="button"
              onClick={handleResetFilter}
              className="reset-filter"
            >
              重置筛选
            </button>
          </div>
        </div>
      )}

      {result && (
        <div className="result-card">
          <div style={{ display: 'flex', alignItems: 'center', gap: '12px', flexWrap: 'wrap' }}>
            <h3 style={{ margin: 0 }}>查询结果</h3>
            <button
              type="button"
              onClick={handleExplain}
              disabled={aiLoading}
              style={{
                padding: '5px 14px',
                fontSize: '12px',
                borderRadius: '999px',
                border: '1px solid #c7d2fe',
                background: aiLoading ? '#eef2ff' : '#eef2ff',
                color: '#4338ca',
                cursor: aiLoading ? 'wait' : 'pointer',
              }}
            >
              {aiLoading ? 'AI 正在分析…' : 'AI 解读这条链路'}
            </button>
            {aiError && <span style={{ color: '#b91c1c', fontSize: '12px' }}>{aiError}</span>}
          </div>

          {aiText && (
            <div
              style={{
                marginTop: '12px',
                padding: '12px 14px',
                background: '#f5f7ff',
                border: '1px solid #e0e7ff',
                borderRadius: '10px',
              }}
            >
              <div style={{ fontSize: '12px', color: '#4338ca', marginBottom: '6px', fontWeight: 600 }}>
                AI 分析
              </div>
              <div style={{ fontSize: '13px', lineHeight: 1.8, color: '#1e293b' }}>
                <MarkdownMessage content={aiText} />
              </div>
            </div>
          )}

          <div className="target-job">
            <h4>目标作业信息</h4>
            <div className="job-info-grid">
              <div className="info-item">
                <span className="label">作业名称:</span>
                <span className="value">{result.targetJob.jobName}</span>
              </div>
              <div className="info-item">
                <span className="label">子系统:</span>
                <span className="value">{result.targetJob.projectName}</span>
              </div>
              <div className="info-item">
                <span className="label">脚本:</span>
                <span className="value">{result.targetJob.scriptName}</span>
              </div>
            </div>
          </div>

          {result.errorSolutions && result.errorSolutions.length > 0 && (
            <div className="error-solutions">
              <h4>
                异常处置方案
                <span className="error-solutions-count">
                  {result.errorJobCount} 个作业 · {result.errorSolutions.length} 条历史记录
                </span>
              </h4>
              <div className="error-solutions-list">
                {result.errorSolutions.map((r, idx) => (
                  <div key={idx} className="error-solution-item">
                    <div className="error-solution-head">
                      <span className="error-solution-job">{r.jobName}</span>
                      <span className="error-solution-meta">
                        {r.errorTime} · {r.errorType}
                      </span>
                    </div>
                    <div className="error-solution-text">{r.solution}</div>
                  </div>
                ))}
              </div>
            </div>
          )}

          <div className="paths-section">
            <h4>上游链路 (共 {getFilteredUpstreamPaths().length} 条)</h4>
            <div className="paths-list">
              {getFilteredUpstreamPaths().map((path, index) => (
                <div key={index} className="path-item">
                  <div className="path-title">链路 {index + 1}</div>
                  <div className="path-nodes">
                    {path.map((node, i) => (
                      <React.Fragment key={i}>
                        <span
                          className={`node hoverable ${upstreamFilterNodes.includes(node.jobName) ? 'highlighted' : ''}`}
                          onMouseEnter={(e) => showNodeTooltip(e, node)}
                          onMouseLeave={hideNodeTooltip}
                        >
                          {node.jobName}
                          {errorJobSet.has(node.jobName) && (
                            <span className="node-alert" title="该作业有历史异常处置记录"> ⚠</span>
                          )}
                        </span>
                        {i < path.length - 1 && <span className="arrow">→</span>}
                      </React.Fragment>
                    ))}
                  </div>
                </div>
              ))}
            </div>
          </div>

          <div className="paths-section">
            <h4>下游链路 (共 {getFilteredDownstreamPaths().length} 条)</h4>
            <div className="paths-list">
              {getFilteredDownstreamPaths().map((path, index) => (
                <div key={index} className="path-item">
                  <div className="path-title">链路 {index + 1}</div>
                  <div className="path-nodes">
                    {path.map((node, i) => (
                      <React.Fragment key={i}>
                        <span
                          className={`node hoverable ${downstreamFilterNodes.includes(node.jobName) ? 'highlighted' : ''}`}
                          onMouseEnter={(e) => showNodeTooltip(e, node)}
                          onMouseLeave={hideNodeTooltip}
                        >
                          {node.jobName}
                          {errorJobSet.has(node.jobName) && (
                            <span className="node-alert" title="该作业有历史异常处置记录"> ⚠</span>
                          )}
                        </span>
                        {i < path.length - 1 && <span className="arrow">→</span>}
                      </React.Fragment>
                    ))}
                  </div>
                </div>
              ))}
            </div>
          </div>
        </div>
      )}

      {filteredGraphData && (
        <div className="graph-card">
          <div className="graph-header">
            <h3>拓扑图 - 节点: {filteredGraphData.nodes.length}, 边: {filteredGraphData.edges.length}</h3>
            <div className="graph-legend">
              <span className="legend-item"><span className="legend-dot job-dot"></span>作业</span>
              <span className="legend-item"><span className="legend-dot" style={{backgroundColor: '#F59E0B', display: 'inline-block', width: '10px', height: '10px', borderRadius: '2px'}}></span>文件</span>
              <span className="legend-item"><span className="legend-line dep-line"></span>内部依赖</span>
              <span className="legend-item"><span style={{display: 'inline-block', width: '20px', height: '2px', backgroundColor: '#F59E0B', verticalAlign: 'middle', borderTop: '2px dashed #F59E0B', height: '0'}}></span>输出文件</span>
              <span className="legend-item"><span style={{display: 'inline-block', width: '20px', height: '2px', backgroundColor: '#10B981', verticalAlign: 'middle', borderTop: '2px dashed #10B981', height: '0'}}></span>输入文件</span>
              <span className="legend-item"><span style={{display: 'inline-block', width: '20px', height: '2px', backgroundColor: '#EF4444', verticalAlign: 'middle'}}></span>跨系统传递</span>
            </div>
          </div>
          <div ref={cyContainerRef} className="cy-container" />
        </div>
      )}

      {tooltip.visible && tooltip.content && (
        <div
          className="path-tooltip"
          style={{
            position: 'fixed',
            left: `${tooltip.x}px`,
            top: `${tooltip.y}px`,
            transform: 'translate(-50%, -100%)',
            zIndex: 10000,
          }}
          onMouseEnter={() => {
            if (tooltipTimeoutRef.current) clearTimeout(tooltipTimeoutRef.current);
          }}
          onMouseLeave={hideNodeTooltip}
        >
          <div className="path-tooltip-title">作业信息</div>
          <div className="path-tooltip-row"><span className="path-tooltip-label">作业名称</span><span>{tooltip.content.jobName}</span></div>
          <div className="path-tooltip-row"><span className="path-tooltip-label">子系统</span><span>{tooltip.content.projectName}</span></div>
          <div className="path-tooltip-row"><span className="path-tooltip-label">脚本名称</span><span>{tooltip.content.scriptName}</span></div>
        </div>
      )}
    </div>
  );
}

export default JobTrace;

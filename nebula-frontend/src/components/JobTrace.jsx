import React, { useState, useRef, useEffect } from 'react';
import { batchJobApi } from '../services/api';
import cytoscape from 'cytoscape';
import './JobTrace.css';

function JobTrace() {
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
  
  const [upstreamFilterInput, setUpstreamFilterInput] = useState('');
  const [downstreamFilterInput, setDownstreamFilterInput] = useState('');
  const [upstreamFilterNodes, setUpstreamFilterNodes] = useState([]);
  const [downstreamFilterNodes, setDownstreamFilterNodes] = useState([]);
  const [availableNodes, setAvailableNodes] = useState([]);
  const [showUpstreamDropdown, setShowUpstreamDropdown] = useState(false);
  const [showDownstreamDropdown, setShowDownstreamDropdown] = useState(false);
  
  const cyContainerRef = useRef(null);
  const cyRef = useRef(null);
  const upstreamInputRef = useRef(null);
  const downstreamInputRef = useRef(null);

  const handleInputChange = (e) => {
    const { name, value, type } = e.target;
    setFormData((prev) => ({
      ...prev,
      [name]: type === 'number' ? parseInt(value) : value,
    }));
  };

  const handleSubmit = async (e) => {
    e.preventDefault();
    setLoading(true);
    setError(null);
    setResult(null);
    setGraphData(null);
    setFilteredGraphData(null);
    setUpstreamFilterNodes([]);
    setDownstreamFilterNodes([]);
    setAvailableNodes([]);

    try {
      const data = await batchJobApi.traceJob(formData);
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

      const elements = [
        ...filteredGraphData.nodes.map(node => ({
          data: { id: node.id, label: node.label, type: node.type }
        })),
        ...filteredGraphData.edges.map(edge => ({
          data: { source: edge.source, target: edge.target, type: edge.type }
        }))
      ];

      cyRef.current = cytoscape({
        container: cyContainerRef.current,
        elements: elements,
        style: [
          {
            selector: 'node',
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
              'padding': '10px'
            }
          },
          {
            selector: 'edge',
            style: {
              'width': 2,
              'line-color': '#94A3B8',
              'target-arrow-color': '#94A3B8',
              'target-arrow-shape': 'triangle',
              'curve-style': 'bezier'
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

      cyRef.current.on('tap', 'node', (event) => {
        const node = event.target;
        console.log('Node tapped:', node.id());
      });
    }
  }, [filteredGraphData]);

  return (
    <div className="job-trace">
      <div className="form-card">
        <h2>批量作业链路关系查询</h2>
        <form onSubmit={handleSubmit}>
          <div className="form-row">
            <div className="form-group">
              <label htmlFor="projectName">子系统名称</label>
              <input
                type="text"
                id="projectName"
                name="projectName"
                value={formData.projectName}
                onChange={handleInputChange}
                placeholder="请输入子系统名称"
                required
              />
            </div>
            <div className="form-group">
              <label htmlFor="jobName">作业名称</label>
              <input
                type="text"
                id="jobName"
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
              <label htmlFor="upstreamMaxLength">上游链路最大长度</label>
              <input
                type="number"
                id="upstreamMaxLength"
                name="upstreamMaxLength"
                min="1"
                max="20"
                value={formData.upstreamMaxLength}
                onChange={handleInputChange}
                required
              />
            </div>
            <div className="form-group">
              <label htmlFor="downstreamMaxLength">下游链路最大长度</label>
              <input
                type="number"
                id="downstreamMaxLength"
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
          <h3>查询结果</h3>
          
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
              <div className="info-item">
                <span className="label">状态:</span>
                <span className="value status">{result.targetJob.status}</span>
              </div>
            </div>
          </div>

          <div className="paths-section">
            <h4>上游链路 (共 {getFilteredUpstreamPaths().length} 条)</h4>
            <div className="paths-list">
              {getFilteredUpstreamPaths().map((path, index) => (
                <div key={index} className="path-item">
                  <div className="path-title">链路 {index + 1}</div>
                  <div className="path-nodes">
                    {path.map((node, i) => (
                      <React.Fragment key={i}>
                        <span className={`node ${upstreamFilterNodes.includes(node.jobName) ? 'highlighted' : ''}`}>
                          {node.jobName}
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
                        <span className={`node ${downstreamFilterNodes.includes(node.jobName) ? 'highlighted' : ''}`}>
                          {node.jobName}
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
          </div>
          <div ref={cyContainerRef} className="cy-container" />
        </div>
      )}
    </div>
  );
}

export default JobTrace;

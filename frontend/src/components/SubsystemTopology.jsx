import React, { useState, useRef, useEffect } from 'react';
import { batchJobApi } from '../services/api';
import cytoscape from 'cytoscape';
import './SubsystemTopology.css';

function SubsystemTopology() {
  const [projectName, setProjectName] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [graphData, setGraphData] = useState(null);
  const cyContainerRef = useRef(null);
  const cyRef = useRef(null);

  const handleSubmit = async (e) => {
    e.preventDefault();
    setLoading(true);
    setError(null);
    setGraphData(null);

    try {
      const data = await batchJobApi.getSubsystemTopologyGraph({
        projectName,
      });
      setGraphData(data);
    } catch (err) {
      setError(
        err.response?.data?.message || err.message || '生成拓扑图失败'
      );
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    if (graphData && cyContainerRef.current) {
      if (cyRef.current) {
        cyRef.current.destroy();
      }

      const elements = [
        ...graphData.nodes.map(node => ({
          data: { id: node.id, label: node.label, type: node.type }
        })),
        ...graphData.edges.map(edge => ({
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
              'background-color': '#10B981',
              'label': 'data(label)',
              'text-valign': 'center',
              'text-halign': 'center',
              'color': '#fff',
              'font-size': '9px',
              'shape': 'ellipse',
              'width': 'label',
              'height': 'label',
              'padding': '8px'
            }
          },
          {
            selector: 'edge',
            style: {
              'width': 1.5,
              'line-color': '#94A3B8',
              'target-arrow-color': '#94A3B8',
              'target-arrow-shape': 'triangle',
              'curve-style': 'bezier'
            }
          }
        ],
        layout: {
          name: 'cose',
          animate: true,
          animationDuration: 1500,
          nodeOverlap: 10,
          idealEdgeLength: 80,
          nodeRepulsion: 500000
        }
      });

      cyRef.current.on('tap', 'node', (event) => {
        const node = event.target;
        console.log('Node tapped:', node.id());
      });
    }
  }, [graphData]);

  return (
    <div className="subsystem-topology">
      <div className="form-card">
        <h2>子系统批量作业拓扑关系图</h2>
        <form onSubmit={handleSubmit}>
          <div className="form-group">
            <label htmlFor="topoProjectName">子系统名称</label>
            <input
              type="text"
              id="topoProjectName"
              value={projectName}
              onChange={(e) => setProjectName(e.target.value)}
              placeholder="请输入子系统名称"
              required
            />
          </div>
          <button type="submit" disabled={loading}>
            {loading ? '生成中...' : '生成拓扑图'}
          </button>
        </form>

        {error && <div className="error-message">{error}</div>}
      </div>

      {graphData && (
        <div className="graph-card">
          <div className="graph-header">
            <h3>{projectName} 子系统拓扑图 - 节点: {graphData.nodes.length}, 边: {graphData.edges.length}</h3>
          </div>
          <div ref={cyContainerRef} className="cy-container" />
        </div>
      )}
    </div>
  );
}

export default SubsystemTopology;

import React, { useState, useRef, useEffect, useMemo } from 'react';
import { batchJobApi } from '../services/api';
import cytoscape from 'cytoscape';
import dagrePlugin from 'cytoscape-dagre';
import MarkdownMessage from './MarkdownMessage';
import './JobTrace.css';

// 分层有向布局：上游在左、目标居中、下游在右，比力导向（cose）可读得多
let dagreReady = false;
try {
  cytoscape.use(dagrePlugin);
  dagreReady = true;
} catch (e) {
  dagreReady = false;
}

/** 节点所属子系统：作业看 project_name；文件看 file 属性，跨系统接收文件从 VID 后缀兜底 */
// 子系统配色：A 蓝 / B 绿 / C 橙 / D 紫，其它灰
const PROJECT_COLORS = {
  ENGINEER_A: '#3B82F6',
  ENGINEER_B: '#10B981',
  ENGINEER_C: '#F59E0B',
  ENGINEER_D: '#8B5CF6',
};
const colorOfProject = (project) => PROJECT_COLORS[project] || '#94A3B8';

const projectOfNode = (node) => {
  if (!node) return '';
  const known = node.properties?.projectName || node.fileProperties?.projectName;
  if (known) return known;
  if (node.type === 'file') {
    const m = /(ENGINEER_[A-Z])$/.exec(node.id || '');
    if (m) return m[1];
  }
  return '';
};

/** 画布上显示的名字：作业名太长时保留首尾，完整名在悬浮提示里 */
const shortLabel = (name, max = 26) => {
  if (!name) return '';
  return name.length <= max ? name : `${name.slice(0, max - 8)}…${name.slice(-6)}`;
};

function JobTrace({ pendingTrace, onConsumed }) {
  const [formData, setFormData] = useState({
    jobName: '',
    projectName: '',
    upstreamMaxLength: 3,
    downstreamMaxLength: 3,
  });
  const [result, setResult] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [graphData, setGraphData] = useState(null);
  const [filteredGraphData, setFilteredGraphData] = useState(null);
  const [showFiles, setShowFiles] = useState(false);
  const [graphMeta, setGraphMeta] = useState(null);
  // null = 不筛选；数组 = 只显示这些子系统
  const [selectedProjects, setSelectedProjects] = useState(null);
  const [onlyCross, setOnlyCross] = useState(false);
  const [swimlane, setSwimlane] = useState(true);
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
  const layoutOptionsRef = useRef(null);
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
        cyRef.current = null;
      }

      const allNodes = filteredGraphData.nodes || [];
      const allEdges = filteredGraphData.edges || [];
      const totalFiles = allNodes.filter((n) => n.type === 'file').length;
      const targetJobName = result?.targetJob?.jobName;

      // 文件节点数量通常是作业的 2 倍以上，是"看着乱"的主要来源：
      // 默认只画作业层，需要看文件传递时再勾选「显示文件节点」
      // 第一层：文件节点开关
      let layerNodes = showFiles ? allNodes : allNodes.filter((n) => n.type !== 'file');
      // 第二层：子系统筛选
      if (selectedProjects !== null) {
        const picked = new Set(selectedProjects);
        layerNodes = layerNodes.filter((n) => picked.has(projectOfNode(n) || '未知'));
      }
      let visibleNodes = layerNodes;
      const visibleIds = new Set(visibleNodes.map((n) => n.id));
      const nodeById = new Map(visibleNodes.map((n) => [n.id, n]));

      let visibleEdges = allEdges.filter(
        (e) => visibleIds.has(e.source) && visibleIds.has(e.target)
      );

      // 隐藏文件时，跨系统依赖（作业→输出文件→FILE_TRANSFER→接收文件→作业）会断掉，
      // 按 file 链路把作业级直连补回来，避免出现孤立节点
      if (!showFiles) {
        const outByJob = new Map();
        const jobsByInputFile = new Map();
        const transferByFile = new Map();
        const addTo = (map, key, val) => {
          if (!map.has(key)) map.set(key, new Set());
          map.get(key).add(val);
        };
        allEdges.forEach((e) => {
          if (e.type === 'OUTPUT_FILE') addTo(outByJob, e.source, e.target);
          else if (e.type === 'INPUT_FILE') addTo(jobsByInputFile, e.source, e.target);
          else if (e.type === 'FILE_TRANSFER') addTo(transferByFile, e.source, e.target);
        });
        const seen = new Set(visibleEdges.map((e) => `${e.source}->${e.target}`));
        outByJob.forEach((files, jobA) => {
          if (!visibleIds.has(jobA)) return;
          files.forEach((f1) => {
            (transferByFile.get(f1) || []).forEach((f2) => {
              (jobsByInputFile.get(f2) || []).forEach((jobB) => {
                if (jobA === jobB || !visibleIds.has(jobB)) return;
                const key = `${jobA}->${jobB}`;
                if (seen.has(key)) return;
                seen.add(key);
                visibleEdges.push({
                  source: jobA,
                  target: jobB,
                  type: 'DEPENDS_ON_JOB',
                  crossSystem: true,
                });
              });
            });
          });
        });
      }

      // 第三层：只看跨系统边（A 系统作业 → 其他系统作业）
      if (onlyCross) {
        visibleEdges = visibleEdges.filter((e) => {
          if (e.crossSystem) return true;
          const sp = projectOfNode(nodeById.get(e.source));
          const tp = projectOfNode(nodeById.get(e.target));
          return !!sp && !!tp && sp !== tp;
        });
        // 只保留还连着跨系统边的节点（目标作业保留），否则会剩一堆孤立点
        const linked = new Set();
        visibleEdges.forEach((e) => {
          linked.add(e.source);
          linked.add(e.target);
        });
        visibleNodes = visibleNodes.filter((n) => linked.has(n.id) || n.id === targetJobName);
      }

      setGraphMeta({
        nodes: visibleNodes.length,
        edges: visibleEdges.length,
        files: totalFiles,
        filesHidden: !showFiles,
        hasCross: visibleEdges.some((e) => e.crossSystem),
      });

      // 筛选把节点全过滤掉时不要初始化空图（dagre 对空图不友好）
      if (visibleNodes.length === 0) {
        return;
      }

      // 泳道：每个子系统一个父节点（cytoscape compound），dagre 会把它们排成独立的框
      const groupProjects = new Set();
      if (swimlane) {
        visibleNodes.forEach((n) => {
          const p = projectOfNode(n);
          if (p) groupProjects.add(p);
        });
      }
      const groupNodes = Array.from(groupProjects).map((p) => ({
        data: { id: `grp:${p}`, label: p, type: 'group', project: p },
      }));

      const elements = [
        ...groupNodes,
        ...visibleNodes.map((node) => {
          const project = projectOfNode(node);
          const parent = swimlane && project ? `grp:${project}` : undefined;
          return {
            data: {
              id: node.id,
              label: shortLabel(node.type === 'file' ? (node.label || node.id) : node.label),
              fullLabel: node.type === 'file' ? (node.label || node.id) : node.label,
              type: node.type,
              project: project || '',
              isTarget: node.id === targetJobName,
              properties: node.properties,
              fileProperties: node.fileProperties,
              outputFiles: node.outputFiles || [],
              inputFiles: node.inputFiles || [],
              ...(parent ? { parent } : {}),
            },
          };
        }),
        ...visibleEdges.map((edge) => ({
          data: {
            source: edge.source,
            target: edge.target,
            type: edge.type,
            sourceFile: edge.sourceFile,
            receivedFile: edge.receivedFile,
            crossSystem: !!edge.crossSystem,
          },
        })),
      ];

      const layoutOptions = dagreReady
        ? {
            name: 'dagre',
            rankDir: 'LR',
            nodeSep: swimlane ? 24 : 42,
            rankSep: swimlane ? 180 : 120,
            edgeSep: 14,
            animate: visibleNodes.length <= 200,
            animationDuration: 300,
            fit: true,
            padding: 40,
          }
        : {
            name: 'breadthfirst',
            directed: true,
            spacingFactor: 1.4,
            animate: visibleNodes.length <= 200,
            animationDuration: 300,
            fit: true,
            padding: 40,
          };
      layoutOptionsRef.current = layoutOptions;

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
              'font-size': '11px',
              'shape': 'roundrectangle',
              'width': 'label',
              'height': 'label',
              'padding': '10px',
              'text-wrap': 'wrap',
              'text-max-width': '170px',
              'text-overflow-wrap': 'anywhere',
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
              'text-wrap': 'wrap',
              'text-max-width': '120px',
            }
          },
          // 子系统配色（作业节点）
          ...Object.entries(PROJECT_COLORS).map(([proj, color]) => ({
            selector: `node[type="job"][project = "${proj}"]`,
            style: { 'background-color': color },
          })),
          // 泳道容器（compound 父节点）
          {
            selector: 'node[type="group"]',
            style: {
              'background-color': '#ffffff',
              'background-opacity': 0.5,
              'border-width': 1.5,
              'border-style': 'dashed',
              'border-color': '#CBD5E1',
              'label': 'data(label)',
              'text-valign': 'top',
              'text-halign': 'left',
              'text-margin-x': '2px',
              'text-margin-y': '3px',
              'font-size': '13px',
              'font-weight': 700,
              'color': '#64748B',
              'text-background-color': '#ffffff',
              'text-background-opacity': 0.95,
              'text-background-padding': '2px',
              'padding': '22px',
            },
          },
          ...Object.entries(PROJECT_COLORS).map(([proj, color]) => ({
            selector: `node[type="group"][project = "${proj}"]`,
            style: { 'border-color': color, 'color': color },
          })),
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
            selector: 'edge[?crossSystem]',
            style: {
              'width': 2,
              'line-color': '#EF4444',
              'target-arrow-color': '#EF4444',
              'target-arrow-shape': 'triangle',
              'curve-style': 'bezier',
              'line-style': 'dashed',
              'label': '跨系统',
              'font-size': '8px',
              'color': '#EF4444',
              'text-background-color': '#fff',
              'text-background-opacity': 0.85,
              'text-background-padding': '1px',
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
        layout: layoutOptions,
      });

      // 目标作业描红框，一眼能找到自己在哪
      cyRef.current
        .style()
        .selector('node[?isTarget]')
        .style({ 'border-width': 3, 'border-color': '#DC2626', 'border-opacity': 1 })
        .selector('node.dim')
        // 注意：这里不能用整体 opacity —— cytoscape 在 compound 子节点上
        // 会因为半透明渲染把 label 一起吃掉（表现为"点了之后名字全没了"）
        .style({ 'background-opacity': 0.12, 'border-opacity': 0.12, 'text-opacity': 0.12 })
        .selector('edge.dim')
        .style({ opacity: 0.08 })
        .selector('node.focus')
        .style({ 'border-width': 2, 'border-color': '#1D4ED8', 'border-opacity': 1 })
        .update();

      // 点节点 = 只看它的上下游影响面；点空白恢复全图
      cyRef.current.on('tap', 'node', (event) => {
        const node = event.target;
        if (node.data('type') === 'group') return;
        const cy = cyRef.current;
        // 只看它的直接上下游（节点 + 相连的边），其余淡化——比"整条连通分量"更适合排障
        const keep = node.closedNeighborhood();
        cy.elements().addClass('dim').removeClass('focus');
        keep.removeClass('dim');
        node.addClass('focus');
        cy.animate({ fit: { eles: keep, padding: 80 }, duration: 260 });
      });

      cyRef.current.on('tap', (event) => {
        const cy = cyRef.current;
        if (!cy || event.target !== cy) return;
        cy.elements().removeClass('dim').removeClass('focus');
        cy.animate({ fit: { padding: 40 }, duration: 260 });
      });

      // 只读调试句柄：现场排查渲染问题用，不涉及任何写操作
      window.__nebulaCy = cyRef.current;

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
          const outputFiles = nodeData.outputFiles || [];
          const inputFiles = nodeData.inputFiles || [];
          // 完全没有文件关系 vs 只是这一侧没有，提示要能区分
          const emptyText = outputFiles.length + inputFiles.length > 0 ? '无' : '未导入文件关系';
          html = `<div class="cy-tooltip"><div class="cy-tooltip-title">作业信息</div>`;
          html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">作业名称</span><span>${p.jobName || '-'}</span></div>`;
          if (p.jobNameCn) {
            html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">中文名称</span><span class="cy-tooltip-cn">${p.jobNameCn}</span></div>`;
          }
          if (p.mainJobName) {
            html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">主作业名</span><span>${p.mainJobName}</span></div>`;
          }
          html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">子系统</span><span>${p.projectName || '-'}</span></div>`;
          if (p.isFirstNode) {
            html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">是否首节点</span><span>${p.isFirstNode}</span></div>`;
          }
          html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">脚本名称</span><span>${p.scriptName || '-'}</span></div>`;
          if (p.alertContact) {
            html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">告警联系人</span><span>${p.alertContact}</span></div>`;
          }
          if (p.reportDate) {
            html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">报表日期</span><span>${p.reportDate}</span></div>`;
          }
          // 关联文件：始终展示，没有就说清楚，而不是这块直接消失
          html += `<div class="cy-tooltip-section"><span class="cy-tooltip-label">输出文件${outputFiles.length ? ` · ${outputFiles.length}` : ''}</span></div>`;
          if (outputFiles.length > 0) {
            outputFiles.forEach(f => {
              html += `<div class="cy-tooltip-row cy-tooltip-file"><span>${f}</span></div>`;
            });
          } else {
            html += `<div class="cy-tooltip-row cy-tooltip-file cy-tooltip-none">${emptyText}</div>`;
          }
          html += `<div class="cy-tooltip-section"><span class="cy-tooltip-label">输入文件${inputFiles.length ? ` · ${inputFiles.length}` : ''}</span></div>`;
          if (inputFiles.length > 0) {
            inputFiles.forEach(f => {
              html += `<div class="cy-tooltip-row cy-tooltip-file"><span>${f}</span></div>`;
            });
          } else {
            html += `<div class="cy-tooltip-row cy-tooltip-file cy-tooltip-none">${emptyText}</div>`;
          }
          html += `</div>`;
        } else if (nodeData.type === 'file') {
          const fp = nodeData.fileProperties || {};
          html = `<div class="cy-tooltip"><div class="cy-tooltip-title">文件信息</div>`;
          html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">文件名称</span><span>${fp.fileName || nodeData.label || '-'}</span></div>`;
          if (fp.fileNameCn) {
            html += `<div class="cy-tooltip-row"><span class="cy-tooltip-label">中文名称</span><span class="cy-tooltip-cn">${fp.fileNameCn}</span></div>`;
          }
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
  }, [filteredGraphData, showFiles, selectedProjects, onlyCross, swimlane]);

  // 当前图里出现的子系统（含作业/文件计数），用于顶部筛选 chips
  const subsystems = useMemo(() => {
    if (!filteredGraphData) return [];
    const map = new Map();
    (filteredGraphData.nodes || []).forEach((n) => {
      const name = projectOfNode(n) || '未知';
      const entry = map.get(name) || { name, jobs: 0, files: 0 };
      if (n.type === 'job') entry.jobs += 1;
      else entry.files += 1;
      map.set(name, entry);
    });
    return Array.from(map.values()).sort(
      (a, b) => b.jobs - a.jobs || a.name.localeCompare(b.name)
    );
  }, [filteredGraphData]);

  // 新的一次查询/溯源进来时，清掉上一次的筛选
  useEffect(() => {
    setSelectedProjects(null);
    setOnlyCross(false);
  }, [result]);

  const toggleProject = (name) => {
    const all = subsystems.map((s) => s.name);
    setSelectedProjects((prev) => {
      const cur = new Set(prev === null ? all : prev);
      if (cur.has(name)) cur.delete(name);
      else cur.add(name);
      // 全选等同于不筛选
      if (cur.size === all.length) return null;
      return Array.from(cur);
    });
  };

  // ---------------- 画布操作 ----------------
  const fitGraph = () => {
    const cy = cyRef.current;
    if (cy) cy.animate({ fit: { padding: 40 }, duration: 250 });
  };

  const relayoutGraph = () => {
    const cy = cyRef.current;
    if (!cy || !layoutOptionsRef.current) return;
    cy.elements().removeClass('dim').removeClass('focus');
    cy.layout(layoutOptionsRef.current).run();
  };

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
            <h3>
              拓扑图 - 节点: {graphMeta ? graphMeta.nodes : filteredGraphData.nodes.length}, 边:{' '}
              {graphMeta ? graphMeta.edges : filteredGraphData.edges.length}
              {graphMeta?.filesHidden && graphMeta.files > 0 && (
                <span className="graph-hidden-note">（已隐藏 {graphMeta.files} 个文件节点）</span>
              )}
            </h3>
            <div className="graph-toolbar">
              <label className="graph-toggle">
                <input
                  type="checkbox"
                  checked={swimlane}
                  onChange={(e) => setSwimlane(e.target.checked)}
                />
                系统泳道
              </label>
              <label className="graph-toggle">
                <input
                  type="checkbox"
                  checked={showFiles}
                  onChange={(e) => setShowFiles(e.target.checked)}
                />
                显示文件节点
              </label>
              <button type="button" onClick={fitGraph}>适应画布</button>
              <button type="button" onClick={relayoutGraph}>重新布局</button>
            </div>
          </div>

          {subsystems.length > 1 && (
            <div className="graph-filters">
              <span className="gf-label">子系统</span>
              {subsystems.map((s) => {
                const active = selectedProjects === null || selectedProjects.includes(s.name);
                return (
                  <button
                    key={s.name}
                    type="button"
                    className={`gf-chip${active ? ' on' : ''}`}
                    onClick={() => toggleProject(s.name)}
                    title={`${s.jobs} 个作业${s.files ? ` / ${s.files} 个文件` : ''}`}
                  >
                    <span className="gf-dot" style={{ backgroundColor: colorOfProject(s.name) }} />
                    {s.name}
                    <em>{s.jobs}</em>
                  </button>
                );
              })}
              {selectedProjects !== null && (
                <button type="button" className="gf-reset" onClick={() => setSelectedProjects(null)}>
                  显示全部
                </button>
              )}
              <label className="graph-toggle gf-cross">
                <input
                  type="checkbox"
                  checked={onlyCross}
                  onChange={(e) => setOnlyCross(e.target.checked)}
                />
                只看跨系统边
              </label>
            </div>
          )}

          <div className="graph-legend">
            <span className="legend-item"><span className="legend-dot job-dot"></span>作业</span>
            {showFiles && (
              <span className="legend-item"><span className="legend-dot" style={{backgroundColor: '#F59E0B', display: 'inline-block', width: '10px', height: '10px', borderRadius: '2px'}}></span>文件</span>
            )}
            <span className="legend-item"><span className="legend-line dep-line"></span>内部依赖</span>
            {!showFiles && graphMeta?.hasCross && (
              <span className="legend-item"><span style={{display: 'inline-block', width: '20px', height: '0', borderTop: '2px dashed #EF4444', verticalAlign: 'middle'}}></span>跨系统依赖</span>
            )}
            {showFiles && (
              <>
                <span className="legend-item"><span style={{display: 'inline-block', width: '20px', height: '0', backgroundColor: '#F59E0B', verticalAlign: 'middle', borderTop: '2px dashed #F59E0B'}}></span>输出文件</span>
                <span className="legend-item"><span style={{display: 'inline-block', width: '20px', height: '0', backgroundColor: '#10B981', verticalAlign: 'middle', borderTop: '2px dashed #10B981'}}></span>输入文件</span>
                <span className="legend-item"><span style={{display: 'inline-block', width: '20px', height: '2px', backgroundColor: '#EF4444', verticalAlign: 'middle'}}></span>跨系统传递</span>
              </>
            )}
            <span className="legend-item legend-hint">点击节点只看直接上下游 · 点空白恢复</span>
          </div>

          {graphMeta && graphMeta.nodes > 150 && (
            <div className="graph-warn">
              当前 {graphMeta.nodes} 个节点，连线会比较密。建议把上游/下游深度改成 3 再查一次，或只关注某个节点的影响面。
            </div>
          )}

          {graphMeta && graphMeta.nodes > 0 && graphMeta.edges === 0 && onlyCross && (
            <div className="graph-empty">当前筛选下没有跨系统边：把上下游涉及的子系统也选上试试</div>
          )}

          {graphMeta && graphMeta.nodes === 0 && (
            <div className="graph-empty">当前筛选下没有节点：放宽子系统筛选，或把上下游深度调大一点</div>
          )}

          <div
            ref={cyContainerRef}
            className="cy-container"
            style={{ display: graphMeta && graphMeta.nodes === 0 ? 'none' : 'block' }}
          />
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

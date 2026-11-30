import axios from 'axios';

const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || '/api';

const api = axios.create({
  baseURL: API_BASE_URL,
  headers: {
    'Content-Type': 'application/json',
  },
});

export const batchJobApi = {
  traceJob: async (data) => {
    const response = await api.post('/jobs/trace', data);
    return response.data;
  },

  generateJobTopology: async (data) => {
    const response = await api.post('/jobs/topology/image', data, {
      responseType: 'blob',
    });
    return response;
  },

  generateSubsystemTopology: async (data) => {
    const response = await api.post('/subsystem/topology/image', data, {
      responseType: 'blob',
    });
    return response;
  },

  getJobTopologyGraph: async (data) => {
    const response = await api.post('/jobs/topology/graph', data);
    return response.data;
  },

  getSubsystemTopologyGraph: async (data) => {
    const response = await api.post('/subsystem/topology/graph', data);
    return response.data;
  },

  healthCheck: async () => {
    const response = await api.get('/health');
    return response.data;
  },

  // ---------------- AI ----------------
  aiStatus: async () => {
    const response = await api.get('/ai/status');
    return response.data;
  },

  aiExplainTrace: async (data) => {
    const response = await api.post('/ai/explain-trace', data);
    return response.data;
  },

  aiChat: async (data) => {
    const response = await api.post('/ai/chat', data);
    return response.data;
  },

  // ---------------- 异常统计 ----------------
  errorStats: async (topN = 5) => {
    const response = await api.get('/errors/stats', { params: { topN } });
    return response.data;
  },

  searchJobs: async (data) => {
    const response = await api.post('/jobs/search', data);
    return response.data;
  },

  exportJobsCsv: async (data) => {
    const response = await api.post('/jobs/export/csv', data, {
      responseType: 'blob',
    });
    return response;
  },

  searchFiles: async (data) => {
    const response = await api.post('/files/search', data);
    return response.data;
  },

  exportFilesCsv: async (data) => {
    const response = await api.post('/files/export/csv', data, {
      responseType: 'blob',
    });
    return response;
  },

  // ---------------- 链路维护（节点 / 路径 CRUD） ----------------
  maintenanceSchema: async () => {
    const response = await api.get('/maintenance/schema');
    return response.data;
  },

  listNodes: async (params) => {
    const response = await api.get('/maintenance/nodes', { params });
    return response.data;
  },

  getNode: async (type, vid) => {
    const response = await api.get(`/maintenance/nodes/${type}/${encodeURIComponent(vid)}`);
    return response.data;
  },

  createNode: async (data) => {
    const response = await api.post('/maintenance/nodes', data);
    return response.data;
  },

  updateNode: async (type, vid, properties) => {
    const response = await api.put(`/maintenance/nodes/${type}/${encodeURIComponent(vid)}`, properties);
    return response.data;
  },

  deleteNode: async (type, vid) => {
    const response = await api.delete(`/maintenance/nodes/${type}/${encodeURIComponent(vid)}`);
    return response.data;
  },

  nodeImpact: async (type, vid) => {
    const response = await api.get(`/maintenance/nodes/${type}/${encodeURIComponent(vid)}/impact`);
    return response.data;
  },

  nodeOptions: async (params) => {
    const response = await api.get('/maintenance/nodes/options', { params });
    return response.data;
  },

  listEdges: async (params) => {
    const response = await api.get('/maintenance/edges', { params });
    return response.data;
  },

  getEdge: async (type, source, target) => {
    const response = await api.get(
      `/maintenance/edges/${type}/${encodeURIComponent(source)}/${encodeURIComponent(target)}`
    );
    return response.data;
  },

  createEdge: async (data) => {
    const response = await api.post('/maintenance/edges', data);
    return response.data;
  },

  updateEdge: async (type, source, target, properties) => {
    const response = await api.put(
      `/maintenance/edges/${type}/${encodeURIComponent(source)}/${encodeURIComponent(target)}`,
      properties
    );
    return response.data;
  },

  deleteEdge: async (type, source, target) => {
    const response = await api.delete(
      `/maintenance/edges/${type}/${encodeURIComponent(source)}/${encodeURIComponent(target)}`
    );
    return response.data;
  },
};

export default api;

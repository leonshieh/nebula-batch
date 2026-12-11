import axios from 'axios';
import { getAdminToken } from '../admin/token';

const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || '/api';

const api = axios.create({
  baseURL: API_BASE_URL,
  headers: {
    'Content-Type': 'application/json',
  },
});

// ---------------- 后台管理鉴权 ----------------
// /api/admin/** 与 /api/maintenance/** 需要管理员 token；其余业务接口不需要
const ADMIN_PREFIXES = ['/admin', '/maintenance'];
const needsAdmin = (url = '') => ADMIN_PREFIXES.some((p) => url.startsWith(p));

const attachAdminToken = (config) => {
  if (needsAdmin(config.url || '')) {
    const token = getAdminToken();
    if (token) {
      config.headers = config.headers || {};
      config.headers['X-Admin-Token'] = token;
    }
  }
  return config;
};

const notifyUnauthorized = (error) => {
  const status = error?.response?.status;
  const url = error?.config?.url || '';
  if ((status === 401 || status === 503) && needsAdmin(url)) {
    window.dispatchEvent(new CustomEvent('admin-unauthorized', { detail: { status } }));
  }
  return Promise.reject(error);
};

api.interceptors.request.use(attachAdminToken);
api.interceptors.response.use((r) => r, notifyUnauthorized);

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

// ---------------- 后台管理 · CSV 批量导入 ----------------
// 单独一个实例：默认 Content-Type 是 application/json，上传 FormData 时必须让浏览器自己带 boundary
const uploadApi = axios.create({ baseURL: API_BASE_URL });
uploadApi.interceptors.request.use(attachAdminToken);
uploadApi.interceptors.response.use((r) => r, notifyUnauthorized);

export const adminApi = {
  verifyToken: async () => {
    const response = await api.get('/admin/auth/verify');
    return response.data;
  },

  importInfo: async () => {
    const response = await api.get('/admin/import/info');
    return response.data;
  },

  importCsv: async (type, file, dryRun, mode) => {
    const form = new FormData();
    form.append('file', file);
    const qs = `dryRun=${dryRun}` + (mode ? `&mode=${encodeURIComponent(mode)}` : '');
    const response = await uploadApi.post(`/admin/import/${type}?${qs}`, form);
    return response.data;
  },

  // 模板下载不能直接用 <a href>：普通跳转带不上 X-Admin-Token，会被 401。
  // 走 axios 拿 blob，再由前端触发下载。
  downloadTemplate: async (type) => {
    const response = await api.get(`/admin/import/template/${type}`, { responseType: 'blob' });
    return response;
  },
};

export default api;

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
};

export default api;

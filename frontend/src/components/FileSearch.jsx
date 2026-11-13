import React, { useState } from 'react';
import { batchJobApi } from '../services/api';
import './JobSearch.css';

function FileSearch() {
  const [searchParams, setSearchParams] = useState({
    fileName: '',
    fileCategory: '',
    page: 1,
    pageSize: 20,
    sortBy: 'fileName',
    sortOrder: 'asc',
  });
  const [result, setResult] = useState(null);
  const [loading, setLoading] = useState(false);
  const [exporting, setExporting] = useState(false);
  const [error, setError] = useState(null);

  const handleInputChange = (e) => {
    const { name, value } = e.target;
    setSearchParams((prev) => ({ ...prev, [name]: value }));
  };

  const handleSearch = async (resetPage = true) => {
    setLoading(true);
    setError(null);

    const params = { ...searchParams };
    if (resetPage) {
      params.page = 1;
      setSearchParams((prev) => ({ ...prev, page: 1 }));
    }

    try {
      const data = await batchJobApi.searchFiles(params);
      setResult(data);
    } catch (err) {
      setError(err.response?.data?.message || err.message || '检索失败');
    } finally {
      setLoading(false);
    }
  };

  const handleSubmit = (e) => {
    e.preventDefault();
    handleSearch(true);
  };

  const handlePageChange = (newPage) => {
    setSearchParams((prev) => ({ ...prev, page: newPage }));
    handleSearchWithPage(newPage);
  };

  const handleSearchWithPage = async (page) => {
    setLoading(true);
    setError(null);

    const params = { ...searchParams, page };

    try {
      const data = await batchJobApi.searchFiles(params);
      setResult(data);
    } catch (err) {
      setError(err.response?.data?.message || err.message || '检索失败');
    } finally {
      setLoading(false);
    }
  };

  const handleSort = (field) => {
    const newSortOrder =
      searchParams.sortBy === field && searchParams.sortOrder === 'asc'
        ? 'desc'
        : 'asc';
    const newParams = { ...searchParams, sortBy: field, sortOrder: newSortOrder, page: 1 };
    setSearchParams(newParams);
    handleSearchWithSort(newParams);
  };

  const handleSearchWithSort = async (params) => {
    setLoading(true);
    setError(null);

    try {
      const data = await batchJobApi.searchFiles(params);
      setResult(data);
    } catch (err) {
      setError(err.response?.data?.message || err.message || '检索失败');
    } finally {
      setLoading(false);
    }
  };

  const handleReset = () => {
    const defaultParams = {
      fileName: '',
      fileCategory: '',
      page: 1,
      pageSize: 20,
      sortBy: 'fileName',
      sortOrder: 'asc',
    };
    setSearchParams(defaultParams);
    setResult(null);
    setError(null);
  };

  const handleExportCsv = async () => {
    setExporting(true);
    setError(null);

    try {
      const response = await batchJobApi.exportFilesCsv({
        fileName: searchParams.fileName,
        fileCategory: searchParams.fileCategory,
        sortBy: searchParams.sortBy,
        sortOrder: searchParams.sortOrder,
      });

      const url = window.URL.createObjectURL(new Blob([response.data]));
      const link = document.createElement('a');
      link.href = url;

      const contentDisposition = response.headers['content-disposition'];
      let filename = 'files.csv';
      if (contentDisposition) {
        const match = contentDisposition.match(/filename="?([^"]+)"?/);
        if (match) {
          filename = match[1];
        }
      }

      link.setAttribute('download', filename);
      document.body.appendChild(link);
      link.click();
      link.remove();
      window.URL.revokeObjectURL(url);
    } catch (err) {
      setError(err.response?.data?.message || err.message || '导出CSV失败');
    } finally {
      setExporting(false);
    }
  };

  const getSortIndicator = (field) => {
    if (searchParams.sortBy !== field) return '';
    return searchParams.sortOrder === 'asc' ? ' ↑' : ' ↓';
  };

  const renderPagination = () => {
    if (!result || result.totalPages <= 1) return null;

    const { page, totalPages } = result;
    const pages = [];

    const maxVisible = 7;
    let start = Math.max(1, page - Math.floor(maxVisible / 2));
    let end = Math.min(totalPages, start + maxVisible - 1);
    if (end - start + 1 < maxVisible) {
      start = Math.max(1, end - maxVisible + 1);
    }

    if (start > 1) {
      pages.push(
        <button key={1} onClick={() => handlePageChange(1)} className="page-btn">
          1
        </button>
      );
      if (start > 2) pages.push(<span key="start-ellipsis" className="page-ellipsis">...</span>);
    }

    for (let i = start; i <= end; i++) {
      pages.push(
        <button
          key={i}
          onClick={() => handlePageChange(i)}
          className={`page-btn ${i === page ? 'active' : ''}`}
        >
          {i}
        </button>
      );
    }

    if (end < totalPages) {
      if (end < totalPages - 1) pages.push(<span key="end-ellipsis" className="page-ellipsis">...</span>);
      pages.push(
        <button key={totalPages} onClick={() => handlePageChange(totalPages)} className="page-btn">
          {totalPages}
        </button>
      );
    }

    return (
      <div className="pagination">
        <button
          className="page-btn"
          disabled={page <= 1}
          onClick={() => handlePageChange(page - 1)}
        >
          上一页
        </button>
        {pages}
        <button
          className="page-btn"
          disabled={page >= totalPages}
          onClick={() => handlePageChange(page + 1)}
        >
          下一页
        </button>
        <span className="page-info">
          共 {result.total} 条，第 {page}/{totalPages} 页
        </span>
      </div>
    );
  };

  return (
    <div className="job-search">
      <div className="search-card">
        <h2>文件检索</h2>
        <form onSubmit={handleSubmit}>
          <div className="search-row">
            <div className="search-group">
              <label htmlFor="fileFileName">文件名称</label>
              <input
                type="text"
                id="fileFileName"
                name="fileName"
                value={searchParams.fileName}
                onChange={handleInputChange}
                placeholder="输入文件名称（模糊匹配）"
              />
            </div>
            <div className="search-group">
              <label htmlFor="fileFileCategory">文件分类</label>
              <input
                type="text"
                id="fileFileCategory"
                name="fileCategory"
                value={searchParams.fileCategory}
                onChange={handleInputChange}
                placeholder="输入文件分类（模糊匹配，非必填）"
              />
            </div>
            <div className="search-group">
              <label htmlFor="filePageSize">每页条数</label>
              <select
                id="filePageSize"
                name="pageSize"
                value={searchParams.pageSize}
                onChange={handleInputChange}
              >
                <option value="10">10</option>
                <option value="20">20</option>
                <option value="50">50</option>
                <option value="100">100</option>
              </select>
            </div>
          </div>
          <div className="search-buttons">
            <button type="submit" disabled={loading}>
              {loading ? '检索中...' : '检索'}
            </button>
            <button type="button" onClick={handleReset} disabled={loading}>
              重置
            </button>
          </div>
        </form>

        {error && <div className="error-message">{error}</div>}
      </div>

      {result && (
        <div className="result-card">
          <div className="result-header">
            <h3>检索结果（共 {result.total} 条）</h3>
            <button
              className="export-btn"
              onClick={handleExportCsv}
              disabled={exporting || result.total === 0}
            >
              {exporting ? '导出中...' : '导出CSV'}
            </button>
          </div>

          {result.files.length === 0 ? (
            <div className="no-data">未找到匹配的文件</div>
          ) : (
            <>
              <div className="table-wrapper">
                <table className="job-table">
                  <thead>
                    <tr>
                      <th className="sortable" onClick={() => handleSort('fileName')}>
                        文件名称{getSortIndicator('fileName')}
                      </th>
                      <th className="sortable" onClick={() => handleSort('fileType')}>
                        文件类型{getSortIndicator('fileType')}
                      </th>
                      <th className="sortable" onClick={() => handleSort('fileCategory')}>
                        文件分类{getSortIndicator('fileCategory')}
                      </th>
                      <th>子系统名称</th>
                      <th>关联作业</th>
                      <th>描述</th>
                    </tr>
                  </thead>
                  <tbody>
                    {result.files.map((file, index) => (
                      <tr key={index}>
                        <td className="job-name-cell">{file.fileName}</td>
                        <td>{file.fileType}</td>
                        <td>{file.fileCategory}</td>
                        <td>{file.projectName || '-'}</td>
                        <td>{file.jobNames && file.jobNames.length > 0 ? file.jobNames.join(', ') : '-'}</td>
                        <td>{file.description || '-'}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
              {renderPagination()}
            </>
          )}
        </div>
      )}
    </div>
  );
}

export default FileSearch;

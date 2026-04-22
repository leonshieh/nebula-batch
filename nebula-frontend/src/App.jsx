import React, { useState } from 'react';
import JobTrace from './components/JobTrace';
import JobSearch from './components/JobSearch';
import SubsystemTopology from './components/SubsystemTopology';
import './App.css';

function App() {
  const [activeTab, setActiveTab] = useState('search');

  return (
    <div className="app">
      <header className="app-header">
        <h1>Nebula 批量作业管理系统</h1>
      </header>

      <nav className="app-nav">
        <button
          className={activeTab === 'search' ? 'active' : ''}
          onClick={() => setActiveTab('search')}
        >
          作业检索
        </button>
        <button
          className={activeTab === 'trace' ? 'active' : ''}
          onClick={() => setActiveTab('trace')}
        >
          链路溯源
        </button>
        <button
          className={activeTab === 'topology' ? 'active' : ''}
          onClick={() => setActiveTab('topology')}
        >
          子系统拓扑
        </button>
      </nav>

      <main className="app-main">
        {activeTab === 'search' && <JobSearch />}
        {activeTab === 'trace' && <JobTrace />}
        {activeTab === 'topology' && <SubsystemTopology />}
      </main>
    </div>
  );
}

export default App;

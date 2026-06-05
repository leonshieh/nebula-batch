import React, { useState, useEffect } from 'react';
import JobTrace from './components/JobTrace';
import JobSearch from './components/JobSearch';
import FileSearch from './components/FileSearch';
import SubsystemTopology from './components/SubsystemTopology';
import tabConfig from './config/tabs.json';
import './App.css';

function App() {
  const [activeTab, setActiveTab] = useState(() => {
    const firstVisible = tabConfig.find((t) => t.visible);
    return firstVisible ? firstVisible.key : tabConfig[0]?.key || 'search';
  });

  const visibleTabs = tabConfig.filter((t) => t.visible);

  const tabComponents = {
    search: JobSearch,
    fileSearch: FileSearch,
    trace: JobTrace,
    topology: SubsystemTopology,
  };

  const ActiveComponent = tabComponents[activeTab];

  return (
    <div className="app">
      <header className="app-header">
        <h1>Nebula 批量作业管理系统</h1>
      </header>

      <nav className="app-nav">
        {visibleTabs.map((tab) => (
          <button
            key={tab.key}
            className={activeTab === tab.key ? 'active' : ''}
            onClick={() => setActiveTab(tab.key)}
          >
            {tab.label}
          </button>
        ))}
      </nav>

      <main className="app-main">
        {ActiveComponent && <ActiveComponent />}
      </main>
    </div>
  );
}

export default App;

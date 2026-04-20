import React from 'react';
import JobTrace from './components/JobTrace';
import './App.css';

function App() {
  return (
    <div className="app">
      <header className="app-header">
        <h1>Nebula 批量作业管理系统</h1>
      </header>

      <main className="app-main">
        <JobTrace />
      </main>
    </div>
  );
}

export default App;

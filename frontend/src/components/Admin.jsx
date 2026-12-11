import React, { useState } from 'react';
import CsvImportPanel from './CsvImportPanel';
import Maintenance from './Maintenance';
import './Admin.css';

const VIEWS = [
  { key: 'import', label: '数据导入' },
  { key: 'errors', label: '异常记录' },
  { key: 'maintenance', label: '节点路径维护' },
];

const JOB_COLUMNS = [
  { name: '作业名称', required: true },
  { name: '子系统名称', required: true },
  { name: '中文名称', required: false },
  { name: '主作业名', required: false },
  { name: '是否首节点', required: false },
  { name: '告警联系人', required: false },
  { name: '报表日期', required: false },
  { name: '脚本名称', required: false },
  { name: '操作步骤序号', required: false },
  { name: '依赖作业', required: false },
];

const EDGE_COLUMNS = [
  { name: '源作业', required: true },
  { name: '目标作业', required: true },
  { name: '依赖类型', required: false },
  { name: '上游文件名称', required: false },
  { name: '接收文件名称', required: false },
];

const FILE_COLUMNS = [
  { name: '文件名', required: true },
  { name: '中文名称', required: false },
  { name: '子系统名称', required: false },
  { name: '文件类型', required: false },
  { name: '文件分类', required: false },
  { name: '方向', required: false },
  { name: '关联作业', required: false },
  { name: '描述', required: false },
];

const ERROR_COLUMNS = [
  { name: '作业名称', required: true },
  { name: '报错时间', required: true },
  { name: '报错类型', required: false },
  { name: '处理方式', required: false },
];

export default function Admin() {
  const [view, setView] = useState('import');

  return (
    <div className="admin">
      <div className="admin-head">
        <p className="admin-sub">
          批量导入作业与链路、维护异常处置记录，以及单条节点 / 路径的增删改查。
          所有导入都是「先预览校验，再确认写入」，不会直接落库。
        </p>
      </div>

      <div className="admin-tabs">
        {VIEWS.map((v) => (
          <button
            key={v.key}
            type="button"
            className={view === v.key ? 'active' : ''}
            onClick={() => setView(v.key)}
          >
            {v.label}
          </button>
        ))}
      </div>

      {view === 'import' && (
        <div className="admin-pane">
          <div className="admin-tip">
            <strong>三种导入各管一段</strong>
            <span>
              「作业与链路」<em>新建</em>作业（可同时带上游依赖，自动建工程节点和归属边）；
              「链路关系」只连接<em>已存在</em>的作业，适合补边或改依赖类型；
              「文件与边」建<em>文件节点</em>和输入/输出文件边，带上方向就能把文件和作业连起来。
            </span>
          </div>

          <CsvImportPanel
            allowSync
            type="jobs"
            title="作业与链路"
            description="一个文件里可以同时定义新作业和它的上游依赖，导入后自动补建工程节点与归属边。"
            columns={JOB_COLUMNS}
            note="兼容调度表表头：作业名 / 作业描述 / 系统编号 / 父作业 / 主作业名 / 是否首节点 / 告警联系人 / 报表日期（后四列只作为作业属性保存，不影响链路）。上游用空格分隔多个；上游写在本文件里或图库中已存在都能连上，都没有则跳过并在结果里列出。同名作业重复出现时以最后一行为准。也可用「作业名称 / 中文名称 / 子系统名称 / 依赖作业」这套列名。"
          />

          <CsvImportPanel
            type="edges"
            title="链路关系"
            description="只连边不建点：源作业（上游）和目标作业（下游）必须已经在图库里。"
            columns={EDGE_COLUMNS}
            note="依赖类型留空默认 INTERNAL；跨子系统传文件时填 EXTERNAL 并补上「上游文件名称 / 接收文件名称」，链路溯源会画出红色跨系统边。"
          />

          <CsvImportPanel
            type="files"
            title="文件与边"
            description="建文件节点，并可用「方向 + 关联作业」同时建立输入/输出文件边，拓扑图里就会显示橙色文件节点。"
            columns={FILE_COLUMNS}
            note="方向填 input（文件→作业）或 output（作业→文件），两者要成对填写；文件类型留空按扩展名推断；同一个文件多行会按文件名去重，每行都可以挂一条边。"
          />
        </div>
      )}

      {view === 'errors' && (
        <div className="admin-pane">
          <div className="admin-tip">
            <strong>异常记录会双写</strong>
            <span>
              导入后同时写入图库 <code>job_error</code>（链路溯源里的历史处置方案）和本地
              <code>sqlite</code>（异常统计页）。VID = 作业名#报错时间，同一条重复导入只会覆盖，不会重复计数。
            </span>
          </div>

          <CsvImportPanel
            type="errors"
            title="异常处置记录"
            description="沉淀「某作业某次报什么错、当时怎么处理」，供链路溯源和异常统计复用。"
            columns={ERROR_COLUMNS}
            note="报错时间支持 yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd（只给日期时按 00:00:00 处理）；作业名在图库中找不到时，该记录仍会导入，统计里归到「未知子系统」。"
          />
        </div>
      )}

      {view === 'maintenance' && (
        <div className="admin-pane admin-pane-embed">
          <Maintenance embedded />
        </div>
      )}
    </div>
  );
}

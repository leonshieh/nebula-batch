# Nebula 批量作业管理系统

> **分支说明（`feat/sidebar-ui-and-deploy-stack`）**
>
> 本分支在原有代码基础上做了三件事：
>
> 1. **目录调整**：`nebula-backend / nebula-frontend / nebula-batch-job` → `backend / frontend / batch-job`；
> 2. **补齐部署栈**：`docker-compose.yml` 现在包含 NebulaGraph（metad/storaged/graphd）+ 后端 + 前端 + 一次性数据导入 `importer`，两条命令起全栈；
> 3. **功能与界面**：新增 AI 助手、异常统计页签，导航改为左侧栏，且切换页签时保留输入与查询结果。
>
> **内网 / 离线部署**：[DEPLOY-INTRANET.md](DEPLOY-INTRANET.md) —— 打包机导出镜像，内网 `docker load` 一键起。
> **Linux 服务器部署（推荐）**：[DEPLOY-LINUX.md](DEPLOY-LINUX.md) —— Docker Compose 全流程，含端口、数据目录、初始化与排错。
> 其它：一键部署历史说明 [README-部署.md](README-部署.md)；macOS 本机实测 [DEPLOY-NOTES-macos-arm64.md](DEPLOY-NOTES-macos-arm64.md)；后台管理 [后台管理使用说明.md](后台管理使用说明.md)。

本系统是一个基于 NebulaGraph 的批量作业链路关系管理系统，包含 Spring Boot 后端和 React 前端。

## 项目结构

```
nebula_graph_manager/
├── docker-compose.yml    # 图库三件套 + 后端 + 前端 + importer
├── .env.example          # 端口 / 密码 / 镜像源 / AI Key 等参数
├── batch-job/            # 建空间、建 Schema、导 CSV 数据（Python）
├── backend/              # Spring Boot 后端
├── frontend/             # React 前端（Vite + cytoscape + mermaid）
├── docs/screenshots/     # 界面截图
└── README-部署.md        # 一键部署与排障
```

## 功能特性

### 后端（Spring Boot）
1. **批量作业链路关系查询**：按作业名称查询上下游链路
2. **作业拓扑图生成**：生成指定作业的上下游链路拓扑图（JPG 格式）
3. **子系统拓扑图导出**：导出整个子系统的作业拓扑关系图

### 前端（React）
1. **作业链路查询界面**：可视化查询作业上下游链路
2. **拓扑图展示**：展示生成的拓扑图并支持下载
3. **子系统拓扑图导出**：一键导出子系统全量拓扑图

## 快速开始

### 环境要求

- Java 17+
- Node.js 16+
- Maven 3.8+
- NebulaGraph 3.0+

### 后端启动

1. 进入后端目录
```bash
cd nebula-backend
```

2. 修改配置文件 `src/main/resources/application.yml` 中的 NebulaGraph 连接信息

3. 使用 Maven 构建和运行
```bash
mvn clean install
mvn spring-boot:run
```

后端服务将在 `http://localhost:8080` 启动

### 前端启动

1. 进入前端目录
```bash
cd nebula-frontend
```

2. 安装依赖
```bash
npm install
```

3. 启动开发服务器
```bash
npm run dev
```

前端界面将在 `http://localhost:3000` 打开

## API 文档

### 1. 作业链路查询

**接口**: `POST /api/jobs/trace`

**请求体**:
```json
{
  "jobName": "作业名称",
  "projectName": "子系统名称",
  "upstreamMaxLength": 10,
  "downstreamMaxLength": 10
}
```

**响应**:
```json
{
  "targetJob": { ... },
  "upstreamPathCount": 5,
  "upstreamPaths": [ ... ],
  "downstreamPathCount": 3,
  "downstreamPaths": [ ... ]
}
```

### 2. 作业拓扑图生成

**接口**: `POST /api/jobs/topology/image`

**请求体**: 同作业链路查询

**响应**: JPG 格式的图片文件

### 3. 子系统拓扑图导出

**接口**: `POST /api/subsystem/topology/image`

**请求体**:
```json
{
  "projectName": "子系统名称"
}
```

**响应**: JPG 格式的图片文件

### 4. 健康检查

**接口**: `GET /api/health`

**响应**:
```json
{
  "status": "healthy",
  "service": "nebula-backend"
}
```

## 技术栈

### 后端
- Spring Boot 3.2.0
- NebulaGraph Java Client 3.6.0
- Graphviz Java (用于生成拓扑图)
- Lombok

### 前端
- React 18.2.0
- Vite 5.0.0
- Axios (HTTP 客户端)

## 配置说明

### 后端配置 (`application.yml`)
```yaml
nebula:
  host: NebulaGraph 主机地址
  port: NebulaGraph 端口
  username: 用户名
  password: 密码
  space: 图空间名称
  connection-pool-size: 连接池大小
```

## 使用说明

1. 确保 NebulaGraph 服务已启动并配置正确
2. 启动后端服务
3. 启动前端服务
4. 在浏览器中打开前端界面
5. 使用界面进行作业链路查询和拓扑图生成

## 项目许可证

MIT License


# Nebula 批量作业调度系统 - 离线部署指南

## 目录

1. [系统架构概述](#系统架构概述)
2. [前置要求](#前置要求)
3. [离线环境准备](#离线环境准备)
4. [离线部署步骤](#离线部署步骤)
5. [数据导入](#数据导入)
6. [常见问题](#常见问题)
7. [维护手册](#维护手册)

---

## 系统架构概述

### 系统由以下服务组成：
- **NebulaGraph**: 图数据库（用户自行部署）
- **Backend**: Spring Boot 服务（Java）
- **Frontend**: React + Nginx

### 网络架构
```
      ┌─────────────────────────────────────────────────────────┐
      │                    Docker 网络                          │
      │                                                         │
      │   ┌─────────────┐         ┌─────────────┐               │
      │   │  Frontend   │◄───────►│   Backend   │               │
      │   │   (80)      │         │   (8080)    │               │
      │   └─────────────┘         └──────┬──────┘               │
      │                                  │                       │
      │                                  ▼                       │
      │                      ┌───────────────────┐               │
      │                      │ NebulaGraph (9669) │               │
      │                      │  (用户自行部署)    │               │
      │                      └───────────────────┘               │
      └─────────────────────────────────────────────────────────┘
```

---

## 前置要求

### 硬件要求
- **CPU**: 4核及以上
- **内存**: 8GB及以上 (推荐16GB)
- **磁盘**: 40GB及以上可用空间

### 软件要求
- **操作系统**: Linux (CentOS 7+, Ubuntu 18.04+)
- **Docker**: 20.10+
- **NebulaGraph**: 已部署并运行
- **Python**: 3.10+ (用于 nebula-batch-job 数据导入)

---

## 离线环境准备

### 在线环境准备（用于打包资源）
在有网络的环境中执行以下步骤：

#### 0. 配置代理（可选）
如果需要使用代理访问外网，请配置以下代理：
```bash
# 配置 Docker 代理（用于拉取镜像）
export HTTP_PROXY=http://127.0.0.1:7890
export HTTPS_PROXY=http://127.0.0.1:7890
export NO_PROXY=localhost,127.0.0.1

# 构建时使用代理
docker build --build-arg HTTP_PROXY=http://127.0.0.1:7890 \
  --build-arg HTTPS_PROXY=http://127.0.0.1:7890 \
  -t nebula-backend:1.0.0 ./nebula-backend
```

#### 1. 拉取必要的 Docker 镜像
```bash
# 基础镜像
docker pull maven:3.9-eclipse-temurin-17
docker pull eclipse-temurin:17-jre-alpine
docker pull node:18-alpine
docker pull nginx:alpine

# 保存所有镜像到本地 tar 包
docker save -o nebula-base-images.tar \
  maven:3.9-eclipse-temurin-17 \
  eclipse-temurin:17-jre-alpine \
  node:18-alpine \
  nginx:alpine
```

#### 2. 构建应用镜像
```bash
# 构建项目镜像
cd nebula_graph_manager
docker build -t nebula-backend:1.0.0 ./nebula-backend
docker build -t nebula-frontend:1.0.0 ./nebula-frontend

# 保存应用镜像
docker save -o nebula-app-images.tar \
  nebula-backend:1.0.0 \
  nebula-frontend:1.0.0
```

#### 3. 打包项目文件
```bash
# 创建部署包
cd ..
tar -czf nebula-graph-manager.tar.gz nebula_graph_manager
```

### 离线环境传输
将以下文件传输到离线环境：
- `nebula-base-images.tar`
- `nebula-app-images.tar`
- `nebula-graph-manager.tar.gz`

---

## 离线部署步骤

### 1. 加载 Docker 镜像
```bash
# 加载基础镜像
docker load -i nebula-base-images.tar

# 加载应用镜像
docker load -i nebula-app-images.tar

# 验证镜像
docker images
```

### 2. 解压项目文件
```bash
# 解压项目
tar -xzf nebula-graph-manager.tar.gz
cd nebula_graph_manager
```

### 3. 配置 NebulaGraph 连接
确保 NebulaGraph 服务已启动并运行。

编辑配置文件（可选，默认连接 localhost）：
- `nebula-backend/src/main/resources/application.yml`: 配置 NebulaGraph 地址
- `nebula-batch-job/config/config.yaml`: 配置 NebulaGraph 地址（用于数据导入）

### 4. 启动服务
```bash
# 使用快速启动脚本
./start.sh

# 或直接使用 docker-compose
export NEBULA_HOST=&lt;your-nebula-host&gt;
docker-compose up -d
```

### 5. 验证服务
```bash
# 检查服务状态
docker-compose ps

# 查看服务日志
docker-compose logs -f

# 访问前端
# 浏览器打开 http://localhost
```

---

## 数据导入

使用 nebula-batch-job 模块导入数据（在宿主机上运行）：

```bash
cd nebula-batch-job

# 创建图空间
python scripts/recreate_space.py

# 创建 Schema
python scripts/recreate_schema.py

# 导入数据
python scripts/import_mock_data.py
```

---

## 常见问题

### 1. 服务无法连接 NebulaGraph
- 检查 NebulaGraph 服务是否正常运行
- 确认 NEBULA_HOST 环境变量配置正确
- 查看后端日志：`docker-compose logs backend`

### 2. 数据导入失败
- 确保图空间和 Schema 已正确创建
- 检查数据文件格式是否正确
- 确认 NebulaGraph 连接配置正确

---

## 维护手册

### 停止服务
```bash
./stop.sh
# 或
docker-compose down
```

### 重启服务
```bash
docker-compose restart
```

### 查看日志
```bash
# 查看所有服务
docker-compose logs -f

# 查看特定服务
docker-compose logs -f backend
docker-compose logs -f frontend
```

### 数据备份
参考 NebulaGraph 官方文档进行数据备份。

---

## 快速命令速查表

```bash
# 启动服务
./start.sh

# 停止服务
./stop.sh

# 查看服务状态
docker-compose ps

# 查看服务日志
docker-compose logs -f
```

# Docker 镜像离线部署方案

> 适用场景：目标机器**无外网**，需在联网机器上预先构建/拉取所有镜像，导出为 tar，拷贝到离线机器加载运行。
>
> 核心原理：Docker 镜像是**分层自包含**的——`docker save` 导出的镜像 tar 包含该镜像的全部层（含基础镜像层），离线机器 `docker load` 后即可直接运行，无需联网拉取任何基础镜像。

---

## 一、镜像清单

本部署包涉及的镜像（**应用镜像 + 基础镜像均需导出**）：

### 应用镜像（运行必需）

| 镜像 | 来源 | 体积（参考） | 构建命令 |
|---|---|---|---|
| `nebula-backend:1.0.0` | `backend/Dockerfile`（多阶段，基于 eclipse-temurin:17-jre） | ~443 MB | `docker compose build backend` |
| `nebula-frontend:1.0.0` | `frontend/Dockerfile`（基于 nginx:alpine） | ~100 MB | `docker compose build frontend` |
| `nebula-importer:1.0.0` | `batch-job/Dockerfile`（基于 python:3.10-slim） | 数百 MB | `docker compose --profile init build importer` |

### 基础镜像（离线重建所需）

应用镜像运行时**自包含**（`docker save` 已含基础层，`docker load` 后可直接运行）；但为支持离线机**重新构建镜像**（改代码后重建、应急重建等），基础镜像也一并离线导入：

| 基础镜像 | 用途 | 体积（参考） |
|---|---|---|
| `maven:3.9-eclipse-temurin-17` | backend 构建阶段 | ~500 MB |
| `eclipse-temurin:17-jre-jammy` | backend 运行阶段 | ~260 MB |
| `node:18-alpine` | frontend 构建阶段 | ~150 MB |
| `nginx:alpine` | frontend 运行阶段 | ~50 MB |
| `python:3.10-slim` | importer 运行阶段 | ~45 MB |

> 说明：仅"加载即用"时，基础镜像不是运行必需（应用镜像已自包含）；纳入基础镜像是为了离线机具备**完整重建能力**，部署更稳妥。

> **NebulaGraph 镜像**：按当前架构图库为外部集群，镜像不在本部署包内。若离线机器也要部署 NebulaGraph，需额外导出 `vesoft/nebula-{metad,storaged,graphd}`（见 §五）。

---

## 二、联网机器：构建 + 导出

### 1. 构建全部镜像

```bash
cd <项目目录>

# backend + frontend
docker compose build backend frontend

# importer（profile=init，需显式构建）
docker compose --profile init build importer
```

### 2. 拉取基础镜像（构建时通常已自动拉取，显式拉取确保齐全）

```bash
docker pull maven:3.9-eclipse-temurin-17 \
           eclipse-temurin:17-jre-jammy \
           node:18-alpine \
           nginx:alpine \
           python:3.10-slim
```

### 3. 导出镜像为 tar（应用镜像 + 基础镜像）

```bash
docker save -o nebula-images.tar \
  nebula-backend:1.0.0 \
  nebula-frontend:1.0.0 \
  nebula-importer:1.0.0 \
  maven:3.9-eclipse-temurin-17 \
  eclipse-temurin:17-jre-jammy \
  node:18-alpine \
  nginx:alpine \
  python:3.10-slim
```

### 3.（可选）校验 tar 内容

```bash
# 查看 tar 中包含的镜像
tar -xOf nebula-images.tar manifest.json 2>/dev/null | head -c 500
# 或
docker save nebula-backend:1.0.0 | tar -tf - | grep -E 'repositories|manifest' | head
```

### 4. 拷贝到离线机器

将 `nebula-images.tar` 通过 U 盘 / 内网传输到离线机器。

> 体积参考：应用镜像合计约 **600 MB ~ 1 GB**，加 5 个基础镜像约再 **1 GB**，总计约 **1.5 ~ 2 GB**。若含 NebulaGraph 三件套，再加约 1.2 GB。注意传输方式（U 盘 / 内网）。

---

## 三、离线机器：加载 + 运行

### 1. 加载镜像

```bash
docker load -i nebula-images.tar
docker images    # 确认三个镜像都在
```

### 2. 配置

- **`nebula.yaml`**：填外部 NebulaGraph 连接（`host` 用宿主机 IP，容器内不能用 `127.0.0.1`）。
- **`.env`**：复制 `.env.example` 为 `.env`，按需调整端口。

### 3. 启动（不拉取镜像）

```bash
docker compose up -d --pull never
```

> **`--pull never` 关键**：防止 compose 尝试联网拉取镜像（离线会卡住/失败）。镜像已在本地，直接使用。

### 4. 初始化数据（如需）

```bash
docker compose --profile init run --rm importer
```

importer 镜像已加载，直接 run，无需重新构建。

### 5. 验证

```bash
docker compose ps
curl http://localhost:8080/api/health
./verify.sh
```

---

## 四、关键注意事项

1. **镜像自包含 + 基础镜像离线导入**：应用镜像 `docker save` 已包含基础层，`docker load` 后可直接运行（运行时不依赖联网拉取基础镜像）；同时基础镜像也一并离线导入，支持离线机**重新构建**镜像（改代码后重建等）。

2. **`--pull never` 必须加**：离线机启动务必加，避免 compose 尝试拉取镜像导致卡住或失败。

3. **importer 镜像**：带 `profile=init`，默认 `docker compose build` 不会构建它，需 `docker compose --profile init build importer` 单独构建后再导出。

4. **Docker / Compose 版本**：离线机 Docker Engine、Compose 版本需与联网机兼容（镜像同构，一般无问题）。建议离线机也装 Compose v2（`docker compose version` 有输出）。

5. **多架构**：若联网机与离线机架构不同（如 x86_64 vs arm64），镜像不通用，需在对应架构机器上分别构建导出。

6. **镜像标签**：导出/加载保持相同标签（`nebula-backend:1.0.0` 等），compose 按标签匹配，无需改配置。

7. **时区/编码**：镜像内已设 `TZ=Asia/Shanghai`、UTF-8，无需额外处理。

---

## 五、可选：NebulaGraph 镜像离线部署

若离线机器也要部署 NebulaGraph（而非使用外部集群），需额外导出图库镜像：

### 联网机器

```bash
docker pull vesoft/nebula-metad:v3.6.0 \
         vesoft/nebula-storaged:v3.6.0 \
         vesoft/nebula-graphd:v3.6.0

docker save -o nebula-images.tar \
  nebula-backend:1.0.0 \
  nebula-frontend:1.0.0 \
  nebula-importer:1.0.0 \
  vesoft/nebula-metad:v3.6.0 \
  vesoft/nebula-storaged:v3.6.0 \
  vesoft/nebula-graphd:v3.6.0
```

### 离线机器

```bash
docker load -i nebula-images.tar
# 按 NebulaGraph 方式启动 metad/storaged/graphd
# 注意：NebulaGraph 3.x 需先 ADD HOSTS 注册存储节点，否则建空间报 Host not enough!
```

---

## 六、离线部署验证清单

| 检查项 | 命令 / 方法 | 期望 |
|---|---|---|
| 镜像已加载 | `docker images` | 能看到 backend/frontend/importer（及 nebula，若含） |
| 服务运行 | `docker compose ps` | backend、frontend 为 running |
| 健康检查 | `curl http://localhost:8080/api/health` | 返回 `"healthy"` |
| 无拉取尝试 | 启动日志无 `pull` / `Downloading` | 直接用本地镜像 |
| 数据导入 | `docker compose --profile init run --rm importer` | 建空间/Schema/导数据成功 |
| 业务接口 | `./verify.sh` | 全部 PASS |

---

## 七、常见问题

| 现象 | 原因 / 处理 |
|---|---|
| `docker compose up` 卡住 / 报拉取镜像失败 | 未加 `--pull never`，或镜像未 `docker load`。补 `docker load` 并用 `--pull never`。 |
| `no such image: nebula-backend:1.0.0` | 镜像未加载或标签不符。检查 `docker images`，确认 `docker load` 成功。 |
| importer 找不到镜像 | importer 带 profile，需 `docker compose --profile init build importer` 构建后再导出。 |
| backend 连不上 NebulaGraph | `nebula.yaml` 的 `host` 用了 `127.0.0.1`（容器内是自身）。改为宿主机 IP。 |
| 架构不兼容（exec format error） | 联网机与离线机架构不同。在对应架构机器上分别构建导出。 |
| Compose 版本过低 | 离线机 Compose 版本过旧。升级 Docker Engine / Compose v2。 |
| 镜像层缺失（运行报缺依赖） | `docker save` 不完整。重新 `docker save`，确保包含全部镜像。 |

# Nebula 批量作业管理系统 —— 离线部署方案

> 适用场景：目标机器**无外网**，需在联网机器上预先构建并导出所有镜像与依赖，拷贝到离线机器加载运行。
>
> 核心思路：**依赖全部打进镜像**（backend 的 Maven、frontend 的 npm、importer 的 Python 都在联网构建时装入镜像），离线机器只做 `docker load` + `docker compose up --pull never`，运行时不联网。

---

## 一、整体流程

```
联网机器                          离线机器
─────────                         ─────────
1. docker compose build          4. docker load -i images.tar
2. docker save → images.tar  ──拷贝──▶ 5. 解压项目 + 配置 nebula.yaml
3. 打包项目目录 → deploy.tar.gz           6. docker compose up -d --pull never
                                          7. docker compose --profile init run --rm importer
                                          8. 验证
```

NebulaGraph 说明：按当前架构为**外部已部署集群**。
- 若离线机器上**已有** NebulaGraph：只导出应用镜像（backend/frontend/importer）。
- 若离线机器**也要部署** NebulaGraph：需一并导出 `vesoft/nebula-*` 镜像（见 §二.2）。

---

## 二、联网机器准备

### 1. 构建应用镜像（依赖打进镜像）

```bash
cd <项目目录>
docker compose build                 # 构建 backend / frontend / importer
```

- backend：Maven 依赖在构建时下载并打进镜像（`dependency:go-offline` + `clean package`）。
- frontend：npm 依赖在构建时装入镜像（`npm ci`）。
- importer：优先用仓库自带 `batch-job/offline_packages/` 离线 wheel 安装。

### 2. （可选）拉取 NebulaGraph 镜像

仅当离线机器也要部署 NebulaGraph 时执行：

```bash
docker pull vesoft/nebula-metad:v3.6.0 \
         vesoft/nebula-storaged:v3.6.0 \
         vesoft/nebula-graphd:v3.6.0
```

### 3. 导出所有镜像为 tar

```bash
# 不含 NebulaGraph（外部已有集群）
docker save -o nebula-offline-images.tar \
  nebula-backend:1.0.0 \
  nebula-frontend:1.0.0 \
  nebula-importer:1.0.0

# 含 NebulaGraph（离线机也要部署图库）
docker save -o nebula-offline-images.tar \
  nebula-backend:1.0.0 \
  nebula-frontend:1.0.0 \
  nebula-importer:1.0.0 \
  vesoft/nebula-metad:v3.6.0 \
  vesoft/nebula-storaged:v3.6.0 \
  vesoft/nebula-graphd:v3.6.0
```

> 镜像体积参考：backend ~443MB、frontend ~100MB、importer 数十 MB；含 NebulaGraph 三件套约再 +1.2GB。tar 总量约 1.5~2.5GB，注意传输方式（U 盘 / 内网）。

### 4. 打包项目目录

```bash
cd <项目上级目录>
tar -czf nebula-offline-deploy.tar.gz \
  nebula-batch-job/ \
  docker-compose.yml \
  nebula.yaml \
  .env.example \
  start.sh stop.sh verify.sh \
  start.ps1 stop.ps1 verify.ps1
```

> 打包前建议清理大目录，减小体积：`backend/target`、`frontend/node_modules`、`frontend/dist`、`.git`。镜像已导出，这些构建产物不需要。

### 5. 拷贝到离线机器

将 `nebula-offline-images.tar` 与 `nebula-offline-deploy.tar.gz` 通过 U 盘或内网传输到离线机器。

---

## 三、离线机器部署

### 1. 加载镜像

```bash
docker load -i nebula-offline-images.tar
docker images    # 确认镜像都在
```

### 2. 解压项目

```bash
tar -xzf nebula-offline-deploy.tar.gz
cd nebula-batch-job
chmod +x start.sh stop.sh verify.sh batch-job/docker-entrypoint.sh
```

### 3. 配置

- **`nebula.yaml`**：填 NebulaGraph 连接信息。容器访问宿主上暴露的端口，`host` 用**宿主机 IP**（如 `172.20.10.2`），不要用 `127.0.0.1`（容器内 127.0.0.1 是容器自身）。

  ```yaml
  nebula:
    host: 172.20.10.2     # 宿主机 IP（按实际改）
    port: 9669
    username: root
    password: nebula
    space: batch_job_space
  ```

- **`.env`**：复制 `.env.example` 为 `.env`，按需调整端口（`API_PORT`、`WEB_PORT`）。

### 4. 启动（不构建，直接用本地镜像）

```bash
docker compose up -d --pull never
```

> `--pull never` 关键：防止 compose 尝试联网拉取镜像（离线会卡住/失败）。镜像已在本地，直接使用。

### 5. 初始化图数据

```bash
# importer 镜像已加载，直接 run（无需 build）
docker compose --profile init run --rm importer
```

### 6. 验证

```bash
./verify.sh                       # Linux/macOS
# 或 Windows: .\verify.ps1
# 或手工：
curl http://localhost:8080/api/health
```

全部 PASS 即部署成功。

---

## 四、关键点与注意事项

1. **镜像自包含**：backend 的 Maven 依赖、frontend 的 npm 依赖都在联网构建时打进镜像，离线机运行时不联网拉取。

2. **importer 离线依赖**：`batch-job/offline_packages/` 已内置 Python wheel，importer 镜像构建时优先离线安装，离线机即使重新构建也不会联网。

3. **`--pull never`**：离线机启动务必加 `--pull never`，避免 compose 尝试拉取镜像导致卡住或失败。

4. **NebulaGraph 两种情形**：
   - **外部已有集群**：只导出应用镜像，`nebula.yaml` 指向该集群即可。
   - **离线机也要部署**：导出 `vesoft/nebula-*` 镜像，按 NebulaGraph 方式启动；**NebulaGraph 3.x 需先 `ADD HOSTS` 注册存储节点**，否则建空间报 `Host not enough!`（存储节点注册由图库管理员负责）。

5. **Docker 版本**：离线机 Docker Engine / Compose 版本需与联网机兼容（镜像同构，一般无问题）。建议离线机也装 Compose v2（`docker compose version` 有输出）。

6. **时区/编码**：镜像内已设 `TZ=Asia/Shanghai`、UTF-8，无需额外处理。

7. **端口占用**：离线机若 8080/8083 被占用，改 `.env` 的 `API_PORT` / `WEB_PORT`（注意前端映射当前固定为 `8083:80`，如需改前端端口需同步改 `docker-compose.yml` 的 frontend `ports`）。

---

## 五、离线部署验证清单

| 检查项 | 命令 / 方法 | 期望 |
|---|---|---|
| 镜像已加载 | `docker images` | 能看到 backend/frontend/importer（及 nebula，若含） |
| 服务运行 | `docker compose ps` | backend、frontend 为 running |
| 健康检查 | `curl http://localhost:8080/api/health` | 返回 `"healthy"` |
| 数据导入 | `docker compose --profile init run --rm importer` 日志 | 建空间/Schema/导数据成功，无报错 |
| 业务接口 | `./verify.sh` | 全部 PASS |
| 图库连通 | backend 日志无 `连接 NebulaGraph 失败` | 无反复重试报错 |

---

## 六、离线环境常见问题

| 现象 | 原因 / 处理 |
|---|---|
| `docker compose up` 卡住 / 报拉取镜像失败 | 未加 `--pull never`，或镜像未 `docker load`。补 `docker load` 并用 `--pull never`。 |
| backend 反复 `连接 NebulaGraph 失败` | `nebula.yaml` 的 `host` 用了 `127.0.0.1`（容器内是自身）。改为宿主机 IP。 |
| `CREATE SPACE` 报 `Host not enough!` | NebulaGraph 3.x 存储节点未注册。在图库侧执行 `ADD HOSTS`，见 §四.4。 |
| importer 构建报 pip 联网失败 | 离线机重新构建了 importer。直接用已加载的 `nebula-importer:1.0.0` 镜像 run，不要 build。 |
| 端口被占用 | 改 `.env` 的 `API_PORT`；前端端口改 `docker-compose.yml` 的 frontend `ports`。 |
| 镜像版本不匹配 | 离线机 Docker 版本过旧。升级 Docker Engine / Compose v2。 |

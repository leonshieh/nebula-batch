# Nebula 批量作业管理系统 —— 一键部署包

> 目标：在**任意装有 Docker 的机器**上，用两条命令把整套系统（后端 + 前端 + 数据）跑起来。
> **NebulaGraph 为外部已部署集群**，通过根目录 `nebula.yaml` 连接，不再由本 compose 编排 metad/storaged/graphd。
>
> ```bash
> docker compose up -d --build      # 1. 起服务（首次 5~15 分钟）
> docker compose --profile init run --rm importer   # 2. 初始化图数据（3~6 分钟）
> ```
>
> 打开 <http://localhost> 即可使用。Windows 用户直接双击运行 `start.ps1`（或右键"使用 PowerShell 运行"）。

---

## 1. 这份部署包和原始 zip 有什么不同

原仓库是"三个模块 + 一份离线部署文档"，但直接 `docker compose up` 是跑不起来的：compose 里只有后端和前端，**没有 NebulaGraph**，也没有建图/导数的一键入口。本包做了以下必要改动（不改业务逻辑）：

| # | 文件 | 改动 | 原因 |
|---|---|---|---|
| 1 | `docker-compose.yml` | 编排 backend / frontend / importer；**NebulaGraph 改为外部集群，经 `nebula.yaml` 连接**（不再编排 metad/storaged/graphd） | 图库独立部署，连接参数集中管理 |
| 1a | `nebula.yaml` | 新增：NebulaGraph 连接配置（host/port/账号/空间），后端与 importer 统一读取 | 外部集群的连接参数集中到一处 |
| 2 | `batch-job/Dockerfile` + `docker-entrypoint.sh` | 把建空间→建 Schema→导入数据串成一次执行，并等待外部 graphd 就绪 | 原来要在宿主机装 Python 手动跑 3 个脚本 |
| 3 | `batch-job/scripts/recreate_space.py` | 去掉 `charset=utf8, collate=utf8_bin` | NebulaGraph **3.x 已移除**这两个参数，带上必报 `Unsupported option`，建空间直接失败 |
| 4 | `backend/.../FileSearchRequest.java` | 4 个字段加 `@Builder.Default` | Lombok `@Builder` 会丢弃字段初始值 → `pageSize=0 / sortBy=null`，`/api/files/export/csv` 必 500（NPE） |
| 5 | `backend/.../NebulaConfig.java` | 连接 NebulaGraph 改为最多重试 40 次（约 2 分钟） | 原实现只连一次，图库晚就绪就永久不可用，只能重启容器 |
| 6 | `backend/Dockerfile`、`frontend/Dockerfile`、`nginx.conf` | 装 fontconfig/字体、开 headless、npm 走镜像源、Nginx 超时放宽到 300s | 原镜像里 AWT 画图会缺字体；拓扑查询超过 60s 会被 Nginx 502 |

另外新增：`.env.example`（参数）、`start/stop/verify` 脚本（Windows + Linux 双份）、`.dockerignore`。
**没有改动**：`NebulaService` 查询逻辑、前端所有页面、数据文件。

---

## 2. 架构与端口

```
   浏览器 ──8083──▶  frontend (Nginx)  ──/api──▶  backend (Spring Boot 8080)
                                                           │
                                                           └── nebula.yaml ──▶ 外部 NebulaGraph 集群 (graphd)
                               importer（一次性）：建 space → 建 schema → 导入 CSV（同样读取 nebula.yaml）
```

| 服务 | 容器名 | 宿主机端口 | 说明 |
|---|---|---|---|
| frontend | nb-frontend | **8083** | React 构建产物 + Nginx，反代 `/api` |
| backend | nb-backend | **8080**（可改 `API_PORT`） | REST API，健康检查 `/api/health` |
| importer | nb-importer | 不暴露 | 一次性任务，`profile=init` |

**NebulaGraph**：外部已部署集群（metad/storaged/graphd 不在本 compose 中），连接参数在根目录 `nebula.yaml`。后端与 importer 通过该文件连接 graphd；改 `nebula.yaml` 后重启 backend（或重新 run importer）即生效。

---

## 3. 前置条件

**任意一种即可：**

- **Windows 10/11**：Docker Desktop（安装时勾选 *Use WSL2 based engine*）。装完启动 Docker Desktop，托盘图标变绿再继续。
- **macOS**：Docker Desktop。
- **Linux**：Docker Engine 20.10+ 与 Compose v2 插件（`docker compose version` 有输出）。

资源要求：**≥ 4 核 / 8 GB 内存 / 20 GB 空闲磁盘**（两个构建镜像比较吃内存，WSL2 默认内存上限可能不够，见 §8）。

> **前置：先配置 `nebula.yaml`**。NebulaGraph 为外部集群，部署前需在根目录 `nebula.yaml` 中填好外部 graphd 的地址、账号、空间（见 §4.0）。

首次运行需要能访问：Docker Hub（拉镜像）、Maven 中央仓库（后端依赖）、npm 源（前端依赖）。内网环境见 §9。

---

## 4. 快速开始

### 4.0 配置 NebulaGraph 连接（必做）

NebulaGraph 为外部已部署集群，连接参数集中在根目录 `nebula.yaml`：

```yaml
nebula:
  host: 192.168.1.100   # 外部 graphd 地址（容器访问需用宿主机 IP 或域名）
  port: 9669
  username: root
  password: nebula
  space: batch_job_space
```

按实际外部集群修改 `host` 等字段。后端与 importer 都读取本文件，改后重启 backend（或重新 run importer）生效。

### 4.1 Windows（PowerShell）

```powershell
cd <本目录>
.\start.ps1                 # 首次：构建 + 启动 + 自动初始化数据
```

如果提示"禁止运行脚本"，先执行一次：

```powershell
Set-ExecutionPolicy -Scope CurrentUser RemoteSigned
```

### 4.2 Linux / macOS

```bash
cd <本目录>
chmod +x start.sh stop.sh verify.sh batch-job/docker-entrypoint.sh
./start.sh
```

### 4.3 手动方式（等价，便于排查）

```bash
cp .env.example .env
# 1. 按外部集群修改 nebula.yaml 连接配置
# 2. 起服务
docker compose up -d --build
# 3. 构建并运行 importer 初始化图数据
docker compose --profile init build importer
docker compose --profile init run --rm importer
```

### 4.4 成功后的样子

```
  Frontend : http://localhost:8083
  Backend  : http://localhost:8080/api/health
  图库     : 外部 NebulaGraph 集群（见 nebula.yaml）
```

浏览器打开 <http://localhost>，应看到「Nebula 批量作业管理系统」，三个可用页签：**作业检索 / 文件检索 / 链路溯源**（"子系统拓扑"页签在 `frontend/src/config/tabs.json` 里默认隐藏）。

---

## 5. 首次启动各阶段的预期耗时

| 阶段 | 耗时 | 说明 |
|---|---|---|
| 拉取镜像 | 1~4 min | maven/node/nginx 基础镜像若干（NebulaGraph 为外部集群，不在 compose 拉取） |
| 构建 backend | 3~8 min | 首次要下 Spring Boot 全家桶 |
| 构建 frontend | 1~3 min | npm 依赖 |
| backend 健康 | 启动后再等 10~40 s | 内置 2 分钟重试窗口，等待外部 graphd 可连 |
| importer 导数据 | 3~6 min | 4000 作业 + 4000 BELONGS_TO + 3600 内部依赖 + 10054 文件关系 + 1000 跨系统依赖，逐条 INSERT |

看进度：

```bash
docker compose ps
docker compose logs -f backend
# 外部 NebulaGraph 集群日志不在 compose 内，需到其部署处查看
```

---

## 6. 验证

```powershell
.\verify.ps1        # Windows
./verify.sh         # Linux / macOS
```

会依次检查：健康检查、子系统拓扑（节点数）、作业检索（总数 + 首个作业）、链路溯源（上下游路径数）、作业拓扑图（节点/边数）、文件检索、文件 CSV 导出。
全部 PASS 即部署成功；任意 FAIL 会打印具体原因。

也可以用 curl 手工验证：

```bash
curl http://localhost/api/health
curl -X POST http://localhost/api/jobs/search -H 'Content-Type: application/json' \
     -d '{"projectName":"ENGINEER_A","page":1,"pageSize":5}'
```

---

## 7. 日常操作

| 需求 | 命令 |
|---|---|
| 启动 | `docker compose up -d`（或 `.\start.ps1 -SkipBuild`） |
| 停止（保留数据） | `docker compose down`（或 `.\stop.ps1`） |
| 停止并清空应用容器 | `docker compose down -v`（或 `.\stop.ps1 -Purge`）；**图库数据在外部集群，不受影响** |
| 重新导入数据 | `docker compose --profile init run --rm importer`（或 `.\start.ps1 -Reinit`） |
| 改后端代码后重建 | `docker compose up -d --build backend` |
| 改前端代码后重建 | `docker compose up -d --build frontend` |
| 改图库连接后生效 | 改 `nebula.yaml` → `docker compose restart backend`（importer 重新 run 时生效） |
| 进图库执行 nGQL | `docker run --rm -it vesoft/nebula-console:v3.6.0 -addr <nebula.yaml中的host> -port 9669 -u root -p nebula` |
| 看后端日志 | `docker compose logs -f --tail 200 backend` |

> ⚠️ `importer` 是**破坏性**的：它会 `DROP SPACE` 再重建，等于清空重灌。只想增量导数据请改脚本，不要直接跑。

### 完整初始化（图空间 · Schema · 数据）

图数据初始化 = **建空间 → 建 Schema → 导数据**（存储节点由外部集群负责，无需 importer 注册）。两种方式任选其一。

#### 方式一：Docker 内一键完成（推荐）

```bash
docker compose --profile init build importer
docker compose --profile init run --rm importer
```

importer 容器读取 `nebula.yaml` 连接外部图库，自动完成：重建空间 → 建 Schema → 重建索引 → 导数据（两轮，覆盖语义幂等）。跑完即可，无需手动干预。

#### 方式二：宿主机手动逐步执行（便于排查）

脚本统一从 `nebula.yaml` 读取连接配置，在宿主机用 conda 的 `nebula` 环境直接运行：

```bash
cd batch-job

# 0. 前置：外部 NebulaGraph 集群已启动，且 nebula.yaml 配置正确

# 1. 重建空间（VID: FIXED_STRING(255)）
conda run -n nebula python scripts/recreate_space.py

# 2. 重建 Schema
conda run -n nebula python scripts/recreate_schema.py

# 3. 导入数据
conda run -n nebula python scripts/import_mock_data.py

# 4. 验证
conda run -n nebula python scripts/check_space_config.py
```

> **说明**：脚本连接信息来自项目根目录 `nebula.yaml`，无需再设 `NEBULA_HOST` 等环境变量。
>
> **注意**：方式二会 `DROP SPACE` 重建空间，属**破坏性**操作，导数据前请确认空间可重建。

### 换成自己的数据

1. 用同名 CSV 覆盖 `batch-job/data/` 下的文件（编码 UTF-8，表头保持中文不变）：
   - `projects/projects.csv`：`project_name, application_system`
   - `internal_jobs/ENGINEER_X_internal_jobs.csv`：`操作步骤序号, 子系统名称, 作业名称, 脚本名称, 依赖作业`（依赖多个上游用空格分隔）
   - `cross_jobs/cross_engineer_jobs.csv`：`操作步骤序号, 上游工程, 下游工程, 源文件名称, 目标文件名称`
   - `files/files.csv`：`file_name, project_name, direction(input/output), job_name, file_category, description`
2. `docker compose --profile init build importer`
3. `docker compose --profile init run --rm importer`

要求：作业名 = 图库 VID，**最长 255 字符、全局唯一、避免双引号**（后端是字符串拼 nGQL，见 §10）。

---

## 8. 故障排查

| 现象 | 原因 / 处理 |
|---|---|
| `docker: command not found` / `daemon is not running` | 装 Docker Desktop 并启动；Windows 需 WSL2 后端 |
| 拉镜像超时 / `TLS handshake timeout` | 配 Docker 镜像加速器；或见 §9 离线导入 |
| 构建 backend 卡在下载依赖 | 内网/代理：在 `.env` 填 `HTTP_PROXY/HTTPS_PROXY` 后 `docker compose build backend` |
| 构建 frontend 卡 npm | 改 `.env` 的 `NPM_REGISTRY`（默认 npmmirror；海外可改回 `https://registry.npmjs.org`） |
| `port is already allocated` | 80/8080 被占用：改 `.env` 的 `WEB_PORT`/`API_PORT` 后 `docker compose up -d` |
| backend 日志出现 `连接 NebulaGraph 失败` 反复重试 | 检查 `nebula.yaml` 中 `host/port` 是否指向可达的外部 graphd；外部集群未启动或地址/端口不对 |
| `verify.ps1` 中拓扑 nodes=0 | 数据没导入成功：`docker compose --profile init run --rm importer` 看报错；或 `docker compose logs backend` 找 nGQL 错误 |
| 前端能开但接口 502 | backend 未就绪/已崩：`docker compose ps` + `docker compose logs backend` |
| 链路溯源很慢或 504 | 深度调到 20 + 高分支会枚举出巨量路径；先把 `upstreamMaxLength/downstreamMaxLength` 调到 3~5 |
| WSL2 内存被打满 / 容器被 OOM kill | 在 `C:\Users\<你>\.wslconfig` 加 `[wsl2]` `memory=6GB`（或更大）后 `wsl --shutdown` 重启 Docker Desktop |
| 生成的 JPG 是白底几行字 | 这是原项目的**占位实现**，不是故障（见 §10） |

---

## 9. 离线 / 内网部署

1. 在联网机器上构建并导出（镜像名见 `docker-compose.yml`）：

```bash
docker compose build
docker save -o nebula-images.tar \
  nebula-backend:1.0.0 nebula-frontend:1.0.0 nebula-importer:1.0.0
tar -czf nebula-deploy.tar.gz nebula-deploy
```

> NebulaGraph 为外部集群，其镜像不在本部署包内，需在内网单独准备。

2. 内网机器上：

```bash
docker load -i nebula-images.tar
tar -xzf nebula-deploy.tar.gz && cd nebula-deploy
cp .env.example .env
docker compose up -d            # 不要加 --build，直接用已导入的镜像
docker compose --profile init run --rm importer
```

> importer 镜像内已带离线 wheel（`batch-job/offline_packages`，8 MB），pip 优先用离线包，失败才联网。

---

## 10. 已知限制（本次未修，属于源码层面的后续工作）

1. **`/api/jobs/topology/image`、`/api/subsystem/topology/image` 仍是占位实现**：`GraphVisualizationService` 只是用 AWT 画了一张白底图 + 两行统计文字，不是真正的拓扑图；也没接 Graphviz。前端全部使用 `/graph` 接口 + cytoscape 渲染，所以不影响界面使用。
2. **nGQL 仍是字符串拼接**：作业名含双引号会查询失败（理论上可注入）。生产前建议在 `NebulaService` 增加统一转义/参数校验。
3. **路径枚举无上限**：深度 20 + 多分支时返回到前端的路径条数可能爆炸，建议加 `maxPaths`。
4. **无鉴权、CORS 全开**：只适合内网；对外暴露需加网关鉴权。
5. **跨系统文件匹配用 `contains` 模糊匹配**：文件名相似时可能错连，建议在导入阶段就建立确定的文件传递关系。
6. **检索是"全量拉回内存再过滤分页"**：几千条没问题，上万条会变慢。

---

## 11. 目录结构

```
nebula-deploy/
├── docker-compose.yml          # 图库 3 件套 + 后端 + 前端 + importer
├── .env.example                # 端口/版本/密码/镜像源/代理
├── start.ps1 / stop.ps1 / verify.ps1     # Windows
├── start.sh  / stop.sh  / verify.sh      # Linux / macOS
├── backend/                    # Spring Boot（含 §1 的 2 处 Java 修复）
│   ├── Dockerfile
│   └── src/main/java/com/nebula/backend/...
├── frontend/                   # React + Vite + cytoscape
│   ├── Dockerfile
│   ├── nginx.conf
│   └── src/...
└── batch-job/                  # Python 建图/导数
    ├── Dockerfile
    ├── docker-entrypoint.sh
    ├── config/config.yaml
    ├── data/                   # 4 子系统 ×1000 作业 + 1000 跨系统依赖 + 1 万文件关系
    ├── offline_packages/       # 离线 wheel（8 MB）
    ├── scripts/                # recreate_space / recreate_schema / import_mock_data
    └── src/                    # models / services
```

---

## 12. 部署后的第一个演示路径

1. 打开 <http://localhost> → **作业检索** → 子系统填 `ENGINEER_A` → 查询，能看到 1000 条作业，可排序、分页、导出 CSV。
2. 记下某个作业名（如 `job_A_exp_IFM_AA_1`）→ 切到 **链路溯源** → 子系统 `ENGINEER_A` + 该作业名 → 上下游深度都填 3 → 查询链路，再点"生成拓扑图"看 cytoscape 图（蓝色作业节点、橙色文件节点、红色跨系统传递边）。
3. **文件检索** 里搜 `job_D_load` 能看到跨系统传递的源文件，以及它关联的上下游作业。

---

## 13. 实机部署踩坑记录（2026-11，Windows 11 + Docker Desktop 实测）

以下 5 个坑在本次真实部署中都踩到了，脚本里已经全部处理；换成 Linux 服务器部署时同样适用。

### 13.1 拉不到 Docker Hub 镜像（国内必踩）

现象：`dial tcp [2a03:2880:...]:443: connectex: 连接超时`，构建直接失败。

处理：给 Docker 配国内镜像加速（`fix-registry-and-deploy.ps1` 会自动写入并验证）：

`%USERPROFILE%\.docker\daemon.json`

```json
{
  "registry-mirrors": [
    "https://docker.m.daocloud.io",
    "https://docker.1panel.live",
    "https://hub.rat.dev"
  ]
}
```

改完必须**重启 Docker 引擎**（Docker Desktop → Settings → Docker Engine 保存并 Apply，或退出重开）。
本次实测 `docker.m.daocloud.io` 可用；若哪组失效，脚本会换下一组。

### 13.2 `docker-credential-desktop: not found`

现象：`error getting credentials - exec: "docker-credential-desktop": executable file not found in %PATH%`。

原因：Docker Desktop 按当前用户安装，新开的会话 PATH 里没有它的 `resources\bin`。

处理：把 `C:\Users\<你>\AppData\Local\Programs\DockerDesktop\resources\bin` 加入 PATH，
或直接用全路径调用 `docker.exe`（脚本已这么做）。

### 13.3 `CREATE SPACE` 报 `Host not enough!`（Nebula 3.x 关键点）

现象：storaged 日志 `Heartbeat failed, status: Machine not existed!`、metad 日志 `Machine "storaged":9779 is not registered`、`SHOW HOSTS STORAGE` 为空。

原因：**NebulaGraph 3.x 不会自动注册存储节点**，必须先执行一次 `ADD HOSTS`，否则建不了空间。

处理：图库已改为外部集群，**存储节点注册由外部集群管理员负责**（importer 不再执行 `ADD HOSTS`，仅做就绪检查并告警）。在外部集群侧执行：

```ngql
ADD HOSTS "<storaged地址>":9779;      -- 已注册会返回 Existed!，可忽略
SHOW HOSTS STORAGE;                   -- 等到 Status = ONLINE
```

确认外部集群存储节点全部 ONLINE 后，再运行 importer 初始化数据（见 [§7 日常操作 → 完整初始化](#完整初始化图空间--schema--数据)）。

### 13.4 首轮导入大量边失败（分区 leader 未就绪）

现象：`BELONGS_TO` 0/4000、内部依赖只有 138/6484，但文件节点 10053/10053 全成功。

原因：空间刚建好时 10 个分区的 leader 还在选举，早批次 `INSERT` 静默失败（不抛异常，只是 `is_succeeded()==false`）。

处理：建好 Schema 后**先等索引 `FINISHED` + 20 秒**，再导入；并且**导入跑两遍**（INSERT 是覆盖语义，幂等）。脚本已内置，实测两遍后边数完全正确：BELONGS_TO 4000、DEPENDS_ON_JOB 7484、INPUT_FILE 4976、OUTPUT_FILE 5077。

### 13.5 索引未重建会导致跨系统依赖全部跳过

现象：`从DB加载 INPUT_FILE 映射: 0 个文件`，1000 条跨系统依赖全被跳过（因为导入脚本用 `MATCH` 查已有边，而 `MATCH` 依赖索引）。

处理：`REBUILD TAG INDEX` / `REBUILD EDGE INDEX` 后轮询 `SHOW (TAG|EDGE) INDEX STATUS` 直到 `FINISHED`，再做导入。脚本已内置。

### 13.6 本次实测结果（可作验收基线）

| 项目 | 期望值 | 实测 |
|---|---|---|
| job 节点 | 4000 | ✅ 4000 |
| project 节点 | 4 | ✅ 4 |
| file 节点 | 10053 | ✅ 10053 |
| BELONGS_TO 边 | 4000 | ✅ 4000 |
| DEPENDS_ON_JOB 边 | 7484 | ✅ 7484 |
| INPUT_FILE / OUTPUT_FILE 边 | 4976 / 5077 | ✅ 一致 |
| 子系统拓扑（ENGINEER_A） | 1000 节点 / 1885 边 | ✅ 一致 |
| 7 项接口自检 | 全 PASS | ✅ 全 PASS |

> 首次完整部署耗时参考：镜像拉取 6 分钟 + 后端构建 6.6 分钟 + 前端 1 分钟 + 图库启动 1 分钟 + 初始化（两轮导入）9 分钟 ≈ **24 分钟**。

---

## 14. AI 能力（P0 链路解读 + P1 对话助手）

### 14.1 设计原则

```
图库负责遍历（nGQL 快且准）  →  大模型负责理解意图 + 解释结果
```

不把图数据塞进 prompt 让模型"自己推"，而是把现有 9 个 REST 接口包成**工具**让模型调用；送给模型的数据都做裁剪（路径最多 15 条、分页最大 50），避免 token 爆炸和幻觉。

### 14.2 两个功能

| 功能 | 入口 | 说明 |
|---|---|---|
| **P0 链路解读** | 链路溯源页 → 查询后点「AI 解读这条链路」 | 后端把 `traceJobPaths` 的结果压成事实表，模型输出【结论/上游/下游/建议】四段中文分析 |
| **P1 对话助手** | 顶部「AI 助手」页签 | 自然语言提问，模型自动调用工具（检索作业/溯源/拓扑摘要/文件检索），回答作业名一律来自工具返回 |

P1 可用工具（都是只读）：

- `search_jobs(projectName?, jobName?, page?, pageSize?)`
- `trace_job(jobName, projectName, upstreamMaxLength?, downstreamMaxLength?)`
- `job_topology_summary(jobName, projectName)` → 只返回节点/边/类型统计 + 样本，不返回全图
- `subsystem_summary(projectName)`
- `search_files(fileName?, fileCategory?)`

### 14.3 配置（OpenAI 兼容，换供应商只改环境变量）

编辑 `nebula-deploy/.env`：

```ini
AI_ENABLED=true
AI_MOCK=false
AI_BASE_URL=https://api.deepseek.com
AI_API_KEY=sk-你的key
AI_MODEL=deepseek-chat
```

改完只需重启后端（不用重建镜像）：

```bash
docker compose up -d backend
```

常见供应商：

| 供应商 | AI_BASE_URL | AI_MODEL |
|---|---|---|
| DeepSeek | `https://api.deepseek.com` | `deepseek-chat` |
| 通义千问 | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `qwen-plus` |
| OpenAI | `https://api.openai.com/v1` | `gpt-4o-mini` |
| 内网 vLLM | `http://<host>:8000/v1` | 你的模型名 |

> `AI_MOCK=true` 时不调用模型、返回固定文本，用于前端联调和无 Key 演示。

### 14.4 接口

| 接口 | 作用 |
|---|---|
| `GET /api/ai/status` | 返回 `{enabled, configured, mock, model, baseUrl}`，前端据此显示状态徽章 |
| `POST /api/ai/explain-trace` | P0，入参同 `/api/jobs/trace`，返回 `{explanation, facts, upstreamPathCount, ...}` |
| `POST /api/ai/chat` | P1，入参 `{message, history:[{role,content}]}`，返回 `{reply, toolCalls:[{name,arguments,resultPreview}], mock}` |

未配置 Key 时返回 HTTP 503 + 明确提示；模型侧错误返回 502。前端会把 `toolCalls` 折叠展示，方便核对"它到底查了什么"。

### 14.4.1 回答的呈现方式（Markdown + Mermaid）

模型返回的是 Markdown，前端**渲染成富文本**（不是裸文本）：

- `react-markdown` + `remark-gfm` 渲染标题、列表、加粗、表格、行内代码；
- 回答里若出现 ```` ```mermaid ```` 代码块，交给 `mermaid` 渲染成 SVG 流程图；
- 渲染失败时自动降级为"原始定义 + 错误提示"，不会让整条回答崩掉。

提示词约束（决定"什么时候配图"）：

| 场景 | 是否出图 |
|---|---|
| 讲上下游链路、影响面、跨子系统扩散 | **必须**出 `graph LR` 图，最多 12 个节点，只画主干 |
| 只问数量、列表、单点信息 | 不出图 |
| 链路是单链直上直下且不跨系统（P0 解读） | 可省略 |

图节点用 `n1["作业名"]` 形式、跨系统边写 `-->|跨系统|`，作业名只允许来自工具返回/事实表，避免模型"画"出不存在的作业。

> 依赖新增：`react-markdown`、`remark-gfm`、`mermaid`（三者都在前端构建期安装，vite 会自动把 mermaid 的各图表解析器拆成异步 chunk，主包约 1.5 MB）。
> 前端 nginx 已配置 `index.html: no-cache`、`/assets/*: max-age=30d, immutable`，发版后刷新即可看到新界面。

### 14.5 新增代码位置

```
backend/src/main/java/com/nebula/backend/
├── config/AiProperties.java          配置项
├── service/AiClient.java             OpenAI 兼容客户端（JDK 自带 HttpClient，零新依赖）
├── service/AiAssistantService.java   提示词 + 工具定义与执行 + 工具调用循环
├── controller/AiController.java      /api/ai/*
└── dto/AiChatRequest.java

frontend/src/components/
├── AiChat.jsx / AiChat.css           对话页（含 Markdown 与链路图的样式）
├── MarkdownMessage.jsx               渲染模型输出的 Markdown
├── MermaidChart.jsx                  ```mermaid 代码块 → SVG（失败降级为源码）
└── JobTrace.jsx                      新增「AI 解读这条链路」按钮与结果面板
```

> 依赖新增：`react-markdown`、`remark-gfm`、`mermaid`（见 `frontend/package.json`）。首次构建会多花 1~2 分钟下载，之后有层缓存。

### 14.6 安全红线

1. 所有工具**只读**，模型不能改数据；
2. 作业名/文件名要求必须来自工具返回，提示词里已明确禁止编造；
3. 工具参数做上限裁剪（深度 ≤10、分页 ≤50），防止把整图拉进上下文；
4. API Key 只存在后端容器环境变量里，不会下发到浏览器；
5. 模型侧超时 120s、工具循环最多 4 轮，避免卡死。

### 14.7 后续可做（P2/P3）

- 语义检索：给 4000 个作业生成中文描述 + embedding，支持"给客户画像供数的那类作业"这种问法；
- 用 embedding 相似度替换 `NebulaService` 里跨系统文件的 `contains` 硬匹配；
- 接入运行状态（`job_run` 表）后做**失败根因推断**与**影响面告警**；
- 前端流式输出（SSE）、多轮会话持久化、问答审计日志。

---

## 15. 批量作业异常处理表（job_error）

### 15.1 表结构

项目里新增了一张"异常处置经验"表，落在同一个图空间里（标签 `job_error`）：

| 列 | 属性 | 说明 |
|---|---|---|
| 批量作业名 | `job_name` | 对应 `job` 标签的 VID，已建索引 |
| 报错时间 | `error_time` | 格式 `yyyy-MM-dd HH:mm:ss` |
| 报错类型 | `error_type` | 如「上游文件未到达」「脚本执行失败」「内存溢出」 |
| 批量处理方式 | `solution` | 当时的处置动作 |

- VID = `作业名#报错时间`，**同一作业可保留多条历史记录**；
- 索引：`job_error_name_index ON job_error(job_name(255))`；
- 样例数据：`batch-job/data/error_records/error_solutions.csv`（31 条，覆盖 A/B/C/D 四个子系统，含演示链路里的 11 个作业）。

### 15.2 导入 / 更新

初始化时会自动执行；也可以单独跑（可重复执行，按 VID 覆盖，不会重复）：

```bash
# 容器内（推荐）：挂载 batch-job 与 nebula.yaml，脚本自动读取连接配置
docker run --rm -v "$PWD/batch-job:/app" -v "$PWD/nebula.yaml:/app/nebula.yaml:ro" -w /app \
  --entrypoint python nebula-importer:1.0.0 scripts/apply_error_records.py
```

脚本做的事：`CREATE TAG/INDEX` → `REBUILD TAG INDEX` → 读 CSV 逐条 `INSERT VERTEX` → `LOOKUP` 校验总数。

> 换成自己的数据：按同样四列表头（UTF-8）覆盖 `error_solutions.csv` 后重跑上面的命令。
> **注意**：查询用的是 `LOOKUP ... WHERE job_name IN [...]`（实测 `MATCH` 在该标签上返回 0 行），所以索引必须 `FINISHED`。

### 15.3 链路检索如何带出方案

`POST /api/jobs/trace` 的响应新增两个字段：

```json
{
  "targetJob": {...},
  "upstreamPaths": [...],
  "downstreamPaths": [...],
  "errorSolutions": [
    {
      "jobName": "job_A_cd_IFM_AA_264",
      "errorTime": "2026-11-05 02:13:27",
      "errorType": "脚本执行失败",
      "solution": "检查上游输出文件是否齐全并确认 /data/batch 磁盘余量；确认后重跑作业；连续两次失败联系接口人张工"
    }
  ],
  "errorJobCount": 11
}
```

实现：`NebulaService.traceJobPaths()` 在算出上下游路径后，收集链路中**所有**作业名，按 100 个一批 `LOOKUP ... IN` 一次性回查，按报错时间倒序返回；查询失败只打印 WARN、返回空数组，**绝不影响链路检索主流程**。

前端「链路溯源」页：
- 目标作业下方新增 **「异常处置方案」** 卡片，展示「N 个作业 · M 条历史记录」；
- 链路节点里，凡是命中处置记录的作业后面会带一个橙色 **⚠** 标记（悬停提示）。

AI 侧也打通了：
- `explain-trace` 会把处置记录拼进事实表，提示词要求"建议优先沿用历史处置方式"；
- 对话新增工具 `job_error_records(jobName)`，问"这个作业以前出过什么问题、怎么处理的"会自动调用它。

实测（`job_A_cd_IFM_AA_264`，上下游深度 3）：命中 **11 个作业 / 13 条记录**，与 CSV 数据完全一致。

### 15.4 按子系统统计：高频报错类型 + 处置方案 Top N

**接口**：`GET /api/errors/stats?topN=5`（topN 默认 5，最大 50）

聚合逻辑（`ErrorStatsService`，纯内存计算，不额外压图库）：

1. `LOOKUP ON job_error` 拉全量记录；
2. `FETCH PROP ON job <vids>` 按 200 个一批回填 `project_name`，按子系统分组；
3. 每个子系统分别产出：
   - `topErrorTypes`：按 `error_type` 计数倒序，含 `count / ratio`、最近一次报错时间、代表性作业与处置方式；
   - `topSolutions`：按**处置文案完全相同**合并计数倒序，含次数、样例作业、报错类型、最近时间。

**界面**：「异常统计」页签（新增）
- 顶部三张卡片：处置记录数 / 涉及作业数 / 覆盖子系统数；
- 右上角可切换 `Top 3 / 5 / 10`；
- 每个子系统一张卡：左侧"高频报错类型"用横向条形图展示占比（可展开看该类型的处置方式），右侧"高频处置方案 Top N"按次数排序。

**实测**（56 条记录 / 29 个作业 / 4 个子系统，`topN=5`）：

| 子系统 | 记录数 | 涉及作业 | 最高频报错类型 |
|---|---|---|---|
| ENGINEER_A | 19 | 11 | 上游文件未到达 4 次（21%） |
| ENGINEER_B | 14 | 8 | 接收文件缺失 3 次（21%） |
| ENGINEER_C | 9 | 4 | 分区不存在 3 次（33%） |
| ENGINEER_D | 14 | 6 | 作业超时 3 次（21%） |

**AI 侧**：新增工具 `error_statistics(topN)`，问「哪个子系统报错最多」「各系统最常见的问题」时自动调用；实测模型能正确回答"ENGINEER_A 最多（19 条，11 个作业），其次是 B/D 各 14 条，C 最少 9 条"，并逐个子系统列出高频类型与处置方式。

### 15.5 时间趋势（按周 / 按月）

`GET /api/errors/stats` 的响应额外返回两组趋势桶：

```json
"weekTrend":  [{"key":"2026-W43","label":"W43","count":8,"bySubsystem":{"ENGINEER_A":2,"ENGINEER_D":3,...}}],
"monthTrend": [{"key":"2026-10","label":"2026-10","count":27,"bySubsystem":{...}}]
```

实现要点（`ErrorStatsService.buildTrend`）：

- 解析 `error_time` 为 `LocalDate`，周桶用 ISO 周（`IsoFields.WEEK_BASED_YEAR` + `WEEK_OF_WEEK_BASED_YEAR`），月桶用 `yyyy-MM`；
- **空桶补 0**：从最早记录补到最晚记录，避免趋势出现断裂；
- 截断：周最多 26 个桶、月最多 12 个桶（只保留最近的）；
- 每个桶带 `bySubsystem`，供前端画**堆叠柱状图**（不同子系统不同颜色）。

界面：统计页顶部新增"报错趋势"卡片，右上角 **按周 / 按月** 切换（切换是纯前端，不重新请求）；柱子按子系统堆叠，悬停显示 `2026-W45：25 条`；无图库依赖，纯 CSS 绘制。

实测（56 条记录）：W43 = 8 条、W44 = 23 条、W45 = 25 条；2026-10 = 27 条、2026-11 = 29 条。

### 15.6 从报错类型下钻到链路

`ErrorTypeStat` 新增 `jobs` 字段：该报错类型涉及的**全部作业**（去重，每个作业保留最近报错时间，按时间倒序，最多 100 个）：

```json
"jobs": [{"jobName":"job_A_exp_IFM_AA_1","projectName":"ENGINEER_A","lastErrorTime":"2026-11-06 02:05:12"}]
```

界面交互：

1. 统计页里报错类型行变成**可点击**（悬停变蓝，右侧有 `›`）；
2. 点击弹出对话框：显示类型、次数、涉及作业数、典型处置方式，以及作业清单；
3. 每条作业右侧有 **「查看链路 →」**，点击后自动切到「链路溯源」页签，**带作业名与子系统直接发起查询**（上下游深度默认 3）。

跨页跳转的实现：`App.jsx` 持有 `pendingTrace` 状态，`ErrorStats` 通过 `onOpenTrace(jobName, projectName)` 触发；`JobTrace` 新增 `pendingTrace / onConsumed` 两个 props，`useEffect` 里自动填表、调用 `runTrace` 并把状态消费掉（避免重复触发）。



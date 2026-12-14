# Nebula 批量作业管理系统

基于 NebulaGraph 的批量作业链路管理平台：调度表导入、作业/文件检索、链路溯源、拓扑可视化、异常统计、AI 助手与后台维护。

> **部署文档**
> - 内网 / 离线部署：[DEPLOY-INTRANET.md](DEPLOY-INTRANET.md)
> - Linux 服务器部署：[DEPLOY-LINUX.md](DEPLOY-LINUX.md)
> - 后台使用说明：[后台管理使用说明.md](后台管理使用说明.md)
> - 拓扑图说明：[拓扑图优化说明.md](拓扑图优化说明.md)
> - 工具对外接入：[TOOLS-INTEGRATION.md](TOOLS-INTEGRATION.md)

---

## 项目结构

```
nebula_graph_manager/
├── docker-compose.yml            # 后端 + 前端 + importer（连外部图库）
├── docker-compose.nebula.yml     # 叠加：内置 NebulaGraph 三件套
├── nebula.yaml                   # 图库连接配置（host/port/user/password/space）
├── .env.example                  # 端口 / token / AI / 导入上限等参数
├── backend/                      # Spring Boot 3.2 后端
├── frontend/                     # React 18 + Vite 前端（cytoscape / mermaid）
├── batch-job/                    # Python：建空间、建 schema、导数据、清库
│   ├── scripts/                  # reset_data / ensure_schema / bootstrap 等
│   └── data/                     # CSV 数据 + job_error.sqlite
├── scripts/                      # 离线打包、批量导入、CSV 预处理
│   ├── make-offline-bundle.sh    # 打包离线镜像
│   ├── prepare_csv.py            # xlsx → CSV 分片（本地跑）
│   └── batch_import.py           # 目录级批量导入（续跑/对齐/备份）
├── tools/
│   └── mcp_server.py             # MCP stdio 服务（把只读工具接给 Agent）
└── docs/screenshots/
```

## 功能特性

| 模块 | 能力 |
|---|---|
| 作业检索 | 按作业名/子系统检索、排序、CSV 导出 |
| 文件检索 | 按文件名/分类检索，查看关联上下游作业 |
| 链路溯源 | 多级上下游（默认 3 级可调）、拓扑图、子系统泳道、只看向链路、文件节点、悬浮详情、AI 解读 |
| 异常统计 | 图库 + sqlite 双数据源、周/月趋势、高频错误、处置方案 |
| AI 助手 | 7 个只读工具，OpenAI 兼容协议，可接内网模型 |
| 工具接口 | `/api/tools` 对外暴露只读工具，支持 HTTP 直调与 MCP（见 [TOOLS-INTEGRATION.md](TOOLS-INTEGRATION.md)） |
| 异常记录写入 | 后台导入 / 单条接口 / 机器人命令，双写图库 + sqlite |
| 批量导入 | 单文件 20 万行、目录级批量、断点续跑、按表对齐、删除前自动备份 |
| 后台管理 | `/backend`：数据导入（4 类）、异常记录维护、节点/路径维护 |

---

## 快速开始（Docker Compose）

```bash
cp .env.example .env
# 必改：ADMIN_TOKEN（留空则后台 503）
vi .env

DC="docker compose -f docker-compose.yml -f docker-compose.nebula.yml"

$DC up -d --build
$DC --profile init run --rm --entrypoint python importer scripts/bootstrap_nebula.py
$DC --profile init run --rm importer          # 仅当 batch-job/data 有 CSV

curl -s http://localhost:8080/api/health
```

访问：

- 主应用 `http://<IP>:8083`
- 后台 `http://<IP>:8083/backend`（token 见 `.env`）

**已有 Nebula 集群时**：只起应用，不要图库三件套。

```bash
vi nebula.yaml          # host 改成外部 graphd 地址
docker compose -f docker-compose.yml up -d
docker compose -f docker-compose.yml run --rm --profile init \
  -v "$PWD/batch-job/scripts:/app/scripts:ro" \
  --entrypoint python importer scripts/ensure_schema.py   # 非破坏性建空间/schema
```

---

## 更新 / 升级

### 0. 先判断要更新哪个组件

| 改动的文件 | 需要更新的组件 | 服务是否要重启 |
|---|---|---|
| `backend/src/**`、`application.yml` | 后端镜像 | 是（backend） |
| `frontend/src/**`、`nginx.conf`、`package.json` | 前端镜像 | 是（frontend） |
| `batch-job/**`（脚本/模型） | importer 镜像，或挂载脚本 | 视情况 |
| `docker-compose.yml`、`.env` | 不需要镜像 | 是（对应服务，建议 `--force-recreate`） |
| `nebula.yaml` | 不需要镜像 | 是（backend） |

> 图库数据、`batch-job/data`、`.env` 都在卷/挂载目录里，**更新镜像不会丢数据**。

### 1. 升级前先备份镜像 tag（方便回滚）

```bash
docker tag nebula-backend:1.0.0  nebula-backend:bak-$(date +%m%d)
docker tag nebula-frontend:1.0.0 nebula-frontend:bak-$(date +%m%d)
```

### 方式 A：有构建环境，重新构建镜像（推荐）

```bash
cd nebula_graph_manager
git pull

DC="docker compose -f docker-compose.yml -f docker-compose.nebula.yml"
$DC build backend frontend
$DC up -d backend frontend
```

`up -d` 检测到镜像变化会自动重建容器。

### 方式 B：内网无构建环境，只替换产物（不需要重新构建）

前提：在别处构建好 **jar**（与服务器同 Java 17）和 **前端 dist**（静态文件与架构无关），拷进服务器。

```bash
DC="docker compose -f docker-compose.yml -f docker-compose.nebula.yml"

# ---- 后端 ----
docker cp nebula-backend-1.0.0.jar nb-backend:/app/app.jar
docker restart nb-backend
docker commit nb-backend nebula-backend:1.0.0     # 固化，避免重建容器丢失

# ---- 前端 ----
docker cp dist/. nb-frontend:/usr/share/nginx/html/
docker cp nginx.conf nb-frontend:/etc/nginx/nginx.conf
docker exec nb-frontend nginx -s reload
docker commit nb-frontend nebula-frontend:1.0.0

# ---- 确认 ----
curl -s http://127.0.0.1:8080/api/health
```

> `docker commit` 是为了让「删除容器后重建」仍然使用新代码；不 commit 只 `cp` 的话，容器一旦重建就回到旧版本。

### 方式 C：打包机出镜像，内网加载

```bash
# 能上网的打包机（架构要与服务器一致，x86 用 linux/amd64）
./scripts/make-offline-bundle.sh --platform linux/amd64 --external-nebula

# 内网服务器
tar xzf nebula-offline-*.tar.gz && cd nebula-offline-*
docker load -i images.tar
./load-offline.sh --external-nebula --no-import
```

### 2. 更新后验证清单

```bash
# ① 后端健康
curl -s http://127.0.0.1:8080/api/health
# 期望 {"service":"nebula-backend","status":"healthy"}

# ② 后台鉴权与导入上限（判断版本：5000=旧，200000=新）
TOKEN=$(grep '^ADMIN_TOKEN=' .env | cut -d= -f2)
curl -s -H "X-Admin-Token: $TOKEN" http://127.0.0.1:8080/api/admin/import/info \
  | python3 -c "import json,sys; print('maxRows =', json.load(sys.stdin)['maxRows'])"

# ③ 作业检索
curl -s -X POST http://127.0.0.1:8080/api/jobs/search \
  -H 'Content-Type: application/json' -d '{"page":1,"pageSize":5}'

# ④ 前端页面
curl -s -o /dev/null -w "%{http_code}\n" http://127.0.0.1:8083/
```

浏览器再确认两处：

- 后台「数据导入 → 作业与链路」能看到 **「按表对齐（全量同步）」** 勾选项（新版本才有）
- 链路溯源能正常出图

### 3. 回滚

```bash
docker tag nebula-backend:bak-0101  nebula-backend:1.0.0
docker tag nebula-frontend:bak-0101 nebula-frontend:1.0.0
docker compose -f docker-compose.yml -f docker-compose.nebula.yml up -d --force-recreate backend frontend
```

### 4. 更新时容易踩的坑

| 现象 | 原因 | 处理 |
|---|---|---|
| 改完 `.env` 没生效 | 容器没重建 | `up -d --force-recreate <服务>` |
| 后端报 `All servers are broken` | Nebula 重启后旧连接失效 | 重启 backend |
| 后台 503 | `.env` 没有 `ADMIN_TOKEN` | 填上后重建 backend |
| 前端页面 404/白屏 | dist 没打全或路径不对 | 检查 `/usr/share/nginx/html` 下有没有 `index.html`、`assets/` |
| 导入报 `Unknown column` | schema 刚改完还没同步 | 等几秒重试（新版已自动等待+重试） |

---

## 数据导入

### 后台导入（推荐）

后台 → 数据导入：

1. **作业与链路**：一个文件同时定义作业与其父作业，自动建工程节点、归属边、依赖边
2. **链路关系**：只连已存在的作业，适合补边或改依赖类型
3. **文件与边**：建文件节点与输入/输出文件边
4. **异常记录**：异常处置记录（双写图库 + sqlite）

支持 `.csv / .xlsx`（Excel 读第一个工作表），表头兼容两套写法：

| 调度表写法 | 标准写法 |
|---|---|
| 作业名 | 作业名称 |
| 作业描述 | 中文名称 |
| 系统编号 | 子系统名称 |
| 父作业 | 依赖作业 |
| 主作业名 / 是否首节点 / 告警联系人 / 报表日期 | 仅作为作业属性保存 |

### 按表对齐（全量同步）

勾选「按表对齐（全量同步）」后：表里新增的插入、变化的覆盖、**图库有而表里没有的删除**，依赖边按新表重建。
不勾选则只增改不删。删除范围仅限**本文件涉及的子系统**。

### 单条写入异常记录（外部入口）

除后台批量导入外，还有一个单条写入接口，适合机器人/工单系统回写：

```http
POST /api/admin/errors/record?dryRun=false
X-Admin-Token: <ADMIN_TOKEN>
{"jobName":"ABSS00","errorTime":"2026-12-12 08:00","errorType":"ORA-01861","solution":"改 YYYYMMDD 后重跑"}
```

- `errorTime` 支持 `2026-12-12 08:00`、`2026-12-12`、`12-12 08:00`、`08:30`，统一归一化到**分钟**
- 同作业同分钟重复写入 = **覆盖**；`dryRun=true` 会返回 `overwrites` 供入口提示
- 作业不存在返回 400，避免错别字造出孤儿记录

> dd-bridge 机器人用 `/记录` 命令对接这个接口，带二次确认，详见其 README 第 16 节。

### 命令行批量导入

```bash
# 本地：xlsx 批量转 CSV 分片（需要 openpyxl）
python3 scripts/prepare_csv.py --dir ./iops_output --out ./import_csv

# 服务器：批量导入（纯标准库，两遍补跨文件依赖）
python3 scripts/batch_import.py --dir ./import_csv --url http://127.0.0.1:8083 \
  --token "$TOKEN" --dry-run
python3 scripts/batch_import.py --dir ./import_csv --url http://127.0.0.1:8083 --token "$TOKEN"
```

无 python3 时用 importer 容器跑：

```bash
docker compose -f docker-compose.yml --profile init run --rm \
  -v "$PWD/import_csv:/w" -v "$PWD/scripts:/s:ro" \
  --entrypoint python importer /s/batch_import.py \
  --dir /w --url http://backend:8080 --token "$TOKEN"
```

---

### 月度全量刷新（大量文件）

典型规模：1500 个调度表、单文件最大 10 万行、每月全量替换。

**第一步：本地转 CSV 分片**（xlsx 在服务器上需要 openpyxl，不建议装）

```bash
python3 scripts/prepare_csv.py --dir ./iops_output --out ./import_csv
```

**第二步：拷到服务器**（`import_csv` 整个目录，约几十 MB）

**第三步：全量导入 + 清理下线作业**

```bash
python3 scripts/batch_import.py --dir ./import_csv \
  --url http://127.0.0.1:8001 --token "$ADMIN_TOKEN" \
  --sync --state ./import.state.json
```

- `--sync`：全部导入完成后，按**本次导入的作业集合**逐个子系统比对，删除图库里已下线的作业
- `--state`：断点续跑，中断后重跑会跳过已完成的文件
- 默认每片 4900 行，`--chunk` 可调
- 删除比例超过 **50%** 的子系统会被跳过并告警（防止目录不完整导致误删），
  确认无误后加 `--max-delete-ratio 1` 重跑
- **清理前自动备份**：每个会被删减的子系统导出成 CSV 放到 `<dir>/backup-<时间>/`，
  导出失败则该子系统不删除。`--no-backup` 可关闭
- **自动保留最近 3 份备份**：更早的 `backup-YYYYmmdd-HHMMSS` 目录会被删除
  （`--keep-backups N` 调整，`0` 表示不清理；只清理同级的备份目录，不碰别的东西）

**回滚**（误删后恢复）：

```bash
python3 scripts/batch_import.py --dir ./import_csv/backup-20261214-085313 \
  --url http://127.0.0.1:8001 --token "$ADMIN_TOKEN" --no-prune
```

> 备份包含作业属性与依赖边；文件关系、异常记录不在备份范围内。

**性能参考**（单机 Nebula，本机实测）：

| 规模 | 耗时 |
|---|---|
| 10.6 万行 / 31 个文件（含 1 个 10 万行） | 导入 5.8 秒 |
| 5 万行单文件 | 2.4 秒 |

按 1500 文件、平均 5000 行估算（约 750 万行），导入约 **5~10 分钟**，
瓶颈通常在上传带宽和 xlsx 解析，而不是图库写入。

**容量提示**：导入前确认 `/usr`（Nebula 数据目录所在分区）有足够空间。
曾出现过 `/usr` 用到 95% 导致 metad 写 WAL 失败、graphd 起不来的情况。
建议每次全量前 `df -h` 确认剩余空间 ≥ 数据量的 2 倍。

## 运维常用

```bash
DC="docker compose -f docker-compose.yml -f docker-compose.nebula.yml"

# 清空图库（全清重建 / 仅删指定子系统）
$DC --profile init run --rm -v "$PWD/batch-job/scripts:/app/scripts:ro" \
  --entrypoint python importer scripts/reset_data.py --yes
$DC --profile init run --rm -v "$PWD/batch-job/scripts:/app/scripts:ro" \
  --entrypoint python importer scripts/reset_data.py --yes --only-projects ENGINEER_A,ENGINEER_B

# 清空异常统计（sqlite）
rm -f batch-job/data/job_error.sqlite && $DC up -d backend

# 日志
$DC logs -f backend
$DC logs -f frontend

# 冒烟测试
./verify.sh
```

> 月度全量产生的 `import_csv/backup-*/` 默认只保留最近 3 份，更早的会在下次执行时自动删除
> （`--keep-backups N` 可调）；`--backup DIR` 可指定其他位置。

---

## API 摘要

| 接口 | 说明 |
|---|---|
| `GET /api/health` | 健康检查 |
| `POST /api/jobs/search` | 作业检索（分页/排序/过滤） |
| `POST /api/jobs/trace` | 链路溯源 |
| `POST /api/jobs/topology/graph` | 作业拓扑数据 |
| `POST /api/subsystem/topology/graph` | 子系统拓扑数据 |
| `POST /api/files/search` | 文件检索 |
| `GET /api/errors/stats` | 异常统计 |
| `GET /api/ai/status` | AI 配置状态 |
| `POST /api/ai/chat` | AI 对话（只读工具） |
| `POST /api/admin/import/{jobs,edges,files,errors}` | 批量导入（`dryRun`、`mode=sync`） |
| `GET/POST/PUT/DELETE /api/maintenance/...` | 节点与路径维护 |
| `GET /api/tools` | 工具清单（OpenAI tools 格式） |
| `POST /api/tools/call` | 执行工具（供外部系统/Agent 调用） |
| `POST /api/admin/errors/record` | 单条异常记录写入（`dryRun`） |
| `GET /api/admin/jobs/names` | 列出子系统全部作业名（同步比对用） |
| `GET /api/admin/jobs/export` | 导出子系统作业为可再导入的 CSV（备份/回滚） |
| `POST /api/admin/jobs/delete` | 批量删除作业（连带边） |

> 后台接口需要请求头 `X-Admin-Token: <ADMIN_TOKEN>`。

---

## 技术栈

- 后端：Spring Boot 3.2、Nebula Java Client 3.0、sqlite-jdbc、Lombok
- 前端：React 18、Vite 5、cytoscape + cytoscape-dagre、mermaid、SheetJS（浏览器内解析 Excel）
- 数据层：NebulaGraph 3.6、SQLite（异常记录）
- 部署：Docker Compose、nginx、多阶段构建

## 许可证

MIT License

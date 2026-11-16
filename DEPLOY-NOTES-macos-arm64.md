# 本机部署记录（macOS / Apple Silicon）

> 部署时间：2026-11-12 09:50 前后
> 目标机：Apple Silicon（arm64，14 核 / 48 GB），Docker Desktop 28.3.2 + Compose v2.38.2
> 项目目录：`/Users/shieh_yu/dsh/nebula-deploy`

## 访问地址

| 入口 | 地址 |
|---|---|
| 前端 | http://localhost |
| 后端健康检查 | http://localhost:8080/api/health |
| graphd（仅调试） | localhost:9669 |

## 相对原包改了什么

| 文件 | 改动 | 原因 |
|---|---|---|
| `backend/Dockerfile` 运行阶段基础镜像 | `eclipse-temurin:17-jre-alpine` → `eclipse-temurin:17-jre-jammy`，`apk` → `apt-get`（装 fontconfig / fonts-dejavu-core / tzdata） | `eclipse-temurin:*-alpine` 只有 amd64 一份清单，arm64 上构建直接报 `no match for platform in manifest`；jammy 版本是多架构的 |
| `.env` | 由 `.env.example` 复制，端口/密码保持默认 | — |

其余文件保持原样（包括 README 里 §1 列出的 6 处修复）。

## 数据初始化补充

`docker compose --profile init run --rm importer` 一次跑通，核对结果与 README §13.6 基线一致：

```
job 节点 4000 | project 节点 4 | file 节点 10053
BELONGS_TO 4000 | DEPENDS_ON_JOB 7484 | INPUT_FILE 4976 | OUTPUT_FILE 5077
```

唯一的小问题：`apply_error_records.py`（异常处理表 `job_error`）在 entrypoint 里执行得太早，
`CREATE TAG` 返回成功但 schema 还没传播到 graphd，56 条 INSERT 全部 `No schema found`。
**处理**：等图库稳定后重跑一次（幂等，按 VID 覆盖）：

```bash
docker run --rm -v "$PWD/batch-job:/app" -w /app \
  --network nebula-batch-job_nebula-net -e NEBULA_HOST=graphd \
  --entrypoint python nebula-importer:1.0.0 scripts/apply_error_records.py
```

重跑后 `job_error` 记录 56 条，`LOOKUP + IN` / `LOOKUP + ==` 均可查到。

## 验证结果

`bash verify.sh` 7 项全 PASS：

```
GET  /api/health                    PASS
POST /api/subsystem/topology/graph  nodes=1000
POST /api/jobs/search               total=1000 first=job_A_cd_IFM_AA_264
POST /api/jobs/trace                job_A_cd_IFM_AA_264
POST /api/jobs/topology/graph       nodes=52
POST /api/files/search              total=10053
POST /api/files/export/csv          http=200
```

## 常用命令

```bash
cd /Users/shieh_yu/dsh/nebula-deploy

docker compose ps                       # 看状态
docker compose logs -f --tail 100 backend
docker compose down                     # 停止，保留数据卷
docker compose up -d                    # 再启动（镜像已构建，无需 --build）
docker compose down -v                  # 停止并清空图数据（危险）
docker compose up -d --build backend    # 改后端代码后重建
docker compose --profile init run --rm importer   # 重新导数据（会 DROP SPACE）
```

## AI 助手

已启用：DeepSeek key（控制台里名为 `mac-nebula`）写在 `.env` 的 `AI_API_KEY`，
`AI_BASE_URL=https://api.deepseek.com`、`AI_MODEL=deepseek-chat`。

```json
/api/ai/status → {"enabled":true,"configured":true,"mock":false,"model":"deepseek-chat"}
```

换 key 用脚本一条命令（写入 .env + 重启后端 + 真实调一次模型自检）：

```bash
./set-ai-key.sh sk-新的key
```

> key 是明文存在 `.env` 里的，别把这个目录打包外发或提交到 git。

---

## 界面改造（2026-11-13）

需求：功能入口移到左侧；切换功能时保留之前的输入与查询结果。

### 改了什么

| 文件 | 改动 |
|---|---|
| `frontend/src/App.jsx` | 重写布局：左侧固定导航 + 右侧内容区；**所有页签常驻挂载**，未激活的只是 `display:none`，因此输入框内容、查询结果、拓扑图、AI 对话在切换后全部保留；页签同步到 URL hash（`#trace`），刷新/分享能回到同一页 |
| `frontend/src/App.css` | 新样式：应用外壳固定一屏高、滚动在每个页签内部（各页签各自的滚动位置也保留）；窄屏（<860px）导航自动横置到顶部 |
| `frontend/src/components/*.css` | 统一按钮与输入框样式：主按钮蓝色实心、次按钮白底描边；输入框统一 8px 圆角与聚焦光圈 |
| `frontend/src/components/{JobSearch,FileSearch,JobTrace,SubsystemTopology}.jsx` | 表单 `id` 加前缀（`jobProjectName` / `traceJobName` / …）。页签常驻后 DOM 里会出现多个 `id="projectName"`，点 label 会聚焦到别的（隐藏）页签的输入框 |
| `frontend/src/components/SubsystemTopology.css` | 规则全部限定 `.subsystem-topology` 作用域。它原先用裸类名 `.form-card` / `.form-group` / `form-card button{border:none}`，会串到链路溯源页把输入框和按钮样式改掉 |

### 顺带修掉的隐藏用法

- `#trace`、`#ai` 这类地址可以直接打开对应页签；刷新不会跳回默认页。
- 每页滚动位置独立保留，长表格翻到第 20 行切走再回来还在原处。

### 重新构建

```bash
docker compose up -d --build frontend
```

界面截图（本次实测）：`docs/screenshots/` 下 `search.png`、`trace.png`、`errors.png`、`ai.png`、`graph.png`。

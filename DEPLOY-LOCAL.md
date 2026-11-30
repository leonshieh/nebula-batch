# 本机部署说明（Local 环境）

本目录是 `nebula_graph_manager` 的**本机一键部署版**：在原包基础上补了单机 NebulaGraph 编排、
独立的 `/backend` 后台管理入口（管理员 token 鉴权）和 CSV 批量导入。

## 与原始包的区别

| 文件 | 改动 | 原因 |
|---|---|---|
| `docker-compose.nebula.yml` | **新增**：metad0 / storaged0 / graphd 三个服务 + 命名卷 | 原 compose 假设图库是外部集群，本机没有图库就跑不起来 |
| `nebula.yaml` | `host` 改为 `graphd`（compose 网络内的服务名） | 后端与 importer 通过服务名连图库 |
| `.env` | `WEB_PORT=8083` | 80 端口容易被系统/其他服务占用 |
| `local-up.sh` | **新增**：一键构建 + 起容器 + 等图库 + 导数据 + 健康检查 | 把踩坑步骤固化下来，可重复执行 |
| `batch-job/scripts/bootstrap_nebula.py` | **新增**：等 storaged ONLINE，必要时 `ADD HOSTS` | 单机图库常见的 `Host not enough!` 就卡在这 |
| `batch-job/scripts/generate_mock_errors.py` | **新增**：由 mock 作业名生成 `error_solutions.csv` | 原包不带任何 CSV（被 .gitignore 忽略），异常统计页会空 |
| `batch-job/data/*` | 生成了 4000 作业 / 9955 文件 / 1000 条跨系统传递 / 48 条异常记录 | 演示数据 |
| `backend/.../DataImportService.java` | **新增**：CSV 解析 / 校验 / 批量写入图库，异常记录双写 sqlite | 后台管理导入 |
| `backend/.../AdminImportController.java` | **新增**：`/api/admin/import/**` 导入与模板接口 | 同上 |
| `backend/.../AdminAuthInterceptor.java` | **新增**：`/api/admin/**`、`/api/maintenance/**` 管理员 token 鉴权 | 写操作收口 |
| `frontend/src/admin/AdminApp.jsx` | **新增**：`/backend` 独立页面（登录 + 后台外壳） | 与主应用分离 |
| `frontend/src/components/Admin.jsx`、`CsvImportPanel.jsx` | **新增**：数据导入 / 异常记录 / 节点路径维护 | 后台三大功能 |
| `frontend/src/main.jsx` | 按 `location.pathname` 分流 `/backend` 与主应用 | 同一构建产物两个入口 |

## 目录与端口

| 组件 | 容器 | 端口（宿主） |
|---|---|---|
| 前端（Nginx + React） | `nb-frontend` | 8083（主应用 `/`，后台 `/backend`） |
| 后端（Spring Boot） | `nb-backend` | 8080 |
| NebulaGraph graphd | `nb-graphd` | 9669 |
| NebulaGraph storaged | `nb-storaged` | 不暴露 |
| NebulaGraph metad | `nb-metad` | 不暴露 |

图数据存在 Docker 命名卷 `nebula-batch-job_nb-*` 里，`docker compose down` 不丢；`down -v` 才会清空。

## 后台管理（/backend）

- 地址：<http://localhost:8083/backend>
- 需要管理员 token，值在 `.env` 的 `ADMIN_TOKEN`：

```bash
grep '^ADMIN_TOKEN=' .env
```

- 覆盖功能：**数据导入（作业与链路 / 链路关系 / 异常记录 CSV）、异常记录、节点路径维护**
- 鉴权范围：`/api/admin/**` 与 `/api/maintenance/**` 必须带 `X-Admin-Token`，未配置 token 时后台直接 503
- 主应用（`/`）保持只读：检索、溯源、异常统计、AI；异常统计页右上角有「导入 CSV」直达 `/backend`

CSV 格式、返回值、排错见 **[后台管理使用说明.md](后台管理使用说明.md)**。

## 重启姿势（重要）

- **推荐**：`./local-up.sh --skip-build`，或 `docker compose -f docker-compose.yml -f docker-compose.nebula.yml restart`（整栈重启）。
- **不要只重启 storaged**：单容器 `docker restart nb-storaged` 后它可能卡在 `waitForMetadReady`，
  `SHOW HOSTS` 里长时间是 `OFFLINE`，前端检索会返回 0 条。整栈重启一次即可恢复（数据在卷里，不会丢）。
- 彻底重来（清空图数据）：`docker compose ... down -v` 再 `./local-up.sh --reinit`。
- `--reinit` 会删掉 `batch-job/data/job_error.sqlite` 并按 `error_solutions.csv` 重新种；
  平时 `up` 时该服务检测到库已存在会**跳过**，不会冲掉后台导入的异常记录。

## 常用命令

```bash
./local-up.sh                 # 启动（镜像已构建则很快）
./local-up.sh --reinit        # 重建图空间 + 重新导入数据
./local-up.sh --skip-build    # 不重建镜像
./verify.sh                   # 接口冒烟测试

docker compose -f docker-compose.yml -f docker-compose.nebula.yml ps
docker logs -f nb-backend
docker logs -f nb-storaged
```

## 手工查图库

```bash
docker run --rm -it vesoft/nebula-console:v3.6.0 \
  -addr host.docker.internal -port 9669 -u root -p nebula
```

## AI 助手

默认 `AI_API_KEY` 为空 → AI 页签会提示未配置，其余功能不受影响。要启用：

```bash
./set-ai-key.sh sk-你的key          # 写入 .env 并重启 backend
# 或改 .env 里的 AI_BASE_URL / AI_MODEL 换供应商（通义、vLLM 等）
```

## 链路拓扑图（2026-11-30 优化）

同事反馈"拓扑太乱"后做了一轮可读性优化，**只改前端**：

- 默认上下游深度 10 → **3**
- 布局由力导向 `cose` 换成 **dagre 分层**（上游→目标→下游，从左到右）
- 新增「显示文件节点」开关，**默认只画作业层**（31 点 vs 108 点）
- 点击节点自动聚焦它的直接上下游，点空白恢复
- 跨系统依赖补回作业级红色虚线直连（原来是靠文件节点串起来的，隐藏文件后会断）

详见 **[拓扑图优化说明.md](拓扑图优化说明.md)**。

## 使用小贴士

- **链路溯源表单默认深度是 10**，mock 数据（每个作业 1-3 个上游）下会画出 900+ 个节点，
  cytoscape 力导向布局会很慢。建议先把上游/下游深度都改成 **3**，图大约 100 个节点，观感最好。
- 「作业检索」「文件检索」支持按子系统 + 关键字模糊匹配；`ENGINEER_A` ~ `ENGINEER_D` 各有 1000 个作业。
- 「异常统计」里点报错类型可以直接跳到对应作业的链路溯源。

## 已注意到的原始包问题（未改，仅记录）

- `README.md` 描述的目录名（`nebula-backend`）与 API 已过时；
- `/api/jobs/topology/image` 仍是占位实现（AWT 画白底图），前端实际走 `/graph`；
- 无鉴权、CORS 全开，只适合内网/本机。

## 部署验证记录（2026-11-30）

| 检查项 | 结果 |
|---|---|
| 容器 | `nb-metad` / `nb-storaged` / `nb-graphd` / `nb-backend` / `nb-frontend` 均 Up，图库三件套 healthy |
| 图数据 | job 4000、project 4、file 9955；BELONGS_TO 4000、DEPENDS_ON_JOB 7389、INPUT_FILE 5038、OUTPUT_FILE 4917 |
| 异常记录 | sqlite 48 条（4 个子系统），图谱内 job_error 同源 48 条 |
| 接口 | `./verify.sh` 7 项全 PASS（health / 子系统拓扑 / 检索 / 溯源 / 拓扑图 / 文件检索 / CSV 导出） |
| 链路溯源 | 深度 3 时 108 节点 108 边，含跨系统 `FILE_TRANSFER` 红边 |
| 异常统计 | 4 个子系统、按周 7 个桶，Top 报错类型与处置方案均有数据 |
| AI 助手 | `{"enabled":true,"configured":false}` —— 未配 Key，其余功能不受影响 |
| 后台鉴权 | 无 token / 错 token → 401；正确 token → 200；`/api/maintenance/**` 同样被拦截 |
| CSV 导入 | 作业+依赖 4 条（3 条边，1 个上游缺失被跳过）、链路 1 条、异常 2 条（图库 2 + sqlite 2）均成功 |
| 导入兼容性 | GB18030 编码、带引号/逗号字段、CRLF、只写日期的报错时间均正确处理；缺列返回 400 并回显表头 |
| 幂等 | 同一异常 CSV 重复导入，统计总数不变（48→50→50） |
| `/backend` | 登录页 → 输入 token 进入控制台 → 刷新保持登录；异常统计「导入 CSV」可跳转到此 |
| 重启持久化 | 导入的异常记录在整栈重启后仍在（sqlite 49 条 → 重启后 49 条） |
| 后台 UI 导入 | `/backend` 登录 → 选 CSV → 预览 → 确认导入，返回「图库 1 / sqlite 1」，异常统计随即 +1 |

截图见 `.shots/home.png`、`.shots/errors.png`、`.shots/trace3.png`、`.shots/backend-login.png`、
`.shots/backend-console.png`、`.shots/backend-import.png`、`.shots/admin-commit.png`。

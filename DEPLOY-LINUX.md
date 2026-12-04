# Linux 服务器部署指南（Docker Compose）

> 目标：在一台 Linux 服务器上用 Docker Compose 起完整一套——NebulaGraph 图库 + Spring Boot 后端 + React 前端 + 数据初始化。
> 全程只用 Docker，宿主机不需要装 Java / Node / Python 运行时（生成样例数据时需要 `python3`，仅标准库）。

---

> 目标机器**不能上网**？先看 [DEPLOY-INTRANET.md](DEPLOY-INTRANET.md)：在能上网的机器上用
> `scripts/make-offline-bundle.sh` 打出镜像包，内网用 `load-offline.sh` 一键部署。

## 0. 最短路径（已经装好 Docker 的话）

```bash
git clone -b feat/sidebar-ui-and-deploy-stack https://github.com/zhocew-coder/nebula_graph_manager.git
cd nebula_graph_manager
mkdir -p batch-job/data
(cd batch-job && python3 scripts/generate_mock_data.py && python3 scripts/generate_mock_errors.py)
cp .env.example .env
sed -i "s/^ADMIN_TOKEN=.*/ADMIN_TOKEN=$(python3 -c 'import secrets;print(secrets.token_hex(16))')/" .env
chmod +x local-up.sh && ./local-up.sh
```

完事后访问 `http://<服务器IP>:8083`，后台 `http://<服务器IP>:8083/backend`。
下面是从零开始的完整说明和排错。

---

## 1. 架构与端口

```
                    ┌─────────────────────────────────────────┐
  浏览器 :8083 ───► │ nb-frontend   Nginx + React 静态资源      │
                    │   /           主应用（检索/溯源/统计/AI） │
                    │   /backend    后台管理（导入/维护）      │
                    │   /api  ──►  nb-backend :8080            │
                    └───────────────┬─────────────────────────┘
                                    │
                    ┌───────────────▼─────────────┐
                    │ nb-backend  Spring Boot      │──读──► /app/data/job_error.sqlite
                    │  /api/**  只读查询            │        （宿主机 batch-job/data）
                    │  /api/admin/**、/api/maintenance/** 需 token
                    └───────────────┬─────────────┘
                                    │ Thrift 9669
                    ┌───────────────▼─────────────┐
                    │ nb-graphd  :9669             │
                    │ nb-storaged / nb-metad       │ 数据在 Docker 命名卷
                    └──────────────────────────────┘

  nb-sqlite   一次性容器：初始化 sqlite 并导入异常记录样例
  importer    一次性容器（profile=init）：建 space / 建 schema / 导 CSV
```

| 组件 | 容器名 | 宿主机端口 | 说明 |
|---|---|---|---|
| 前端 | `nb-frontend` | `8083`（`WEB_PORT`） | Nginx，`/api` 反代到后端 |
| 后端 | `nb-backend` | `8080`（`API_PORT`） | 仅内网调用，可不对公网开放 |
| 图库 graphd | `nb-graphd` | `9669` | 方便用 nebula-console 排查，可关闭 |
| 图库 storaged / metad | `nb-storaged` / `nb-metad` | 不暴露 | |
| 初始化 | `nb-sqlite` | — | 一次性，退出码 0 属正常 |
| 数据导入 | `importer` | — | 一次性，`--profile init` 触发 |

数据落点：

| 数据 | 位置 | 生命周期 |
|---|---|---|
| 图库数据 | Docker 命名卷 `nebula-batch-job_nb-storage-data` 等 | `down` 不丢，`down -v` 才清 |
| 异常记录 sqlite | 宿主机 `./batch-job/data/job_error.sqlite` | 文件在就不丢 |
| 导入用的 CSV | 宿主机 `./batch-job/data/` | 你自己维护 |
| 配置 | `.env`、`nebula.yaml` | 手动维护 |

---

## 2. 环境要求

| 项 | 最低 | 推荐 |
|---|---|---|
| CPU / 内存 | 2 核 / 4 GB | 4 核 / 8 GB |
| 磁盘 | 10 GB 可用 | 15 GB+（镜像约 2.5 GB，构建缓存 2–3 GB） |
| Docker Engine | 24.x | 最新稳定版 |
| Docker Compose | v2.20+（插件版 `docker compose`） | 最新 |
| 其他 | `curl`、`git`、`python3`（仅标准库） | — |
| 内核 | x86_64 或 aarch64 | x86_64 |

快速自检：

```bash
docker version --format '{{.Server.Version}}'
docker compose version
free -h && df -h /var/lib/docker
```

---

## 3. 安装 Docker

### Ubuntu / Debian

```bash
curl -fsSL https://get.docker.com | sudo sh
sudo usermod -aG docker "$USER"      # 之后重新登录，或 newgrp docker
sudo systemctl enable --now docker
docker compose version
```

### RHEL / Rocky / AlmaLinux / CentOS Stream

```bash
sudo dnf install -y dnf-plugins-core
sudo dnf config-manager --add-repo https://download.docker.com/linux/centos/docker-ce.repo
sudo dnf install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
sudo systemctl enable --now docker
docker compose version
```

### 国内网络：配置镜像加速（强烈建议）

```bash
sudo mkdir -p /etc/docker
sudo tee /etc/docker/daemon.json >/dev/null <<'JSON'
{
  "registry-mirrors": [
    "https://docker.m.daocloud.io",
    "https://docker.1panel.live",
    "https://docker.hpcloud.cloud"
  ]
}
JSON
sudo systemctl restart docker
```

构建时代理（可选，写进 `.env`）：

```bash
HTTP_PROXY=http://10.0.0.1:7890
HTTPS_PROXY=http://10.0.0.1:7890
```

### SELinux（RHEL 系注意）

容器要写宿主机目录时会被 SELinux 拦。两种做法：

```bash
# 测试环境：临时关闭（重启失效）
sudo setenforce 0

# 或长期方案：给 compose 里两个 ./batch-job/data 挂载加 :z 后缀
#   - ./batch-job/data:/app/data:z
#   - ./batch-job/data:/app/data:z
```

---

## 4. 获取代码

```bash
git clone -b feat/sidebar-ui-and-deploy-stack \
  https://github.com/zhocew-coder/nebula_graph_manager.git
cd nebula_graph_manager
```

仓库若为私有，用 SSH 或在 URL 里带 token：

```bash
git clone -b feat/sidebar-ui-and-deploy-stack https://<token>@github.com/<owner>/nebula_graph_manager.git
```

---

## 5. 准备数据目录（第一次必做，否则构建失败）

`batch-job/data/` 不在仓库里（CSV / sqlite 是运行时数据）。**目录不存在时 `docker compose build` 会直接失败**：

```
failed to solve: failed to compute cache key: ... "/data": not found
```

所以先建目录，再决定数据从哪来：

```bash
mkdir -p batch-job/data
```

### 方案 A：生成演示数据（推荐先跑通）

需要宿主机有 `python3`（只用标准库，脚本按相对路径写文件，必须在 `batch-job/` 下执行）：

```bash
cd batch-job
python3 scripts/generate_mock_data.py     # 4000 作业 / 9955 文件 / 1000 条跨系统传递
python3 scripts/generate_mock_errors.py   # 48 条异常处置记录
cd ..
```

生成结果：

```
batch-job/data/internal_jobs/ENGINEER_{A,B,C,D}_internal_jobs.csv
batch-job/data/cross_jobs/cross_engineer_jobs.csv
batch-job/data/projects/projects.csv
batch-job/data/files/files.csv
batch-job/data/error_records/error_solutions.csv
```

### 方案 B：只用后台导入自己的数据

```bash
mkdir -p batch-job/data
```

不跑 importer，直接起服务，然后在 `/backend` 里依次导入：
作业与链路 → 链路关系 → 文件与边 → 异常记录。

> 说明：importer 镜像在**构建时**把 `batch-job/data` 打进镜像，之后改 CSV 需要重新 build；
> 后台导入则是运行时写库，改完立即生效。两者可以混用。

### 关于宿主机文件属主

backend / sqlite 容器以 root 运行，写出的 `job_error.sqlite` 属主是 root。想让普通用户也能改：

```bash
sudo chown -R "$USER":"$USER" batch-job/data
# 或每次导入后执行一次
```

---

## 6. 配置

### 6.1 `.env`

```bash
cp .env.example .env
python3 -c 'import secrets;print(secrets.token_hex(16))'   # 生成后台 token
vi .env
```

必改/注意项：

| 变量 | 默认 | 说明 |
|---|---|---|
| `WEB_PORT` | `8083` | 前端端口，被 80/8080 占用时改这里 |
| `API_PORT` | `8080` | 后端端口，仅调试/直连用 |
| `ADMIN_TOKEN` | 空 | **留空则后台关闭（`/api/admin` 返回 503）**，必须填 |
| `TZ` | `Asia/Shanghai` | 容器时区 |
| `NPM_REGISTRY` | npmmirror | 构建前端时的 npm 源 |
| `PIP_INDEX_URL` | 清华源 | 构建 importer 时的 pip 源 |
| `HTTP_PROXY` / `HTTPS_PROXY` | 空 | 构建机需要出网代理时填 |
| `AI_*` | DeepSeek | AI 助手，不填 Key 则该页签提示未配置，其余功能正常 |
| `JOB_ERROR_SOURCE` | `both` | `nebula` / `sqlite` / `both`（默认合并去重） |

### 6.2 `nebula.yaml`：内置图库 vs 外部集群

```yaml
nebula:
  host: graphd        # 内置图库保持 graphd（compose 服务名）
  port: 9669
  username: root
  password: nebula
  space: batch_job_space
```

| 场景 | 用哪个 compose | nebula.yaml |
|---|---|---|
| 单机自带图库（本文默认） | `-f docker-compose.yml -f docker-compose.nebula.yml` | `host: graphd` |
| 连已有 NebulaGraph 集群 | 只用 `-f docker-compose.yml` | 改成外部 graphd 的 IP/域名 |

> 后端与 importer 都通过只读挂载读取 `nebula.yaml`，改完要 `up -d backend` 重建容器才生效。

---

## 7. 构建与启动

### 方式 A：一键脚本（推荐）

```bash
chmod +x local-up.sh verify.sh
./local-up.sh
```

脚本会依次做：建 `.env` → 补 `ADMIN_TOKEN` →（缺数据时）生成 mock CSV → 构建镜像并起容器 →
等 storaged ONLINE（必要时 `ADD HOSTS`）→ 跑 importer → 健康检查。

常用参数：

```bash
./local-up.sh --skip-build   # 不重建镜像，只起容器（改配置后常用）
./local-up.sh --reinit       # 重建图空间 + 重新导入数据（会删 sqlite）
```

### 方式 B：手动分步（便于排错）

```bash
DC="docker compose -f docker-compose.yml -f docker-compose.nebula.yml"

# 1) 构建（首次约 5–15 分钟，取决于网络）
$DC build

# 2) 先起图库
$DC up -d metad0 storaged0 graphd

# 3) 等存储节点注册进 meta（内置单机图库必做，否则建空间报 Host not enough!）
$DC --profile init run --rm --entrypoint python importer scripts/bootstrap_nebula.py

# 4) 起应用（sqlite 会先跑一次初始化，backend 等它完成）
$DC up -d

# 5) 导入图数据（CSV 已打进 importer 镜像）
$DC --profile init run --rm importer
```

各步骤预期：

| 步骤 | 耗时 | 看什么 |
|---|---|---|
| `build` | 5–15 min | 首次拉基础镜像 + Maven/npm/pip 依赖 |
| 起图库 | 30–60 s | `docker ps` 里三个图库容器 healthy |
| bootstrap | 10–60 s | 输出「存储节点已全部 ONLINE」 |
| importer | 3–8 min | 末尾打印各类节点/边数量 |

### 方式 C：连外部图库

```bash
vi nebula.yaml        # host 改成外部 graphd
docker compose -f docker-compose.yml up -d --build
docker compose -f docker-compose.yml run --rm --profile init importer
```

外部集群本身的存储节点注册由图库管理员负责，不需要跑 bootstrap 脚本。

---

## 8. 验证

```bash
./verify.sh
```

预期 10 项全 PASS（健康检查、子系统拓扑、检索、溯源、拓扑图、文件检索、CSV 导出、后台鉴权三项）：

```
=== Smoke test against http://127.0.0.1:8080 ===
  [PASS] GET /api/health
  [PASS] POST /api/subsystem/topology/graph  nodes=1000
  ...
=== all checks passed ===
```

手工确认：

```bash
curl -s http://127.0.0.1:8080/api/health
curl -s -H "X-Admin-Token: $(grep '^ADMIN_TOKEN=' .env | cut -d= -f2)" \
     http://127.0.0.1:8080/api/admin/auth/verify
```

浏览器：

| 入口 | 地址 | 说明 |
|---|---|---|
| 主应用 | `http://<IP>:8083` | 检索 / 溯源 / 异常统计 / AI 助手（只读） |
| 后台管理 | `http://<IP>:8083/backend` | 输入 `.env` 里的 `ADMIN_TOKEN` |

数据规模自检：

```bash
curl -s -X POST http://127.0.0.1:8080/api/jobs/search \
  -H 'Content-Type: application/json' -d '{"projectName":"ENGINEER_A","page":1,"pageSize":1}'
# total=1000
```

---

## 9. 日常运维

```bash
DC="docker compose -f docker-compose.yml -f docker-compose.nebula.yml"

$DC ps                      # 状态（nb-sqlite 显示 Exited(0) 是正常的）
$DC logs -f backend         # 后端日志
$DC logs -f storaged        # 图库存储日志
docker stats --no-stream    # 资源占用

$DC restart                 # 整栈重启（推荐）
$DC down                    # 停止并删除容器（数据卷保留）
$DC down -v                 # 连数据卷一起删（图库清空）
```

### 备份

```bash
# 图库（命名卷）
docker run --rm -v nebula-batch-job_nb-storage-data:/data -v "$PWD":/backup \
  alpine tar czf /backup/nebula-storage-$(date +%F).tar.gz -C /data .

# 异常记录 + CSV
tar czf jobdata-$(date +%F).tar.gz batch-job/data

# 配置
cp .env nebula.yaml ~/backup/
```

### 升级

```bash
git pull
$DC build backend frontend importer
$DC up -d
./verify.sh
```

### 重置数据

```bash
./local-up.sh --reinit     # 重建图空间 + 重新导入（会删 sqlite）
# 或者彻底重来
$DC down -v && ./local-up.sh
```

---

## 10. 故障排查

| 现象 | 原因 | 处理 |
|---|---|---|
| `build` 报 `"/data": not found` | 仓库里没有 `batch-job/data` | `mkdir -p batch-job/data` 后重试 |
| `CREATE SPACE` 报 `Host not enough!` | storaged 未注册进 meta | 跑 `bootstrap_nebula.py`（见 7.3） |
| `SHOW HOSTS` 里 storaged 一直 `OFFLINE` | 单容器重启后没重新注册 | **整栈重启** `$DC restart`，不要只重启 storaged |
| 后台 `/backend` 登录提示 503 | `.env` 没填 `ADMIN_TOKEN` | 填好 token 后 `$DC up -d backend` |
| 前端 404 / 白屏，`/backend` 也 404 | 浏览器缓存了旧 `index.html` | 强刷（Cmd/Ctrl+Shift+R）；nginx 已对 HTML 设 no-cache |
| 端口被占用 | 80/8080/8083 冲突 | 改 `.env` 的 `WEB_PORT` / `API_PORT` 后 `up -d` |
| 构建 npm/maven 超时 | 出网慢 | 配 `NPM_REGISTRY`、`HTTP_PROXY`；Maven 已默认走阿里云 |
| 拉镜像失败 `manifest unknown` | 镜像源不同步 | 换 daemon.json 里的 mirror，或 `docker pull` 单独重试 |
| SELinux 拒绝挂载 | RHEL 系默认强制 | `setenforce 0` 或给挂载加 `:z` |
| `job_error.sqlite` 无法编辑 | 容器以 root 写入 | `sudo chown -R $USER batch-job/data` |
| 图库容器反复重启 / 被 OOM | 内存不足 | 至少 4 GB；`docker stats` 观察，必要时加 swap 或升配 |
| arm64 机器 building importer 失败 | `offline_packages` 只有 x86_64 wheel | 让容器联网走 `PIP_INDEX_URL`（默认逻辑已兜底），或改 `requirements.txt` 安装 |
| 中文文件名在服务器上乱码 | 宿主机 locale 非 UTF-8 | `export LANG=C.UTF-8`；用 git clone 而非 Windows 打的 zip |
| 异常统计页为空 | 没有 job_error 数据 | 后台导入异常 CSV，或确认 sqlite 文件存在 |

排错常用：

```bash
docker logs nb-backend --tail 100
docker logs nb-storaged --tail 50
docker exec nb-metad tail -20 /logs/nebula-metad.INFO
docker inspect nb-backend --format '{{.State.Status}} {{.Config.Env}}'
```

---

## 11. 生产化建议

1. **只暴露 8083**：`8080`（API）和 `9669`（graphd）建议在 compose 里去掉端口映射，走内网访问。
2. **前面加一层 Nginx + HTTPS**：

   ```nginx
   server {
     listen 443 ssl;
     server_name nebula.example.com;
     ssl_certificate     /etc/ssl/fullchain.pem;
     ssl_certificate_key /etc/ssl/privkey.pem;
     client_max_body_size 20m;          # CSV 导入

     location / {
       proxy_pass http://127.0.0.1:8083;
       proxy_set_header Host $host;
       proxy_set_header X-Real-IP $remote_addr;
       proxy_read_timeout 300s;         # 溯源/导入可能较慢
     }
   }
   ```

3. **后台 token 定期轮换**，轮换后 `up -d backend`；不要把 token 写进浏览器书签或截图。
4. **数据库按日备份**（见 §9），图库卷和 `batch-job/data` 分开备。
5. **限制资源**（可选，写在 compose 的 backend 服务下）：

   ```yaml
   deploy:
     resources:
       limits:
         memory: 1g
   ```

6. **日志轮转**：compose 默认 json-file 会无限增长，加全局配置：

   ```yaml
   services:
     backend:
       logging:
         driver: json-file
         options: { max-size: "50m", max-file: "3" }
   ```

---

## 12. 命令速查

```bash
# 变量
DC="docker compose -f docker-compose.yml -f docker-compose.nebula.yml"
TOKEN=$(grep '^ADMIN_TOKEN=' .env | cut -d= -f2)

# 生命周期
$DC build                      # 构建三个应用镜像
$DC up -d                      # 起全部（图库 + 应用）
$DC up -d --build              # 重建并起
$DC ps                         # 状态
$DC restart                    # 整栈重启（推荐）
$DC down                       # 停容器，保数据
$DC down -v                    # 连数据卷一起删

# 初始化
$DC --profile init run --rm --entrypoint python importer scripts/bootstrap_nebula.py
$DC --profile init run --rm importer

# 调试
$DC logs -f backend
$DC exec backend sh
docker run --rm -it --network nebula-batch-job_nebula-net vesoft/nebula-console:v3.6.0 \
  -addr graphd -port 9669 -u root -p nebula

# 验证
./verify.sh
curl -s -H "X-Admin-Token: $TOKEN" http://127.0.0.1:8080/api/admin/auth/verify
```

---

## 附：与其它文档的关系

| 文档 | 内容 |
|---|---|
| 本文 | Linux 服务器 + Docker Compose 部署（首选） |
| `README-部署.md` | 原始部署包说明与历史踩坑记录 |
| `DEPLOY-LOCAL.md` | macOS 本机部署记录（含本机实测数据） |
| `后台管理使用说明.md` | `/backend` 功能与 CSV 格式 |
| `拓扑图优化说明.md` | 链路拓扑图的可读性设计与用法 |
| `样例导入文件/README.md` | 可直接导入的样例 CSV |

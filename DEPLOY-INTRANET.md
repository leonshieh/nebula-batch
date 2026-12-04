# 内网 / 离线部署指南

> 场景：目标服务器**不能访问外网**（或只能访问内网镜像仓库），需要在别的机器上把镜像和依赖全部打包，拷进去运行。
>
> 本项目的原则：**依赖全部在构建时打进镜像**（Maven / npm / pip 都在构建阶段完成），
> 内网机器只做 `docker load` + `docker compose up`，运行时不访问外网。

---

## 0. 两条路线，先选一条

| 路线 | 适用 | 内网机器要做什么 |
|---|---|---|
| **A. 导出镜像包**（本文主推） | 内网完全没有外网、也没有私有仓库 | `docker load` 一个 tar，然后起服务 |
| **B. 私有镜像仓库** | 内网有 Harbor / Nexus 之类 | 打包机 `docker push`，内网 `docker pull` 后起服务 |

路线 A 不需要内网有任何网络能力，最省事；路线 B 适合有多套环境要反复部署。

---

## 1. 架构必须先确认（最容易踩的坑）

```bash
# 内网服务器上执行
uname -m
```

- `x86_64` → 镜像平台 `linux/amd64`（绝大多数服务器）
- `aarch64` / `arm64` → `linux/arm64`（鲲鹏、飞腾、苹果 M 系列）

**打包时的平台必须和内网服务器一致**，否则 `docker run` 会报：

```
exec format error
```

如果打包机是 Mac（Apple Silicon）而服务器是 x86，必须在打包时显式指定 `--platform linux/amd64`，
Docker Desktop 会用 QEMU 模拟构建（慢，但能出 amd64 镜像）。

---

## 2. 打包机（能上网）准备

| 项 | 要求 |
|---|---|
| Docker | Engine 24+ / Docker Desktop |
| Compose | v2.20+ |
| 磁盘 | ≥ 15 GB（镜像 + 中间产物） |
| 网络 | 能拉 Docker Hub 镜像、能访问 Maven/npm/pip 源 |
| 代码 | 仓库任意目录，能 `git clone` 即可 |

```bash
git clone -b feat/admin-console-and-deploy-docs https://github.com/zhocew-coder/nebula_graph_manager.git
cd nebula_graph_manager
```

> 分支换成你实际使用的那条即可。

### 打包

```bash
chmod +x scripts/make-offline-bundle.sh load-offline.sh

# x86 服务器
./scripts/make-offline-bundle.sh --platform linux/amd64

# ARM 服务器
./scripts/make-offline-bundle.sh --platform linux/arm64

# 想在内网直接看到演示数据（4000 作业）
./scripts/make-offline-bundle.sh --platform linux/amd64 --with-demo-data

# 还想让内网机器以后能改代码重新构建
./scripts/make-offline-bundle.sh --platform linux/amd64 --with-base-images
```

产物：

```
dist/offline/nebula-offline-linux-amd64-20261203.tar.gz   （约 2.5 GB）
```

包内结构：

```
images.tar                 应用镜像 + NebulaGraph 镜像
docker-compose.yml         应用编排
docker-compose.nebula.yml  单机图库编排（连外部集群时可不用）
nebula.yaml                图库连接配置
.env.example               端口 / token / AI 配置模板
load-offline.sh            内网一键加载启动
verify.sh                  冒烟测试
backend/ frontend/ batch-job/ scripts/   源码（便于排查与重建）
*.md                       部署与使用文档
```

### 手动等价命令（不想用脚本时）

```bash
export DOCKER_DEFAULT_PLATFORM=linux/amd64
DC="docker compose -f docker-compose.yml -f docker-compose.nebula.yml"

mkdir -p batch-job/data          # 没有它构建 importer 会失败
$DC build backend frontend importer
docker pull vesoft/nebula-metad:v3.6.0
docker pull vesoft/nebula-storaged:v3.6.0
docker pull vesoft/nebula-graphd:v3.6.0
docker save -o images.tar \
  nebula-backend:1.0.0 nebula-frontend:1.0.0 nebula-importer:1.0.0 \
  vesoft/nebula-metad:v3.6.0 vesoft/nebula-storaged:v3.6.0 vesoft/nebula-graphd:v3.6.0
```

---

## 3. 传到内网

U 盘 / 内网跳板机 / scp 均可，整个 tar 一个文件：

```bash
scp dist/offline/nebula-offline-*.tar.gz user@intranet-host:/opt/
```

> 如果走 U 盘且文件系统是 FAT32，注意单文件 4GB 限制——本包约 2.5GB，通常没问题。

---

## 4. 内网机器部署

### 4.1 确认 Docker 已在（没有就离线装）

```bash
docker version && docker compose version
```

没有 Docker 时，在联网机器下载对应 deb/rpm 包一起带进去：

- Ubuntu/Debian：`containerd.io`、`docker-ce`、`docker-ce-cli`、`docker-buildx-plugin`、`docker-compose-plugin`
- RHEL/Rocky：同名 rpm，用 `dnf localinstall *.rpm` 安装

### 4.2 解压 + 一键加载启动

```bash
cd /opt
tar xzf nebula-offline-linux-amd64-*.tar.gz
cd nebula-offline-*          # 解压出来的目录
chmod +x load-offline.sh

./load-offline.sh                 # 默认导入 batch-job/data 里的 CSV
# 或者
./load-offline.sh --no-import     # 只起服务，数据从后台导入
./load-offline.sh --port 8080     # 换前端端口
```

脚本会依次：`docker load` → 生成 `.env`（含随机 `ADMIN_TOKEN`）→ 起图库 → 等存储节点 ONLINE
（必要时 `ADD HOSTS`）→ 起后端/前端 → 按需导入 CSV → 健康检查，最后打印访问地址和 token。

### 4.3 手动步骤（等价，便于排错）

```bash
docker load -i images.tar
cp .env.example .env
# 必改：ADMIN_TOKEN（留空则后台 503）
vi .env

DC="docker compose -f docker-compose.yml -f docker-compose.nebula.yml"

$DC up -d metad0 storaged0 graphd
$DC --profile init run --rm --entrypoint python importer scripts/bootstrap_nebula.py
$DC up -d
$DC --profile init run --rm importer     # 仅当 batch-job/data 里有 CSV
```

---

## 5. 连已有的 NebulaGraph 集群（不内置图库）

内网如果已经有图库：

1. 打包时**不需要** `vesoft/nebula-*` 镜像（可以省 1.6GB）
2. 内网只起应用：

```bash
vi nebula.yaml          # host 改成外部 graphd 的 IP / 域名
docker compose -f docker-compose.yml up -d
docker compose -f docker-compose.yml run --rm --profile init importer
```

3. 不需要跑 `bootstrap_nebula.py`（存储节点注册由图库管理员负责）

---

## 6. 验证

```bash
./verify.sh
```

预期 10 项全 PASS。浏览器：

| 入口 | 地址 |
|---|---|
| 主应用 | `http://<内网IP>:8083` |
| 后台管理 | `http://<内网IP>:8083/backend`（token 见 `.env`） |

导数据：**后台 → 数据导入 → 作业与链路**，直接上传调度表 `.xlsx`（列名：作业名 / 作业描述 / 系统编号 / 父作业）。

---

## 7. 内网运行时的注意事项

| 项 | 说明 |
|---|---|
| **AI 助手** | 需要外网访问模型接口。纯内网请保持 `AI_API_KEY` 为空（页面会提示未配置，其余功能正常），或改 `AI_BASE_URL` 指向内网 vLLM / 通义私有化 |
| **镜像更新** | 改代码后回打包机重新执行打包脚本，内网重新 `docker load` 即可；数据在命名卷里不受影响 |
| **端口** | 默认 8083（前端）/ 8080（API）/ 9669（graphd）。8080、9669 建议不对内网开放 |
| **数据备份** | 图库在命名卷 `nebula-batch-job_nb-*`；异常记录在 `batch-job/data/job_error.sqlite` |
| **时区** | `.env` 的 `TZ` 默认 `Asia/Shanghai` |
| **磁盘** | 镜像约 2.5GB，加上图库数据与构建缓存，建议 ≥ 20GB |

---

## 8. 常见问题

| 现象 | 原因 | 处理 |
|---|---|---|
| `exec format error` | 镜像架构与服务器不一致 | 重新用 `--platform` 打包对应架构 |
| `docker load` 后 `docker images` 没有 | 加载的是别的 tar | `docker load -i images.tar` 看输出，确认 tag |
| `up` 时仍尝试拉镜像并超时 | 镜像名/tag 与 compose 不一致 | 确认 `nebula-backend:1.0.0` 等 tag 存在；必要时 `up --pull never` |
| 后台 `/backend` 登录 503 | `.env` 没有 `ADMIN_TOKEN` | 填上后 `up -d backend` |
| `Host not enough!` | 存储节点未注册 | 跑 `bootstrap_nebula.py` |
| storaged 一直 OFFLINE | 单容器重启后没重新注册 | 整栈 `restart`，不要只重启 storaged |
| 导入 xlsx 报“只接受 CSV” | 用接口直接传了 Excel | 走后台界面（会自动转换），接口只收 CSV |
| 打包机是 Mac、服务器是 x86 | 默认构建出 arm64 镜像 | `--platform linux/amd64`（QEMU 模拟，慢） |

---

## 9. 升级流程

```bash
# 打包机
git pull
./scripts/make-offline-bundle.sh --platform linux/amd64
# 传输 → 内网
tar xzf nebula-offline-*.tar.gz && cd nebula-offline-*
./load-offline.sh --no-import      # 只更新镜像，不动数据
./verify.sh
```

图库数据、`batch-job/data`、`.env` 都在容器卷和挂载目录里，升级镜像不会丢；
如果要连图库一起重建，再执行 `./local-up.sh --reinit`。

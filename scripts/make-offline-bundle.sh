#!/usr/bin/env bash
# ============================================================================
# 在「能上网」的机器上执行：把整套系统打成离线包
#
#   ./scripts/make-offline-bundle.sh --platform linux/amd64
#   ./scripts/make-offline-bundle.sh --platform linux/arm64 --with-demo-data
#   ./scripts/make-offline-bundle.sh --platform linux/amd64 --with-base-images
#
# 产物：dist/offline/nebula-offline-<platform>-<日期>.tar.gz
#   ├── images.tar            应用镜像 + NebulaGraph 镜像（docker load 即可）
#   ├── docker-compose*.yml / nebula.yaml / .env.example / 脚本 / 源码
#   └── load-offline.sh       内网机器上一键加载启动
#
# 参数：
#   --platform <p>      目标平台，默认 linux/amd64；ARM 服务器用 linux/arm64
#   --out <dir>         产物目录，默认 dist/offline
#   --with-demo-data    打包前生成演示数据（4000 作业），内网可一键跑通再换成真实数据
#   --with-base-images  额外导出构建用基础镜像（maven/node/python/nginx/temurin），
#                       便于内网机器后续改代码重新构建，体积 +2GB 左右
# ============================================================================
set -euo pipefail

cd "$(dirname "$0")/.."

PLATFORM="${PLATFORM:-linux/amd64}"
OUT="${OUT:-dist/offline}"
WITH_DEMO=0
WITH_BASE=0

usage() { sed -n '2,24p' "$0"; exit 0; }

while [ $# -gt 0 ]; do
  case "$1" in
    --platform) PLATFORM="${2:?}"; shift 2 ;;
    --out) OUT="${2:?}"; shift 2 ;;
    --with-demo-data) WITH_DEMO=1; shift ;;
    --with-base-images) WITH_BASE=1; shift ;;
    -h|--help) usage ;;
    *) echo "未知参数: $1"; exit 2 ;;
  esac
done

case "$PLATFORM" in
  linux/amd64|linux/arm64) ;;
  *) echo "--platform 只支持 linux/amd64 或 linux/arm64"; exit 2 ;;
esac

DC=(docker compose -f docker-compose.yml -f docker-compose.nebula.yml)

echo "=============================================="
echo " 打包离线部署包"
echo " 目标平台 : $PLATFORM"
echo " 输出目录 : $OUT"
echo " 演示数据 : $([ "$WITH_DEMO" = 1 ] && echo 是 || echo 否)"
echo " 基础镜像 : $([ "$WITH_BASE" = 1 ] && echo 是 || echo 否)"
echo "=============================================="

command -v docker >/dev/null || { echo "未找到 docker"; exit 1; }
docker info >/dev/null 2>&1 || { echo "docker 守护进程未运行"; exit 1; }
docker compose version >/dev/null 2>&1 || { echo "需要 docker compose v2"; exit 1; }

# 跨架构构建需要 buildx/QEMU（Docker Desktop 默认自带；Linux 可用 tonistiigi/binfmt 开启）
if [ "$PLATFORM" != "linux/$(docker version --format '{{.Server.Arch}}' 2>/dev/null | sed 's/x86_64/amd64/;s/aarch64/arm64/')" ]; then
  echo "[提示] 当前机器架构与目标平台不同，将走 QEMU 模拟构建，速度会慢一些"
fi
export DOCKER_DEFAULT_PLATFORM="$PLATFORM"

# ---------------- 数据目录 ----------------
mkdir -p batch-job/data
if [ "$WITH_DEMO" = "1" ]; then
  if [ ! -f batch-job/data/internal_jobs/ENGINEER_A_internal_jobs.csv ]; then
    command -v python3 >/dev/null || { echo "--with-demo-data 需要 python3 生成 CSV"; exit 1; }
    echo "[1/5] 生成演示数据..."
    ( cd batch-job && python3 scripts/generate_mock_data.py && python3 scripts/generate_mock_errors.py )
  else
    echo "[1/5] 演示数据已存在，跳过生成"
  fi
else
  echo "[1/5] 不打包演示数据（内网用 /backend 导入自己的表格）"
fi

# ---------------- 构建应用镜像 ----------------
echo "[2/5] 构建应用镜像（backend / frontend / importer）..."
"${DC[@]}" build backend frontend importer

# ---------------- 拉取 NebulaGraph 镜像 ----------------
echo "[3/5] 拉取 NebulaGraph 镜像..."
docker pull "vesoft/nebula-metad:v3.6.0"
docker pull "vesoft/nebula-storaged:v3.6.0"
docker pull "vesoft/nebula-graphd:v3.6.0"
docker pull "vesoft/nebula-console:v3.6.0"

IMAGES=(
  nebula-backend:1.0.0
  nebula-frontend:1.0.0
  nebula-importer:1.0.0
  vesoft/nebula-metad:v3.6.0
  vesoft/nebula-storaged:v3.6.0
  vesoft/nebula-graphd:v3.6.0
  vesoft/nebula-console:v3.6.0
)
if [ "$WITH_BASE" = "1" ]; then
  echo "      拉取构建基础镜像..."
  docker pull maven:3.9-eclipse-temurin-17
  docker pull eclipse-temurin:17-jre-jammy
  docker pull node:18-alpine
  docker pull nginx:alpine
  docker pull python:3.10-slim
  IMAGES+=(
    maven:3.9-eclipse-temurin-17
    eclipse-temurin:17-jre-jammy
    node:18-alpine
    nginx:alpine
    python:3.10-slim
  )
fi

# ---------------- 导出镜像 ----------------
mkdir -p "$OUT"
echo "[4/5] 导出镜像到 $OUT/images.tar（约 2.5GB，可能需要几分钟）..."
docker save -o "$OUT/images.tar" "${IMAGES[@]}"

# ---------------- 打包项目文件 ----------------
echo "[5/5] 打包项目文件..."
STAMP="$(date +%Y%m%d)"
PKG="$OUT/nebula-offline-${PLATFORM//\//-}-${STAMP}.tar.gz"

EXCLUDES=(
  --exclude='.git' --exclude='node_modules' --exclude='.env'
  --exclude='.docker-cfg' --exclude='.npm-cache' --exclude='.shots' --exclude='dist'
  --exclude='backend/target' --exclude='frontend/dist'
  --exclude='__pycache__' --exclude='*.pyc'
)
# 不打演示数据时，把现成的 data 目录一起排除，避免把开发机的样例数据带进内网
[ "$WITH_DEMO" = "0" ] && EXCLUDES+=(--exclude='batch-job/data')

tar -czf "$PKG" "${EXCLUDES[@]}" \
  -C "$OUT" images.tar \
  -C "$PWD" \
  docker-compose.yml docker-compose.nebula.yml nebula.yaml .env.example \
  backend frontend batch-job scripts docs \
  local-up.sh verify.sh load-offline.sh \
  DEPLOY-INTRANET.md DEPLOY-LINUX.md 后台管理使用说明.md 拓扑图优化说明.md 样例导入文件

# 中间产物，打进去之后删掉，避免占用双份空间
rm -f "$OUT/images.tar"

SIZE=$(du -h "$PKG" | cut -f1)
echo ""
echo "=============================================="
echo " 完成：$PKG（$SIZE）"
echo ""
echo " 内网机器上执行："
echo "   tar xzf $(basename "$PKG")"
echo "   ./load-offline.sh --platform $PLATFORM"
echo "=============================================="

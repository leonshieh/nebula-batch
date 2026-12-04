#!/usr/bin/env bash
# ============================================================================
# 在「内网机器」上执行：加载离线包并启动整套系统
#
#   ./load-offline.sh                      # 默认 linux/amd64，起图库+应用，导演示数据
#   ./load-offline.sh --platform linux/arm64
#   ./load-offline.sh --no-import          # 只起服务，数据自己从 /backend 导入
#   ./load-offline.sh --port 8083 --api-port 8080
#   ./load-offline.sh --external-nebula   # 用已有的 NebulaGraph 集群（不起图库、不跑 bootstrap）
#
# 做的事：
#   1) 检查 docker / compose
#   2) docker load 镜像
#   3) 生成 .env（含随机 ADMIN_TOKEN）
#   4) 起图库，等存储节点 ONLINE（必要时 ADD HOSTS）
#   5) 按需导入 batch-job/data 里的 CSV
#   6) 健康检查，打印访问地址和后台 token
# ============================================================================
set -euo pipefail

cd "$(dirname "$0")"

PLATFORM="linux/amd64"
DO_IMPORT=1
WEB_PORT=""
API_PORT=""
EXTERNAL=0
IMAGES="images.tar"

usage() { sed -n '2,20p' "$0"; exit 0; }

while [ $# -gt 0 ]; do
  case "$1" in
    --platform) PLATFORM="${2:?}"; shift 2 ;;
    --no-import) DO_IMPORT=0; shift ;;
    --port) WEB_PORT="${2:?}"; shift 2 ;;
    --api-port) API_PORT="${2:?}"; shift 2 ;;
    --images) IMAGES="${2:?}"; shift 2 ;;
    -h|--help) usage ;;
    *) echo "未知参数: $1"; exit 2 ;;
  esac
done

if [ "$EXTERNAL" = "1" ]; then
  DC=(docker compose -f docker-compose.yml)
else
  DC=(docker compose -f docker-compose.yml -f docker-compose.nebula.yml)
fi

echo "=============================================="
echo " 内网离线部署"
echo " 平台   : $PLATFORM"
echo " 镜像包 : $IMAGES"
echo "=============================================="

command -v docker >/dev/null || { echo "未找到 docker，请先安装 Docker Engine + compose 插件"; exit 1; }
docker info >/dev/null 2>&1 || { echo "docker 守护进程未运行"; exit 1; }
docker compose version >/dev/null 2>&1 || { echo "需要 docker compose v2（docker compose version 应可用）"; exit 1; }

# ---------------- 1. 加载镜像 ----------------
if [ -f "$IMAGES" ]; then
  echo "[1/6] 加载镜像（约 2.5GB，1-3 分钟）..."
  docker load -i "$IMAGES"
else
  echo "[1/6] 未找到 $IMAGES，假定镜像已导入"
fi

REQUIRED=(nebula-backend:1.0.0 nebula-frontend:1.0.0 nebula-importer:1.0.0)
if [ "$EXTERNAL" != "1" ]; then
  REQUIRED+=(vesoft/nebula-metad:v3.6.0 vesoft/nebula-storaged:v3.6.0 vesoft/nebula-graphd:v3.6.0)
fi
for img in "${REQUIRED[@]}"; do
  docker image inspect "$img" >/dev/null 2>&1 || { echo "[错误] 缺少镜像 $img"; exit 1; }
done

# ---------------- 2. 配置 ----------------
echo "[2/6] 准备 .env ..."
if [ ! -f .env ]; then
  cp .env.example .env
  echo "[env] 已从 .env.example 生成 .env"
fi

# 生成管理员 token（不依赖 python3）
if ! grep -qE '^ADMIN_TOKEN=.+' .env; then
  if command -v openssl >/dev/null 2>&1; then
    TP=$(openssl rand -hex 16)
  else
    TP=$(head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \n' | cut -c1-32)
  fi
  if grep -q '^ADMIN_TOKEN=' .env; then
    sed -i.bak "s/^ADMIN_TOKEN=.*/ADMIN_TOKEN=$TP/" .env && rm -f .env.bak
  else
    printf '\nADMIN_TOKEN=%s\n' "$TP" >> .env
  fi
  echo "[env] 已生成后台管理 token"
fi

[ -n "$WEB_PORT" ] && sed -i.bak "s/^WEB_PORT=.*/WEB_PORT=$WEB_PORT/" .env && rm -f .env.bak
[ -n "$API_PORT" ] && sed -i.bak "s/^API_PORT=.*/API_PORT=$API_PORT/" .env && rm -f .env.bak

TOKEN=$(grep '^ADMIN_TOKEN=' .env | cut -d= -f2)
WEB_PORT_V=$(grep '^WEB_PORT=' .env | cut -d= -f2 | tr -d ' \r'); WEB_PORT_V=${WEB_PORT_V:-8083}
API_PORT_V=$(grep '^API_PORT=' .env | cut -d= -f2 | tr -d ' \r'); API_PORT_V=${API_PORT_V:-8080}

# ---------------- 3/4. 图库 ----------------
if [ "$EXTERNAL" = "1" ]; then
  echo "[3/6] 使用已有 NebulaGraph 集群（见 nebula.yaml），跳过图库启动与存储节点注册"
  echo "[4/6] 非破坏性准备图空间与 schema（已存在则跳过，不会清空数据）..."
  "${DC[@]}" --profile init run --rm -v "$PWD/batch-job/scripts:/app/scripts:ro" \
    --entrypoint python importer scripts/ensure_schema.py \
    || { echo "[错误] 图空间/schema 准备失败，检查 nebula.yaml 与图库连通性"; exit 1; }
else
  echo "[3/6] 启动 NebulaGraph ..."
  "${DC[@]}" up -d metad0 storaged0 graphd

  echo "[3/6] 等待 graphd 就绪 ..."
  for i in $(seq 1 60); do
    if docker exec nb-graphd sh -c 'curl -fsS http://graphd:19669/status >/dev/null 2>&1' 2>/dev/null; then
      echo "      graphd 已就绪"; break
    fi
    [ "$i" = "60" ] && { echo "[错误] graphd 启动超时，查看 docker logs nb-graphd"; exit 1; }
    sleep 3
  done

  echo "[4/6] 检查存储节点（必要时 ADD HOSTS）..."
  "${DC[@]}" --profile init run --rm -v "$PWD/batch-job/scripts:/app/scripts:ro" \
    --entrypoint python importer scripts/bootstrap_nebula.py \
    || { echo "[错误] 存储节点未就绪，查看 docker logs nb-storaged"; exit 1; }
fi

# ---------------- 5. 起应用 ----------------
echo "[5/6] 启动后端 / 前端 ..."
"${DC[@]}" up -d sqlite backend frontend

for i in $(seq 1 60); do
  if curl -fsS "http://127.0.0.1:$API_PORT_V/api/health" 2>/dev/null | grep -q '"healthy"'; then
    echo "      后端已就绪"; break
  fi
  [ "$i" = "60" ] && { echo "[错误] 后端启动超时：docker logs nb-backend --tail 100"; exit 1; }
  sleep 3
done

# ---------------- 6. 导入数据 ----------------
if [ "$DO_IMPORT" = "1" ] && [ -d batch-job/data/internal_jobs ]; then
  echo "[6/6] 导入图数据（batch-job/data 下的 CSV，约 3-8 分钟）..."
  "${DC[@]}" --profile init run --rm importer
else
  echo "[6/6] 跳过图数据导入（没有 CSV 或指定了 --no-import）"
fi

# ---------------- 完成 ----------------
echo ""
echo "=============================================="
echo " 部署完成"
echo ""
echo " 主应用 : http://<本机IP>:$WEB_PORT_V"
echo " 后台   : http://<本机IP>:$WEB_PORT_V/backend"
echo " Token  : $TOKEN"
echo ""
echo " 下一步："
echo "   - 有自有调度表：后台 → 数据导入 → 上传 xlsx"
echo "   - 冒烟测试    ：./verify.sh"
echo "   - 看日志      ：docker compose -f docker-compose.yml -f docker-compose.nebula.yml logs -f backend"
echo "=============================================="

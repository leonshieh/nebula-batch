#!/usr/bin/env bash
# ============================================================================
# 本机一键部署（含 NebulaGraph 图库）
#
#   ./local-up.sh              # 首次或日常启动（数据已存在则跳过导入）
#   ./local-up.sh --reinit     # 强制重建图空间并重新导入 mock 数据
#   ./local-up.sh --skip-build # 不重建镜像，只起容器
#
# 做四件事：
#   1) 检查环境、生成 .env、按需生成 mock CSV
#   2) 起 NebulaGraph（metad / storaged / graphd）+ 后端 + 前端 + sqlite 初始化
#   3) 等存储节点 ONLINE（必要时 ADD HOSTS）
#   4) 按需跑 importer，最后做一次健康检查
# ============================================================================
set -euo pipefail

cd "$(dirname "$0")"

REINIT=0
SKIP_BUILD=0
for arg in "$@"; do
  case "$arg" in
    --reinit) REINIT=1 ;;
    --skip-build) SKIP_BUILD=1 ;;
    -h|--help) sed -n '2,16p' "$0"; exit 0 ;;
    *) echo "unknown arg: $arg"; exit 2 ;;
  esac
done

COMPOSE=(docker compose -f docker-compose.yml -f docker-compose.nebula.yml)

# Docker Desktop / 只读家目录环境下 buildx 无法写 ~/.docker，回落到项目内目录
DOCKER_CFG="${DOCKER_CONFIG:-$HOME/.docker}"
if ! ( mkdir -p "$DOCKER_CFG" 2>/dev/null && : > "$DOCKER_CFG/.wtest" 2>/dev/null ); then
  export DOCKER_CONFIG="$PWD/.docker-cfg"
  mkdir -p "$DOCKER_CONFIG"
  echo "[env] ~/.docker 不可写，改用 DOCKER_CONFIG=$DOCKER_CONFIG"
fi
rm -f "${DOCKER_CFG}/.wtest" 2>/dev/null || true

command -v docker >/dev/null 2>&1 || { echo "未找到 docker"; exit 1; }
docker info >/dev/null 2>&1 || { echo "docker 守护进程未启动"; exit 1; }
command -v python3 >/dev/null 2>&1 || { echo "需要 python3（用于生成 mock CSV）"; exit 1; }

[ -f .env ] || { cp .env.example .env; echo "[env] 已从 .env.example 生成 .env"; }
# 本机部署时前端映射到 8083，避免占用 80
python3 - <<'PY'
import pathlib, re
p = pathlib.Path('.env')
t = p.read_text()
if 'WEB_PORT=80' in t:
    p.write_text(t.replace('WEB_PORT=80', 'WEB_PORT=8083', 1))
    print('[env] WEB_PORT 80 -> 8083')
PY

API_PORT=$(grep -E '^API_PORT=' .env | cut -d= -f2 | tr -d ' \r'); API_PORT=${API_PORT:-8080}

# 后台管理 token：没有就生成一个（32 位十六进制），并回写到 .env
if ! grep -qE '^ADMIN_TOKEN=.+' .env; then
  ADMIN_TP=$(python3 -c 'import secrets; print(secrets.token_hex(16))')
  if grep -q '^ADMIN_TOKEN=' .env; then
    python3 - "$ADMIN_TP" <<'PYEOF'
import pathlib, re, sys
p = pathlib.Path('.env')
p.write_text(re.sub(r'^ADMIN_TOKEN=.*$', 'ADMIN_TOKEN=' + sys.argv[1], p.read_text(), flags=re.M))
PYEOF
  else
    printf '\n# 后台管理（/backend）管理员 token\nADMIN_TOKEN=%s\n' "$ADMIN_TP" >> .env
  fi
  echo "[env] 已生成后台管理 token（见 .env 的 ADMIN_TOKEN）"
fi

# ---------------- mock 数据 ----------------
if [ ! -f batch-job/data/internal_jobs/ENGINEER_A_internal_jobs.csv ] || [ "$REINIT" = "1" ]; then
  echo "[1/5] 生成 mock 数据（4000 作业 / 1 万文件关系）..."
  ( cd batch-job && python3 scripts/generate_mock_data.py )
else
  echo "[1/5] mock 数据已存在，跳过生成"
fi

if [ ! -f batch-job/data/error_records/error_solutions.csv ]; then
  echo "[1/5] 生成异常处理样例数据..."
  ( cd batch-job && python3 scripts/generate_mock_errors.py )
fi

# ---------------- 启动 ----------------
# --reinit 时强制重跑一次性初始化容器（sqlite），否则 compose 不会重启已退出的服务
if [ "$REINIT" = "1" ]; then
  "${COMPOSE[@]}" rm -sf sqlite >/dev/null 2>&1 || true
  # 删掉本地库，让 sqlite 服务按 error_solutions.csv 重新种一次
  rm -f batch-job/data/job_error.sqlite
fi

if [ "$SKIP_BUILD" = "1" ]; then
  echo "[2/5] 启动容器（不重建镜像）..."
  "${COMPOSE[@]}" up -d
else
  echo "[2/5] 构建并启动（首次 5-15 分钟）..."
  "${COMPOSE[@]}" up -d --build
fi

# ---------------- 等图库 ----------------
echo "[3/5] 等待 NebulaGraph 存储节点 ONLINE ..."
"${COMPOSE[@]}" --profile init run --rm --entrypoint python importer scripts/bootstrap_nebula.py \
  || { echo "[error] 图库未就绪，查看日志: docker logs nb-storaged"; exit 1; }

# ---------------- 数据导入 ----------------
NEED_INIT=$REINIT
if [ "$NEED_INIT" = "0" ]; then
  NODES=$(curl -fsS -X POST "http://127.0.0.1:$API_PORT/api/subsystem/topology/graph" \
    -H 'Content-Type: application/json' -d '{"projectName":"ENGINEER_A"}' 2>/dev/null \
    | grep -o '"id"' | wc -l | tr -d ' ')
  [ "${NODES:-0}" -gt 0 ] || NEED_INIT=1
fi

if [ "$NEED_INIT" = "1" ]; then
  echo "[4/5] 导入图数据（约 3-6 分钟）..."
  "${COMPOSE[@]}" --profile init run --rm importer
else
  echo "[4/5] 图数据已存在，跳过导入（--reinit 可强制重来）"
fi

# ---------------- 健康检查 ----------------
echo "[5/5] 健康检查 ..."
for i in $(seq 1 24); do
  if curl -fsS "http://127.0.0.1:$API_PORT/api/health" 2>/dev/null | grep -q '"healthy"'; then
    echo "[ok] 后端健康"
    break
  fi
  [ "$i" = "24" ] && { echo "[error] 后端未就绪: docker logs nb-backend --tail 80"; exit 1; }
  sleep 5
done

echo ""
echo "  前端   : http://localhost:8083"
echo "  后端   : http://localhost:$API_PORT/api/health"
echo "  图库   : 容器 nb-graphd:9669（宿主 localhost:9669）"
echo "  冒烟   : ./verify.sh"

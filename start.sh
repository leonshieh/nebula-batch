#!/usr/bin/env bash
# One-click launcher for the Nebula batch-job stack (Linux / macOS)
set -euo pipefail

cd "$(dirname "$0")"

# Docker buildx writes builder state under $DOCKER_CONFIG (~/.docker by default).
# If that dir is read-only (e.g. /home mounted ro), fall back to a writable
# project-local dir, otherwise `docker compose build` fails with
# "failed to update builder last activity time: ... read-only file system".
DOCKER_CFG="${DOCKER_CONFIG:-$HOME/.docker}"
if ! ( mkdir -p "$DOCKER_CFG" 2>/dev/null && : > "$DOCKER_CFG/.wtest" 2>/dev/null ); then
  export DOCKER_CONFIG="$PWD/.docker-cfg"
  mkdir -p "$DOCKER_CONFIG"
  echo "[env] ~/.docker not writable, using DOCKER_CONFIG=$DOCKER_CONFIG"
fi
rm -f "$DOCKER_CFG/.wtest" 2>/dev/null || true

REINIT=0
SKIP_BUILD=0
for arg in "$@"; do
  case "$arg" in
    --reinit) REINIT=1 ;;
    --skip-build) SKIP_BUILD=1 ;;
    *) echo "unknown arg: $arg"; exit 2 ;;
  esac
done

echo "=============================================="
echo " Nebula batch-job manager - launcher"
echo "=============================================="

command -v docker >/dev/null 2>&1 || { echo "docker not found"; exit 1; }
docker info >/dev/null 2>&1 || { echo "docker daemon not running"; exit 1; }

if docker compose version >/dev/null 2>&1; then
  COMPOSE="docker compose"
elif command -v docker-compose >/dev/null 2>&1; then
  COMPOSE="docker-compose"
else
  echo "docker compose not found"; exit 1
fi

[ -f .env ] || { cp .env.example .env; echo "[env] created .env"; }

API_PORT=$(grep -E '^API_PORT=' .env | cut -d= -f2 | tr -d ' \r')
WEB_PORT=$(grep -E '^WEB_PORT=' .env | cut -d= -f2 | tr -d ' \r')
API_PORT=${API_PORT:-8080}
WEB_PORT=${WEB_PORT:-80}

if [ "$SKIP_BUILD" = "1" ]; then
  echo "[1/4] starting containers (no rebuild)..."
  $COMPOSE up -d
else
  echo "[1/4] building images (first run 5-15 min)..."
  $COMPOSE up -d --build
fi

echo "[2/4] waiting for backend health on :$API_PORT ..."
HEALTHY=0
for i in $(seq 1 72); do
  if curl -fsS "http://127.0.0.1:$API_PORT/api/health" 2>/dev/null | grep -q '"healthy"'; then
    HEALTHY=1; break
  fi
  sleep 5
done
[ "$HEALTHY" = "1" ] || { echo "[error] backend unhealthy, run: $COMPOSE logs --tail 100 backend"; exit 1; }
echo "[ok] backend healthy"

NEED_INIT=$REINIT
if [ "$NEED_INIT" = "0" ]; then
  NODES=$(curl -fsS -X POST "http://127.0.0.1:$API_PORT/api/subsystem/topology/graph" \
    -H 'Content-Type: application/json' -d '{"projectName":"ENGINEER_A"}' 2>/dev/null \
    | grep -o '"id"' | wc -l || echo 0)
  [ "$NODES" -gt 0 ] || NEED_INIT=1
fi

if [ "$NEED_INIT" = "1" ]; then
  echo "[3/4] building importer image..."
  $COMPOSE --profile init build importer
  echo "[3/4] importing mock data (3-6 min)..."
  $COMPOSE --profile init run --rm importer
else
  echo "[3/4] data present, skip import (use --reinit to force)"
fi

if [ "$WEB_PORT" = "80" ]; then URL="http://localhost"; else URL="http://localhost:$WEB_PORT"; fi
echo "[4/4] done."
echo ""
echo "  Frontend : $URL"
echo "  Backend  : http://localhost:$API_PORT/api/health"
echo "  Graphd   : 外部 NebulaGraph 集群（见 nebula.yaml）"

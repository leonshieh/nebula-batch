#!/usr/bin/env bash
# Stop the stack. Use --purge to also delete graph data volumes.
set -euo pipefail

cd "$(dirname "$0")"

PURGE=0
for arg in "$@"; do
  case "$arg" in
    --purge) PURGE=1 ;;
    *) echo "unknown arg: $arg"; exit 2 ;;
  esac
done

if docker compose version >/dev/null 2>&1; then
  COMPOSE="docker compose"
else
  COMPOSE="docker-compose"
fi

if [ "$PURGE" = "1" ]; then
  echo "[stop] removing containers and volumes (graph data will be lost)..."
  $COMPOSE down -v --remove-orphans
else
  echo "[stop] stopping containers (data kept)..."
  $COMPOSE down --remove-orphans
fi
echo "[ok] stopped"

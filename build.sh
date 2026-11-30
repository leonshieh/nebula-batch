#!/usr/bin/env bash
# Wrapper around `docker compose` that guarantees a WRITABLE DOCKER_CONFIG.
#
# Why: docker buildx stores builder state under $DOCKER_CONFIG (~/.docker).
# On hosts where /home is mounted read-only, `docker compose build` fails with:
#   failed to update builder last activity time: ... read-only file system
# This wrapper auto-falls back to a project-local .docker-cfg.
#
# Usage:
#   ./build.sh build              # docker compose build
#   ./build.sh build --no-cache   # force clean rebuild
#   ./build.sh up -d              # docker compose up -d
#   ./build.sh ps                 # any docker compose subcommand
set -euo pipefail
cd "$(dirname "$0")"

DOCKER_CFG="${DOCKER_CONFIG:-$HOME/.docker}"
if ! ( mkdir -p "$DOCKER_CFG" 2>/dev/null && : > "$DOCKER_CFG/.wtest" 2>/dev/null ); then
  export DOCKER_CONFIG="$PWD/.docker-cfg"
  mkdir -p "$DOCKER_CONFIG"
  echo "[env] ~/.docker not writable, using DOCKER_CONFIG=$DOCKER_CONFIG"
fi
rm -f "$DOCKER_CFG/.wtest" 2>/dev/null || true

exec docker compose "$@"

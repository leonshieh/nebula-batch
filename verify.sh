#!/usr/bin/env bash
# Smoke test for the deployed stack.
set -uo pipefail

cd "$(dirname "$0")"
API_PORT=$(grep -E '^API_PORT=' .env 2>/dev/null | cut -d= -f2 | tr -d ' \r')
API_PORT=${API_PORT:-8080}
BASE="http://127.0.0.1:$API_PORT"
FAILED=0

pass() { echo "  [PASS] $1  $2"; }
fail() { echo "  [FAIL] $1  $2"; FAILED=$((FAILED+1)); }

echo ""
echo "=== Smoke test against $BASE ==="

if curl -fsS "$BASE/api/health" | grep -q '"healthy"'; then
  pass "GET /api/health" ""
else
  fail "GET /api/health" "service unreachable"
  echo "backend not reachable, abort"; exit 1
fi

GRAPH=$(curl -fsS -X POST "$BASE/api/subsystem/topology/graph" -H 'Content-Type: application/json' -d '{"projectName":"ENGINEER_A"}')
NODES=$(echo "$GRAPH" | grep -o '"id"' | wc -l | tr -d ' ')
if [ "$NODES" -gt 0 ]; then pass "POST /api/subsystem/topology/graph" "nodes=$NODES"; else fail "POST /api/subsystem/topology/graph" "nodes=0"; fi

SEARCH=$(curl -fsS -X POST "$BASE/api/jobs/search" -H 'Content-Type: application/json' -d '{"projectName":"ENGINEER_A","page":1,"pageSize":5}')
TOTAL=$(echo "$SEARCH" | grep -o '"total":[0-9]*' | head -1 | cut -d: -f2)
JOB=$(echo "$SEARCH" | grep -o '"jobName":"[^"]*"' | head -1 | cut -d'"' -f4)
if [ -n "${TOTAL:-}" ] && [ "$TOTAL" -gt 0 ]; then pass "POST /api/jobs/search" "total=$TOTAL first=$JOB"; else fail "POST /api/jobs/search" "total=0"; fi

if [ -n "${JOB:-}" ]; then
  TRACE=$(curl -fsS -X POST "$BASE/api/jobs/trace" -H 'Content-Type: application/json' \
    -d "{\"jobName\":\"$JOB\",\"projectName\":\"ENGINEER_A\",\"upstreamMaxLength\":3,\"downstreamMaxLength\":3}")
  if echo "$TRACE" | grep -q '"targetJob"'; then pass "POST /api/jobs/trace" "$JOB"; else fail "POST /api/jobs/trace" "no targetJob"; fi

  TOPO=$(curl -fsS -X POST "$BASE/api/jobs/topology/graph" -H 'Content-Type: application/json' \
    -d "{\"jobName\":\"$JOB\",\"projectName\":\"ENGINEER_A\",\"upstreamMaxLength\":3,\"downstreamMaxLength\":3}")
  TN=$(echo "$TOPO" | grep -o '"id"' | wc -l | tr -d ' ')
  if [ "$TN" -gt 0 ]; then pass "POST /api/jobs/topology/graph" "nodes=$TN"; else fail "POST /api/jobs/topology/graph" "nodes=0"; fi
fi

FILES=$(curl -fsS -X POST "$BASE/api/files/search" -H 'Content-Type: application/json' -d '{"page":1,"pageSize":5}')
FTOTAL=$(echo "$FILES" | grep -o '"total":[0-9]*' | head -1 | cut -d: -f2)
if [ -n "${FTOTAL:-}" ] && [ "$FTOTAL" -gt 0 ]; then pass "POST /api/files/search" "total=$FTOTAL"; else fail "POST /api/files/search" "total=0"; fi

HTTP=$(curl -s -o /dev/null -w '%{http_code}' -X POST "$BASE/api/files/export/csv" -H 'Content-Type: application/json' -d '{"fileName":""}')
if [ "$HTTP" = "200" ]; then pass "POST /api/files/export/csv" "http=200"; else fail "POST /api/files/export/csv" "http=$HTTP"; fi

# ---------------- 后台管理鉴权 ----------------
TOKEN=$(grep -E '^ADMIN_TOKEN=' .env 2>/dev/null | cut -d= -f2 | tr -d ' \r')
if [ -n "${TOKEN:-}" ]; then
  CODE=$(curl -s -o /dev/null -w '%{http_code}' -H "X-Admin-Token: $TOKEN" "$BASE/api/admin/auth/verify")
  if [ "$CODE" = "200" ]; then pass "GET /api/admin/auth/verify (带 token)" "http=200"; else fail "GET /api/admin/auth/verify (带 token)" "http=$CODE"; fi

  CODE=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/api/admin/auth/verify")
  if [ "$CODE" = "401" ]; then pass "GET /api/admin/auth/verify (无 token)" "http=401"; else fail "GET /api/admin/auth/verify (无 token)" "expect 401, got $CODE"; fi

  CODE=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/api/maintenance/schema")
  if [ "$CODE" = "401" ]; then pass "GET /api/maintenance/schema (无 token)" "http=401"; else fail "GET /api/maintenance/schema (无 token)" "expect 401, got $CODE"; fi
else
  echo "  [SKIP] 后台鉴权（.env 里没有 ADMIN_TOKEN）"
fi

echo ""
if [ "$FAILED" -gt 0 ]; then echo "=== $FAILED check(s) failed ==="; exit 1; fi
echo "=== all checks passed ==="

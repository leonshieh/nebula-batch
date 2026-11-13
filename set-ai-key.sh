#!/usr/bin/env bash
# ============================================================================
# 把 DeepSeek（或任意 OpenAI 兼容服务）的 API Key 写入 .env 并重启后端，然后自检。
#
#   用法:  ./set-ai-key.sh sk-你的key
#          ./set-ai-key.sh sk-你的key deepseek-chat https://api.deepseek.com
#
# 参数默认从 .env 里已有的 AI_MODEL / AI_BASE_URL 取，只换 Key。
# ============================================================================
set -euo pipefail
cd "$(dirname "$0")"

KEY="${1:-}"
if [ -z "$KEY" ]; then
  echo "用法: $0 sk-你的key [model] [base_url]"
  echo "  例: $0 sk-abc123"
  exit 2
fi

[ -f .env ] || { echo "找不到 .env，先执行: cp .env.example .env"; exit 1; }

case "$KEY" in
  sk-*) ;;
  *) echo "[提醒] 这个 key 不以 sk- 开头，DeepSeek 的 key 一般是 sk- 开头，确认没贴错。"; ;;
esac

# 用 python 改写，避免 sed 在含 / & | 的 key 上出问题；其余行原样保留
python3 - "$KEY" "${2:-}" "${3:-}" <<'PY'
import sys, re, pathlib

key, model, base = sys.argv[1], sys.argv[2], sys.argv[3]
path = pathlib.Path('.env')
text = path.read_text(encoding='utf-8')

def set_var(text, name, value):
    if value == '':
        return text
    pat = re.compile(r'^%s=.*$' % re.escape(name), re.M)
    if pat.search(text):
        return pat.sub('%s=%s' % (name, value), text)
    return text.rstrip('\n') + '\n%s=%s\n' % (name, value)

text = set_var(text, 'AI_API_KEY', key)
text = set_var(text, 'AI_MODEL', model)
text = set_var(text, 'AI_BASE_URL', base)
# 确保 AI 是开着的
text = re.sub(r'^AI_ENABLED=.*$', 'AI_ENABLED=true', text, flags=re.M)
path.write_text(text, encoding='utf-8')
print('[1/3] 已写入 .env')
PY

echo "[2/3] 重启后端（不重建镜像）..."
docker compose up -d backend >/dev/null 2>&1

echo -n "      等待后端健康"
for _ in $(seq 1 40); do
  if curl -fsS http://127.0.0.1:8080/api/health >/dev/null 2>&1; then
    echo " ... OK"; break
  fi
  echo -n "."; sleep 2
done

echo "[3/3] 自检:"
STATUS=$(curl -s http://127.0.0.1:8080/api/ai/status)
echo "      status = $STATUS"

echo -n "      真实调用模型: "
BODY=$(curl -s -w '\n%{http_code}' -X POST http://127.0.0.1:8080/api/ai/chat \
  -H 'Content-Type: application/json' \
  -d '{"message":"只回复四个字：连接成功","history":[]}')
CODE=$(printf '%s' "$BODY" | tail -1)
RESP=$(printf '%s' "$BODY" | sed '$d')

if [ "$CODE" = "200" ]; then
  echo "HTTP 200"
  printf '%s' "$RESP" | python3 -c 'import json,sys; d=json.load(sys.stdin); print("      模型回复:", (d.get("reply") or "").strip().splitlines()[0][:80])' 2>/dev/null || true
  echo
  echo "搞定，刷新 http://localhost 打开「AI 助手」页签即可。"
else
  echo "HTTP $CODE"
  printf '%s\n' "$RESP" | head -c 400; echo
  echo
  echo "常见原因：key 无效/已过期（401）、余额不足（402）、模型名不对（404/400）。"
  echo "排查: docker compose logs --tail 50 backend"
  exit 1
fi

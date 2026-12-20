#!/usr/bin/env bash
set -euo pipefail
origin=https://example.pages.dev
name=demo-test-$(openssl rand -hex 8)
work=$(mktemp -d)
cleanup() {
  rm -rf -- "$work"
  docker rm -fv "$name" >/dev/null 2>&1 || true
}
trap cleanup EXIT
mkdir "$work/public"
cp pages*.mjs "$work/"
node --check public/lab.js
cp public/demo.js public/lab.js "$work/public/"
(cd "$work" && API_ORIGIN=https://demo.onrender.com node pages.mjs && node pages-test.mjs)
image=gratis-hosted
docker build -t "$image" .
docker run -d --name "$name" --memory=512m --memory-swap=512m -p 127.0.0.1::10001 \
  -e PORT=10001 -e PAGES_ORIGIN="$origin" "$image"
base=http://$(docker port "$name" 10001/tcp)
for i in {1..90}; do
  if curl -fs --max-time 2 "$base/healthz" | grep -q '"ok":true'; then break; fi
  sleep 1
done
curl -fsS "$base/healthz" | grep -q '"ok":true'
curl -fsSi -H "Origin: $origin" "$base/demo" | python3 -c '
import json,sys
headers, body = sys.stdin.buffer.read().decode().split("\r\n\r\n",1)
assert "access-control-allow-origin: https://example.pages.dev" in headers.lower()
result=json.loads(body)["result"]
assert "INCR demo" in result and result.endswith("42")'
status() { curl -sS -o /dev/null -w '%{http_code}' "$@"; }
test "$(status "$base/demo" -H 'Origin: https://evil.example')" = 403
test "$(status "$base/demo" -X POST -H "Origin: $origin")" = 405
test "$(status "$base/demo")" = 403
for route in api/books api/accounts api/mesh/reset mcp h2-console; do
  test "$(status "$base/$route" -H "Origin: $origin")" = 403
done
docker exec "$name" grep -q '0100007F:18EB ' /proc/net/tcp /proc/net/tcp6
docker stats --no-stream --format '{{.MemUsage}}' "$name"
python3 play-test.py "$base" "$origin"

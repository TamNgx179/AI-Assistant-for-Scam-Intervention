#!/usr/bin/env bash
# Smoke check of a deployed stack through Caddy (P20). Exit 0 only when every check passes.
#
#   deploy/scripts/smoke.sh https://13-250-1-2.sslip.io
#   deploy/scripts/smoke.sh https://localhost:18443 --insecure   # local run (Caddy internal CA)
#
# Checks: API answers through Caddy, review web is served, /actuator is 404, HTTP redirects to
# HTTPS (public names only), and internal ports are closed from outside.
set -uo pipefail

BASE="${1:?usage: smoke.sh <https://host[:port]> [--insecure]}"
BASE="${BASE%/}"
CURL=(curl -sS --max-time 10)
[ "${2:-}" = "--insecure" ] && CURL+=(-k)
HOST="$(printf '%s' "$BASE" | sed -E 's#^https?://##; s#[:/].*$##')"
FAILED=0

check() { # name expected actual
  if [ "$2" = "$3" ]; then printf 'ok    %-34s %s\n' "$1" "$3"; else printf 'FAIL  %-34s expected %s, got %s\n' "$1" "$2" "$3"; FAILED=1; fi
}
status() { local code; code="$("${CURL[@]}" -o /dev/null -w '%{http_code}' "$@" 2>/dev/null)"; echo "${code:-000}"; }

check "GET /v1/features" 200 "$(status "$BASE/v1/features")"
features="$("${CURL[@]}" "$BASE/v1/features" 2>/dev/null || true)"
case "$features" in *'"ASSISTANT"'*) check "features list" yes yes ;; *) check "features list" yes no ;; esac
check "GET / (review web)" 200 "$(status "$BASE/")"
case "$("${CURL[@]}" "$BASE/" 2>/dev/null)" in *'id="root"'*) check "review web html" yes yes ;; *) check "review web html" yes no ;; esac
check "GET /transfers (SPA fallback)" 200 "$(status "$BASE/transfers")"
check "GET /actuator/health" 404 "$(status "$BASE/actuator/health")"
check "GET /v1/me without token" 401 "$(status "$BASE/v1/me")"

if [ "${2:-}" != "--insecure" ]; then
  check "HTTP redirects to HTTPS" 308 "$(status "http://$HOST/v1/features")"
  for port in 5432 6379 5672 15672 8080 8081 8091 50051; do
    if timeout 4 bash -c "exec 3<>/dev/tcp/$HOST/$port" 2>/dev/null; then
      check "port $port closed from outside" closed open
    else
      check "port $port closed from outside" closed closed
    fi
  done
fi

[ "$FAILED" = 0 ] && echo "smoke: all checks passed" || echo "smoke: FAILED"
exit "$FAILED"

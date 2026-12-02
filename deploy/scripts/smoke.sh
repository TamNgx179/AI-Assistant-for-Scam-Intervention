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
# Android download (P23). SMOKE_REQUIRE_APK=1 (set by CD after a publish) makes a missing
# release a failure; otherwise "no release yet" is allowed.
check "GET /app redirects to /app/" 308 "$(status "$BASE/app")"
check "GET /app/ (download page)" 200 "$(status "$BASE/app/")"
case "$("${CURL[@]}" "$BASE/app/" 2>/dev/null)" in *'Tải cho Android'*) check "download page html" yes yes ;; *) check "download page html" yes no ;; esac
check "GET /app/missing.apk" 404 "$(status "$BASE/app/secure-shark-0.0.0-0.apk")"
check "GET /app/current.env (private)" 404 "$(status "$BASE/app/current.env")"
latest_status="$(status "$BASE/app/latest.json")"
if [ "$latest_status" = 200 ]; then
  latest="$("${CURL[@]}" "$BASE/app/latest.json" 2>/dev/null)"
  cache="$("${CURL[@]}" -o /dev/null -D - "$BASE/app/latest.json" 2>/dev/null | tr -d '\r' | sed -n 's/^[Cc]ache-[Cc]ontrol: *//p' | head -n1)"
  check "latest.json Cache-Control" no-cache "$cache"
  apk_url="$(printf '%s' "$latest" | sed -n 's/.*"apkUrl": *"\([^"]*\)".*/\1/p' | head -n1)"
  want_sha="$(printf '%s' "$latest" | sed -n 's/.*"sha256": *"\([0-9a-f]*\)".*/\1/p' | head -n1)"
  case "$apk_url" in "$BASE"/app/secure-shark-*.apk) check "latest.json apkUrl on this host" yes yes ;; *) check "latest.json apkUrl on this host" yes "no ($apk_url)" ;; esac
  apk_file="$(mktemp)"
  apk_type="$("${CURL[@]}" --max-time 120 -o "$apk_file" -w '%{content_type}' "$apk_url" 2>/dev/null)"
  check "APK Content-Type" application/vnd.android.package-archive "$apk_type"
  check "APK SHA-256 matches latest.json" "$want_sha" "$(sha256sum "$apk_file" | cut -d' ' -f1)"
  rm -f "$apk_file"
elif [ "${SMOKE_REQUIRE_APK:-0}" = 1 ]; then
  check "GET /app/latest.json" 200 "$latest_status"
else
  printf 'skip  %-34s %s\n' "GET /app/latest.json" "no release published yet ($latest_status)"
fi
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

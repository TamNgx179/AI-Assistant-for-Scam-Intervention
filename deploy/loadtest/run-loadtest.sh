#!/usr/bin/env bash
# P22 load test (docs/spec.md AC-22, docs/load-test.md), run from a machine with SSH access to the
# server and k6 installed:
#
#   bash deploy/loadtest/run-loadtest.sh ubuntu@18.136.182.249 -i ~/.ssh/secure-shark.pem --k6 /path/to/k6 \
#        --users 200 --ramp 2m --steady 3m --out results/users-200
#
# 1. registers lt-template@loadtest.invalid through the API (random password and PIN, never written
#    to disk) and seeds lt0001..lt1000 from it (seed.sql)
# 2. applies compose.loadtest.yaml to api and caddy (raised per-IP login limit, Tomcat access log,
#    Caddy 128 MB)
# 3. samples docker stats on the server, runs ac22.js, copies the access log and computes server-side
#    latency for the steady window (latency.py)
# 4. ALWAYS (also on failure or Ctrl-C): restores api and caddy without the override, deletes every
#    load-test row (cleanup.sql), checks restart/OOM counts and runs smoke.
set -euo pipefail

TARGET="" KEY="" K6="k6" OUT="loadtest-results" USERS=1000 RAMP=2m STEADY=5m
while [ $# -gt 0 ]; do
  case "$1" in
    -i) KEY="$2"; shift ;;
    --k6) K6="$2"; shift ;;
    --out) OUT="$2"; shift ;;
    --users) USERS="$2"; shift ;;
    --ramp) RAMP="$2"; shift ;;
    --steady) STEADY="$2"; shift ;;
    *) TARGET="$1" ;;
  esac
  shift
done
[ -n "$TARGET" ] || { echo "usage: run-loadtest.sh <user@host> [-i key] [--k6 path] [--users n] [--ramp 2m] [--steady 3m] [--out dir]" >&2; exit 2; }
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"
SSH=(ssh -o StrictHostKeyChecking=accept-new)
[ -n "$KEY" ] && SSH+=(-i "$KEY")
SCP=(scp -q -o StrictHostKeyChecking=accept-new)
[ -n "$KEY" ] && SCP+=(-i "$KEY")
remote() { "${SSH[@]}" "$TARGET" "$@"; }
BASE_COMPOSE='docker compose -f compose.yaml --env-file .env.prod'
LT_COMPOSE='docker compose -f compose.yaml -f loadtest/compose.loadtest.yaml --env-file .env.prod'
PSQL='sh -c "psql -U \"\$POSTGRES_USER\" -d \"\$POSTGRES_DB\" -v ON_ERROR_STOP=1"'
step() { printf '\n==> %s\n' "$*"; }
seconds() { case "$1" in *m) echo $(( ${1%m} * 60 ));; *s) echo "${1%s}";; *) echo "$1";; esac; }

SITE_HOST="$(remote "grep -E '^SITE_HOST=' ~/secure-shark/.env.prod | cut -d= -f2-" | tr -d '\r')"
BASE="https://$SITE_HOST"
echo "target $BASE, revision $(remote 'cat ~/secure-shark/BUNDLE_ID' | cut -c1-12), users $USERS, ramp $RAMP, steady $STEADY" | tee "$OUT/run-info.txt"
OOM_BEFORE="$(remote "sudo dmesg | grep -ci 'killed process'" || true)"

finish() {
  set +e
  step "Restoring api and caddy without the load-test override"
  remote "cd ~/secure-shark && pkill -f '[s]ecure-shark-loadtest-stats'; $BASE_COMPOSE up -d --no-deps --force-recreate --wait --wait-timeout 300 api caddy" >/dev/null
  # The override must be gone: say so loudly instead of leaving raised limits on the server.
  if [ "$(remote "docker inspect -f '{{.Config.Env}}' secure-shark-api-1 | grep -c SPRING_APPLICATION_JSON")" != 0 ]; then
    echo "WARNING: the api still runs with the load-test override; run: $BASE_COMPOSE up -d --no-deps --force-recreate api caddy" >&2
  fi
  step "Deleting the load-test users and their data"
  remote "cd ~/secure-shark && $BASE_COMPOSE exec -T postgres $PSQL < loadtest/cleanup.sql" | tee "$OUT/cleanup.txt"
  step "Restarts and OOM kills"
  remote "for c in \$(docker ps --format '{{.Names}}' | grep secure-shark); do docker inspect -f '{{.Name}} restarts={{.RestartCount}} oom={{.State.OOMKilled}}' \$c; done; echo kernel oom kills before $OOM_BEFORE, now \$(sudo dmesg | grep -ci 'killed process'); cat ~/secure-shark/loadtest/stats.log 2>/dev/null" > "$OUT/server-after.txt"
  head -9 "$OUT/server-after.txt"
  step "Smoke"
  bash "$ROOT/deploy/scripts/smoke.sh" "$BASE" | tee "$OUT/smoke-after.txt" | tail -1
}

step "Copying the load-test files"
remote "mkdir -p ~/secure-shark/loadtest && rm -f ~/secure-shark/loadtest/stats.log"
"${SCP[@]}" "$HERE/seed.sql" "$HERE/cleanup.sql" "$HERE/compose.loadtest.yaml" "$TARGET:secure-shark/loadtest/"
remote "sed -i 's/\r\$//' ~/secure-shark/loadtest/*"
trap finish EXIT

step "Registering the template user"
LT_PASSWORD="Lt$(openssl rand -hex 8)7"
reg="$(curl -sS -X POST "$BASE/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"lt-template@loadtest.invalid\",\"password\":\"$LT_PASSWORD\",\"username\":\"lttemplate\"}")"
TOKEN="$(printf '%s' "$reg" | sed -n 's/.*"accessToken":"\([^"]*\)".*/\1/p')"
[ -n "$TOKEN" ] || { echo "template registration failed: $(printf '%s' "$reg" | head -c 200)" >&2; exit 1; }
for _ in $(seq 1 20); do
  LT_PIN="$(od -An -N4 -tu4 /dev/urandom | tr -d ' ' | tail -c 7 | head -c 6)"
  code="$(curl -sS -o /dev/null -w '%{http_code}' -X PUT "$BASE/v1/me/pin" -H "Authorization: Bearer $TOKEN" \
    -H 'Content-Type: application/json' -d "{\"pin\":\"$LT_PIN\"}")"
  [ "$code" = 204 ] && break
done
[ "$code" = 204 ] || { echo "could not set the template PIN" >&2; exit 1; }

step "Seeding lt0001..lt1000"
remote "cd ~/secure-shark && $BASE_COMPOSE exec -T postgres $PSQL < loadtest/seed.sql" | tee "$OUT/seed.txt"

step "Applying compose.loadtest.yaml to api and caddy"
remote "cd ~/secure-shark && $LT_COMPOSE up -d --no-deps --wait --wait-timeout 300 api caddy" >/dev/null
remote "docker stats --no-stream --format '{{.Name}} {{.MemUsage}} {{.CPUPerc}}'" > "$OUT/stats-before.txt"
# Samples every 15 s; each sample has its own timeout so a slow docker daemon under load does not stop the loop.
remote "nohup bash -c 'exec -a secure-shark-loadtest-stats bash -c \"while true; do date +%T; timeout 12 docker stats --no-stream --format \\\"{{.Name}} {{.MemUsage}} {{.CPUPerc}}\\\" || echo stats-timeout; free -m | sed -n 2,3p; sleep 15; done\"' > ~/secure-shark/loadtest/stats.log 2>&1 < /dev/null &"

step "Running k6 ($USERS users, ramp $RAMP, steady $STEADY)"
# Server-side statistics skip the first 30 s of the steady window (first requests after the api restart are cold).
STEADY_FROM_MS=$(( ($(date +%s) + $(seconds "$RAMP") + 30) * 1000 ))
set +e
"$K6" run -e BASE="$BASE" -e LT_PASSWORD="$LT_PASSWORD" -e LT_PIN="$LT_PIN" -e OUT="$OUT/k6-summary.json" \
  -e USERS="$USERS" -e RAMP="$RAMP" -e STEADY="$STEADY" "$HERE/ac22.js" 2>&1 | tail -60 > "$OUT/k6-stdout.txt"
K6_EXIT=${PIPESTATUS[0]}
set -e
unset LT_PASSWORD LT_PIN TOKEN
echo "k6 exit $K6_EXIT" | tee -a "$OUT/run-info.txt"

step "Server-side latency from the access log (steady window)"
remote "docker exec secure-shark-api-1 sh -c 'cat /tmp/loadtest-access/*.log'" > "$OUT/access.log" || true
python "$HERE/latency.py" "$OUT/access.log" --from-ms "$STEADY_FROM_MS" > "$OUT/server-latency.json"
python -c "import json,sys;d=json.load(open(sys.argv[1]));[print(k,v['count'],'p95',v['p95'],'5xx',v['errors_5xx']) for k,v in d.items()]" "$OUT/server-latency.json"

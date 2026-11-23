#!/usr/bin/env bash
# Verifies the local infrastructure from deploy/compose.yaml against the
# p1-local-infra acceptance criteria (AC-1..AC-6) and edge cases (EC-1..EC-5).
#
# Run from the repository root on a machine with Docker (Git Bash on Windows):
#   bash deploy/scripts/verify-infra.sh            # keep existing local data
#   bash deploy/scripts/verify-infra.sh --fresh    # first wipe local infra volumes
#
# Reads passwords from .env but never prints them. Prints one PASS/FAIL line per
# check and exits non-zero if any check fails. It starts the stack, restarts
# RabbitMQ and recreates PostgreSQL (data volume kept) to prove EC-2/EC-3, and
# leaves the stack running.

set -u
cd "$(dirname "$0")/../.."

COMPOSE=(docker compose -f deploy/compose.yaml --env-file .env)
PASS=0; FAIL=0
ok()   { printf 'PASS  %-6s %s\n' "$1" "$2"; PASS=$((PASS + 1)); }
bad()  { printf 'FAIL  %-6s %s\n' "$1" "$2"; FAIL=$((FAIL + 1)); }

[ -f .env ] || { echo "missing .env - copy .env.example to .env and set the passwords"; exit 2; }
set -a; . ./.env; set +a
PG_PORT="${POSTGRES_HOST_PORT:-55432}"; REDIS_PORT="${REDIS_HOST_PORT:-56379}"
AMQP_PORT="${RABBITMQ_AMQP_HOST_PORT:-55672}"; UI_PORT="${RABBITMQ_UI_HOST_PORT:-55673}"
RMQ_USER="${RABBITMQ_USER:-platform}"

if [ "${1:-}" = "--fresh" ]; then
  echo "--fresh: removing local infra containers and volumes"
  "${COMPOSE[@]}" down -v >/dev/null 2>&1
fi

wait_healthy() { # $1 = seconds
  local deadline=$(( $(date +%s) + $1 )) svc state all
  while [ "$(date +%s)" -lt "$deadline" ]; do
    all=1
    for svc in postgres redis rabbitmq; do
      state="$(docker inspect -f '{{.State.Health.Status}}' "$("${COMPOSE[@]}" ps -q "$svc")" 2>/dev/null)"
      [ "$state" = "healthy" ] || all=0
    done
    [ "$all" = 1 ] && return 0
    sleep 3
  done
  return 1
}

# --- AC-1: config renders and references exactly the three agreed images ------
if images="$("${COMPOSE[@]}" config --images 2>/dev/null | sort | tr '\n' ' ')"; then
  expected="postgis/postgis:16-3.4 rabbitmq:4.2-management-alpine redis:7.4.2-alpine "
  [ "$images" = "$expected" ] && ok AC-1 "compose config OK, images: $images" || bad AC-1 "unexpected images: $images"
else
  bad AC-1 "docker compose config failed"
fi

# --- EC-5: an empty password is refused with the variable's name ---------------
empty_env="$(mktemp)"
msg="$(POSTGRES_PASSWORD= docker compose -f deploy/compose.yaml --env-file "$empty_env" config 2>&1 >/dev/null)"
rm -f "$empty_env"
echo "$msg" | grep -q "POSTGRES_PASSWORD is required" && ok EC-5 "missing password refused: POSTGRES_PASSWORD is required" || bad EC-5 "missing password not refused clearly"

# --- AC-2: all three healthy within 90 s ----------------------------------------
"${COMPOSE[@]}" up -d >/dev/null 2>&1
start=$(date +%s)
if wait_healthy 90; then ok AC-2 "postgres, redis, rabbitmq healthy after $(( $(date +%s) - start ))s"; else bad AC-2 "not all healthy within 90s"; "${COMPOSE[@]}" ps; fi

# --- AC-3: RabbitMQ topology from definitions.json ------------------------------
ex="$("${COMPOSE[@]}" exec -T rabbitmq rabbitmqctl -q list_exchanges name type 2>/dev/null)"
qs="$("${COMPOSE[@]}" exec -T rabbitmq rabbitmqctl -q list_queues name durable arguments 2>/dev/null)"
miss=""
T=$'\t'
for e in "transfer.events${T}topic" "transfer.events.dlx${T}fanout" "notifications.dlx${T}fanout"; do echo "$ex" | grep -qx "$e" || miss="$miss [$e]"; done
for q in worker.read-model worker.read-model.dlq worker.notifications worker.notifications.dlq; do echo "$qs" | grep -q "^$q${T}true" || miss="$miss [$q]"; done
echo "$qs" | grep "^worker.read-model${T}" | grep -q "transfer.events.dlx" || miss="$miss [read-model DLX]"
[ -z "$miss" ] && ok AC-3 "3 exchanges, 4 durable queues, worker.read-model DLX=transfer.events.dlx" || bad AC-3 "missing:$miss"

# --- EC-4: the env-provided user survives the definitions import ----------------
code="$(curl -s -o /dev/null -w '%{http_code}' -u "$RMQ_USER:$RABBITMQ_PASSWORD" "http://127.0.0.1:$UI_PORT/api/whoami")"
if [ "$code" = "200" ]; then
  ok EC-4 "user '$RMQ_USER' can log in to the management API"
else
  bad EC-4 "management API login returned HTTP $code"
  echo "      diagnostics: users known to the node:"
  "${COMPOSE[@]}" exec -T rabbitmq rabbitmqctl -q list_users 2>&1 | sed 's/^/        /'
  echo "      diagnostics: log lines about users/definitions:"
  "${COMPOSE[@]}" logs --no-color rabbitmq 2>&1 | grep -i -E "default user|definition|user .*(created|added)" | tail -15 | sed 's/^/        /'
fi

# --- AC-4: Redis settings and password enforcement ------------------------------
rcli() { "${COMPOSE[@]}" exec -T redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning "$@" 2>/dev/null | tr '\n' ' '; }
got="$(rcli CONFIG GET maxmemory) $(rcli CONFIG GET maxmemory-policy) $(rcli CONFIG GET appendonly) $(rcli CONFIG GET save)"
noauth="$("${COMPOSE[@]}" exec -T redis redis-cli ping 2>&1)"
if echo "$got" | grep -q "maxmemory 67108864" && echo "$got" | grep -q "maxmemory-policy volatile-ttl" \
   && echo "$got" | grep -q "appendonly no" && echo "$got" | grep -Eq "save +$|save  " && echo "$noauth" | grep -q NOAUTH; then
  ok AC-4 "maxmemory=64mb, volatile-ttl, appendonly=no, save='', unauthenticated PING refused"
else
  bad AC-4 "redis config: [$got] unauthenticated: [$noauth]"
fi

# --- AC-5 / EC-1: ports bound to 127.0.0.1 on the non-default host ports --------
ports="$("${COMPOSE[@]}" ps --format '{{.Publishers}}' 2>/dev/null)"
bad5=""
for p in "$PG_PORT" "$REDIS_PORT" "$AMQP_PORT" "$UI_PORT"; do echo "$ports" | grep -q "127.0.0.1:$p" || bad5="$bad5 $p"; done
echo "$ports" | grep -q "0.0.0.0" && bad5="$bad5 (something binds 0.0.0.0)"
[ -z "$bad5" ] && ok AC-5 "all ports on 127.0.0.1: $PG_PORT, $REDIS_PORT, $AMQP_PORT, $UI_PORT" || bad AC-5 "port problem:$bad5"
[ "$PG_PORT" != 5432 ] && [ "$REDIS_PORT" != 6379 ] && ok EC-1 "host ports avoid local PostgreSQL 5432 / Redis 6379" || bad EC-1 "host ports collide with defaults"

# --- AC-6: memory limits ---------------------------------------------------------
mem() { docker inspect -f '{{.HostConfig.Memory}}' "$("${COMPOSE[@]}" ps -q "$1")"; }
m="$(mem postgres) $(mem redis) $(mem rabbitmq)"
[ "$m" = "268435456 100663296 268435456" ] && ok AC-6 "memory limits 256MB / 96MB / 256MB" || bad AC-6 "memory limits: $m"

# --- EC-2: restart RabbitMQ: no duplicates, persistent message survives ---------
api="http://127.0.0.1:$UI_PORT/api"
curl -s -o /dev/null -u "$RMQ_USER:$RABBITMQ_PASSWORD" -X DELETE "$api/queues/%2F/worker.read-model/contents"
curl -s -o /dev/null -u "$RMQ_USER:$RABBITMQ_PASSWORD" -H 'content-type: application/json' -X POST "$api/exchanges/%2F/transfer.events/publish" \
  -d '{"properties":{"delivery_mode":2},"routing_key":"transfer.held","payload":"verify-infra","payload_encoding":"string"}'
sleep 2
"${COMPOSE[@]}" restart rabbitmq >/dev/null 2>&1
wait_healthy 90 >/dev/null
qs2="$("${COMPOSE[@]}" exec -T rabbitmq rabbitmqctl -q list_queues name messages 2>/dev/null)"
count="$(echo "$qs2" | awk -F'\t' '$1=="worker.read-model"{print $2}')"
nq="$(echo "$qs2" | grep -c '^worker\.')"
if [ "$count" = "1" ] && [ "$nq" = "4" ]; then ok EC-2 "after restart: 4 queues (no duplicates), persistent message kept"; else bad EC-2 "after restart: queues=$nq, read-model messages=$count"; fi
curl -s -o /dev/null -u "$RMQ_USER:$RABBITMQ_PASSWORD" -X DELETE "$api/queues/%2F/worker.read-model/contents"

# --- EC-3: PostgreSQL data survives down/up without -v --------------------------
psqlq() { "${COMPOSE[@]}" exec -T postgres psql -U "${POSTGRES_USER:-platform}" -d "${POSTGRES_DB:-scam_intervention}" -tAc "$1" 2>/dev/null; }
psqlq "CREATE TABLE IF NOT EXISTS verify_infra(id int); INSERT INTO verify_infra VALUES (42);" >/dev/null
"${COMPOSE[@]}" down >/dev/null 2>&1
"${COMPOSE[@]}" up -d >/dev/null 2>&1
wait_healthy 90 >/dev/null
v="$(psqlq "SELECT id FROM verify_infra LIMIT 1;")"
psqlq "DROP TABLE IF EXISTS verify_infra;" >/dev/null
[ "$v" = "42" ] && ok EC-3 "row survived docker compose down/up" || bad EC-3 "row lost after down/up (got '$v')"

echo
echo "passed=$PASS failed=$FAIL"
[ "$FAIL" -eq 0 ]

#!/usr/bin/env bash
# Puts the previous platform JAR back and restarts api + worker (P20, docs/deploy.md).
#   deploy/scripts/rollback.sh ubuntu@13.250.1.2 -i ~/.ssh/secure-shark.pem
# ship.sh keeps the JAR that was running before each deploy as platform/platform.prev.jar.
# Database migrations are not undone: Flyway migrations only add, so the previous JAR still runs.
set -euo pipefail

TARGET="${1:?usage: rollback.sh <user@host> [-i key]}"
SSH=(ssh -o StrictHostKeyChecking=accept-new)
[ "${2:-}" = "-i" ] && SSH+=(-i "${3:?key path}")

"${SSH[@]}" "$TARGET" "cd ~/secure-shark && test -f platform/platform.prev.jar || { echo 'no platform.prev.jar to roll back to' >&2; exit 1; } \
  && mv platform/platform.jar platform/platform.bad.jar && cp platform/platform.prev.jar platform/platform.jar \
  && docker compose -f compose.yaml --env-file .env.prod up -d --build --force-recreate --wait --wait-timeout 300 api worker \
  && docker compose -f compose.yaml --env-file .env.prod ps"
echo "rolled back; the failed JAR is kept as platform/platform.bad.jar"

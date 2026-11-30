#!/usr/bin/env bash
# Builds the deploy bundle on the dev machine and, unless --bundle-only, ships it to the server
# and restarts the stack there (P20, docs/deploy.md). Runs in Git Bash on Windows or any bash.
#
#   deploy/scripts/ship.sh --bundle-only                    # build deploy/build/bundle only
#   deploy/scripts/ship.sh ubuntu@13.250.1.2 -i ~/.ssh/secure-shark.pem
#   deploy/scripts/ship.sh ubuntu@13.250.1.2 -i KEY --skip-build   # reuse the last JAR / web build
#
# The bundle holds only: compose file, Caddyfile, Dockerfiles, RabbitMQ config, the Boot JAR, the
# ai-stub source and proto, and the review-web build. Never .env files, keys or the source tree.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
BUNDLE="$ROOT/deploy/build/bundle"
REMOTE_DIR="secure-shark"
TARGET=""
KEY=""
BUILD=1
SHIP=1

while [ $# -gt 0 ]; do
  case "$1" in
    --bundle-only) SHIP=0 ;;
    --skip-build) BUILD=0 ;;
    -i) KEY="$2"; shift ;;
    -h|--help) sed -n '2,11p' "$0"; exit 0 ;;
    *) TARGET="$1" ;;
  esac
  shift
done
if [ "$SHIP" = 1 ] && [ -z "$TARGET" ]; then
  echo "usage: ship.sh <user@host> [-i key] [--skip-build] | --bundle-only" >&2
  exit 2
fi

step() { printf '\n==> %s\n' "$*"; }

if [ "$BUILD" = 1 ]; then
  step "Building the platform JAR"
  (cd "$ROOT/apps/platform" && ./gradlew bootJar -q)
  step "Building the review web"
  (cd "$ROOT/apps/review-web" && npm run build --silent)
fi
[ -f "$ROOT/apps/platform/build/libs/platform.jar" ] || { echo "platform.jar missing" >&2; exit 1; }
[ -f "$ROOT/apps/review-web/dist/index.html" ] || { echo "review-web/dist missing" >&2; exit 1; }

step "Assembling $BUNDLE"
rm -rf "$BUNDLE"
mkdir -p "$BUNDLE"/{docker,rabbitmq,platform,ai-stub/proto/ai/v1,site}
cp "$ROOT/deploy/compose.prod.yaml" "$BUNDLE/compose.yaml"
cp "$ROOT/deploy/Caddyfile" "$BUNDLE/Caddyfile"
cp "$ROOT/deploy/env.prod.example" "$BUNDLE/env.prod.example"
cp "$ROOT/deploy/docker/platform.Dockerfile" "$ROOT/deploy/docker/ai-stub.Dockerfile" "$BUNDLE/docker/"
cp "$ROOT/deploy/rabbitmq/rabbitmq.conf" "$ROOT/deploy/rabbitmq/definitions.json" "$ROOT/deploy/rabbitmq/entrypoint.sh" "$BUNDLE/rabbitmq/"
cp "$ROOT/apps/platform/build/libs/platform.jar" "$BUNDLE/platform/platform.jar"
cp "$ROOT/stubs/ai-stub/package.json" "$ROOT/stubs/ai-stub/package-lock.json" "$BUNDLE/ai-stub/"
cp -r "$ROOT/stubs/ai-stub/src" "$BUNDLE/ai-stub/src"
cp "$ROOT/proto/ai/v1/risk.proto" "$BUNDLE/ai-stub/proto/ai/v1/risk.proto"
cp -r "$ROOT/apps/review-web/dist/." "$BUNDLE/site/"
cp "$ROOT/deploy/scripts/smoke.sh" "$BUNDLE/smoke.sh"
# Shell files must keep LF endings on Linux even when checked out with CRLF on Windows.
for f in "$BUNDLE/rabbitmq/entrypoint.sh" "$BUNDLE/smoke.sh"; do sed -i 's/\r$//' "$f"; done
(cd "$BUNDLE" && find . -type f | sort > MANIFEST.txt)
echo "bundle: $(du -sh "$BUNDLE" | cut -f1), $(wc -l < "$BUNDLE/MANIFEST.txt") files"

if [ "$SHIP" = 0 ]; then
  echo "bundle only: $BUNDLE"
  exit 0
fi

SSH=(ssh -o StrictHostKeyChecking=accept-new)
[ -n "$KEY" ] && SSH+=(-i "$KEY")

step "Keeping the running JAR as platform.prev.jar (rollback)"
"${SSH[@]}" "$TARGET" "mkdir -p ~/$REMOTE_DIR/platform ~/$REMOTE_DIR/secrets && chmod 700 ~/$REMOTE_DIR/secrets \
  && if [ -f ~/$REMOTE_DIR/platform/platform.jar ]; then cp ~/$REMOTE_DIR/platform/platform.jar ~/$REMOTE_DIR/platform/platform.prev.jar; fi \
  && rm -rf ~/$REMOTE_DIR/ai-stub/src \
  && mkdir -p ~/$REMOTE_DIR/site && find ~/$REMOTE_DIR/site -mindepth 1 -delete"
# site/ is emptied, not removed: Caddy bind-mounts the directory, and a removed and re-created
# directory would leave the running container serving the deleted one (404 on every page).

step "Copying the bundle to $TARGET:~/$REMOTE_DIR"
tar -C "$BUNDLE" -czf - . | "${SSH[@]}" "$TARGET" "tar -C ~/$REMOTE_DIR -xzf -"

step "Starting the stack on the server"
"${SSH[@]}" "$TARGET" "cd ~/$REMOTE_DIR && test -f .env.prod || { echo '.env.prod missing: copy env.prod.example to .env.prod and fill it in (docs/deploy.md)' >&2; exit 1; } \
  && chmod 600 .env.prod && docker compose -f compose.yaml --env-file .env.prod up -d --build --remove-orphans --wait --wait-timeout 300 \
  && docker compose -f compose.yaml --env-file .env.prod up -d --no-deps --force-recreate --wait --wait-timeout 60 caddy \
  && docker image prune -f >/dev/null && docker compose -f compose.yaml --env-file .env.prod ps"
# caddy is always recreated: tar replaces Caddyfile with a new inode, which a running container
# with a single-file bind mount would never see. Certificates live in the caddy-data volume.

HOST_NAME="$("${SSH[@]}" "$TARGET" "grep -E '^SITE_HOST=' ~/$REMOTE_DIR/.env.prod | cut -d= -f2-" | tr -d '\r')"
step "Smoke check https://$HOST_NAME"
bash "$ROOT/deploy/scripts/smoke.sh" "https://$HOST_NAME"

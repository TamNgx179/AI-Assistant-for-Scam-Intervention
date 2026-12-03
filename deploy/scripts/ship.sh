#!/usr/bin/env bash
# Builds the deploy bundle on the dev machine and, unless --bundle-only, ships it to the server
# and restarts the stack there (P20, docs/deploy.md). Runs in Git Bash on Windows or any bash.
#
#   deploy/scripts/ship.sh --bundle-only                    # build deploy/build/bundle only
#   deploy/scripts/ship.sh ubuntu@13.250.1.2 -i ~/.ssh/secure-shark.pem
#   deploy/scripts/ship.sh ubuntu@13.250.1.2 -i KEY --skip-build   # reuse the last JAR / web build
#
# The bundle holds only: compose file, Caddyfile, Dockerfiles, RabbitMQ config, the Boot JAR, the
# risk-service source and proto, the review-web build and the Android download page (P23). Never .env
# files, keys, APKs or the source tree.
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
mkdir -p "$BUNDLE"/{docker,rabbitmq,platform,risk-service/proto/ai/v1,site,app-page}
cp "$ROOT/deploy/compose.prod.yaml" "$BUNDLE/compose.yaml"
cp "$ROOT/deploy/Caddyfile" "$BUNDLE/Caddyfile"
cp "$ROOT/deploy/env.prod.example" "$BUNDLE/env.prod.example"
cp "$ROOT/deploy/docker/platform.Dockerfile" "$ROOT/deploy/docker/risk-service.Dockerfile" "$BUNDLE/docker/"
cp "$ROOT/deploy/rabbitmq/rabbitmq.conf" "$ROOT/deploy/rabbitmq/definitions.json" "$ROOT/deploy/rabbitmq/entrypoint.sh" "$BUNDLE/rabbitmq/"
cp "$ROOT/apps/platform/build/libs/platform.jar" "$BUNDLE/platform/platform.jar"
# P29: risk-service replaces the stub on the server. Only package files, src/ and the proto: never .env.local.
cp "$ROOT/apps/risk-service/package.json" "$ROOT/apps/risk-service/package-lock.json" "$BUNDLE/risk-service/"
cp -r "$ROOT/apps/risk-service/src" "$BUNDLE/risk-service/src"
cp "$ROOT/proto/ai/v1/risk.proto" "$BUNDLE/risk-service/proto/ai/v1/risk.proto"
# P29 merge: the team's chat-detection service (apps/ai-service, container chat-ai). Its Dockerfile
# builds from the repo root, so the bundle keeps that layout: apps/ai-service/... and proto/...
# Runtime files only: no training code, no models/tactics/hf checkpoint, no .env.
mkdir -p "$BUNDLE/apps/ai-service/models/tactics" "$BUNDLE/proto/ai/v1"
cp "$ROOT/apps/ai-service/Dockerfile" "$ROOT/apps/ai-service/requirements.txt" "$BUNDLE/apps/ai-service/"
cp -r "$ROOT/apps/ai-service/ai_service" "$ROOT/apps/ai-service/scripts" "$BUNDLE/apps/ai-service/"
cp "$ROOT/apps/ai-service/models/fast.joblib" "$ROOT/apps/ai-service/models/blocklist.npy" "$BUNDLE/apps/ai-service/models/"
cp "$ROOT/apps/ai-service/models/tactics/model.int8.onnx" "$ROOT/apps/ai-service/models/tactics/tokenizer.json" \
  "$ROOT/apps/ai-service/models/tactics/thresholds.json" "$BUNDLE/apps/ai-service/models/tactics/"
cp "$ROOT/proto/ai/v1/risk.proto" "$BUNDLE/proto/ai/v1/risk.proto"
find "$BUNDLE/apps/ai-service" -name __pycache__ -type d -prune -exec rm -rf {} +
# A Git LFS pointer is about 130 bytes; the model is about 128 MB. Refuse a bundle without it.
model_size="$(wc -c < "$BUNDLE/apps/ai-service/models/tactics/model.int8.onnx")"
[ "$model_size" -gt 1000000 ] || { echo "model.int8.onnx is a Git LFS pointer ($model_size bytes): check out with LFS" >&2; exit 1; }
cp -r "$ROOT/apps/review-web/dist/." "$BUNDLE/site/"
cp "$ROOT/deploy/app/index.html" "$BUNDLE/app-page/index.html"
cp "$ROOT/deploy/scripts/smoke.sh" "$BUNDLE/smoke.sh"
cp "$ROOT/deploy/scripts/apply-bundle.sh" "$BUNDLE/apply-bundle.sh"
# Shell files must keep LF endings on Linux even when checked out with CRLF on Windows.
for f in "$BUNDLE/rabbitmq/entrypoint.sh" "$BUNDLE/smoke.sh" "$BUNDLE/apply-bundle.sh"; do sed -i 's/\r$//' "$f"; done
# Which commit this bundle came from (CI sets GITHUB_SHA; locally the checked-out commit).
(cd "$ROOT" && echo "${GITHUB_SHA:-$(git rev-parse HEAD 2>/dev/null || echo unknown)}") > "$BUNDLE/BUNDLE_ID"
(cd "$BUNDLE" && find . -type f | sort > MANIFEST.txt)
echo "bundle: $(du -sh "$BUNDLE" | cut -f1), $(wc -l < "$BUNDLE/MANIFEST.txt") files"

if [ "$SHIP" = 0 ]; then
  echo "bundle only: $BUNDLE"
  exit 0
fi

SSH=(ssh -o StrictHostKeyChecking=accept-new)
[ -n "$KEY" ] && SSH+=(-i "$KEY")

INCOMING="$REMOTE_DIR-incoming"
step "Copying the bundle to $TARGET:~/$INCOMING"
"${SSH[@]}" "$TARGET" "rm -rf ~/$INCOMING && mkdir -p ~/$INCOMING"
tar -C "$BUNDLE" -czf - . | "${SSH[@]}" "$TARGET" "tar -C ~/$INCOMING -xzf -"

# The server-side steps live in apply-bundle.sh, shared with the GitHub Actions deploy (P21).
step "Applying the bundle on the server"
"${SSH[@]}" "$TARGET" "bash ~/$INCOMING/apply-bundle.sh ~/$INCOMING && rm -rf ~/$INCOMING"

HOST_NAME="$("${SSH[@]}" "$TARGET" "grep -E '^SITE_HOST=' ~/$REMOTE_DIR/.env.prod | cut -d= -f2-" | tr -d '\r')"
step "Smoke check https://$HOST_NAME"
bash "$ROOT/deploy/scripts/smoke.sh" "https://$HOST_NAME"

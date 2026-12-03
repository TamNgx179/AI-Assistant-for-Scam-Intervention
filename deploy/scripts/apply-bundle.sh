#!/usr/bin/env bash
# Runs ON THE SERVER: applies an extracted deploy bundle to ~/secure-shark and restarts the stack
# (P21). Used by ship.sh over SSH and by the GitHub Actions deploy job over SSM Run Command, so a
# manual deploy and an automatic one do exactly the same thing.
#
#   bash apply-bundle.sh <extracted-bundle-dir>
#
# Keeps the running JAR as platform/platform.prev.jar (rollback.sh), never touches .env.prod or
# secrets/, and stops before changing anything when .env.prod is missing.
set -euo pipefail

SRC="$(cd "${1:?usage: apply-bundle.sh <extracted-bundle-dir>}" && pwd)"
DEST="${DEPLOY_DIR:-$HOME/secure-shark}"
COMPOSE=(docker compose -f compose.yaml --env-file .env.prod)

test -f "$SRC/compose.yaml" || { echo "not a bundle: $SRC/compose.yaml missing" >&2; exit 1; }
test -f "$DEST/.env.prod" || { echo ".env.prod missing in $DEST: copy env.prod.example to .env.prod and fill it in (docs/deploy.md)" >&2; exit 1; }

echo "==> Keeping the running JAR as platform.prev.jar"
mkdir -p "$DEST/platform" "$DEST/secrets"
# P23c: the api and worker containers run as uid 999 ("app" in platform.Dockerfile), not as this
# user. 711 lets them reach a file by name without listing the folder; 700 made the Firebase service
# account unreadable and the worker restart in a loop (docs/deploy.md).
chmod 711 "$DEST/secrets"
APP_UID=999
for secret in "$DEST"/secrets/*; do
  [ -f "$secret" ] || continue
  owner="$(stat -c %u "$secret")"; mode="$(stat -c %a "$secret")"
  if [ "$owner" != "$APP_UID" ] && [ "${mode: -1}" -lt 4 ]; then
    echo "WARNING: $(basename "$secret") is not readable by the containers (uid $APP_UID). Run:" >&2
    echo "  sudo chown $APP_UID:$APP_UID '$secret' && sudo chmod 400 '$secret'" >&2
  fi
done
if [ -f "$DEST/platform/platform.jar" ]; then cp "$DEST/platform/platform.jar" "$DEST/platform/platform.prev.jar"; fi

echo "==> Copying the bundle into $DEST"
# P29: risk-service replaced the bundled ai-stub; its old copy is not used any more.
rm -rf "$DEST/ai-stub" "$DEST/risk-service/src"
# P29 merge: the chat-ai build files are replaced as a whole (no stale Python module or model).
rm -rf "$DEST/apps/ai-service" "$DEST/proto"
# site/ is emptied, not removed: Caddy bind-mounts the directory, and a removed and re-created
# directory would leave the running container serving the deleted one (404 on every page).
mkdir -p "$DEST/site"
# downloads/ holds the published APKs (publish-apk.sh, P23). It is never emptied, and must exist
# (owned by this user) before compose starts, or Docker would create it as root.
mkdir -p "$DEST/downloads" "$DEST/app-page"
find "$DEST/site" -mindepth 1 -delete
tar -C "$SRC" -cf - . | tar -C "$DEST" -xf -

echo "==> Starting the stack"
cd "$DEST"
chmod 600 .env.prod
"${COMPOSE[@]}" up -d --build --remove-orphans --wait --wait-timeout 300
# caddy is always recreated: a new Caddyfile has a new inode, which a running container with a
# single-file bind mount would never see. Certificates live in the caddy-data volume.
"${COMPOSE[@]}" up -d --no-deps --force-recreate --wait --wait-timeout 60 caddy
docker image prune -f >/dev/null
"${COMPOSE[@]}" ps
echo "applied bundle $(head -c 12 "$SRC/BUNDLE_ID" 2>/dev/null || echo unknown)"

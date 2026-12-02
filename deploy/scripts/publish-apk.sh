#!/usr/bin/env bash
# Runs ON THE SERVER (CD job publish-apk, P23, docs/mobile-release.md): publishes a release APK
# built by the CD job android into ~/secure-shark/downloads, which Caddy serves at /app/.
#
#   bash publish-apk.sh <artifact-dir>
#
# <artifact-dir> holds: secure-shark-<versionName>-<versionCode>.apk, latest.json, release.env
# (VERSION_CODE, APK_NAME, SHA256) and qr.svg. Order matters: the APK is copied and checked
# first, latest.json is replaced last with an atomic mv, so an interrupted run leaves the
# previous release fully working. A release never replaces a newer one. Keeps the 3 newest APKs.
set -euo pipefail
SRC="$(cd "${1:?usage: publish-apk.sh <artifact-dir>}" && pwd)"
DEST="${DOWNLOADS_DIR:-$HOME/secure-shark/downloads}"
KEEP="${KEEP_APKS:-3}"

field() { # file key -> value, only from KEY=VALUE lines (the file is never sourced)
  sed -n "s/^$2=\([A-Za-z0-9._-]*\)\$/\1/p" "$1" | head -n 1
}

test -f "$SRC/release.env" || { echo "release.env missing in $SRC" >&2; exit 1; }
VERSION_CODE="$(field "$SRC/release.env" VERSION_CODE)"
APK_NAME="$(field "$SRC/release.env" APK_NAME)"
SHA256="$(field "$SRC/release.env" SHA256)"
[[ "$VERSION_CODE" =~ ^[1-9][0-9]*$ ]] || { echo "bad VERSION_CODE" >&2; exit 1; }
[[ "$APK_NAME" =~ ^secure-shark-[0-9A-Za-z.]+-${VERSION_CODE}\.apk$ ]] || { echo "bad APK_NAME: $APK_NAME" >&2; exit 1; }
[[ "$SHA256" =~ ^[0-9a-f]{64}$ ]] || { echo "bad SHA256" >&2; exit 1; }
test -f "$SRC/$APK_NAME" && test -f "$SRC/latest.json" || { echo "APK or latest.json missing in $SRC" >&2; exit 1; }
[ "$(sha256sum "$SRC/$APK_NAME" | cut -d' ' -f1)" = "$SHA256" ] || { echo "APK checksum does not match release.env" >&2; exit 1; }
grep -q "\"sha256\": *\"$SHA256\"" "$SRC/latest.json" || { echo "latest.json does not describe this APK" >&2; exit 1; }

mkdir -p "$DEST"
CURRENT=0
if [ -f "$DEST/current.env" ]; then CURRENT="$(field "$DEST/current.env" VERSION_CODE)"; CURRENT="${CURRENT:-0}"; fi
if [ "$VERSION_CODE" -lt "$CURRENT" ]; then
  echo "refusing to publish versionCode $VERSION_CODE over the newer $CURRENT" >&2
  exit 1
fi
if [ "$VERSION_CODE" -eq "$CURRENT" ]; then
  if [ "$(field "$DEST/current.env" SHA256)" = "$SHA256" ]; then echo "versionCode $VERSION_CODE is already published"; exit 0; fi
  echo "versionCode $VERSION_CODE is already published with another APK" >&2
  exit 1
fi

echo "==> Copying $APK_NAME"
cp "$SRC/$APK_NAME" "$DEST/.$APK_NAME.tmp"
[ "$(sha256sum "$DEST/.$APK_NAME.tmp" | cut -d' ' -f1)" = "$SHA256" ] || { rm -f "$DEST/.$APK_NAME.tmp"; echo "copy is corrupt" >&2; exit 1; }
mv -f "$DEST/.$APK_NAME.tmp" "$DEST/$APK_NAME"
if [ -f "$SRC/qr.svg" ]; then cp "$SRC/qr.svg" "$DEST/.qr.svg.tmp" && mv -f "$DEST/.qr.svg.tmp" "$DEST/qr.svg"; fi

echo "==> Switching latest.json to versionCode $VERSION_CODE"
cp "$SRC/latest.json" "$DEST/.latest.json.tmp"
mv -f "$DEST/.latest.json.tmp" "$DEST/latest.json"
cp "$SRC/release.env" "$DEST/.current.env.tmp"
mv -f "$DEST/.current.env.tmp" "$DEST/current.env"
chmod 644 "$DEST/$APK_NAME" "$DEST/latest.json"

echo "==> Keeping the $KEEP newest APKs"
find "$DEST" -maxdepth 1 -name 'secure-shark-*-*.apk' -printf '%f\n' \
  | sed -E 's/^(.*-([0-9]+)\.apk)$/\2 \1/' | sort -rn | tail -n +"$((KEEP + 1))" | cut -d' ' -f2 \
  | while read -r old; do
      [ "$old" = "$APK_NAME" ] && continue
      echo "removing $old"
      rm -f "$DEST/$old"
    done
ls -l "$DEST"
echo "published $APK_NAME"

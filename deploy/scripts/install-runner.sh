#!/usr/bin/env bash
# Runs ON THE SERVER, once: installs the GitHub Actions self-hosted runner that the deploy job uses
# (P21, docs/ci-cd.md). The runner only makes outbound HTTPS connections to GitHub; no port opens.
#
#   bash install-runner.sh            # download + verify, ask for the registration token, register,
#                                     # install the systemd service (runs as this user), start it
#   bash install-runner.sh --download # only download + verify + extract (no token needed)
#
# The registration token comes from GitHub: repository Settings → Actions → Runners →
# New self-hosted runner (it expires after one hour). It is read without echo and never stored.
set -euo pipefail

VERSION="2.338.2"
TARBALL="actions-runner-linux-arm64-${VERSION}.tar.gz"
# SHA-256 published in the release notes of actions/runner v2.338.2.
SHA256="670adb2f268fe21dcbb58b3db0e0aa9d5b3bddfe2c651481336e561ff86de945"
REPO_URL="https://github.com/TamNgx179/AI-Assistant-for-Scam-Intervention"
NAME="secure-shark-ec2"
LABELS="secure-shark-prod"
DIR="$HOME/actions-runner"

[ "$(uname -m)" = "aarch64" ] || { echo "this script installs the arm64 runner; machine is $(uname -m)" >&2; exit 1; }

if [ ! -x "$DIR/config.sh" ]; then
  mkdir -p "$DIR"
  cd "$DIR"
  echo "==> Downloading runner $VERSION"
  curl -fsSL -o "$TARBALL" "https://github.com/actions/runner/releases/download/v${VERSION}/${TARBALL}"
  echo "${SHA256}  ${TARBALL}" | sha256sum -c - || { echo "checksum mismatch: not extracting" >&2; rm -f "$TARBALL"; exit 1; }
  tar xzf "$TARBALL"
  rm -f "$TARBALL"
  echo "==> Installing runner dependencies"
  sudo ./bin/installdependencies.sh >/dev/null
else
  echo "==> Runner already downloaded in $DIR"
fi
[ "${1:-}" = "--download" ] && { echo "downloaded; run again without --download to register"; exit 0; }

cd "$DIR"
if [ ! -f .runner ]; then
  read -rsp "Paste the registration token from GitHub (input hidden): " TOKEN; echo
  [ -n "$TOKEN" ] || { echo "no token given" >&2; exit 1; }
  ./config.sh --unattended --url "$REPO_URL" --token "$TOKEN" --name "$NAME" --labels "$LABELS" --work _work --replace
  unset TOKEN
else
  echo "==> Runner already registered"
fi

echo "==> Installing the systemd service (user $USER)"
sudo ./svc.sh install "$USER" || true
sudo ./svc.sh start
# Ubuntu's needrestart must not restart the runner in the middle of a deploy (GitHub docs).
echo '$nrconf{override_rc}{qr(^actions\.runner\..+\.service$)} = 0;' | sudo tee /etc/needrestart/conf.d/actions-runner.conf >/dev/null
sudo ./svc.sh status | sed -n '1,6p'
echo "done: check Settings → Actions → Runners on GitHub, ${NAME} should be Idle"

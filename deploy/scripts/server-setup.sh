#!/usr/bin/env bash
# One-time setup of a fresh Ubuntu 24.04 arm64 EC2 instance (P20, docs/deploy.md).
# Run from the dev machine:
#   ssh -i KEY ubuntu@HOST 'bash -s' < deploy/scripts/server-setup.sh
#
# Installs Docker Engine + the Compose plugin from Docker's own apt repository, enables Docker at
# boot (containers come back after a reboot: restart: unless-stopped), adds a 2 GB swap file, and
# creates ~/secure-shark with a private secrets folder. Safe to run again.
set -euo pipefail

if ! command -v docker >/dev/null 2>&1; then
  sudo apt-get update -y
  sudo apt-get install -y ca-certificates curl
  sudo install -m 0755 -d /etc/apt/keyrings
  sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
  sudo chmod a+r /etc/apt/keyrings/docker.asc
  . /etc/os-release
  echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu ${UBUNTU_CODENAME:-$VERSION_CODENAME} stable" \
    | sudo tee /etc/apt/sources.list.d/docker.list >/dev/null
  sudo apt-get update -y
  sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
fi
sudo systemctl enable --now docker
sudo usermod -aG docker "$USER"

# Container logs: keep them small on a 20 GB disk.
if [ ! -f /etc/docker/daemon.json ]; then
  echo '{ "log-driver": "json-file", "log-opts": { "max-size": "10m", "max-file": "3" } }' | sudo tee /etc/docker/daemon.json >/dev/null
  sudo systemctl restart docker
fi

if ! swapon --show | grep -q /swapfile; then
  sudo fallocate -l 2G /swapfile
  sudo chmod 600 /swapfile
  sudo mkswap /swapfile
  sudo swapon /swapfile
  grep -q '^/swapfile ' /etc/fstab || echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab >/dev/null
  echo 'vm.swappiness=10' | sudo tee /etc/sysctl.d/99-swappiness.conf >/dev/null
  sudo sysctl -p /etc/sysctl.d/99-swappiness.conf >/dev/null
fi

mkdir -p ~/secure-shark/secrets ~/secure-shark/platform
chmod 700 ~/secure-shark/secrets

echo "docker: $(docker --version 2>/dev/null || sudo docker --version)"
echo "compose: $(sudo docker compose version)"
free -h | sed -n '1,3p'
echo "setup done. Log out and back in once so the docker group applies."

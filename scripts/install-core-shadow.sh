#!/usr/bin/env bash
set -euo pipefail
[[ $EUID -eq 0 && $# -eq 2 ]] || { echo "Usage: sudo bash $0 runtime.jar expected-sha256" >&2; exit 2; }
jar=$(realpath "$1")
digest=$2
[[ $digest =~ ^[a-fA-F0-9]{64}$ ]]
[[ $(sha256sum "$jar" | cut -d' ' -f1) == "${digest,,}" ]]
id minecraft >/dev/null
if systemctl is-active --quiet vitia-core.service; then
  echo "Stop the shadow runtime explicitly before replacing it." >&2
  exit 1
fi
install -d -o root -g root -m 0755 /opt/vitia-core
install -d -o minecraft -g minecraft -m 0700 /var/lib/vitia-core
install -o root -g root -m 0644 "$jar" /opt/vitia-core/vitia-core-runtime.jar
install -o root -g root -m 0644 "$(dirname "$0")/vitia-core.service" /etc/systemd/system/vitia-core.service
systemctl daemon-reload
echo "Installed shadow runtime. Not started. Minecraft unchanged."
echo "Start explicitly: systemctl enable --now vitia-core.service"

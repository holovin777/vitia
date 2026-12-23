#!/usr/bin/env bash
set -euo pipefail
umask 077
[[ $EUID -eq 0 && $# -eq 0 ]] || { echo "Run as root without arguments" >&2; exit 2; }
src=$(cd -- "$(dirname -- "$0")" && pwd)
for cmd in gh python3 java flock sha256sum systemctl systemd-analyze; do
  command -v "$cmd" >/dev/null || { echo "Missing dependency: $cmd" >&2; exit 1; }
done
id minecraft >/dev/null
[[ -L /opt/vitia-core/current ]]
current=$(readlink /opt/vitia-core/current)
[[ $current =~ ^releases/[a-f0-9]{40}$ ]]
[[ -f "/opt/vitia-core/$current/vitia-core-runtime.jar" ]]
[[ $(stat -c '%U:%a' /var/lib/vitia-core) == minecraft:700 ]]
systemctl is-active --quiet vitia-core.service
export GH_PROMPT_DISABLED=1
gh api repos/holovin777/vitia/commits/main --jq .sha >/dev/null
for script in deploy-core-main.sh upgrade-core-shadow.sh; do
  bash -n "$src/$script"
done
if systemctl is-active --quiet vitia-core-deploy.timer || systemctl is-active --quiet vitia-core-deploy.service; then
  echo "Stop the Core updater explicitly before replacing it." >&2; exit 1
fi
exec 9>/run/lock/vitia-core-upgrade.lock
flock -n 9
install -d -o root -g root -m 0755 /usr/local/lib/vitia-core
for script in deploy-core-main.sh upgrade-core-shadow.sh; do
  install -o root -g root -m 0755 "$src/$script" "/usr/local/lib/vitia-core/$script"
done
for unit in vitia-core-deploy.service vitia-core-deploy.timer; do
  install -o root -g root -m 0644 "$src/$unit" "/etc/systemd/system/$unit"
done
systemd-analyze verify /etc/systemd/system/vitia-core-deploy.service /etc/systemd/system/vitia-core-deploy.timer
systemctl daemon-reload
echo "Updater installed but not enabled. Minecraft unchanged."
echo "After reviewing deployment safety: systemctl enable --now vitia-core-deploy.timer"

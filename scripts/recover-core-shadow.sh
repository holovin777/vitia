#!/usr/bin/env bash
set -euo pipefail
[[ $EUID -eq 0 && $# -eq 0 ]]
base=/opt/vitia-core
exec 9>/run/lock/vitia-core-upgrade.lock
flock -n 9
[[ -f "$base/upgrade.pending" ]] || exit 0
old=$(cat "$base/upgrade.pending")
[[ $old =~ ^releases/[a-f0-9]{40}$ && -f "$base/$old/vitia-core-runtime.jar" ]]
systemctl stop vitia-core.service
rm -f "$base/.current-next"
ln -s "$old" "$base/.current-next"
mv -Tf "$base/.current-next" "$base/current"
sync -f "$base"
systemctl start vitia-core.service
sleep 8
systemctl is-active --quiet vitia-core.service
[[ $(systemctl show -p NRestarts --value vitia-core.service) == 0 ]]
rm "$base/upgrade.pending"
sync -f "$base"
echo "Recovered previous Core bundle. Minecraft unchanged."

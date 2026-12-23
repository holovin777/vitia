#!/usr/bin/env bash
set -euo pipefail
[[ $EUID -eq 0 && $# -eq 0 ]]
base=/opt/vitia-core
exec 9>/run/lock/vitia-core-upgrade.lock
flock -n 9
[[ -f "$base/upgrade.pending" ]] || exit 0
old=$(cat "$base/upgrade.pending")
[[ $old =~ ^releases/[a-f0-9]{40}$ && -f "$base/$old/vitia-core-runtime.jar" ]]
# Called before Core starts, never recursively start or stop a systemd unit.
rm -f "$base/.current-next"
ln -s "$old" "$base/.current-next"
mv -Tf "$base/.current-next" "$base/current"
sync -f "$base"
rm "$base/upgrade.pending"
sync -f "$base"
echo "Restored previous Core bundle before startup."

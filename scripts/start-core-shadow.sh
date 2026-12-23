#!/usr/bin/env bash
set -euo pipefail
[[ $EUID -eq 0 && $# -eq 1 && $1 == --confirm-shadow ]] || { echo "Run as root with --confirm-shadow" >&2; exit 2; }
src=$(cd -- "$(dirname -- "$0")" && pwd)
bash "$src/check-core-host.sh"
[[ -L /opt/vitia-core/current && ! -e /opt/vitia-core/upgrade.pending ]]
[[ $(stat -c '%U:%a' /var/lib/vitia-core) == minecraft:700 ]]
systemctl is-active --quiet minecraft.service
systemctl is-active --quiet vitia-intelligence.service
systemctl is-active --quiet vitia-core.service && { echo "Core already running"; exit 0; }
unit=$(systemctl show vitia-core.service -p ExecStart --value)
[[ $unit == *ShadowRuntime* && $unit == *--watch* && $unit != *--socket* && $unit != *--navigation-journal* ]]
bash "$src/backup-core-state.sh"
systemctl start vitia-core.service
sleep 8
if ! systemctl is-active --quiet vitia-core.service || [[ $(systemctl show vitia-core.service -p NRestarts --value) != 0 ]]; then
  systemctl stop vitia-core.service
  echo "Shadow startup failed; Minecraft and Intelligence left untouched." >&2
  exit 1
fi
echo "Shadow service active; snapshot availability and runtime health still require verification."

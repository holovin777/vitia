#!/usr/bin/env bash
set -euo pipefail
[[ $EUID -eq 0 && $# -eq 0 ]] || { echo "Run as root without arguments" >&2; exit 2; }
base=/var/lib/vitia-core
[[ -d $base && ! -L $base && $(stat -c '%U:%a' "$base") == minecraft:700 ]]
[[ -L /opt/vitia-core/current && ! -e /opt/vitia-core/upgrade.pending ]]
for service in minecraft vitia-core vitia-intelligence; do
  systemctl is-active --quiet "$service.service"
done
for dir in "$base/ipc" "$base/feedback"; do
  if [[ -e $dir || -L $dir ]]; then
    [[ -d $dir && ! -L $dir && $(stat -c '%U:%a' "$dir") == minecraft:700 ]]
  else
    install -d -o minecraft -g minecraft -m 0700 "$dir"
  fi
done
if [[ -e $base/ipc/navigation.sock || -L $base/ipc/navigation.sock ]]; then
  echo "Existing socket path: inspect ownership and listener; not removing." >&2
  exit 1
fi
echo "Private navigation directories ready. No service or execution flags changed."

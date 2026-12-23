#!/usr/bin/env bash
set -euo pipefail
umask 077
[[ $EUID -eq 0 && $# -eq 0 ]]
command -v sqlite3 >/dev/null
base=/var/lib/vitia-core
[[ -d "$base" && ! -L "$base" ]]
exec 9>/run/lock/vitia-core-upgrade.lock
flock -n 9
install -d -o root -g root -m 0700 /var/backups/vitia-core
stage=$(mktemp -d /var/backups/vitia-core/.stage.XXXXXX)
trap 'rm -rf -- "$stage"' EXIT
for name in state.db routes.db navigation.db; do
  src="$base/$name"
  [[ -e "$src" || -L "$src" ]] || continue
  [[ -f "$src" && ! -L "$src" ]]
  sqlite3 -readonly -cmd '.timeout 5000' "$src" ".backup '$stage/$name'"
  [[ $(sqlite3 -readonly "$stage/$name" 'PRAGMA quick_check;') == ok ]]
done
(cd "$stage"; for db in *.db; do [[ -f "$db" ]] || continue; sha256sum "$db"; done > SHA256SUMS)
sync -f "$stage"
target="/var/backups/vitia-core/$(date -u +%Y%m%dT%H%M%SZ)-${stage##*.}"
mv -T "$stage" "$target"
sync -f /var/backups/vitia-core
echo "Core backup saved: $target"

#!/usr/bin/env bash
set -euo pipefail
[[ $EUID -eq 0 && $# -eq 3 ]] || { echo "Usage: sudo bash $0 artifact-directory version commit-sha" >&2; exit 2; }
artifact=$(realpath "$1")
version=$2
commit=$3
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ && $commit =~ ^[a-f0-9]{40}$ ]]
base=/opt/vitia-core
install -d -o root -g root -m 0755 "$base/releases"
exec 9>/run/lock/vitia-core-upgrade.lock
flock -n 9
[[ ! -e "$base/upgrade.pending" ]] || { echo "Recover interrupted upgrade first" >&2; exit 1; }
[[ -L "$base/current" ]] || { echo "Initial versioned installation required" >&2; exit 1; }
old=$(readlink "$base/current")
[[ $old =~ ^releases/[a-f0-9]{40}$ && -d "$base/$old" ]]
target="releases/$commit"
[[ "$old" != "$target" ]] || exit 0
[[ ! -e "$base/$target" ]]
jar="vitia-core-runtime-$version.jar"
stage=$(mktemp -d "$base/releases/.stage.XXXXXX")
trap 'rm -rf -- "$stage"' EXIT
install -d -m 0755 "$stage/runtime-lib"
(cd "$artifact"; sha256sum -c "$jar.sha256"; sha256sum -c runtime-lib.sha256)
install -m 0644 "$artifact/$jar" "$stage/vitia-core-runtime.jar"
for lib in "$artifact"/runtime-lib/*.jar; do
  name=${lib##*/}
  [[ $name =~ ^(sqlite-jdbc|slf4j-api|slf4j-nop)-[0-9][a-zA-Z0-9.-]*\.jar$ ]]
  [[ $(grep -Ec "^[a-f0-9]{64}  runtime-lib/${name//./\\.}$" "$artifact/runtime-lib.sha256") -eq 1 ]]
  install -m 0644 "$lib" "$stage/runtime-lib/$name"
done
chmod 0755 "$stage"
java --enable-native-access=ALL-UNNAMED -cp "$stage/vitia-core-runtime.jar:$stage/runtime-lib/*" com.holovin.vitia.runtime.ShadowRuntime </dev/null
# Check the currently deployed shadow database with both versions before switching.
for bundle in "$base/$old" "$stage"; do
  runuser -u minecraft -- java --enable-native-access=ALL-UNNAMED -cp "$bundle/vitia-core-runtime.jar:$bundle/runtime-lib/*" com.holovin.vitia.runtime.RuntimeSchemaCheck /var/lib/vitia-core/state.db /var/lib/vitia-core/routes.db /var/lib/vitia-core/navigation.db
done
mv -T "$stage" "$base/$target"
switch_release(){
  ln -s "$1" "$base/.current-next"
  mv -Tf "$base/.current-next" "$base/current"
}
# Only the standalone service is touched. Existing SQLite state is preserved.
printf '%s\n' "$old" > "$base/.upgrade-pending-next"
chmod 0600 "$base/.upgrade-pending-next"
mv -Tf "$base/.upgrade-pending-next" "$base/upgrade.pending"
sync -f "$base"
systemctl stop vitia-core.service
if switch_release "$target" && systemctl start vitia-core.service && sleep 8 && systemctl is-active --quiet vitia-core.service && [[ $(systemctl show -p NRestarts --value vitia-core.service) == 0 ]]; then
  sync -f "$base"
  rm "$base/upgrade.pending"
  sync -f "$base"
  echo "Core runtime switched to $commit; Minecraft unchanged."
else
  systemctl stop vitia-core.service || true
  rm -f "$base/.current-next"
  switch_release "$old"
  systemctl start vitia-core.service
  systemctl is-active --quiet vitia-core.service
  sync -f "$base"
  rm "$base/upgrade.pending"
  sync -f "$base"
  echo "Core runtime rolled back; inspect journal." >&2
  exit 1
fi

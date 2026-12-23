#!/usr/bin/env bash
set -euo pipefail
[[ $EUID -eq 0 && $# -eq 4 ]] || { echo "Usage: sudo bash $0 runtime.jar expected-sha256 artifact-directory commit-sha" >&2; exit 2; }
jar=$(realpath "$1")
digest=$2
artifact=$(realpath "$3")
commit=$4
[[ $commit =~ ^[a-f0-9]{40}$ ]]
base=/opt/vitia-core
exec 9>/run/lock/vitia-core-upgrade.lock
flock -n 9
[[ ! -e "$base/current" && ! -L "$base/current" ]] || { echo "Use upgrade-core-shadow.sh for existing versioned installations" >&2; exit 1; }
[[ $digest =~ ^[a-fA-F0-9]{64}$ ]]
[[ $(sha256sum "$jar" | cut -d' ' -f1) == "${digest,,}" ]]
id minecraft >/dev/null
if systemctl is-active --quiet vitia-core.service; then
  echo "Stop the shadow runtime explicitly before replacing it." >&2; exit 1
fi
# Only accept the expected dependency filenames from a trusted verified artifact.
mapfile -t libs < <(find "$artifact/runtime-lib" -maxdepth 1 -type f -name '*.jar' -printf '%f\n' | sort)
[[ ${#libs[@]} -gt 0 ]]
for lib in "${libs[@]}"; do
  [[ $lib =~ ^(sqlite-jdbc|slf4j-api|slf4j-nop)-[0-9][a-zA-Z0-9.-]*\.jar$ ]]
  [[ $(grep -Ec "^[a-f0-9]{64}  runtime-lib/${lib//./\\.}$" "$artifact/runtime-lib.sha256") -eq 1 ]]
  (cd "$artifact"; grep -E "^[a-f0-9]{64}  runtime-lib/${lib//./\\.}$" runtime-lib.sha256 | sha256sum -c -)
done
install -d -o root -g root -m 0755 "$base/releases"
install -d -o minecraft -g minecraft -m 0700 /var/lib/vitia-core
[[ ! -e "$base/releases/$commit" ]]
stage=$(mktemp -d "$base/releases/.stage.XXXXXX")
trap 'rm -rf -- "$stage"' EXIT
install -d -m 0755 "$stage/runtime-lib"
install -m 0644 "$jar" "$stage/vitia-core-runtime.jar"
for lib in "${libs[@]}"; do
  install -m 0644 "$artifact/runtime-lib/$lib" "$stage/runtime-lib/$lib"
done
chmod 0755 "$stage"
java -cp "$stage/vitia-core-runtime.jar:$stage/runtime-lib/*" com.holovin.vitia.runtime.ShadowRuntime </dev/null
mv -T "$stage" "$base/releases/$commit"
ln -s "releases/$commit" "$base/current"
install -o root -g root -m 0644 "$(dirname "$0")/vitia-core.service" /etc/systemd/system/vitia-core.service
install -d -o root -g root -m 0755 /usr/local/lib/vitia-core
install -o root -g root -m 0755 "$(dirname "$0")/recover-core-boot.sh" /usr/local/lib/vitia-core/recover-core-boot.sh
install -o root -g root -m 0644 "$(dirname "$0")/vitia-core-recovery.service" /etc/systemd/system/vitia-core-recovery.service
systemctl daemon-reload
echo "Installed versioned shadow runtime. Not started. Minecraft unchanged."
echo "Start explicitly: systemctl enable --now vitia-core.service"

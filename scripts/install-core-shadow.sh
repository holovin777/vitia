#!/usr/bin/env bash
set -euo pipefail
[[ $EUID -eq 0 && $# -eq 3 ]] || { echo "Usage: sudo bash $0 runtime.jar expected-sha256 artifact-directory" >&2; exit 2; }
jar=$(realpath "$1")
digest=$2
artifact=$(realpath "$3")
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
install -d -o root -g root -m 0755 /opt/vitia-core /opt/vitia-core/runtime-lib
install -d -o minecraft -g minecraft -m 0700 /var/lib/vitia-core
install -o root -g root -m 0644 "$jar" /opt/vitia-core/vitia-core-runtime.jar
for lib in "${libs[@]}"; do
  install -o root -g root -m 0644 "$artifact/runtime-lib/$lib" "/opt/vitia-core/runtime-lib/$lib"
done
install -o root -g root -m 0644 "$(dirname "$0")/vitia-core.service" /etc/systemd/system/vitia-core.service
systemctl daemon-reload
echo "Installed shadow runtime. Not started. Minecraft unchanged."
echo "Start explicitly: systemctl enable --now vitia-core.service"

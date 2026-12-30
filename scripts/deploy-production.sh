#!/usr/bin/env bash
# Owner-installed production deployment helper. Never run from a PR checkout.
set -Eeuo pipefail
umask 077
[[ $(id -u) == 0 ]] || { echo "Run as root via the installed systemd service." >&2; exit 1; }
service=minecraft
state=/var/lib/vitia-deploy
install -d -o root -g root -m 755 "$state"
exec 9>"$state/lock"
flock -n 9 || exit 0
# Respect maintenance shutdowns; a release must not restart a deliberately stopped server.
systemctl is-active --quiet "$service" || { echo "Minecraft is not running; deployment postponed."; exit 0; }
user=$(systemctl show "$service" -p User --value)
[[ -n "$user" && $(id -u "$user") != 0 ]] || { echo "Refusing deployment: minecraft must use a non-root service account." >&2; exit 1; }
work=$(systemctl show "$service" -p WorkingDirectory --value)
[[ "$work" == /* && "$work" != / && -d "$work/plugins" ]] || { echo "Invalid Minecraft WorkingDirectory." >&2; exit 1; }
plugins="$work/plugins"
runuser -u "$user" -- test -w "$plugins" || { echo "Minecraft account cannot write plugins." >&2; exit 1; }
shopt -s nullglob nocaseglob
jars=("$plugins"/vitia*.jar)
[[ ${#jars[@]} == 1 && -f "${jars[0]}" && ! -L "${jars[0]}" ]] || { echo "Expected exactly one existing Vitia JAR." >&2; exit 1; }
old="${jars[0]}"
oldname=${old##*/}
[[ "$oldname" =~ ^[Vv]itia-([0-9]+\.[0-9]+\.[0-9]+)\.jar$ ]] || { echo "Cannot identify installed version: $oldname" >&2; exit 1; }
current=${BASH_REMATCH[1]}
tmp=$(mktemp -d "$state/download.XXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
curl -fsSL --connect-timeout 10 --max-time 40 --retry 2 -H 'Accept: application/vnd.github+json' -H 'Cache-Control: no-cache' \
  https://api.github.com/repos/holovin777/vitia/releases/latest -o "$tmp/release.json" || { echo "No accessible published release; unchanged."; exit 0; }
version=$(python3 - "$tmp/release.json" "$current" <<'PY'
import json,re,sys
r=json.load(open(sys.argv[1]))
m=re.fullmatch(r'production-v(\d+\.\d+\.\d+)',r.get('tag_name',''))
print(f"Production release check: installed={sys.argv[2]}; latest={m[1] if m else 'unrecognized'}; draft={bool(r.get('draft'))}; prerelease={bool(r.get('prerelease'))}",file=sys.stderr)
if m and not r.get('draft') and not r.get('prerelease') and tuple(map(int,m[1].split('.')))>tuple(map(int,sys.argv[2].split('.'))):
    v=m[1]
    expected={f'vitia-{v}.jar',f'vitia-{v}.jar.sha256'}
    if expected.issubset({a['name'] for a in r.get('assets',[])}):
        print(v)
    else:
        print("Latest production release is missing required assets.",file=sys.stderr)
PY
)
[[ -n "$version" ]] || { echo "No newer approved production release."; exit 0; }
[[ ! -e "$state/failed-$version" ]] || { echo "Version $version previously failed; owner review required."; exit 0; }
name="vitia-$version.jar"
url="https://github.com/holovin777/vitia/releases/download/production-v$version"
curl -fsSL --connect-timeout 10 --max-time 120 --max-filesize 52428800 --retry 2 "$url/$name" -o "$tmp/$name"
curl -fsSL --connect-timeout 10 --max-time 30 --max-filesize 4096 "$url/$name.sha256" -o "$tmp/$name.sha256"
python3 - "$tmp" "$name" "$version" <<'PY'
import hashlib,pathlib,re,sys,zipfile
d=pathlib.Path(sys.argv[1]); name=sys.argv[2]; version=sys.argv[3]
parts=(d/(name+'.sha256')).read_text().split()
if len(parts)!=2 or parts[1]!=name or not re.fullmatch(r'[0-9a-f]{64}',parts[0]):
    raise SystemExit('Invalid checksum file')
if hashlib.sha256((d/name).read_bytes()).hexdigest()!=parts[0]:
    raise SystemExit('JAR checksum mismatch')
with zipfile.ZipFile(d/name) as z:
    info=z.getinfo('plugin.yml')
    if info.file_size>65536: raise SystemExit('Invalid plugin descriptor')
    y=z.read(info).decode()
    if not re.search(r'^name:\s*Vitia\s*$',y,re.M) or not re.search(r'^version:\s*[\'"]?'+re.escape(version)+r'[\'"]?\s*$',y,re.M):
        raise SystemExit('Unexpected plugin identity or version')
PY
# Make the verified public JAR readable by the service account; all writes to
# its plugin directory are performed as that account, never as root.
chmod 755 "$tmp"
chmod 644 "$tmp/$name"
backup_root=/var/backups/vitia-deploy
install -d -o root -g root -m 700 "$backup_root"
backup=$(mktemp -d "$backup_root/$current-to-$version.XXXXXX")
# Read the old JAR with the service account, not with elevated file access.
runuser -u "$user" -- cat -- "$old" > "$tmp/previous.jar"
test -s "$tmp/previous.jar"
cp -- "$tmp/previous.jar" "$backup/$oldname"
chmod 644 "$tmp/previous.jar"
stage="$plugins/.vitia-deploy-$version.tmp"
stopped=0
changed=0
rollback() {
  local rc="${1:-$?}"
  trap - ERR INT TERM
  set +e
  touch "$state/failed-$version"
  echo "Deployment failed; backup: $backup" >&2
  if (( stopped )); then
    systemctl stop "$service"
    runuser -u "$user" -- rm -f -- "$stage"
    if (( changed )); then
      runuser -u "$user" -- rm -f -- "$plugins/$name"
      runuser -u "$user" -- cp -- "$tmp/previous.jar" "$old"
      if [[ -d "$backup/Vitia" && ! -L "$backup/Vitia" ]]; then
        # Keep failed data for diagnosis; do not delete or silently overwrite it.
        echo "Vitia data backup retained at $backup/Vitia; review compatibility manually." >&2
      fi
    fi
    systemctl start "$service"
  fi
  exit "${rc:-1}"
}
trap 'rollback $?' ERR
trap 'rollback 130' INT
trap 'rollback 143' TERM
stopped=1
systemctl stop "$service"
if [[ -d "$plugins/Vitia" && ! -L "$plugins/Vitia" ]]; then cp -a -- "$plugins/Vitia" "$backup/"; fi
[[ ! -e "$plugins/$name" && ! -L "$plugins/$name" ]]
# Stage outside the .jar pattern so Paper cannot load a half-copied JAR.
runuser -u "$user" -- bash -c 'set -e; test ! -e "$2" && test ! -L "$2"; (set -o noclobber; cat "$1" > "$2"); chmod 644 "$2"' _ "$tmp/$name" "$stage"
changed=1
runuser -u "$user" -- rm -- "$old"
runuser -u "$user" -- mv -T -- "$stage" "$plugins/$name"
since=$(date '+%Y-%m-%d %H:%M:%S')
systemctl start "$service"
ok=0
for ((i=0;i<60;i++)); do
    sleep 3
    if ! systemctl is-active --quiet "$service"; then break; fi
    log=$(journalctl -u "$service" --since "$since" --no-pager -o cat)
    if grep -Fq 'Error occurred while enabling Vitia' <<<"$log" || grep -Fq "Disabling Vitia v$version" <<<"$log"; then break; fi
    if grep -Fq "Enabling Vitia v$version" <<<"$log" && grep -Fq 'Done (' <<<"$log"; then ok=1; break; fi
done
[[ "$ok" == 1 ]]
trap - ERR INT TERM
echo "Installed Vitia $version; startup log verified. Backup: $backup"

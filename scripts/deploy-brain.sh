#!/usr/bin/env bash
# Owner-installed brain-only delivery helper. Never stops/reloads Minecraft.
set -Eeuo pipefail
umask 077
[[ $(id -u) == 0 ]] || { echo "Run via the installed root systemd service." >&2; exit 1; }
service=minecraft
state=/var/lib/vitia-brain-deploy
install -d -o root -g root -m 755 "$state"
exec 9>"$state/lock"
flock -n 9 || exit 0
systemctl is-active --quiet "$service" || exit 0
user=$(systemctl show "$service" -p User --value)
[[ -n "$user" && $(id -u "$user") != 0 ]] || exit 1
work=$(systemctl show "$service" -p WorkingDirectory --value)
[[ "$work" == /* && "$work" != / && -d "$work/plugins" ]] || exit 1
shopt -s nullglob nocaseglob
jars=("$work/plugins"/vitia*.jar)
[[ ${#jars[@]} == 1 && -f "${jars[0]}" && ! -L "${jars[0]}" ]] || exit 1
core=${jars[0]##*/}
[[ "$core" =~ ^[Vv]itia-([0-9]+\.[0-9]+\.[0-9]+)\.jar$ ]] || exit 1
core_version=${BASH_REMATCH[1]}
python3 - "$core_version" <<'PY' || exit 0
import sys
sys.exit(tuple(map(int,sys.argv[1].split('.'))) < (1,2,198))
PY
tmp=$(mktemp -d "$state/download.XXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
curl -fsSL --connect-timeout 10 --max-time 40 --max-filesize 10485760 --retry 2 \
  -H 'Accept: application/vnd.github+json' \
  'https://api.github.com/repos/holovin777/vitia/releases?per_page=50' -o "$tmp/releases.json"
previous=0.0.0
if [[ -f "$state/delivered" ]]; then read -r previous < "$state/delivered"; fi
version=$(python3 - "$tmp/releases.json" "$previous" "$core_version" <<'PY'
import json,re,sys
def key(v): return tuple(map(int,v.split('.')))
candidates=[]
for r in json.load(open(sys.argv[1])):
    m=re.fullmatch(r'brain-v([0-9]{1,6}\.[0-9]{1,6}\.[0-9]{1,6})',r.get('tag_name',''))
    if not m or r.get('draft') or r.get('prerelease'): continue
    v=m[1]
    core=key(sys.argv[3])
    # Brain version families are independent, but each API has a minimum core.
    minimum = (1,2,207) if key(v) >= (1,3,0) else (1,2,200) if key(v) >= (1,2,0) else (1,2,199) if key(v) >= (1,1,0) else (1,2,198)
    if core < minimum: continue
    expected={f'vitia-brain-{v}.jar',f'vitia-brain-{v}.jar.sha256'}
    if expected.issubset({a['name'] for a in r.get('assets',[])}) and key(v)>key(sys.argv[2]):
        candidates.append(v)
if candidates: print(max(candidates,key=key))
PY
)
[[ -n "$version" ]] || exit 0
name="vitia-brain-$version.jar"
url="https://github.com/holovin777/vitia/releases/download/brain-v$version"
curl -fsSL --connect-timeout 10 --max-time 60 --max-filesize 1048576 --retry 2 "$url/$name" -o "$tmp/$name"
curl -fsSL --connect-timeout 10 --max-time 30 --max-filesize 4096 "$url/$name.sha256" -o "$tmp/$name.sha256"
digest=$(python3 - "$tmp" "$name" <<'PY'
import hashlib,pathlib,re,sys,zipfile
d=pathlib.Path(sys.argv[1]); name=sys.argv[2]; jar=d/name
parts=(d/(name+'.sha256')).read_text().split()
if len(parts)!=2 or parts[1]!=name or not re.fullmatch(r'[0-9a-f]{64}',parts[0]):
    raise SystemExit('Invalid checksum file')
if hashlib.sha256(jar.read_bytes()).hexdigest()!=parts[0]:
    raise SystemExit('Brain JAR checksum mismatch')
with zipfile.ZipFile(jar) as z:
    names=z.namelist()
    if 'plugin.yml' in names or 'com/holovin/vitia/brain/BrainModule.class' not in names:
        raise SystemExit('Unexpected brain JAR identity')
    if sum(i.file_size for i in z.infolist()) > 4*1024*1024:
        raise SystemExit('Brain JAR expands beyond limit')
print(parts[0])
PY
)
chmod 755 "$tmp"
chmod 644 "$tmp/$name"
# All server-directory writes use the Minecraft service account.
# Do not replace a versioned JAR or a still-pending request.
runuser -u "$user" -- bash -c '
    set -Eeuo pipefail
    umask 077
    dir=$1; source=$2; name=$3; version=$4; digest=$5
    parent=${dir%/*}
    [[ -d "$parent" && ! -L "$parent" && ! -L "$dir" ]] || { echo "Invalid Vitia brain directory: $dir" >&2; exit 1; }
    mkdir -p -- "$dir" || { echo "Cannot create brain directory: $dir" >&2; exit 1; }
    [[ ! -e "$dir/request.txt" && ! -L "$dir/request.txt" && ! -e "$dir/.request-processing.txt" && ! -L "$dir/.request-processing.txt" ]] || exit 75
    if [[ -e "$dir/$name" || -L "$dir/$name" ]]; then
        [[ -f "$dir/$name" && ! -L "$dir/$name" ]]
        actual=$(sha256sum -- "$dir/$name"); [[ "${actual%% *}" == "$digest" ]]
    else
        stage=$(mktemp "$dir/.brain-XXXXXX")
        trap '\''rm -f -- "$stage"'\'' EXIT
        cat -- "$source" > "$stage"
        ln -- "$stage" "$dir/$name"
        rm -- "$stage"
        trap - EXIT
    fi
    request=$(mktemp "$dir/.request-XXXXXX")
    trap '\''rm -f -- "$request"'\'' EXIT
    printf "%s\n" "$version" > "$request"
    ln -- "$request" "$dir/request.txt"
' _ "$work/plugins/Vitia/brains" "$tmp/$name" "$name" "$version" "$digest" || {
    rc=$?
    if [[ "$rc" == 75 ]]; then echo "Existing brain request pending; will retry."; exit 0; fi
    exit "$rc"
}
printf '%s\n' "$version" > "$state/delivered.tmp"
mv -T -- "$state/delivered.tmp" "$state/delivered"
echo "Brain $version verified and queued. Check Vitia brain status for activation; no server restart."

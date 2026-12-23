#!/usr/bin/env bash
set -euo pipefail
umask 077
[[ $EUID -eq 0 ]]
export GH_PROMPT_DISABLED=1
repo=holovin777/vitia
[[ -L /opt/vitia-core/current ]] || exit 0
systemctl is-active --quiet vitia-core.service || exit 0
head=$(gh api "repos/$repo/commits/main" --jq .sha)
[[ $head =~ ^[a-f0-9]{40}$ ]]
[[ $(readlink /opt/vitia-core/current) != "releases/$head" ]] || exit 0
run=$(gh run list -R "$repo" --workflow verify.yml --branch main --event push --limit 1 --json databaseId,headSha,status,conclusion)
id=$(python3 - "$head" "$run" <<'PY'
import json,sys
runs=json.loads(sys.argv[2])
if runs:
    r=runs[0]
    if r["headSha"]==sys.argv[1] and r["status"]=="completed" and r["conclusion"]=="success":
        print(r["databaseId"])
PY
)
[[ -n $id ]] || { echo "No verified current main run"; exit 0; }
[[ $id =~ ^[0-9]+$ ]]
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
gh run download "$id" -R "$repo" --pattern "vitia-*-$head" --dir "$tmp"
mapfile -t jars < <(find "$tmp" -type f -name 'vitia-core-runtime-*.jar')
[[ ${#jars[@]} -eq 1 ]]
artifact=$(dirname "${jars[0]}")
name=$(basename "${jars[0]}")
[[ $name =~ ^vitia-core-runtime-([0-9]+\.[0-9]+\.[0-9]+)\.jar$ ]]
version=${BASH_REMATCH[1]}
[[ $(gh api "repos/$repo/commits/main" --jq .sha) == "$head" ]] || exit 0
# Only a locally installed, root-owned upgrader is executed.
 /usr/local/lib/vitia-core/upgrade-core-shadow.sh "$artifact" "$version" "$head"

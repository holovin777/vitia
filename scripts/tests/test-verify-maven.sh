#!/usr/bin/env bash
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
export PATH="$tmp:$PATH" COUNTER="$tmp/count"
cat > "$tmp/mvn" <<'SH'
#!/usr/bin/env bash
n=$(cat "$COUNTER" 2>/dev/null || echo 0)
echo "$((n+1))" > "$COUNTER"
case "$MODE" in
  success) exit 0;;
  rate) if (( n==0 )); then echo '[ERROR] Could not transfer artifact: status code: 429'; exit 7; fi;;
  exhausted) echo '[ERROR] Could not transfer artifact: status code: 429'; exit 7;;
  compile) echo '[ERROR] COMPILATION ERROR'; exit 2;;
  tests) echo '[ERROR] There are test failures'; echo '[ERROR] example HTTP 429'; exit 3;;
esac
SH
printf '#!/usr/bin/env bash\nexit 0\n' > "$tmp/sleep"
chmod +x "$tmp/mvn" "$tmp/sleep"
check() {
    rm -f "$COUNTER"
    local status=0
    MODE="$1" bash "$root/scripts/verify-maven.sh" || status=$?
    [[ "$status" == "$2" && "$(cat "$COUNTER")" == "$3" ]]
}
check success 0 1
check rate 0 2
check exhausted 7 3
check compile 2 1
check tests 3 1
echo "Maven retry classification passed."

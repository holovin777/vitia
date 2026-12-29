#!/usr/bin/env bash
set -euo pipefail
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
src=$(cd -- "$(dirname -- "$0")/.." && pwd)
cat > "$tmp/systemctl" <<'STUB'
#!/usr/bin/env bash
printf 'ActiveState=%s\nInvocationID=0123456789abcdef0123456789abcdef\nMemoryCurrent=100\nNRestarts=0\n' "${TEST_SERVICE:-active}"
STUB
cat > "$tmp/journalctl" <<'STUB'
#!/usr/bin/env bash
[[ "$1" == "_SYSTEMD_INVOCATION_ID=0123456789abcdef0123456789abcdef" ]] || exit 3
stamp=$(date +%s%3N)
if [[ "${TEST_MODE:-fresh}" == stale ]]; then stamp=$((stamp-30000)); fi
printf 'shadow heartbeat=%s sensor=FRESH\n' "$stamp"
if [[ "${TEST_MODE:-fresh}" == legacy ]]; then exit 0; fi
if [[ "${TEST_MODE:-fresh}" == malformed ]]; then
  printf 'shadow diagnostics VITIA-CORE-STATUS\t1\t%s\tprivate/path\n' "$stamp"
  exit 0
fi
printf 'shadow diagnostics VITIA-CORE-STATUS\t1\t%s\t1.3.16\t1\t1\tFRESH\t100\tREADY\tMAINTAIN\tNONE\tPUBLISHED\tIDLE\tIDLE\tWAITING_FOR_INTENT\tWAITING_FOR_INTELLIGENCE\n' "$stamp"
STUB
chmod +x "$tmp/systemctl" "$tmp/journalctl"
export PATH="$tmp:$PATH"
bash "$src/core-report-json.sh" | python3 -c 'import json,sys; r=json.load(sys.stdin); assert r["version"]=="1.3.16" and r["service"]=="active" and r["offers"]==["MAINTAIN"] and r["compatibility"]=="MATCH"'
for mode in stale legacy malformed; do
  TEST_MODE=$mode bash "$src/core-report-json.sh" | python3 -c 'import json,sys; r=json.load(sys.stdin); assert r["version"]=="UNKNOWN" and r["ipc"]=="UNKNOWN"'
done
TEST_SERVICE=failed bash "$src/core-report-json.sh" | python3 -c 'import json,sys; r=json.load(sys.stdin); assert r["version"]=="UNKNOWN" and r["service"]=="failed"'
printf '{"schema":1,"existing":true}\n' > "$tmp/report.json"
bash "$src/append-core-report.sh" "$tmp/report.json"
python3 -c 'import json,sys; r=json.load(open(sys.argv[1])); assert r["existing"] and r["coreRuntime"]["version"]=="1.3.16" and r["coreRuntime"]["reason"]=="WAITING_FOR_INTELLIGENCE"' "$tmp/report.json"

#!/usr/bin/env bash
set -euo pipefail
umask 077
[[ $# -eq 1 ]] || { echo "Usage: append-core-report.sh report.json" >&2; exit 2; }
src=$(cd -- "$(dirname -- "$0")" && pwd)
python3 - "$1" "$src/core-report-json.sh" <<'PY'
import json, os, pathlib, stat, subprocess, sys, tempfile
p = pathlib.Path(sys.argv[1])
if not stat.S_ISREG(p.lstat().st_mode):
    raise SystemExit("Expected regular report file")
with p.open() as f:
    report = json.load(f)
if not isinstance(report, dict):
    raise SystemExit("Expected JSON object")
result = subprocess.run(["bash",sys.argv[2]], capture_output=True,text=True,check=True,timeout=15)
core = json.loads(result.stdout)
if not isinstance(core,dict) or core.get("schema") != 1:
    raise SystemExit("Unsupported Core report")
allowed = {"schema","sampledAt","service","sensor","heartbeatAgeMs","memoryBytes","restarts","version","ipc","compatibility","protocol","paperProtocol","snapshotAgeAtCheckMs","assessment","offers","intent","mailbox","navigation","craft","spatial","reason"}
report["coreRuntime"] = {k:v for k,v in core.items() if k in allowed}
fd, tmp = tempfile.mkstemp(prefix=".core-report-",dir=p.parent)
try:
    with os.fdopen(fd,"w") as f:
        json.dump(report,f,ensure_ascii=False,separators=(",",":"))
        f.write("\n")
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp,p)
finally:
    if os.path.exists(tmp):
        os.unlink(tmp)
PY

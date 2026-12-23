#!/usr/bin/env bash
set -euo pipefail
[[ $# -eq 0 ]]
python3 - <<'PY'
import json, re, subprocess, time
def run(*args):
    return subprocess.run(args, capture_output=True, text=True, timeout=5)
report = {"schema": 1, "sampledAt": int(time.time()*1000), "service": "UNKNOWN", "sensor": "UNKNOWN", "heartbeatAgeMs": None}
try:
    result = run("systemctl", "show", "vitia-core.service", "-p", "ActiveState", "-p", "InvocationID", "-p", "MemoryCurrent", "-p", "NRestarts")
    if result.returncode == 0:
        fields = dict(line.split("=",1) for line in result.stdout.splitlines() if "=" in line)
        state = fields.get("ActiveState", "")
        report["service"] = state if state in {"active","inactive","failed","activating","deactivating","reloading"} else "UNKNOWN"
        for key, name in (("MemoryCurrent","memoryBytes"),("NRestarts","restarts")):
            value = fields.get(key,"")
            if value.isascii() and value.isdigit() and len(value)<=20:
                report[name] = int(value)
        invocation = fields.get("InvocationID","")
        if report["service"] == "active" and re.fullmatch(r"[a-f0-9]{32}", invocation) and int(invocation,16):
            logs = run("journalctl", "_SYSTEMD_INVOCATION_ID="+invocation, "-u", "vitia-core.service", "--since", "30 seconds ago", "-o", "cat", "--no-pager")
            if logs.returncode == 0:
                matches = re.findall(r"^shadow heartbeat=([0-9]{1,16}) sensor=(WAITING|INVALID|STALE|BODY_UNAVAILABLE|FRESH)$", logs.stdout, re.M)
                if matches:
                    stamp, sensor = matches[-1]
                    age = int(time.time()*1000)-int(stamp)
                    report["heartbeatAgeMs"] = age if age>=0 else None
                    report["sensor"] = sensor if 0<=age<=25000 else "HEARTBEAT_STALE"
                else:
                    report["sensor"] = "HEARTBEAT_MISSING"
except (OSError, subprocess.TimeoutExpired, ValueError):
    pass
print(json.dumps(report, separators=(",",":")))
PY

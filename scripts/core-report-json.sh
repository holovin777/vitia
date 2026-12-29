#!/usr/bin/env bash
set -euo pipefail
[[ $# -eq 0 ]]
python3 - <<'PY'
import json, re, subprocess, time
def run(*args):
    return subprocess.run(args, capture_output=True, text=True, timeout=5)
report = {"version": "UNKNOWN", "ipc": "UNKNOWN", "compatibility": "UNKNOWN", "schema": 1, "sampledAt": int(time.time()*1000), "service": "UNKNOWN", "sensor": "UNKNOWN", "heartbeatAgeMs": None}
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
                # Only trust the latest diagnostic in this systemd invocation and
                # only while the matching heartbeat is current. No paths or raw log text.
                records = [line.removeprefix("shadow diagnostics ").split("\\t")
                           for line in logs.stdout.splitlines() if line.startswith("shadow diagnostics ")]
                if records and matches:
                    f = records[-1]
                    if (len(f) == 16 and f[:2] == ["VITIA-CORE-STATUS","1"]
                            and f[2] == stamp and report["sensor"] != "HEARTBEAT_STALE"
                            and re.fullmatch(r"UNKNOWN|[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}", f[3])
                            and re.fullmatch(r"[1-9][0-9]{0,8}", f[4])
                            and re.fullmatch(r"-?[0-9]{1,10}", f[5])
                            and f[6] in {"MISSING","INVALID","PROTOCOL_MISMATCH","FUTURE","STALE","BODY_UNAVAILABLE","FRESH"}
                            and re.fullmatch(r"-1|[0-9]{1,16}", f[7])
                            and all(re.fullmatch(r"[A-Z_0-9]{1,64}", f[i]) for i in [8,10,11,12,13,14,15])
                            and (f[9] == "-" or (len(set(f[9].split(","))) == len(f[9].split(","))
                                and set(f[9].split(",")) <= {"EAT","GATHER","MAINTAIN","EXPLORE","MINE","BUILD","STORE","CRAFT"}))):
                        report.update(version=f[3], protocol=int(f[4]), paperProtocol=None if f[5]=="-1" else int(f[5]), ipc=f[6],
                            compatibility="MISMATCH" if f[6]=="PROTOCOL_MISMATCH" else "UNKNOWN" if f[5]=="-1" else "MATCH" if f[4]==f[5] else "MISMATCH",
                            snapshotAgeAtCheckMs=None if f[7]=="-1" else int(f[7]), assessment=f[8], offers=[] if f[9]=="-" else f[9].split(","),
                            intent=f[10], mailbox=f[11], navigation=f[12], craft=f[13], spatial=f[14], reason=f[15])
except (OSError, subprocess.TimeoutExpired, ValueError):
    pass
print(json.dumps(report, separators=(",",":")))
PY

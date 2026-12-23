#!/usr/bin/env bash
set -euo pipefail
[[ $# -eq 0 ]]
systemctl is-active --quiet vitia-core.service || { echo "CORE_INACTIVE"; exit 1; }
invocation=$(systemctl show vitia-core.service -p InvocationID --value)
[[ $invocation =~ ^[a-f0-9]{32}$ && $invocation != 00000000000000000000000000000000 ]]
line=$(journalctl "_SYSTEMD_INVOCATION_ID=$invocation" -u vitia-core.service --since '30 seconds ago' -o cat --no-pager | grep -E '^shadow heartbeat=[0-9]+ sensor=(WAITING|INVALID|STALE|BODY_UNAVAILABLE|FRESH)$' | tail -n 1) || { echo "HEARTBEAT_MISSING"; exit 1; }
[[ $line =~ ^shadow\ heartbeat=([0-9]+)\ sensor=([A-Z_]+)$ ]]
stamp=${BASH_REMATCH[1]}
sensor=${BASH_REMATCH[2]}
now=$(date +%s%3N)
(( now >= stamp && now - stamp <= 25000 )) || { echo "HEARTBEAT_STALE"; exit 1; }
echo "CORE_ALIVE sensor=$sensor heartbeat_age_ms=$((now-stamp))"
[[ $sensor == FRESH ]]

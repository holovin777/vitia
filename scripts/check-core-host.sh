#!/usr/bin/env bash
set -euo pipefail
[[ $# -eq 0 ]]
available=$(awk '/^MemAvailable:/ {print $2}' /proc/meminfo)
[[ $available =~ ^[0-9]+$ ]]
echo "Available RAM: $((available / 1024)) MiB"
for service in minecraft.service vitia-intelligence.service vitia-core.service; do
  echo "Service: $service"
  systemctl show "$service" -p ActiveState -p MemoryCurrent -p MemoryMax -p NRestarts
done
df -h /var/lib /opt
if (( available < 384 * 1024 )); then
  echo "Insufficient headroom for experimental Core startup (384 MiB minimum)." >&2
  exit 1
fi
echo "Preliminary memory check passed; not a guarantee under peak load."

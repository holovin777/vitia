#!/usr/bin/env bash
# Retry rate-limited dependency resolution only; never mask test/compiler failure.
set -euo pipefail
log=$(mktemp)
trap 'rm -f "$log"' EXIT
for attempt in 1 2 3; do
    args=(-B -ntp clean verify)
    if (( attempt > 1 )); then args+=(-U); fi
    set +e
    mvn "${args[@]}" 2>&1 | tee "$log"
    status=${PIPESTATUS[0]}
    set -e
    if (( status == 0 )); then exit 0; fi
    if (( attempt == 3 )) || ! grep -Ei '(^|[[:space:]])\[ERROR\].*(could not transfer artifact|(plugin|dependency|dependencies).*could not be resolved|could not resolve)' "$log" >/dev/null ||
        ! grep -Ei '\[ERROR\].*(status( code)?:? 429|429 Too Many Requests|HTTP 429)' "$log" >/dev/null ||
        grep -Ei 'COMPILATION ERROR|Failures: [1-9]|Errors: [1-9]|There are test failures' "$log" >/dev/null; then
        exit "$status"
    fi
    echo "Maven dependency resolution was rate-limited (HTTP 429); retry $((attempt+1))/3 after backoff."
    sleep "$((attempt*30))"
done

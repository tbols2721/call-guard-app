#!/usr/bin/env bash
# Retry only a reproducible repository download rate limit. No test or build
# assertion failure is eligible. No alternate repository and no ignored errors.
set -euo pipefail
log=$(mktemp "${RUNNER_TEMP:-/tmp}/callguard-gradle.XXXXXX")
trap 'rm -f "$log"' EXIT
for attempt in 1 2 3; do
  if ./gradlew "$@" > "$log" 2>&1; then
    cat "$log"
    exit 0
  else
    status=$?
    cat "$log"
  fi
  if [[ "$attempt" == 3 ]] ||
     ! grep -Fq 'Received status code 429 from server: Too Many Requests' "$log" ||
     ! grep -Eq 'Could not (resolve|get resource|GET)' "$log" ||
     grep -Eq '(^> Task .* FAILED|[0-9]+ tests completed, [1-9][0-9]* failed|There were failing tests)' "$log"; then
    exit "$status"
  fi
  delay=$((attempt == 1 ? 15 : 45))
  echo "Verified dependency download HTTP 429; retry $((attempt+1))/3 after ${delay}s."
  sleep "$delay"
done

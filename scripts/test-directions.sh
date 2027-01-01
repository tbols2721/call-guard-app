#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
sdk_dir="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
android_jar="$sdk_dir/platforms/android-36/android.jar"
phone_jar="${LIBPHONENUMBER_JAR:-$project_dir/.dependencies/libphonenumber-8.13.55.jar}"
json_jar="${ANDROID_JSON_TEST_JAR:-$project_dir/.dependencies/android-json-test.jar}"
if [[ ! -f "$json_jar" ]]; then
    mkdir -p -- "$(dirname -- "$json_jar")"
    curl --fail --location --silent --show-error \
        https://repo.maven.apache.org/maven2/com/vaadin/external/google/android-json/0.0.20131108.vaadin1/android-json-0.0.20131108.vaadin1.jar \
        -o "$json_jar"
fi
python3 - "$json_jar" <<'PY'
from hashlib import sha256
from pathlib import Path
import sys
if sha256(Path(sys.argv[1]).read_bytes()).hexdigest() != 'dfb7bae2f404cfe0b72b4d23944698cb716b7665171812a0a4d0f5926c0fac79':
    raise SystemExit('Unexpected JSON test dependency checksum.')
PY
out="$project_dir/build/direction-tests"
src="$project_dir/app/src/main/java/dev/joseph/callguard"
classpath="$json_jar:$phone_jar:$android_jar"
mkdir -p -- "$out"
java com.sun.tools.javac.Main -source 11 -target 11 -classpath "$classpath" -d "$out" \
    "$src/NumberRules.java" "$src/BlockStore.java" "$src/AccessPolicy.java" \
    "$project_dir/tests/DirectionRulesTest.java" "$project_dir/tests/AccessPolicyHostTest.java"
java -ea -classpath "$out:$classpath" dev.joseph.callguard.DirectionRulesTest

java -ea -classpath "$out:$classpath" dev.joseph.callguard.AccessPolicyHostTest

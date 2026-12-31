#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
# Test the classes Gradle compiled for the app, so this suite checks what ships.
classes="$project_dir/app/build/intermediates/javac/debug/compileDebugJavaWithJavac/classes"
"$project_dir/gradlew" --quiet --project-dir "$project_dir" :app:compileDebugJavaWithJavac
if [[ ! -f "$classes/dev/joseph/callguard/PinStore.class" ]]; then
    echo "Compiled app classes were not found at $classes." >&2
    exit 1
fi
framework="${ANDROID_FRAMEWORK_TEST_JAR:-$project_dir/.dependencies/android-all-11.jar}"
if [[ ! -f "$framework" ]]; then
    mkdir -p -- "$(dirname -- "$framework")"
    curl --fail --location --silent --show-error \
        https://repo.maven.apache.org/maven2/org/robolectric/android-all/11-robolectric-6757853/android-all-11-robolectric-6757853.jar \
        -o "$framework"
fi
python3 - "$framework" <<'PY'
from hashlib import sha256
from pathlib import Path
import sys
if sha256(Path(sys.argv[1]).read_bytes()).hexdigest() != '62f577ca49f62f0da5d6a2a839d80ef377054b9ccd14811035593bf351295b31':
    raise SystemExit('Unexpected test framework checksum.')
PY
phone="${LIBPHONENUMBER_JAR:-$project_dir/.dependencies/libphonenumber-8.13.55.jar}"
cp="$classes:$framework:$phone"
out="$project_dir/build/protection-tests"
mkdir -p -- "$out"
java com.sun.tools.javac.Main -source 11 -target 11 -classpath "$cp" -d "$out" "$project_dir/tests/ProtectionTest.java"
java -ea -classpath "$out:$cp" dev.joseph.callguard.ProtectionTest

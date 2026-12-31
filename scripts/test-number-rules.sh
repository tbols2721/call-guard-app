#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
dependency_jar="${LIBPHONENUMBER_JAR:-$project_dir/.dependencies/libphonenumber-8.13.55.jar}"
if [[ ! -f "$dependency_jar" ]]; then
    echo 'Dependency is missing. Run scripts/fetch-dependency.sh or set LIBPHONENUMBER_JAR.' >&2
    exit 1
fi
test_output="$project_dir/build/number-tests"
mkdir -p -- "$test_output"
java com.sun.tools.javac.Main -source 11 -target 11 \
    -classpath "$dependency_jar" -d "$test_output" \
    "$project_dir/app/src/main/java/dev/joseph/callguard/NumberRules.java" \
    "$project_dir/tests/NumberRulesTest.java"
java -ea -classpath "$test_output:$dependency_jar" dev.joseph.callguard.NumberRulesTest

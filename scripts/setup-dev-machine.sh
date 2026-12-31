#!/usr/bin/env bash
# Configure a Debian/Ubuntu machine to build and test Call Guard.
#
# Safe to run more than once: every step checks what is already present.
#
#   scripts/setup-dev-machine.sh                 # full setup, then build and run tests
#   scripts/setup-dev-machine.sh --skip-tests    # set up and build, but skip the test suites
#   scripts/setup-dev-machine.sh --update-bashrc # also load the environment in new shells
#
# What it does:
#   1. Finds a JDK: Android Studio's bundled JDK if present, otherwise OpenJDK 21
#      from apt (asks for your sudo password; run it in a real terminal for that).
#   2. Checks the Android SDK that Android Studio created. SDK platform 36 is
#      downloaded by the Android Gradle plugin on the first build, using the SDK
#      license you already accepted in Android Studio. No SDK command-line tools
#      are needed (cmdline-tools 23 sends usage metrics by default).
#   3. Writes local.properties (git-ignored) with the SDK path.
#   4. Verifies the committed Gradle wrapper against Gradle's published checksum.
#   5. Writes an environment file you can source; no release signing keys.
#   6. Builds the debug APK, then runs the host and Robolectric test suites.
set -euo pipefail

skip_tests=false
update_bashrc=false
for arg in "$@"; do
    case "$arg" in
        --skip-tests) skip_tests=true ;;
        --update-bashrc) update_bashrc=true ;;
        -h|--help) sed -n '2,20p' "$0"; exit 0 ;;
        *) echo "Unknown option: $arg" >&2; exit 2 ;;
    esac
done

root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
config_dir="${XDG_CONFIG_HOME:-$HOME/.config}/call-guard-public"
jdk_package=openjdk-21-jdk-headless
# Must match gradle/wrapper/gradle-wrapper.properties. Checksums are Gradle's published values.
gradle_version=9.9.2
gradle_sha256=971fcd7150ca4ba04852c0b2ca0d2d0ab9468e14b03473eab19528809914c76b
wrapper_jar_sha256=621008afc4f5d59357fcf06ffa644dd5aade5e091bdc363742710445f73cdaf8

step() { printf '\n\033[1m==> %s\033[0m\n' "$*"; }
note() { printf '    %s\n' "$*"; }
die() { printf '\033[31mError:\033[0m %s\n' "$*" >&2; exit 1; }

[[ "$(uname -s)" == Linux ]] || die "This script supports Linux only."
for tool in curl sha256sum python3; do
    command -v "$tool" >/dev/null || die "$tool is required. Install it with: sudo apt-get install $tool"
done
[[ -d "$sdk" ]] || die "Android SDK not found at $sdk. Open Android Studio once to create it, or set ANDROID_HOME."

# 1. JDK ------------------------------------------------------------------------------------
step "JDK"
# Prints the major version of the JDK at $1, or nothing if it is not a usable JDK.
jdk_major() {
    [[ -x "$1/bin/java" && -x "$1/bin/javac" && -x "$1/bin/keytool" ]] || return 1
    "$1/bin/java" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -n 1
}
find_jdk() {
    local candidate major
    for candidate in "${CALL_GUARD_JDK:-}" \
        "$HOME/Documents/android-studio/jbr" "$HOME/android-studio/jbr" \
        /opt/android-studio/jbr /usr/local/android-studio/jbr \
        "$HOME"/.local/share/JetBrains/Toolbox/apps/android-studio*/jbr \
        /usr/lib/jvm/java-21-openjdk-*; do
        [[ -n "$candidate" ]] || continue
        major="$(jdk_major "$candidate" || true)"
        [[ -n "$major" && "$major" -ge 17 ]] && { echo "$candidate"; return 0; }
    done
    return 1
}
if ! java_home="$(find_jdk)"; then
    command -v apt-get >/dev/null \
        || die "No JDK 17+ found. Install Android Studio or a JDK, or set CALL_GUARD_JDK, then rerun."
    if [[ ! -t 0 ]] && ! sudo -n true 2>/dev/null; then
        die "No JDK found and sudo cannot ask for a password here (no terminal). In a terminal, run:
    sudo apt-get install -y $jdk_package
then rerun this script."
    fi
    note "No Android Studio JDK found. Installing $jdk_package with apt (sudo will ask for your password)."
    sudo apt-get update
    sudo apt-get install -y "$jdk_package"
    java_home="$(find_jdk)" || die "JDK 21 was installed but not found under /usr/lib/jvm."
fi
export JAVA_HOME="$java_home"
export PATH="$JAVA_HOME/bin:$PATH"
note "JAVA_HOME=$JAVA_HOME (Java $(jdk_major "$JAVA_HOME"))"

# 2. Android SDK ----------------------------------------------------------------------------
step "Android SDK"
[[ -f "$sdk/licenses/android-sdk-license" ]] \
    || die "No accepted SDK license in $sdk/licenses. Open Android Studio > Settings > Languages & Frameworks > Android SDK, install 'Android SDK Platform 36', accept the license, then rerun."
note "SDK at $sdk with an accepted license."
[[ -d "$sdk/platforms/android-36" ]] || note "Platform 36 is missing; Gradle will download it during the build."

# 3. local.properties -----------------------------------------------------------------------
step "local.properties"
printf 'sdk.dir=%s\n' "$sdk" > "$root/local.properties"
note "sdk.dir=$sdk"

# 4. Gradle wrapper -------------------------------------------------------------------------
step "Gradle $gradle_version wrapper"
wrapper_jar="$root/gradle/wrapper/gradle-wrapper.jar"
[[ -x "$root/gradlew" && -f "$wrapper_jar" ]] || die "The Gradle wrapper is missing. Restore it with: git checkout -- gradlew gradle/"
grep -q "gradle-$gradle_version-bin.zip" "$root/gradle/wrapper/gradle-wrapper.properties" \
    || die "gradle-wrapper.properties does not use Gradle $gradle_version. Update this script's pinned version and checksums."
grep -q "distributionSha256Sum=$gradle_sha256" "$root/gradle/wrapper/gradle-wrapper.properties" \
    || die "gradle-wrapper.properties has an unexpected distribution checksum."
echo "$wrapper_jar_sha256  $wrapper_jar" | sha256sum --check --status \
    || die "gradle-wrapper.jar does not match the official Gradle $gradle_version checksum."
note "Verified gradle-wrapper.jar and the pinned distribution checksum."

# This source edition neither creates nor reads any release signing key.
mkdir -p -- "$config_dir"
chmod 700 "$config_dir"

# 5. Environment file -----------------------------------------------------------------------
step "Environment"
env_file="$config_dir/env.sh"
cat > "$env_file" <<EOF
# Generated by call-guard-public/scripts/setup-dev-machine.sh
export JAVA_HOME="$JAVA_HOME"
export ANDROID_HOME="$sdk"
export ANDROID_SDK_ROOT="$sdk"
export PATH="\$JAVA_HOME/bin:\$ANDROID_HOME/platform-tools:\$ANDROID_HOME/emulator:\$PATH"
EOF
note "Wrote $env_file"
if $update_bashrc; then
    line="[ -f \"$env_file\" ] && . \"$env_file\""
    if ! grep -qxF "$line" "$HOME/.bashrc" 2>/dev/null; then
        printf '\n# Call Guard development environment\n%s\n' "$line" >> "$HOME/.bashrc"
        note "Added to ~/.bashrc"
    fi
fi
export ANDROID_HOME="$sdk" ANDROID_SDK_ROOT="$sdk"

# 6. Build and test -------------------------------------------------------------------------
step "Gradle build"
"$root/gradlew" --project-dir "$root" :app:assembleDebug
note "Debug APK: $(find "$root/app/build/outputs/apk/debug" -name '*.apk' -print -quit)"

if $skip_tests; then
    step "Skipping tests (--skip-tests)"
else
    step "Host tests"
    "$root/scripts/fetch-dependency.sh"
    "$root/scripts/test-number-rules.sh"
    "$root/scripts/test-directions.sh"
    "$root/scripts/test-protection.sh"

    step "Robolectric tests"
    "$root/gradlew" --project-dir "$root" :app:testDebugUnitTest
fi

step "Done"
note "Load the environment in this shell:  . $env_file"
$update_bashrc || note "Or rerun with --update-bashrc to load it in every new shell."
note "Android Studio: Settings > Build, Execution, Deployment > Build Tools > Gradle >"
note "  Gradle JDK = $JAVA_HOME (the default bundled JDK works)"

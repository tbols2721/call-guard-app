#!/usr/bin/env bash
# Usage: ANDROID_SERIAL=emulator-5554 ./scripts/test-emulator.sh old.apk new.apk matching-test.apk
set -euo pipefail
if [[ $# != 3 || ${ANDROID_SERIAL:-} != emulator-* ]]; then
    echo "Specify a fresh AOSP phone emulator using ANDROID_SERIAL and supply three APK paths." >&2
    exit 2
fi
for apk in "$@"; do [[ -f "$apk" ]] || { echo "Missing APK: $apk" >&2; exit 2; }; done
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 || $(adb shell getprop ro.boot.qemu | tr -d '\r') == 1 ]]
pkg=dev.joseph.callguard.preview
test_runner="$pkg.test/dev.joseph.callguard.DeviceChecks"
if adb shell pm list packages | tr -d '\r' | grep -Fx "package:$pkg" >/dev/null; then
    echo "The emulator already contains Call Guard. Use a fresh test AVD." >&2
    exit 2
fi

phase() {
    local name=$1 result
    shift
    result=$(adb shell am instrument -w -e phase "$name" "$@" "$test_runner")
    echo "$result"
    grep -Fq "result=PASS $name" <<< "$result"
}

# A previous block must never satisfy a later call check, including after reboot.
# Pair the real Telecom callback with repeated observations of the simulated modem.
latest_redirection() {
    local dump
    dump=$(adb shell dumpsys telecom) || return 1
    awk '/ - REDIRECTION_COMPLETED_USER/ { last=$0 } END { print last }' <<< "$dump"
}

blocked_outgoing() {
    local number=$1 calls sample before after
    phase clear-fixture-log || return 1
    before=$(latest_redirection) || return 1
    adb shell am start -a android.intent.action.CALL -d "tel:$number" || return 1
    for ((sample=0; sample<12; sample++)); do
        calls=$(adb emu gsm list) || return 1
        if grep -Ei "outbound to .*${number: -10}" <<< "$calls"; then
            echo "Blocked destination reached the simulated modem." >&2
            return 1
        fi
        sleep 1
    done
    phase outbound || return 1
    after=$(latest_redirection) || return 1
    # AOSP API 29 identifies an app cancellation with CRA.cC. A Telecom timeout
    # also cancels the call and can coexist with a late app log entry.
    if [[ "$after" == "$before" || "$after" != *REDIRECTION_COMPLETED_USER:CRA.cC* ]]; then
        echo "Telecom did not confirm a new app cancellation: $after" >&2
        return 1
    fi
}

wait_for_modem() {
    local pattern=$1 calls sample
    for ((sample=0; sample<30; sample++)); do
        calls=$(adb emu gsm list) || return 1
        if grep -Ei "$pattern" <<< "$calls"; then return 0; fi
        sleep 1
    done
    echo "Expected modem state was absent: $pattern" >&2
    return 1
}

adb install --no-incremental "$1"
adb install --no-incremental "$3"
phase seed
adb install --no-incremental -r "$2"
phase upgrade
# Negative control on the simulated modem: a saved blocked number is still reachable
# before the app has received the outgoing call role.
adb shell am start -a android.intent.action.CALL -d tel:+12025550102
wait_for_modem 'outbound to .*2025550102'
adb shell input keyevent KEYCODE_ENDCALL
for role in SMS CALL_REDIRECTION CALL_SCREENING; do
    adb shell cmd role add-role-holder "android.app.role.$role" "$pkg"
done
phase roles
# The dialer and radio must also work for an unrelated number with the roles active.
adb shell am start -a android.intent.action.CALL -d tel:+12025550103
wait_for_modem 'outbound to .*2025550103'
adb shell input keyevent KEYCODE_ENDCALL
phase enable-fixture-log
failed=0
if (( $(adb shell getprop ro.build.version.sdk | tr -d '\r') >= 33 )); then
    adb shell pm grant "$pkg" android.permission.POST_NOTIFICATIONS
fi
phase mms-routing || failed=1
phase sms-storage || failed=1
# Give the emulator's radio and Android broadcast queue time to finish each delivery.
sms_run=$(date +%s)
for pair in '101 PRIVATE' '102 BLOCKED' '103 SHARED'; do
    read -r suffix folder <<< "$pair"
    adb emu sms send "+12025550$suffix" "CallGuard device $sms_run $folder"
done
adb shell am wait-for-broadcast-idle
sleep 5
phase received -e smsRun "$sms_run" || failed=1
blocked_outgoing +12025550102 || failed=1
adb shell input keyevent KEYCODE_ENDCALL
phase clear-fixture-log
adb emu gsm call +12025550102
sleep 8
phase inbound || failed=1
adb emu gsm cancel +12025550102 >/dev/null 2>&1 || true
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
phase blocked-send || failed=1
phase private-send || failed=1
# New private group: calls in, texts filtered, outgoing calls and texts blocked on both numbers.
phase group-setup
phase group-pending
blocked_outgoing +12025550105 || failed=1
adb emu sms send +12025550105 "CallGuard group 040"
adb shell am wait-for-broadcast-idle
sleep 5
phase alias-sms || failed=1
phase alias-blocked-send || failed=1
adb emu gsm call +12025550105
wait_for_modem 'inbound from .*2025550105.*incoming' || failed=1
adb emu gsm cancel +12025550105
adb reboot
adb wait-for-device
until [[ $(adb shell getprop sys.boot_completed | tr -d '\r') == 1 ]]; do sleep 3; done
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
phase group-pending || failed=1
blocked_outgoing +12025550105 || failed=1
# Prove unrelated calls still work after a restart too.
adb shell am start -a android.intent.action.CALL -d tel:+12025550103
wait_for_modem 'outbound to .*2025550103' || failed=1
adb shell input keyevent KEYCODE_ENDCALL
phase log-disable || failed=1
phase screenshot-toggle || failed=1
phase four-controls || failed=1
exit "$failed"

#!/usr/bin/env bash
# Builds the device tests and runs them on the one connected emulator or phone. They erase the app's data there,
# set and clear a lock-screen PIN, so the phone must have none, and reset its choice of keyboards.
# Usage: scripts/device-tests.sh
set -euo pipefail
cd "$(dirname "$0")/.."

adb=${ANDROID_HOME:?}/platform-tools/adb
app=net.interstellarai.leavenow
pin=1234

run() {
  local output
  output=$("$adb" shell am instrument -w -e class "$1" "$app.devicetest/androidx.test.runner.AndroidJUnitRunner")
  echo "$output"
  # am instrument itself succeeds even when tests fail.
  grep -q '^OK (' <<<"$output"
}

wait_until() {
  local deadline=$((SECONDS + $1))
  shift
  until "$@"; do
    ((SECONDS < deadline)) || return 1
    sleep 2
  done
}

shell_is_up() { [ "$("$adb" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; }
alarm_sounds() { grep -q 'state:started.*usage=USAGE_ALARM' <<<"$("$adb" shell dumpsys audio)"; }
clean_up() { "$adb" shell "ime reset; locksettings clear --old $pin; pm clear $app" || true; }
is_locked() { grep -q 'State: RUNNING_LOCKED' <<<"$("$adb" shell dumpsys user)"; }

./gradlew :app:assembleDeviceTest :device-tests:assembleDeviceTest
"$adb" install -r app/build/outputs/apk/deviceTest/app-deviceTest.apk
"$adb" install -r device-tests/build/outputs/apk/deviceTest/device-tests-deviceTest.apk
"$adb" shell 'svc power stayon true; input keyevent WAKEUP; wm dismiss-keyguard'

trap clean_up EXIT
# On a small screen the keyboard opens over the button that a test is about to tap.
# shellcheck disable=SC2016 # Expanded on the phone.
"$adb" shell 'for keyboard in $(ime list -s); do ime disable "$keyboard"; done'

run "$app.devicetest.AlarmTest"

echo "An alarm must sound after a restart, before the phone is unlocked"
run "$app.devicetest.BeforeReboot"
"$adb" shell locksettings set-pin "$pin"
# Otherwise the permission given by appops is lost.
"$adb" shell appops write-settings
"$adb" reboot
"$adb" wait-for-disconnect
wait_until 900 shell_is_up
wait_until 300 alarm_sounds
is_locked
echo "All device tests passed"

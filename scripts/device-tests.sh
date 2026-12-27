#!/usr/bin/env bash
# Builds the device tests and runs them on the one connected emulator or phone. They erase the app's data there,
# set and clear a lock-screen PIN, so the phone must have none, reset its choice of keyboards, replace its colour
# correction with greyscale and turn that off, change its time zone and clock format for a while, and leave its light
# theme on and airplane mode off.
# Usage: scripts/device-tests.sh [all]
# Without `all`, only one trip through the app and what an emulator alone can show: that the alarm sounds after the
# app's process is killed, and after a restart. CI runs those. The rest belongs in Robolectric tests (see README.md).
set -euo pipefail
scope=${1:-few}
[[ $scope == few || $scope == all ]] || { echo "Usage: $0 [all]" && exit 2; }
cd "$(dirname "$0")/.."

adb=${ANDROID_HOME:?}/platform-tools/adb
app=net.interstellarai.leavenow
pin=1234

# A command on a phone that has stopped answering would otherwise wait forever.
phone() { timeout 60 "$adb" shell "$@"; }

# Prints the output as it comes, so that a run that is cut off shows how far it got.
run() {
  timeout "$1" "$adb" shell am instrument -w -e class "$app.devicetest.$2" \
    "$app.devicetest/androidx.test.runner.AndroidJUnitRunner" | tee "$output" ||
    { echo "$2 did not finish (limit $1)" && return 1; }
  # am instrument itself succeeds even when tests fail.
  grep -q '^OK (' "$output"
}

wait_until() {
  local deadline=$((SECONDS + $1))
  shift
  until "$@"; do
    ((SECONDS < deadline)) || { echo "Waited in vain: $*" && return 1; }
    sleep 2
  done
}

wake_up() { phone 'svc power stayon true; input keyevent WAKEUP; wm dismiss-keyguard'; }
boot_id() { phone cat /proc/sys/kernel/random/boot_id; }
has_restarted() {
  local id
  id=$(boot_id 2>/dev/null) && [ "$id" != "$1" ] && [ "$(phone getprop sys.boot_completed)" = 1 ]
}
restart() {
  local before
  # Otherwise the permission given by appops is lost.
  phone appops write-settings
  before=$(boot_id)
  timeout 60 "$adb" reboot
  wait_until 900 has_restarted "$before"
}
alarm_sounds() { grep -q 'state:started.*usage=USAGE_ALARM' <<<"$(phone dumpsys audio)"; }
is_locked() { grep -q 'State: RUNNING_LOCKED' <<<"$(phone dumpsys user)"; }
clean_up() {
  local status=$?
  if ((status != 0)); then
    echo "Failed. The end of the phone's log:"
    timeout 60 "$adb" logcat -d -t 1000 '*:I' || true
  fi
  phone 'cmd connectivity airplane-mode disable; cmd uimode night no
    settings put secure accessibility_display_daltonizer_enabled 0' || true
  phone "cmd alarm set-timezone ${time_zone:-GMT}; settings delete system time_12_24" || true
  [ "$clock_format" = null ] || phone "settings put system time_12_24 $clock_format" || true
  phone "ime reset; locksettings clear --old $pin; pm clear $app" || true
  rm "$output"
}

./gradlew :app:assembleDeviceTest :device-tests:assembleDeviceTest
"$adb" install -r app/build/outputs/apk/deviceTest/app-deviceTest.apk
"$adb" install -r device-tests/build/outputs/apk/deviceTest/device-tests-deviceTest.apk
time_zone=$(phone getprop persist.sys.timezone)
clock_format=$(phone settings get system time_12_24)
output=$(mktemp)
trap clean_up EXIT
wake_up
# On a small screen the keyboard opens over the button that a test is about to tap.
# shellcheck disable=SC2016 # Expanded on the phone.
phone 'for keyboard in $(ime list -s); do ime disable "$keyboard"; done'

if [ "$scope" = all ]; then
  run 25m AlarmTest
  run 10m WalkRecordingTest
  run 25m MapsTest
  run 20m LookAndFeelTest
  run 20m OnDeviceDataTest
  run 60m JourneyPlanningTest
  run 25m SavedPlacesTest
  # Most of these wait for the app to check a journey again, which can take it 5 minutes.
  run 120m JourneyFollowingTest
else
  run 10m JourneyPlanningTest#goingHomeNow
  run 10m AlarmTest#soundsWithTheRingerSilentAfterTheProcessIsKilled
fi

echo "A journey must still be followed after a restart"
run 10m BeforeReboot#followJourney
if grep -q '^Expected to fail until ' "$output"; then
  echo "No restart, because the app is not expected to follow a journey yet"
else
  restart
  wake_up
  run 30m AfterReboot
fi

echo "An alarm must sound after a restart, before the phone is unlocked"
run 10m BeforeReboot#startAlarm
phone locksettings set-pin "$pin"
restart
wait_until 300 alarm_sounds
is_locked
echo "The device tests passed ($scope)"

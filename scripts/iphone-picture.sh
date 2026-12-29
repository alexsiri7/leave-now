#!/usr/bin/env bash
# Opens the app on an iPhone simulator, has it plan the way to a station with TfL, and saves a picture of that.
# Usage: scripts/iphone-picture.sh LeaveNow.app picture.png
set -euo pipefail
id=net.interstellarai.leavenow

phone=$(xcrun simctl list devices available --json |
  jq -r '[.devices | to_entries[] | select(.key | contains("iOS")) | .value[] | select(.name | startswith("iPhone"))][0].udid')
xcrun simctl boot "$phone"
xcrun simctl bootstatus "$phone" -b
xcrun simctl install "$phone" "$1"
SIMCTL_CHILD_LEAVE_NOW_GO_TO=${GO_TO:-Stratford} xcrun simctl launch "$phone" "$id"
# For TfL's answers.
sleep 25
xcrun simctl io "$phone" screenshot "$2"
# An app that crashed would leave a picture of the home screen.
xcrun simctl spawn "$phone" launchctl list | grep -q "$id"

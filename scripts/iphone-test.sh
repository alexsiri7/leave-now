#!/usr/bin/env bash
# Builds the iPhone app and goes through it on a simulator, on a Mac with Xcode and xcodegen (`brew install xcodegen`).
# The pictures that iphone/UITests takes are then in iphone/build/pictures.
set -euo pipefail
cd "$(dirname "$0")/../iphone"
command -v xcodegen >/dev/null || brew install xcodegen
xcodegen
rm -rf build/result.xcresult build/pictures

phone=$(xcrun simctl list devices available --json |
  jq -r '[.devices | to_entries[] | select(.key | contains("iOS")) | .value[] | select(.name | startswith("iPhone"))][0].udid')

# Booted here, so that it stays on for its log.
xcrun simctl bootstatus "$phone" -b
status=0
xcodebuild test -project LeaveNow.xcodeproj -scheme LeaveNow -destination "id=$phone" -derivedDataPath build \
  -resultBundlePath build/result.xcresult || status=$?
xcrun xcresulttool export attachments --path build/result.xcresult --output-path build/pictures || true
xcrun simctl spawn "$phone" log show --last 45m --style compact \
  --predicate 'eventMessage CONTAINS "EXPERIMENT" OR process == "mobiletimerd"' \
  > build/pictures/alarms.log 2>&1 || true
head -c 600 build/pictures/alarms.log || true; grep EXPERIMENT build/pictures/alarms.log | tail -200 || true
exit "$status"

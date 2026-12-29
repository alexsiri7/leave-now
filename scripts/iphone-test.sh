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

# To find out what the iPhone does with a trip in the background. Not to be merged.
xcrun simctl bootstatus "$phone" -b
mkdir -p build
xcrun simctl spawn "$phone" log stream --level info --style compact --predicate \
  '(process == "LeaveNow" AND (subsystem BEGINSWITH "com.apple.location" OR subsystem CONTAINS "leavenow" OR subsystem == "com.apple.CFNetwork" OR subsystem == "com.apple.network")) OR ((process == "locationd" OR process == "runningboardd" OR process == "SpringBoard") AND eventMessage CONTAINS "interstellarai")' \
  > build/phone.log 2>&1 &
logger=$!
while true; do
  curl -s -o /dev/null -m 20 -w "%{http_code} %{time_total}s dns %{time_namelookup}s connect %{time_connect}s\n" \
    "https://api.tfl.gov.uk/Journey/JourneyResults/51.508,-0.128/to/51.541508,-0.00241?mode=tube,walking" |
    sed "s/^/$(date -u +%H:%M:%S) /" || true
  sleep 10
done > build/mac-network.log 2>&1 &
prober=$!

status=0
xcodebuild test -project LeaveNow.xcodeproj -scheme LeaveNow -destination "id=$phone" -derivedDataPath build \
  -resultBundlePath build/result.xcresult || status=$?
xcrun xcresulttool export attachments --path build/result.xcresult --output-path build/pictures || true
kill "$logger" "$prober" || true
cp build/mac-network.log build/pictures/ || true
cut -c1-600 build/phone.log | tail -n 300000 > build/pictures/phone.log || true
exit "$status"

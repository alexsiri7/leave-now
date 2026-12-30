#!/usr/bin/env bash
# Builds the iPhone app for a simulator without running it, on a Mac with Xcode and xcodegen (`brew install xcodegen`).
set -euo pipefail
cd "$(dirname "$0")/../iphone"
command -v xcodegen >/dev/null || brew install xcodegen
xcodegen
xcodebuild build -project LeaveNow.xcodeproj -scheme LeaveNow -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath build ARCHS=arm64 CODE_SIGNING_ALLOWED=NO

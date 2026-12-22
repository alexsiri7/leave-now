#!/usr/bin/env bash
# Creates the app's one signing key and stores it in Doppler. Run once.
# Usage: scripts/create-signing-key.sh <doppler-project> <doppler-config>
set -euo pipefail
umask 077

project=${1:?usage: $0 <doppler-project> <doppler-config>}
config=${2:?usage: $0 <doppler-project> <doppler-config>}

# A failed read must stop here: treating it as "no key yet" could replace the real key.
names=$(doppler secrets --only-names --json -p "$project" -c "$config")
if grep -q '"ANDROID_KEYSTORE_' <<<"$names"; then
  echo "A signing key already exists in Doppler $project/$config. Replacing it would stop updates installing." >&2
  exit 1
fi

dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT

KEYSTORE_PASSWORD=$(openssl rand -hex 32)
export KEYSTORE_PASSWORD
keytool -genkeypair -keystore "$dir/key.p12" -storetype PKCS12 -alias leave-now \
  -storepass:env KEYSTORE_PASSWORD -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Leave Now"

keystore_base64=$(base64 < "$dir/key.p12" | tr -d '\n')
printf '{"ANDROID_KEYSTORE_BASE64":"%s","ANDROID_KEYSTORE_PASSWORD":"%s"}' \
  "$keystore_base64" "$KEYSTORE_PASSWORD" > "$dir/secrets.json"
doppler secrets upload "$dir/secrets.json" --silent -p "$project" -c "$config" > /dev/null

echo "Stored in Doppler $project/$config. Certificate (public):"
keytool -list -v -keystore "$dir/key.p12" -storepass:env KEYSTORE_PASSWORD | grep 'SHA256:'

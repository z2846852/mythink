#!/usr/bin/env bash
set -euo pipefail
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
tools="$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)"
expected="$(tr -d '[:space:]' < scripts/expected-signer.sha256)"
[[ "$expected" =~ ^[0-9a-f]{64}$ && "${THINK_VERSION:-0}" -gt 116 ]]
cp app/build/outputs/apk/release/app-release.apk MyThink-release.apk
# Verify integrity before reading fingerprints from the binary signing block.
"$tools/apksigner" verify --verbose MyThink-release.apk
actual="$(python3 scripts/apk_signer_sha256.py MyThink-release.apk)"
if [[ "$actual" != "$expected" ]]; then
  printf '::error::Signed APK certificate does not match My Soul 0.1.116. Expected %s; got %s.\n' "$expected" "$actual"
  exit 1
fi
printf 'APK signing certificate matches My Soul 0.1.116: %s\n' "$actual"
badging="$("$tools/aapt" dump badging MyThink-release.apk)"
grep -Fq "package: name='com.z2846852.mysoul' versionCode='$THINK_VERSION' versionName='0.1.$THINK_VERSION'" <<<"$badging"
grep -Fxq "application-label:'My Think'" <<<"$badging"

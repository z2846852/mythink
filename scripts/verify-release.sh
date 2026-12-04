#!/usr/bin/env bash
set -euo pipefail
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
tools="$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)"
expected="$(tr -d '[:space:]' < scripts/expected-signer.sha256)"
[[ "$expected" =~ ^[0-9a-f]{64}$ && "${THINK_VERSION:-0}" -gt 116 ]]
cp app/build/outputs/apk/release/app-release.apk MyThink-release.apk
"$tools/apksigner" verify --verbose --print-certs MyThink-release.apk > "$RUNNER_TEMP/mythink-cert.txt"
actual="$(sed -n 's/^Signer #[0-9][0-9]* certificate SHA-256 digest: //p' "$RUNNER_TEMP/mythink-cert.txt")"
[[ "$actual" == "$expected" ]] || { echo "::error::APK signer differs from the published My Soul 0.1.116; refusing publication."; exit 1; }
badging="$("$tools/aapt" dump badging MyThink-release.apk)"
grep -Fq "package: name='com.z2846852.mysoul' versionCode='$THINK_VERSION' versionName='0.1.$THINK_VERSION'" <<<"$badging"
grep -Fxq "application-label:'My Think'" <<<"$badging"

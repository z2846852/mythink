#!/usr/bin/env bash
set -euo pipefail
umask 077
[[ -n "${SECRET_KEY:-}" && -n "${SECRET_PASSWORD:-}" ]] || {
  echo "::error::Configure MYTHINK_KEYSTORE_B64 and MYTHINK_KEY_PASSWORD using the original My Soul signing identity."
  exit 1
}
key="$RUNNER_TEMP/mythink-signing.p12"
printf '%s' "$SECRET_KEY" | base64 -d > "$key"
keytool -list -keystore "$key" -storetype PKCS12 -storepass:env SECRET_PASSWORD -alias mysoul >/dev/null
printf 'SOUL_KEYSTORE=%s\nSOUL_KEY_PASSWORD=%s\n' "$key" "$SECRET_PASSWORD" >> "$GITHUB_ENV"

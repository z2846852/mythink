#!/usr/bin/env bash
set -euo pipefail
umask 077
[[ -n "${SECRET_KEY:-}" && -n "${SECRET_PASSWORD:-}" ]] || {
  echo "::error::Configure MYTHINK_KEYSTORE_B64 and MYTHINK_KEY_PASSWORD using the original My Soul signing identity."
  exit 1
}
key="$RUNNER_TEMP/mythink-signing.p12"
printf '%s' "$SECRET_KEY" | base64 -d > "$key"
expected="$(tr -d '[:space:]' < scripts/expected-signer.sha256)"
[[ "$expected" =~ ^[0-9a-f]{64}$ ]]
actual="$(keytool -exportcert -keystore "$key" -storetype PKCS12 -storepass:env SECRET_PASSWORD -alias mysoul | sha256sum | cut -d ' ' -f 1)"
if [[ "$actual" != "$expected" ]]; then
  printf '::error::Configured signing certificate does not match My Soul 0.1.116. Expected %s; got %s.\n' "$expected" "$actual"
  exit 1
fi
printf 'Signing keystore certificate matches My Soul 0.1.116: %s\n' "$actual"
printf 'SOUL_KEYSTORE=%s\nSOUL_KEY_PASSWORD=%s\n' "$key" "$SECRET_PASSWORD" >> "$GITHUB_ENV"

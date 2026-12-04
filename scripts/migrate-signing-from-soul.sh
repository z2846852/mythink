#!/usr/bin/env bash
# Run once through an authenticated GitHub CLI. No raw material is printed.
set +x
set -euo pipefail
from="z2846852/mysoul"
to="z2846852/mythink"
ref="refs/tags/private-signing/mysoul-v1"
gh auth status >/dev/null 2>&1 || { echo "Sign into GitHub CLI with repository admin access first." >&2; exit 1; }
[[ "$(gh api "repos/$from" --jq '.private')" == true ]] || { echo "Signing origin must stay private." >&2; exit 1; }
[[ "$(gh api "repos/$to" --jq '.full_name')" == "$to" ]] || exit 1
# Resolve the private tag to a fixed commit so both values come from the same identity.
sha="$(gh api "repos/$from/git/ref/${ref#refs/}" --jq '.object.sha')"
[[ "$sha" =~ ^[0-9a-f]{40}$ ]] || exit 1
key64="$(gh api "repos/$from/contents/mysoul.p12?ref=$sha" --jq .content | tr -d '[:space:]')"
password="$(gh api -H 'Accept: application/vnd.github.raw+json' "repos/$from/contents/password.txt?ref=$sha")"
[[ -n "$key64" && -n "$password" ]] || { echo "Signing identity files unavailable." >&2; exit 1; }
printf '%s' "$key64" | gh secret set MYTHINK_KEYSTORE_B64 --repo "$to"
printf '%s' "$password" | gh secret set MYTHINK_KEY_PASSWORD --repo "$to"
unset key64 password
echo "Secrets copied without committing either value. My Think CI verifies the original APK certificate before any publish."

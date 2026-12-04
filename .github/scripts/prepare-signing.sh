#!/usr/bin/env bash
# Decodes the signing keystore and checks that the alias and password open it.
# OPTIONAL=1 (preview builds) carries on without signing when the secrets are not set.
set -euo pipefail

fail() { echo "::error::$*"; exit 1; }

if [ -z "${KEYSTORE_B64:-}" ] && [ "${OPTIONAL:-0}" = 1 ]; then
  echo "::warning::The signing secrets are not set, so the build is signed with the runner's debug key."
  exit 0
fi
: "${KEYSTORE_B64:?KEYSTORE_BASE64 secret is empty}" "${SIGNING_ALIAS:?RELEASE_KEY_ALIAS secret is empty}" \
  "${STORE_PASSWORD:?RELEASE_STORE_PASSWORD secret is empty}" "${KEY_PASSWORD:?RELEASE_KEY_PASSWORD secret is empty}"

keystore="${RUNNER_TEMP:?}/release.keystore"
umask 077
printf '%s' "$KEYSTORE_B64" | base64 -d > "$keystore" 2>/dev/null || fail "The keystore secret is not valid base64."
[ -s "$keystore" ] || fail "The decoded keystore is empty."

if ! keytool -list -keystore "$keystore" -storepass:env STORE_PASSWORD -alias "$SIGNING_ALIAS" > /dev/null 2>&1; then
  rm -f "$keystore"
  fail "The keystore did not open with the given alias and password."
fi

echo "SIGNING_KEYSTORE=$keystore" >> "$GITHUB_ENV"
echo "Signing keystore is ready."

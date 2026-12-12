#!/usr/bin/env bash
# Validates one APK: package id, not test-only, not debuggable, the ABIs it carries and its signature.
# EXPECTED_ABIS is a comma separated list, or "any". ALLOW_DEBUG_KEY=1 accepts the Android debug key.
set -euo pipefail

: "${APK:?}" "${PACKAGE_ID:?}" "${EXPECTED_ABIS:?}"
fail() { echo "::error::$*"; exit 1; }

[ -s "$APK" ] || fail "APK is missing or empty: $APK"

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[ -d "$sdk/build-tools" ] || fail "Android SDK build-tools were not found."
tools="$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)"
[ -x "$tools/aapt2" ] || fail "aapt2 was not found in $tools."

header="$("$tools/aapt2" dump badging "$APK" | grep -m1 '^package:')"
found_pkg="$(sed -n "s/.* name='\([^']*\)'.*/\1/p" <<< "$header")"
found_code="$(sed -n "s/.*versionCode='\([^']*\)'.*/\1/p" <<< "$header")"
found_name="$(sed -n "s/.*versionName='\([^']*\)'.*/\1/p" <<< "$header")"
[ "$found_pkg" = "$PACKAGE_ID" ] || fail "Package ID is $found_pkg, expected $PACKAGE_ID."
if [ -n "${EXPECTED_VERSION_NAME:-}" ] && [ "$found_name" != "$EXPECTED_VERSION_NAME" ]; then
  fail "Version name is $found_name, expected $EXPECTED_VERSION_NAME."
fi

manifest="$("$tools/aapt2" dump xmltree --file AndroidManifest.xml "$APK")"
if grep -q 'android:testOnly' <<< "$manifest"; then
  fail "$APK is marked test-only and cannot be installed."
fi
if grep 'android:debuggable' <<< "$manifest" | grep -qE 'true|0xffffffff'; then
  fail "$APK is debuggable."
fi

found_abis="$(unzip -Z1 "$APK" | awk -F/ '$1 == "lib" && NF > 2 { print $2 }' | sort -u | paste -sd, -)"
if [ "$EXPECTED_ABIS" != any ]; then
  wanted="$(tr ',' '\n' <<< "$EXPECTED_ABIS" | sort -u | paste -sd, -)"
  [ "$found_abis" = "$wanted" ] || fail "ABIs in $APK are '${found_abis:-none}', expected '$wanted'."
fi

certs="$("$tools/apksigner" verify --print-certs "$APK")" || fail "The signature check failed for $APK."
if [ "${ALLOW_DEBUG_KEY:-0}" != 1 ] && grep -q 'CN=Android Debug' <<< "$certs"; then
  fail "$APK is signed with the Android debug key."
fi

echo "$(basename "$APK"): $found_pkg $found_name ($found_code), ABIs ${found_abis:-none}, signature verified"

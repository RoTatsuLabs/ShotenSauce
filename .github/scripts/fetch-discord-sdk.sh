#!/usr/bin/env bash
# Puts the Discord Social SDK AAR where the build expects it. The AAR is proprietary, so it is not part of this
# repository: it is kept in a private repository and downloaded from there. A file that is already in place
# (a local build) is kept.
set -euo pipefail

fail() { echo "::error::$*"; exit 1; }

dest="app/libs/discord_partner_sdk.aar"
if [ -s "$dest" ]; then
  echo "The Discord SDK is already in place."
  exit 0
fi

: "${SDK_REPO:?}" "${SDK_PATH:?}"
: "${GH_TOKEN:?The PORTAL_TOKEN secret is empty. It must be a token that can read $SDK_REPO.}"

mkdir -p "$(dirname "$dest")"
if ! gh api -H "Accept: application/vnd.github.raw" "repos/$SDK_REPO/contents/$SDK_PATH" > "$dest"; then
  rm -f "$dest"
  fail "Could not download the Discord SDK from $SDK_REPO ($SDK_PATH)."
fi
[ -s "$dest" ] || fail "The downloaded Discord SDK is empty."
# An error page saved by mistake is not an archive.
if ! unzip -tqq "$dest" > /dev/null 2>&1; then
  rm -f "$dest"
  fail "The downloaded Discord SDK is not a valid AAR."
fi

echo "Discord SDK ready: $(du -h "$dest" | cut -f1)"

#!/usr/bin/env bash
# Reads versionName from app/build.gradle. It comes from the upstream merge, so the workflow never changes it.
set -euo pipefail

fail() { echo "::error::$*"; exit 1; }

version="$(sed -nE "s/^[[:space:]]*versionName = '([^']+)'.*/\1/p" app/build.gradle | head -n1)"
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail "app/build.gradle has no X.Y.Z versionName, got: '$version'"

echo "version=$version" >> "$GITHUB_OUTPUT"
echo "Version $version"

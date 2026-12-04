#!/usr/bin/env bash
# Moves the Unreleased changelog entries under VERSION and pushes that commit to BRANCH.
# Writes the commit the release should point at to GITHUB_OUTPUT as target_sha.
set -euo pipefail

: "${VERSION:?}" "${BRANCH:?}" "${CHANGELOG:?}"
fail() { echo "::error::$*"; exit 1; }

python3 .github/scripts/roll-changelog.py --changelog "$CHANGELOG" --version "$VERSION"

if ! git diff --quiet -- "$CHANGELOG"; then
  git config user.name "github-actions[bot]"
  git config user.email "41898282+github-actions[bot]@users.noreply.github.com"
  git add "$CHANGELOG"
  git commit -m "docs(changelog): move unreleased entries under ${VERSION}"

  # refs/heads/ explicitly, to avoid ambiguity with a tag that shares the branch name
  for attempt in 1 2 3; do
    git push origin "HEAD:refs/heads/$BRANCH" && break
    [ "$attempt" -lt 3 ] || fail "Failed to push the changelog commit after 3 attempts."
    git pull --rebase origin "refs/heads/$BRANCH"
    sleep 2
  done
fi

echo "target_sha=$(git rev-parse HEAD)" >> "$GITHUB_OUTPUT"

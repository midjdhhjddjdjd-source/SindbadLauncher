#!/usr/bin/env bash
# A release tag the in-app updater can actually read.
#
# SindbadRelease.parse (ZalithLauncher/.../upgrade/SindbadRelease.kt) accepts only
# sindbad-X.Y.Z, and the app asks GitHub for /releases/latest. A release published
# under any other tag is invisible to every installed copy, and if it happens to be
# the newest release the updater goes quiet for everyone until a real version ships.
#
# Usage: bash scripts/check-release-tag.sh <tag>
set -euo pipefail

tag="${1:-}"

if [ -z "$tag" ]; then
  echo "::error::no tag given: a release has to be published under sindbad-X.Y.Z" >&2
  exit 1
fi

if ! printf '%s' "$tag" | grep -Eq '^sindbad-[0-9]{1,4}\.[0-9]{1,2}\.[0-9]{1,2}$'; then
  echo "::error::tag '$tag' is not sindbad-X.Y.Z; the in-app updater ignores every other tag" >&2
  exit 1
fi

version="${tag#sindbad-}"
props="ZalithLauncher/gradle.properties"
if [ -f "$props" ]; then
  built="$(sed -n 's/^launcher_version_name=//p' "$props" | head -1 | tr -d '[:space:]')"
  if [ -n "$built" ] && [ "$built" != "$version" ]; then
    echo "::error::tag '$tag' says $version but this tree builds $built; the APKs would be labelled $built under a $version release" >&2
    exit 1
  fi
fi

echo "tag $tag is one the in-app updater can read"

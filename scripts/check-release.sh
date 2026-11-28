#!/usr/bin/env bash
# Checks that a release tag matches the version in app/build.gradle.kts and that the release has a
# changelog. Usage: scripts/check-release.sh v1.2.3
# Prints "version_name=…" and "version_code=…" lines (usable as GitHub step outputs).
set -euo pipefail

tag="${1:?usage: $0 <tag>}"
gradle_file="app/build.gradle.kts"

version_name=$(sed -nE 's/^[[:space:]]*versionName = "([^"]+)".*/\1/p' "$gradle_file")
version_code=$(sed -nE 's/^[[:space:]]*versionCode = ([0-9]+).*/\1/p' "$gradle_file")
[[ -n "$version_name" && -n "$version_code" ]] || { echo "::error::versionName/versionCode not found in $gradle_file"; exit 1; }

if [[ "$tag" != "v$version_name" ]]; then
    echo "::error::tag $tag does not match versionName $version_name (expected v$version_name)"
    exit 1
fi

if [[ ! "$version_name" =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)$ ]]; then
    echo "::error::versionName $version_name is not MAJOR.MINOR.PATCH"
    exit 1
fi
major=${BASH_REMATCH[1]} minor=${BASH_REMATCH[2]} patch=${BASH_REMATCH[3]}
if (( minor > 99 || patch > 99 )); then
    echo "::error::minor and patch must be below 100 for the versionCode scheme"
    exit 1
fi
expected_code=$(( major * 10000 + minor * 100 + patch ))
if [[ "$version_code" != "$expected_code" ]]; then
    echo "::error::versionCode is $version_code, expected $expected_code for $version_name"
    exit 1
fi

changelog="fastlane/metadata/android/en-US/changelogs/$version_code.txt"
if [[ ! -s "$changelog" ]]; then
    echo "::error::missing changelog $changelog"
    exit 1
fi
if (( $(wc -c < "$changelog") > 500 )); then
    echo "::error::$changelog is over 500 bytes (F-Droid limit)"
    exit 1
fi

echo "version_name=$version_name"
echo "version_code=$version_code"

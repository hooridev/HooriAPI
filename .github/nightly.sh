#!/usr/bin/env bash
# Manages GitHub nightly pre-releases for nightly.yml as a standalone script so it can be tested
# against a stubbed gh CLI. `prepare` decides whether and under what version to build; `publish`
# hashes and uploads the assets in the current directory and prunes older nightlies.
set -euo pipefail

nightly='^v[0-9]+\.[0-9]+\.[0-9]+-nightly\.[0-9]{12}$'
keep=14

releases() {
  gh release list --limit 200 --json tagName,isDraft,isPrerelease
}

nightlies() {
  jq -r --arg re "$nightly" \
    'map(select((.isDraft | not) and (.tagName | test($re)))) | sort_by(.tagName | split(".") | last) | .[].tagName'
}

guard() {
  local base=$1 stables stable
  stables=$(jq -r 'map(select((.isDraft or .isPrerelease) | not)) | .[].tagName' <<< "$2" |
    sed -nE 's/^v([0-9]+\.[0-9]+\.[0-9]+)(\+[0-9A-Za-z.-]+)?$/\1/p')
  for stable in $stables; do
    if [ "$(printf '%s\n' "$base" "$stable" | sort -V | tail -n 1)" = "$stable" ]; then
      echo "::error::$stable is released, so the default branch's version must be raised above $base."
      exit 1
    fi
  done
}

# Takes PROJECT_VERSION (X.Y.Z-SNAPSHOT) and GITHUB_SHA; writes build, version and previous to GITHUB_OUTPUT.
prepare() {
  local base=${PROJECT_VERSION%-SNAPSHOT}
  if [ "$base" = "$PROJECT_VERSION" ] || ! [[ $base =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
    echo "::error::The default branch's version $PROJECT_VERSION is not X.Y.Z-SNAPSHOT."
    exit 1
  fi
  local list previous commit
  list=$(releases)
  guard "$base" "$list"
  previous=$(nightlies <<< "$list" | tail -n 1)
  if [ -n "$previous" ]; then
    commit=$(gh api "repos/$GH_REPO/commits/$previous" --jq .sha)
    if [ "$commit" = "$GITHUB_SHA" ]; then
      echo "::notice::$previous already matches $GITHUB_SHA; nothing to build."
      echo build=false >> "$GITHUB_OUTPUT"
      return
    fi
  fi
  {
    echo build=true
    echo "version=$base-nightly.$(date -u +%Y%m%d%H%M)"
    echo "previous=$previous"
  } >> "$GITHUB_OUTPUT"
}

# Takes VERSION, PREVIOUS and GITHUB_SHA in the directory containing HooriAPI-* artifacts.
publish() {
  sha256sum HooriAPI-* > SHA256SUMS
  local list drafts tag old
  list=$(releases)
  guard "${VERSION%%-nightly.*}" "$list"
  drafts=$(jq -r --arg re "$nightly" 'map(select(.isDraft and (.tagName | test($re)))) | .[].tagName' <<< "$list")
  for tag in $drafts; do
    gh release delete "$tag" --yes
  done
  local notes=()
  if [ -n "$PREVIOUS" ]; then notes=(--notes-start-tag "$PREVIOUS"); fi
  tag=v$VERSION
  gh release create "$tag" --draft --prerelease --latest=false --target "$GITHUB_SHA" \
    --title "HooriAPI $VERSION" --generate-notes "${notes[@]}" HooriAPI-* SHA256SUMS
  gh release edit "$tag" --draft=false --prerelease --latest=false
  list=$(releases)
  old=$(nightlies <<< "$list" | head -n -"$keep")
  for tag in $old; do
    gh release delete "$tag" --cleanup-tag --yes
  done
}

"$@"

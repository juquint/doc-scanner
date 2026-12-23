#!/usr/bin/env bash
# Usage: publish-screenshots.sh <pr-number> <image.png>...
# Adds the images to the pr-screenshots branch, without touching the working tree, and prints the
# HTML to paste into the PR body. The links name the commit, so later images do not change them.
set -euo pipefail

[[ $# -ge 2 && $1 =~ ^[0-9]+$ ]] || { sed -n '2p' "$0" >&2; exit 2; }
pr=$1; shift
branch=pr-screenshots

git fetch --quiet origin "$branch"
parent=$(git rev-parse FETCH_HEAD)
GIT_INDEX_FILE=$(mktemp -u)
export GIT_INDEX_FILE
trap 'rm -f "$GIT_INDEX_FILE"' EXIT
git read-tree "$parent"
for image in "$@"; do
  blob=$(git hash-object -w --no-filters -- "$image")
  git update-index --add --cacheinfo "100644,$blob,$pr/$(basename "$image")"
done
commit=$(git commit-tree "$(git write-tree)" -p "$parent" -m "docs: Add screenshots for PR $pr")
git push --quiet origin "$commit:refs/heads/$branch"

for image in "$@"; do
  name=$(basename "$image")
  echo "<img src=\"https://github.com/juquint/doc-scanner/blob/$commit/$pr/$name?raw=true\" width=\"300\" alt=\"${name%.*}\">"
done

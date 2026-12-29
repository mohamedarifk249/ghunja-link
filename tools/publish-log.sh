#!/bin/bash
# publish-log.sh <branch> <file>... : puts files on a throwaway branch, replacing what was there.
set -e
branch=$1; shift
d=$(mktemp -d)
for f in "$@"; do [ -e "$f" ] && cp "$f" "$d/"; done
cd "$d"
git init -q -b "$branch"
git add -A
git -c user.name=ghunja-build -c user.email=build@users.noreply.github.com commit -q --allow-empty -m "Log for ${GITHUB_SHA:0:7}"
git push -q -f "https://x-access-token:${GH_TOKEN}@github.com/${GITHUB_REPOSITORY}.git" "$branch"

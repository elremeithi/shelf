#!/usr/bin/env bash
# Starts RaidPilot's own Shelf, which phones sync with, for the tests: shelf.sh <folder it serves> <address>
# User u, password p. It's built from RaidPilot's branch with the same name as this one, or from main.
set -euo pipefail
data="$1"; addr="$2"; tmp="${RUNNER_TEMP:-$(mktemp -d)}"
repo="https://github.com/${GITHUB_REPOSITORY_OWNER:-elremeithi}/s71-hub"
branch="${GITHUB_REF_NAME:-main}"
git ls-remote --exit-code --heads "$repo" "refs/heads/$branch" >/dev/null || branch=main
echo "Shelf of s71-hub, branch $branch"
git clone -q --depth 1 --branch "$branch" "$repo" "$tmp/s71-hub"
(cd "$tmp/s71-hub/apps/shelf" && go build -o "$tmp/shelf" .)
mkdir -p "$data" "$tmp/cache"
SHELF_ROOT="$data" SHELF_CACHE="$tmp/cache" SHELF_USER=u SHELF_PASSWORD=p SHELF_ADDR="$addr" nohup "$tmp/shelf" >"$tmp/shelf.log" 2>&1 &
curl -fs --retry 20 --retry-connrefused --retry-delay 1 -o /dev/null "http://127.0.0.1:${addr##*:}/api/me"

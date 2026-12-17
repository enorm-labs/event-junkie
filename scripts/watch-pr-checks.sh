#!/usr/bin/env bash
#
# watch-pr-checks.sh — wait for a pull request's checks: exit at the first failed check, or when every check has passed.
# Start it as a background task right after `gh pr create` or a push to the PR's branch, so a red build brings the session back
# at once. `gh pr checks --watch` is not used: it exits 0 when its connection drops. A failed `gh` call here reads as "not yet".
# `gh event listen` triggers the next read; its two-minute timeout bounds a missed event, and any other failure (a 403 from an
# account without the Event Streams preview) falls back to a 30-second poll.
#
# Usage:
#   scripts/watch-pr-checks.sh <pr-number-or-url>
#   Prints `watcher: fail` or `watcher: done`, then the `gh pr checks` table. Exit 1 on fail, 0 on done.
#
# Requires: gh, authenticated. Reaches the GitHub API only; reads and writes nothing in the checkout.
set -uo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
    "")
        echo "usage: scripts/watch-pr-checks.sh <pr-number-or-url>" >&2
        exit 2
        ;;
esac

pr=$1
case $pr in
    http*) url=$pr ;;
    *) url=$(gh pr view "$pr" --json url --jq .url) || exit 2 ;;
esac

while :; do
    s=$(gh pr checks "$url" --json bucket --jq 'if any(.bucket == "fail" or .bucket == "cancel") then "fail"
        elif length > 0 and all(.bucket != "pending") then "done" else "wait" end' 2>/dev/null)
    case $s in fail | done) break ;; esac
    gh event listen --resource "$url" --event com.github.pull_request.check_suite.status.changed.v1 --timeout 2m >/dev/null 2>&1
    case $? in 0 | 8) ;; *) sleep 30 ;; esac
done
echo "watcher: $s"
gh pr checks "$url"
[ "$s" = "done" ]

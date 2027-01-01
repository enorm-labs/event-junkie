#!/usr/bin/env bash
#
# sign-in-next-parity.sh — the query keys and actions a sign-in returns to, in the BFF and in the frontend.
#
# Usage:
#   scripts/sign-in-next-parity.sh      # exits 1 naming each value only one side has
#
# Reaches no network and writes nothing.
#
# The BFF drops a whole `next` when it holds one key the BFF does not know, and no error shows it. A test
# in either module misses a change to the other, because each build skips a pull request that only
# touches the other side. The order is free: both lists become alternatives in a pattern.

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

BFF=events-bff/src/main/kotlin/de/norm/events/account/SignInNext.kt
FRONTEND=events-frontend/src/lib/signInNext.ts

for f in "$BFF" "$FRONTEND"; do
    [ -f "$f" ] || {
        echo "sign-in-next-parity: $f is missing; the check cannot run" >&2
        exit 1
    }
done

# <name>: the strings of `val <name> = listOf(…)`, on one line or many.
kotlin_list() {
    awk -v start="^ *val $1 =" '$0 ~ start { p = 1 } p { print } p && /\)/ { exit }' "$BFF" |
        { grep -o '"[^"]*"' || true; } | tr -d '"' | sort -u
}

# <name>: the strings of `const <name> = […]`, on one line or many.
ts_list() {
    awk -v start="^const $1 =" '$0 ~ start { p = 1 } p { print } p && /\]/ { exit }' "$FRONTEND" |
        { grep -o "'[^']*'" || true; } | tr -d "'" | sort -u
}

failed=0

# <Kotlin list name> <TypeScript list name>
compare() {
    local bff frontend only_bff only_frontend
    bff="$(kotlin_list "$1")"
    frontend="$(ts_list "$2")"
    if [ -z "$bff" ] || [ -z "$frontend" ]; then
        echo "$1 in $BFF or $2 in $FRONTEND read as empty: the check no longer matches the file's shape" >&2
        failed=1
        return
    fi
    only_bff="$(comm -23 <(printf '%s\n' "$bff") <(printf '%s\n' "$frontend") | paste -sd ' ' -)"
    only_frontend="$(comm -13 <(printf '%s\n' "$bff") <(printf '%s\n' "$frontend") | paste -sd ' ' -)"
    if [ -n "$only_bff" ]; then
        echo "In $1 ($BFF), missing from $2 ($FRONTEND): $only_bff" >&2
        failed=1
    fi
    if [ -n "$only_frontend" ]; then
        echo "In $2 ($FRONTEND), missing from $1 ($BFF): $only_frontend" >&2
        failed=1
    fi
}

compare ACTIONS SIGN_IN_ACTIONS
compare FILTERS FILTER_KEYS

if [ "$failed" -ne 0 ]; then
    echo >&2
    echo "Add the value to both lists, or the sign-in loses the page it returns to." >&2
    exit 1
fi

echo "The BFF and the frontend accept the same sign-in return queries."

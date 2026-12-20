#!/usr/bin/env bash
#
# watch-pr-checks-test.sh — assert the verdict `watch-pr-checks.sh --decide` gives, for the cases that once misled a session.
#
# Each case is the checks JSON a pull request shows at one moment, the required contexts and the hold label. The cases #7050
# exists for: one passed labeller while the runners were queued (#6145), a PR that lost its `opened` event and shows only
# CodeQL (#6146), and a held PR whose Merge gate fails on purpose (#4756).
#
# Usage: scripts/watch-pr-checks-test.sh — reaches no network, writes nothing.

set -uo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

WATCH="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/watch-pr-checks.sh"
REQUIRED='["Apply Conventional Commits labels", "Build & Test (backend)", "Merge gate"]'
failures=0
cases=0

check() { # <description> <expected verdict> <checks JSON> [required JSON] [hold]
    local got
    got=$(jq -n --argjson c "$3" --argjson r "${4:-$REQUIRED}" --argjson h "${5:-false}" \
        '{checks: $c, required: $r, hold: $h}' | "$WATCH" --decide)
    cases=$((cases + 1))
    if [ "$got" != "$2" ]; then
        echo "FAIL: $1: expected '$2', got '$got'"
        failures=$((failures + 1))
    fi
}

LABEL='{"name": "Apply Conventional Commits labels", "bucket": "pass"}'
BUILD_PASS='{"name": "Build & Test (backend)", "bucket": "pass"}'
BUILD_PENDING='{"name": "Build & Test (backend)", "bucket": "pending"}'
BUILD_FAIL='{"name": "Build & Test (backend)", "bucket": "fail"}'
GATE_PASS='{"name": "Merge gate", "bucket": "pass"}'
GATE_FAIL='{"name": "Merge gate", "bucket": "fail"}'
CODEQL='{"name": "Analyze (python)", "bucket": "pass"}'
SKIPPED='{"name": "Frontend e2e", "bucket": "skipping"}'

check "the labeller alone, runners queued (#6145)" \
    "missing Build & Test (backend), Merge gate" "[$LABEL]"
check "only CodeQL, the opened event lost (#6146)" \
    "missing Apply Conventional Commits labels, Build & Test (backend), Merge gate" "[$CODEQL]"
check "nothing registered yet" \
    "missing Apply Conventional Commits labels, Build & Test (backend), Merge gate" "[]"
check "every required context registered, one still running" "wait" "[$LABEL, $BUILD_PENDING, $GATE_PASS]"
check "every required context passed, a skipped one beside them" "done" "[$LABEL, $BUILD_PASS, $GATE_PASS, $SKIPPED, $CODEQL]"
check "a failure ends the wait, even with contexts missing" "fail" "[$LABEL, $BUILD_FAIL]"
check "a cancelled check is a failure" "fail" "[$LABEL, $BUILD_PASS, {\"name\": \"Merge gate\", \"bucket\": \"cancel\"}]"
check "held: the Merge gate failure is set aside (#4756)" "hold" "[$LABEL, $BUILD_PASS, $GATE_FAIL]" "$REQUIRED" true
check "held: the rest still has to finish" "wait" "[$LABEL, $BUILD_PENDING, $GATE_FAIL]" "$REQUIRED" true
check "held: another failure is still a failure" "fail" "[$LABEL, $BUILD_FAIL, $GATE_FAIL]" "$REQUIRED" true
check "not held: a failed Merge gate is a failure" "fail" "[$LABEL, $BUILD_PASS, $GATE_FAIL]"
check "no required list read: the old rule, one passed check is done" "done" "[$LABEL]" "[]"
check "no required list read: nothing registered is a wait" "wait" "[]" "[]"

if [ "$failures" -gt 0 ]; then
    echo "$failures of $cases cases failed"
    exit 1
fi
echo "All $cases cases passed"

#!/usr/bin/env bash
#
# watch-pr-checks-test.sh — assert the verdict `watch-pr-checks.sh --decide` gives, for the cases that once misled a session.
#
# Each case is the checks JSON a pull request shows at one moment, the required contexts, the hold label and a bot author.
# The cases #7050 exists for: one passed labeller while the runners were queued (#6145), a PR that lost its `opened` event
# and shows only CodeQL (#6146), and a held PR whose Merge gate fails on purpose (#4756). A bot's PR whose gate waits for
# approval is #7182. The `--decide-stuck` cases are for #7135: a check GitHub left pending after its job finished.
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

check() { # <description> <expected verdict> <checks JSON> [required JSON] [hold] [bot]
    local got
    got=$(jq -n --argjson c "$3" --argjson r "${4:-$REQUIRED}" --argjson h "${5:-false}" --argjson b "${6:-false}" \
        '{checks: $c, required: $r, hold: $h, bot: $b}' | "$WATCH" --decide)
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
check "a bot's PR: the Merge gate waits for approval (#7182)" "approval" "[$LABEL, $BUILD_PASS, $GATE_FAIL]" "$REQUIRED" false true
check "a bot's PR: the rest still has to finish" "wait" "[$LABEL, $BUILD_PENDING, $GATE_FAIL]" "$REQUIRED" false true
check "a bot's PR: another failure is still a failure" "fail" "[$LABEL, $BUILD_FAIL, $GATE_FAIL]" "$REQUIRED" false true
check "a bot's PR, held: the hold label wins" "hold" "[$LABEL, $BUILD_PASS, $GATE_FAIL]" "$REQUIRED" true true
check "a bot's PR, approved: a passed gate is done" "done" "[$LABEL, $BUILD_PASS, $GATE_PASS]" "$REQUIRED" false true
check "no required list read: the old rule, one passed check is done" "done" "[$LABEL]" "[]"
check "no required list read: nothing registered is a wait" "wait" "[]" "[]"

NOW=$(jq -n '"2026-12-21T18:52:00Z" | fromdateiso8601')

check_stuck() { # <description> <expected verdict> <jobs JSON>
    local got
    got=$(jq -n --argjson n "$NOW" --argjson j "$3" '{now: $n, jobs: $j}' | "$WATCH" --decide-stuck)
    cases=$((cases + 1))
    if [ "$got" != "$2" ]; then
        echo "FAIL: $1: expected '$2', got '$got'"
        failures=$((failures + 1))
    fi
}

ENDED='{"name": "Analyze", "run": 1, "conclusion": "success", "completed_at": "2026-12-21T18:00:55Z"}'
ENDED_FAILED='{"name": "Build", "run": 2, "conclusion": "failure", "completed_at": "2026-12-21T18:10:00Z"}'
JUST_ENDED='{"name": "Build", "run": 2, "conclusion": "success", "completed_at": "2026-12-21T18:51:00Z"}'
RUNNING='{"name": "Build", "run": 2, "conclusion": null, "completed_at": null}'

check_stuck "the only pending check's job ended long ago (#7113)" "stuck" "[$ENDED]"
check_stuck "every pending check's job ended, one with a failure" "stuck" "[$ENDED, $ENDED_FAILED]"
check_stuck "another job still runs" "wait" "[$ENDED, $RUNNING]"
check_stuck "a job that ended a minute ago is GitHub's normal delay" "wait" "[$JUST_ENDED]"
check_stuck "a pending check without a readable job counts as running" "wait" "[$ENDED, {\"name\": \"External\"}]"
check_stuck "nothing pending" "wait" "[]"

if [ "$failures" -gt 0 ]; then
    echo "$failures of $cases cases failed"
    exit 1
fi
echo "All $cases cases passed"

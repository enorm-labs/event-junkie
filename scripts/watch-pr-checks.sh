#!/usr/bin/env bash
#
# watch-pr-checks.sh — wait for a pull request's checks: exit at the first failed check, or when every check has passed.
# Start it as a background task right after `gh pr create` or a push to the PR's branch, so a red build brings the session back
# at once. `gh pr checks --watch` is not used: it exits 0 when its connection drops. A failed `gh` call here reads as "not yet".
# `gh event listen` triggers the next read; its two-minute timeout bounds a missed event, and any other failure (a 403 from an
# account without the Event Streams preview) falls back to a 30-second poll.
#
# "Every check has passed" means every required context of the base branch's ruleset has reported, not only the checks that
# registered so far: with the runners queued, one passed labeller once read as green (#7050). A held PR's Merge gate fails
# on purpose, so on a PR labelled `hold` that one failure is set aside. So is a bot PR's, which waits for a person's approval
# (#7182). An allowed App's gate passes, so the gate's list of Apps is not copied here.
#
# GitHub can leave a check `pending` for hours after its job finished, and the wait would never end (#7135). The job's
# `conclusion` tells: its `status` can stay `in_progress` as well.
#
# Usage:
#   scripts/watch-pr-checks.sh <pr-number-or-url>
#   Prints one verdict, then the `gh pr checks` table:
#     watcher: done          every required context reported and nothing failed (exit 0)
#     watcher: done (hold)   the same, apart from the Merge gate a `hold` label fails on purpose (exit 0)
#     watcher: done (approval)  the same, apart from the Merge gate of a bot's PR, which waits for a person's approval (exit 0)
#     watcher: fail          a check failed or was cancelled (exit 1)
#     watcher: stalled       after 10 minutes the head commit has no pull_request run at all: GitHub lost the
#                            `opened` event. Close and reopen the PR (exit 3)
#     watcher: stuck         after 10 minutes every check still pending belongs to a job that finished more than two
#                            minutes ago. Read the jobs' conclusions, then rerun what it prints (exit 4)
#   scripts/watch-pr-checks.sh --decide
#     The verdict alone, from {"checks": [{name, bucket}], "required": [names], "hold": bool, "bot": bool} on stdin.
#     Prints done, hold, approval, fail, wait or "missing <names>". The test hook: reaches no network.
#   scripts/watch-pr-checks.sh --decide-stuck
#     stuck or wait, from {"now": epoch, "jobs": [{name, run, conclusion, completed_at}]}, one per pending check. A check
#     whose job could not be read has no conclusion. The second test hook.
#   WATCH_STALL_SECONDS replaces the 10 minutes.
#
# Requires: gh, jq, authenticated. Reaches the GitHub API only; reads and writes nothing in the checkout.
set -uo pipefail

STALL_SECONDS=${WATCH_STALL_SECONDS:-600}

# The verdict over the checks, the required contexts, the hold label and a bot author. An empty required list keeps the
# old rule: done once something registered and nothing is pending. The hold label wins over a bot author.
# shellcheck disable=SC2016 # the $ names are jq variables
DECIDE='
def failed: .bucket == "fail" or .bucket == "cancel";
. as $in
| (if $in.hold then "hold" elif ($in.bot // false) then "approval" else null end) as $reason
| ($reason != null and any($in.checks[]; .name == "Merge gate" and failed)) as $aside
| [$in.checks[] | select(($aside and .name == "Merge gate") | not)] as $c
| [$in.checks[].name] as $names
| [$in.required[] | select(. as $r | $names | index($r) | not)] as $missing
| if any($c[]; failed) then "fail"
  elif ($missing | length) > 0 then "missing " + ($missing | join(", "))
  elif ($c | length) > 0 and all($c[]; .bucket != "pending") then (if $aside then $reason else "done" end)
  else "wait" end'

# Stuck only when every pending check's job finished, and long enough ago that GitHub's normal delay is over.
# shellcheck disable=SC2016 # the $ names are jq variables
DECIDE_STUCK='
.now as $now
| if (.jobs | length) > 0 and all(.jobs[];
    (.conclusion // "") != "" and (.completed_at // "") != "" and $now - (.completed_at | fromdateiso8601) > 120)
  then "stuck" else "wait" end'

# One JSON object per pending check, with what its Actions job says. A check without a readable job keeps no conclusion.
pending_jobs() {
    local name link job
    gh pr checks "$url" --json name,bucket,link --jq '.[] | select(.bucket == "pending") | [.name, .link] | @tsv' 2>/dev/null |
        while IFS=$'\t' read -r name link; do
            job='{}'
            if [[ $link =~ /actions/runs/([0-9]+)/job/([0-9]+) ]]; then
                job=$(gh api "repos/$repo/actions/jobs/${BASH_REMATCH[2]}" --jq '{run: .run_id, conclusion, completed_at}' 2>/dev/null) || job='{}'
                [ -n "$job" ] || job='{}'
            fi
            jq -c --arg name "$name" '. + {name: $name}' <<<"$job"
        done
}

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
    --decide)
        jq -r "$DECIDE"
        exit
        ;;
    --decide-stuck)
        jq -r "$DECIDE_STUCK"
        exit
        ;;
    "")
        echo "usage: scripts/watch-pr-checks.sh <pr-number-or-url>" >&2
        exit 2
        ;;
esac

pr=$1
read -r url base < <(gh pr view "$pr" --json url,baseRefName --jq '"\(.url) \(.baseRefName)"') || exit 2
repo=$(sed -E 's#^https://github.com/([^/]+/[^/]+)/pull/.*#\1#' <<<"$url")

required=$(gh api "repos/$repo/rules/branches/$base" \
    --jq '[.[] | select(.type == "required_status_checks") | .parameters.required_status_checks[].context]' 2>/dev/null)
if [ -z "$required" ] || [ "$required" = "[]" ]; then
    echo "watch-pr-checks: no required contexts read for $base; done means every registered check passed" >&2
    required='[]'
fi

start=$SECONDS
while :; do
    checks=$(gh pr checks "$url" --json name,bucket 2>/dev/null) || checks='[]'
    [ -n "$checks" ] || checks='[]'
    read -r hold bot sha < <(gh pr view "$url" --json labels,author,headRefOid \
        --jq '"\(any(.labels[]; .name == "hold")) \(.author.is_bot) \(.headRefOid)"' 2>/dev/null) || hold=false
    s=$(jq -n -r --argjson checks "$checks" --argjson required "$required" --argjson hold "${hold:-false}" \
        --argjson bot "${bot:-false}" '{checks: $checks, required: $required, hold: $hold, bot: $bot} | '"$DECIDE")
    case $s in fail | done | hold | approval) break ;; esac
    if [ "${s%% *}" = missing ] && [ $((SECONDS - start)) -ge "$STALL_SECONDS" ] && [ -n "${sha:-}" ]; then
        runs=$(gh api "repos/$repo/actions/runs?head_sha=$sha&event=pull_request" --jq .total_count 2>/dev/null)
        if [ "$runs" = 0 ]; then
            echo "watcher: stalled"
            echo "${s#missing }: never reported, and the head has no pull_request run. GitHub lost the event:"
            echo "gh pr close $url && gh pr reopen $url"
            exit 3
        fi
    fi
    if [ "$s" = wait ] && [ $((SECONDS - start)) -ge "$STALL_SECONDS" ]; then
        jobs=$(pending_jobs | jq -s '{now: now, jobs: .}')
        if [ "$(jq -r "$DECIDE_STUCK" <<<"$jobs")" = stuck ]; then
            echo "watcher: stuck"
            jq -r '.jobs[] | "\(.name): pending, but its job ended \(.completed_at) with \(.conclusion)"' <<<"$jobs"
            jq -r '[.jobs[].run] | unique[] | "gh run rerun \(.)"' <<<"$jobs"
            exit 4
        fi
    fi
    gh event listen --resource "$url" --event com.github.pull_request.check_suite.status.changed.v1 --timeout 2m >/dev/null 2>&1
    case $? in 0 | 8) ;; *) sleep 30 ;; esac
done
case $s in hold | approval) echo "watcher: done ($s)" ;; *) echo "watcher: $s" ;; esac
gh pr checks "$url"
[ "$s" != fail ]

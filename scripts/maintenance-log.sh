#!/usr/bin/env bash
#
# maintenance-log.sh — when each scheduled maintenance command last ran, on any machine (#6098).
#
# `temp/` holds only this machine's runs. The pinned `Maintenance log` issue holds one comment per run, from every machine, and its first line is
# `maintenance-log: <command> [<env>] <YYYY-MM-DD>`. `last` reads both and prints the later date, so a run from before the log still counts.
#
# Usage:
#   scripts/maintenance-log.sh last <command> [<env>]          # "<date>\t<log|temp>", or "none"
#   scripts/maintenance-log.sh post <command> [<env>] -- <counts line>
#
# <command> is the prefix of the command's file in temp/: artist-cleanup, promoter-cleanup, enrich, genre-cleanup, data-quality, refine.
# <env> is staging or production; enrich and refine take none.
#
# Needs `gh`, authenticated. With the issue unreadable, `last` prints the temp/ date and a warning on stderr, and exits 3.
set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

REPO=enorm-labs/event-junkie
TITLE='Maintenance log'
ROOT=$(git rev-parse --show-toplevel)

usage() {
    echo "usage: $0 last <command> [<env>] | post <command> [<env>] -- <counts line>" >&2
    exit 2
}

# The log is a pinned issue, so it is read from the pinned list, not from search: a search hiccup read as "no issue" lost two runs.
# Prints the number. Exits 1 with gh's own error when the lookup fails, and 4 when no open pinned issue has the title.
log_issue() {
    local n
    # shellcheck disable=SC2016 # $owner and $name are GraphQL variables
    n=$(gh api graphql -f owner="${REPO%/*}" -f name="${REPO#*/}" -f query='
        query($owner: String!, $name: String!) {
          repository(owner: $owner, name: $name) { pinnedIssues(first: 3) { nodes { issue { number title state } } } }
        }' --jq ".data.repository.pinnedIssues.nodes[].issue | select(.title == \"$TITLE\" and .state == \"OPEN\") | .number") || {
        echo "cannot read the pinned issues of $REPO (see the gh error above)" >&2
        return 1
    }
    [ -n "$n" ] || {
        echo "no open pinned issue titled '$TITLE' in $REPO" >&2
        return 4
    }
    echo "${n%%$'\n'*}"
}

verb=${1:-}
command=${2:-}
[ -n "$verb" ] && [ -n "$command" ] || usage
shift 2
env=
case "${1:-}" in
    staging | production)
        env=$1; shift
        ;;
esac

case "$verb" in
    last)
        # The newest temp/<command>-[<env>-][<word>-]<date>.* of this machine; refine writes refine-bugs-<date>.md.
        local_date=$(find "$ROOT/temp" -maxdepth 1 -name "$command-${env:+$env-}*" 2>/dev/null |
            sed -nE "s#.*/$command-${env:+$env-}([^/]*-)?([0-9]{4}-[0-9]{2}-[0-9]{2})[^/]*\$#\\2#p" | sort | tail -1 || true)
        status=0
        log_date=
        if n=$(log_issue); then
            pattern="^maintenance-log: $command ${env:+$env }([0-9]{4}-[0-9]{2}-[0-9]{2})\$"
            log_date=$(gh api --paginate "repos/$REPO/issues/$n/comments" --jq '.[].body | split("\n")[0]' |
                sed -nE "s/$pattern/\\1/p" | sort | tail -1) || {
                    echo "maintenance log #$n unreadable" >&2
                    status=3
                }
        else
            echo "read temp/ only" >&2
            status=3
        fi
        if [ -z "$local_date$log_date" ]; then
            echo none
        elif [[ "$log_date" > "$local_date" || "$log_date" == "$local_date" ]]; then
            printf '%s\tlog\n' "$log_date"
        else
            printf '%s\ttemp\n' "$local_date"
        fi
        exit "$status"
        ;;
    post)
        [ "${1:-}" = "--" ] || usage
        shift
        [ $# -gt 0 ] || usage
        n=$(log_issue) || exit 1
        body=$(printf 'maintenance-log: %s %s%s\n%s\n' "$command" "${env:+$env }" "$(TZ=Europe/Berlin date +%F)" "$*")
        gh issue comment "$n" -R "$REPO" --body "$body"
        ;;
    *) usage ;;
esac

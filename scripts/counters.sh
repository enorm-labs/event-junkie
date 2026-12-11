#!/usr/bin/env bash
#
# counters.sh — the aggregate counts of one environment (#482) as one JSON object: top events, feature use, shop clicks.
#
# Usage:
#   scripts/counters.sh production                       # the last 14 days, the top 20 events
#   scripts/counters.sh staging --days 7 --limit 10
#
# Prints {"days", "events", "daily", "shops"}. `events` holds the events with the most views, then clicks, summed over
# the window. `daily` holds feature use and searches with no result, one row per day and kind. `shops` holds clicks per
# ticket shop and month, every month kept. The rows come from GET /api/admin/counters/{events,daily,shops}. They are
# exact counts with no visitor in them, so this prints no address and no search term.
#
# --days takes 1 to 90 (the BFF keeps 90 days) and defaults to 14; --limit takes 1 to 100 and defaults to 20.
# Needs the forward scripts/ej.sh up <environment> opens (importer on 18081 for staging, 28081 for production);
# EJ_IMPORTER_URL overrides it. Reads only. Exit code: 0 on an answer, 1 when the importer does not answer, 2 on bad
# arguments.
set -euo pipefail

die() {
    echo "counters: $1" >&2
    exit 2
}

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
    staging) PORT=18081 ;;
    production) PORT=28081 ;;
    "") die "name the environment: staging or production (--help)" ;;
    *) die "unknown environment '$1'" ;;
esac
shift

DAYS=14
LIMIT=20
while [ $# -gt 0 ]; do
    case "$1" in
        --days)
            DAYS="${2:-}"
            shift
            ;;
        --limit)
            LIMIT="${2:-}"
            shift
            ;;
        *) die "unknown argument '$1'" ;;
    esac
    shift
done
[[ "$DAYS" =~ ^[0-9]+$ ]] && [ "$DAYS" -ge 1 ] && [ "$DAYS" -le 90 ] || die "--days needs a whole number from 1 to 90"
[[ "$LIMIT" =~ ^[0-9]+$ ]] && [ "$LIMIT" -ge 1 ] && [ "$LIMIT" -le 100 ] || die "--limit needs a whole number from 1 to 100"

for tool in curl jq; do
    command -v "$tool" >/dev/null || {
        echo "counters: $tool is required but not on PATH" >&2
        exit 1
    }
done

BASE="${EJ_IMPORTER_URL:-http://localhost:$PORT}/api/admin/counters"

fetch() {
    curl -sf --max-time 20 "$BASE/$1" || {
        echo "counters: no answer from $BASE/$1 — is the forward up (scripts/ej.sh status)?" >&2
        exit 1
    }
}

events="$(fetch "events?days=$DAYS&limit=$LIMIT")"
daily="$(fetch "daily?days=$DAYS")"
shops="$(fetch shops)"

jq -n --argjson days "$DAYS" --argjson events "$events" --argjson daily "$daily" --argjson shops "$shops" \
    '{days: $days, events: $events, daily: $daily, shops: $shops}'

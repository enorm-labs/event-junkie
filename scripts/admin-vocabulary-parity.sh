#!/usr/bin/env bash
#
# admin-vocabulary-parity.sh — events-admin's EVENT_FEATURES list, against the events-core enum it copies.
#
# Usage:
#   scripts/admin-vocabulary-parity.sh      # exits 1 when the list is out of step
#
# Reaches no network and writes nothing.
#
# events-admin's API types are generated from the importer's OpenAPI document (#5730), so the compiler
# holds EVENT_TYPES, EVENT_STATUSES and ARTIST_ROLES against the enums. EVENT_FEATURES is the list it
# cannot hold: the features endpoint carries a slug as a plain string, and each entry has a label. A
# feature added to the enum is missing from the editor with no error anywhere. The order is checked as
# well: the list is the enum in its order, and the editor shows it in that order.

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

FEATURES=events-core/src/main/kotlin/de/norm/events/event/EventFeature.kt
ADMIN=events-admin/src/api/events.ts

for f in "$FEATURES" "$ADMIN"; do
    [ -f "$f" ] || {
        echo "admin-vocabulary-parity: $f is missing; the check cannot run" >&2
        exit 1
    }
done

# The slug of each `NAME("slug")` entry of `EventFeature`.
kotlin_feature_slugs() {
    sed -n 's/^[[:space:]]*[A-Z][A-Z_]*("\([a-z-]*\)")[,;][[:space:]]*$/\1/p' "$FEATURES"
}

admin_feature_slugs() {
    awk '
        /^export const EVENT_FEATURES = \[/ { p = 1 }
        p { print }
        p && /\] as const/ { exit }
    ' "$ADMIN" | sed -n "s/.*slug: '\([a-z-]*\)'.*/\1/p"
}

failed=0

# <admin list name> <Kotlin name> <expected values> <admin values>
compare() {
    if [ -z "$3" ] || [ -z "$4" ]; then
        echo "$2 or $ADMIN $1 read as empty: the check no longer matches the file's shape" >&2
        failed=1
    elif [ "$3" != "$4" ]; then
        echo "$ADMIN $1 is out of step with $2:" >&2
        echo "  events-core:  $(printf '%s\n' "$3" | paste -sd ' ' -)" >&2
        echo "  events-admin: $(printf '%s\n' "$4" | paste -sd ' ' -)" >&2
        failed=1
    fi
}

compare EVENT_FEATURES EventFeature "$(kotlin_feature_slugs)" "$(admin_feature_slugs)"

if [ "$failed" -ne 0 ]; then
    echo >&2
    echo "Copy the enum into $ADMIN in its order, each new feature with its label." >&2
    exit 1
fi

echo "events-admin's EVENT_FEATURES agrees with events-core."

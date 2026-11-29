#!/usr/bin/env bash
#
# admin-vocabulary-parity.sh — the four value lists events-admin writes by hand, against the events-core enums they copy.
#
# Usage:
#   scripts/admin-vocabulary-parity.sh      # exits 1 listing each list that is out of step
#
# Reaches no network and writes nothing.
#
# events-admin has no generated API types (ADR-045), so `EVENT_TYPES`, `EVENT_STATUSES`, `ARTIST_ROLES` and
# `EVENT_FEATURES` in its `src/api/events.ts` are copies. A value added to the enum is missing from the editor's
# selects with no error anywhere, and a type cast in the editor hides it from the compiler too. The order is
# checked as well: each list is the enum in its order, and the editor shows it in that order.

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

ENUMS=events-core/src/main/kotlin/de/norm/events/event/EventEnums.kt
FEATURES=events-core/src/main/kotlin/de/norm/events/event/EventFeature.kt
ADMIN=events-admin/src/api/events.ts

for f in "$ENUMS" "$FEATURES" "$ADMIN"; do
    [ -f "$f" ] || {
        echo "admin-vocabulary-parity: $f is missing; the check cannot run" >&2
        exit 1
    }
done

# The constant names of `enum class <name> {`, up to the entry that ends in `;` or the class's closing brace.
kotlin_entries() {
    awk -v name="$1" '
        $0 ~ "^enum class " name " " { p = 1; next }
        p && /^}/ { exit }
        p && /^[[:space:]]+[A-Z][A-Z_]*[,;]?[[:space:]]*$/ {
            last = /;/
            gsub(/[[:space:],;]/, "")
            print
            if (last) exit
        }
    ' "$ENUMS"
}

# The slug of each `NAME("slug")` entry of `EventFeature`.
kotlin_feature_slugs() {
    sed -n 's/^[[:space:]]*[A-Z][A-Z_]*("\([a-z-]*\)")[,;][[:space:]]*$/\1/p' "$FEATURES"
}

# The quoted values of `export const <name> = [ ... ] as const`, written on one line or on several.
admin_values() {
    awk -v name="$1" '
        $0 ~ "^export const " name " = \\[" { p = 1 }
        p { print }
        p && /\] as const/ { exit }
    ' "$ADMIN" | grep -o "'[A-Z][A-Z_]*'" | tr -d "'"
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

compare EVENT_TYPES EventType "$(kotlin_entries EventType)" "$(admin_values EVENT_TYPES)"
compare EVENT_STATUSES EventStatus "$(kotlin_entries EventStatus)" "$(admin_values EVENT_STATUSES)"
compare ARTIST_ROLES ArtistRole "$(kotlin_entries ArtistRole)" "$(admin_values ARTIST_ROLES)"
compare EVENT_FEATURES EventFeature "$(kotlin_feature_slugs)" "$(admin_feature_slugs)"

if [ "$failed" -ne 0 ]; then
    echo >&2
    echo "Copy the enum into $ADMIN in its order; a new feature also needs its label." >&2
    exit 1
fi

echo "events-admin's EVENT_TYPES, EVENT_STATUSES, ARTIST_ROLES and EVENT_FEATURES agree with events-core."

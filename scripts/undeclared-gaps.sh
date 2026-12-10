#!/usr/bin/env bash
#
# undeclared-gaps.sh — the sources where most upcoming events lack a field that no accepted limitation declares.
#
# Usage:
#   scripts/undeclared-gaps.sh                      # production
#   scripts/undeclared-gaps.sh staging
#
# Prints one tab-separated row per gap, the largest share first:
#
#   source      aspect      missing  events
#   HEIMATHAFEN PROMOTERS   61       107
#
# A gap is at least 5 upcoming events of one source, at least half of them without the field, and no row for that source
# and aspect in docs/data-quality/ACCEPTED_LIMITATIONS.md. The source is `event_source.source_type`, the table's key.
# A PRICE gap is also excused by a PRICE_PRESALE or PRICE_NOTE row. An IMAGE or DESCRIPTION is not counted where the event
# withheld it or the source's licence for it is PROHIBITED: the licence is the record (#6311). Each gap is a parser defect
# or a missing declaration, and the venue's page decides which: /data-quality-audit § 1 has the verdicts.
#
# The field-coverage alarm cannot see these: a field a source never filled has a baseline of zero (#472).
# Needs the WireGuard tunnel up (scripts/ej.sh up <environment>). Reads only, over SSH as postgres, as scripts/new-artists.sh.
set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

ENVIRONMENT=production
case "${1:-}" in
    "" | production) ;;
    staging) ENVIRONMENT=staging ;;
    *)
        echo "undeclared-gaps: unknown argument '$1'" >&2
        exit 2
        ;;
esac

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LIMITATIONS="${EJ_LIMITATIONS:-$REPO_ROOT/docs/data-quality/ACCEPTED_LIMITATIONS.md}"
[ -r "$LIMITATIONS" ] || {
    echo "undeclared-gaps: cannot read $LIMITATIONS" >&2
    exit 2
}

SSH_KEY="${EJ_SSH_KEY:-$HOME/.ssh/id_ed25519_hetzner}"
if [ "$ENVIRONMENT" = production ]; then
    DB_SSH=(ssh -i "$SSH_KEY" -o BatchMode=yes -o ConnectTimeout=10 -J ops@10.10.0.1 ops@10.0.1.21)
else
    DB_SSH=(ssh -i "$SSH_KEY" -o BatchMode=yes -o ConnectTimeout=10 ops@10.10.1.1)
fi

PSQL="LC_ALL=C.UTF-8 sudo -u postgres psql -tAX -v ON_ERROR_STOP=1 -F '	' -d events"

GAPS="$(
    "${DB_SSH[@]}" "$PSQL" <<'SQL'
WITH e AS (
    SELECT e.*, s.source_type AS src, s.image_licence, s.description_licence
    FROM events.event e
    JOIN events.event_source s ON s.id = e.event_source_id
    WHERE e.event_date >= current_date
), g AS (
    SELECT src, count(*) AS n,
        count(*) FILTER (WHERE NOT EXISTS (SELECT 1 FROM events.event_artist x WHERE x.event_id = e.id)) AS artists,
        count(*) FILTER (WHERE e.genre IS NULL AND NOT EXISTS (SELECT 1 FROM events.event_genre_tag x WHERE x.event_id = e.id)) AS genre,
        count(*) FILTER (WHERE e.start_time IS NULL) AS start_time,
        count(*) FILTER (WHERE e.price_presale IS NULL AND e.price_box_office IS NULL AND NOT e.free AND e.price_note IS NULL) AS price,
        count(*) FILTER (WHERE e.image_url IS NULL AND NOT e.image_withheld AND e.image_licence IS DISTINCT FROM 'PROHIBITED') AS image,
        count(*) FILTER (WHERE coalesce(e.description, '') = '' AND NOT coalesce(e.description_withheld, false)
            AND e.description_licence IS DISTINCT FROM 'PROHIBITED') AS description,
        count(*) FILTER (WHERE e.ticket_url IS NULL) AS ticket_url,
        count(*) FILTER (WHERE NOT EXISTS (SELECT 1 FROM events.event_promoter x WHERE x.event_id = e.id)) AS promoters,
        count(*) FILTER (WHERE e.type_is_fallback) AS event_type
    FROM e
    GROUP BY src
)
SELECT src, aspect, missing, n
FROM g, LATERAL (VALUES ('ARTISTS', artists), ('GENRE', genre), ('START_TIME', start_time), ('PRICE', price), ('IMAGE', image),
    ('DESCRIPTION', description), ('TICKET_URL', ticket_url), ('PROMOTERS', promoters), ('EVENT_TYPE', event_type)) x(aspect, missing)
WHERE n >= 5 AND missing * 2 >= n
ORDER BY missing::numeric / n DESC, n DESC, src, aspect;
SQL
)"

printf 'source\taspect\tmissing\tevents\n'
# The table's rows open with "| `SOURCE` | `ASPECT` |"; the first file read is the declared set.
awk -F'\t' '
    NR == FNR {
        if (split($0, cell, "|") >= 3 && cell[2] ~ /`/) {
            gsub(/[ `]/, "", cell[2]); gsub(/[ `]/, "", cell[3]); declared[cell[2] SUBSEP cell[3]] = 1
        }
        next
    }
    NF == 4 && !(($1 SUBSEP $2) in declared) \
        && !($2 == "PRICE" && ((($1 SUBSEP "PRICE_PRESALE") in declared) || (($1 SUBSEP "PRICE_NOTE") in declared)))
' "$LIMITATIONS" - <<<"$GAPS"

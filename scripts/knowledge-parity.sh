#!/usr/bin/env bash
#
# knowledge-parity.sh — the knowledge notes under docs/knowledge/, against the code and the skills they name.
#
# Usage:
#   scripts/knowledge-parity.sh       # exits 1 when a note or the README's table is out of step
#   scripts/knowledge-parity.sh due   # today's share of the sections checked 150+ days ago; /daily-check runs it, exits 0
#
# Reaches no network and writes nothing.
#
# A note writes a query instead of copying our data. The check holds each `/api/…` path and query
# parameter against the generated API types, each `eventType=` against EventType, each `family=`
# against GenreFamily, and each `type-<x>.md` file name against EventType. It holds the README's
# table against the files, and each skill the table names as a reader against its SKILL.md. A section
# with a `Sources:` line ends with a `Checked:` date. scripts/knowledge_parity.py does the work.

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

exec python3 "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/knowledge_parity.py" "$@"

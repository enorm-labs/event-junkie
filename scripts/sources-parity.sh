#!/usr/bin/env bash
#
# sources-parity.sh — the counts in EVENT_DATA_SOURCES.md's status table, against the rows of the tables they name.
#
# Usage:
#   scripts/sources-parity.sh                        # exits 1 listing whatever is out of step
#   SOURCES_DOC=<file> scripts/sources-parity.sh     # the same, for another copy of the document
#
# Reaches no network and writes nothing.
#
# The status table under "The short version" gives a count per section. Each row links to its
# section, and the count is the number of data rows in the tables under that `##` heading. Parallel
# importer PRs write identical edits to the count column, git merges identical hunks silently, and
# the counts went stale by up to eleven rows (#2510). The sections are not listed here: a new `##`
# table is checked as soon as the status table has a row that links to it.
#
# The "N importer classes cover M sources" sentence is checked too: N against the EventSource
# entries, M against the Imported rows (#3953).
#
# The Second language table holds one row per Imported row, matched by name. The sentence under it
# states the table's tallies: Yes, No, Unknown, the "Translated" rows and the "One field" rows
# (#6588). A count is digits or an English word up to ninety-nine ("Seventeen").

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DOC="${SOURCES_DOC:-$REPO_ROOT/docs/EVENT_DATA_SOURCES.md}"
ENUM="$REPO_ROOT/events-importer/src/main/kotlin/de/norm/events/scraper/EventSource.kt"

for f in "$DOC" "$ENUM"; do
    [ -f "$f" ] || {
        echo "sources-parity: $f is missing; the check cannot run" >&2
        exit 1
    }
done

# One entry per line, four spaces in, as ktlint lays the enum out.
ENTRIES=$(grep -cE '^    [A-Z][A-Z0-9_]*[,;]?$' "$ENUM")

# An anchor is reduced to ASCII letters, digits, `_` and `-` on both sides, so an emoji in a heading
# and the leading `-` GitHub leaves in its place compare equal without a Unicode table.
LC_ALL=C awk -v entries="$ENTRIES" '
    function anchor(s) {
        s = tolower(s)
        gsub(/ /, "-", s)
        gsub(/[^a-z0-9_-]/, "", s)
        return s
    }
    function cell(line, n,    parts) {
        split(line, parts, "|")
        gsub(/^ +| +$/, "", parts[n + 1])
        return parts[n + 1]
    }
    # A count as the sentence writes it: "18", "Eighteen", "twenty-one". -1 when unreadable.
    function number(word,    w, parts, i, n) {
        w = tolower(word)
        if (w ~ /^[0-9]+$/) return w + 0
        n = split(w, parts, "-")
        if (n == 1 && (w in units)) return units[w]
        if (n == 1 && (w in tens)) return tens[w]
        if (n == 2 && (parts[1] in tens) && (parts[2] in units) && units[parts[2]] < 10) return tens[parts[1]] + units[parts[2]]
        return -1
    }
    # The leading word of [text], which ends at the first space.
    function lead(text) {
        return substr(text, 1, index(text, " ") - 1)
    }

    BEGIN {
        split("zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen", unitwords, " ")
        for (i = 1; i in unitwords; i++) units[unitwords[i]] = i - 1
        split("twenty thirty forty fifty sixty seventy eighty ninety", tenwords, " ")
        for (i = 1; i in tenwords; i++) tens[tenwords[i]] = (i + 1) * 10
    }

    /^```/ { fenced = !fenced }
    fenced { prev = $0; next }

    /^## / {
        section = substr($0, 4)
        key = anchor(section)
        heading[key] = section
        rows[key] += 0
    }

    /^\|/ {
        if (prev !~ /^\|/) {
            # A header row. The first one whose first cell is "Status" is the status table.
            status = (statuses == 0 && cell($0, 1) == "Status")
            if (status) {
                for (i = 2; cell($0, i) != ""; i++) if (cell($0, i) == "Count") countcol = i
            }
        } else if ($0 !~ /^\|[ :|-]+\|$/) {
            if (status) {
                link = cell($0, 1)
                if (match(link, /\(#[^)]*\)/)) {
                    statuses++
                    target[statuses] = anchor(substr(link, RSTART + 2, RLENGTH - 3))
                    label[statuses] = link
                    stated[statuses] = cell($0, countcol)
                } else {
                    printf "  status row \"%s\" links to no section\n", link > "/dev/stderr"
                    bad = 1
                }
            } else {
                rows[key]++
                if (key == "-imported") imported[cell($0, 1)] = 1
                if (key == "-second-language") {
                    languages[cell($0, 1)] = 1
                    tally[cell($0, 2)]++
                    if (cell($0, 4) == "Translated" || cell($0, 4) == "One field") tally[cell($0, 4)]++
                }
            }
        }
    }

    match($0, /[0-9]+ sources have a second language, [0-9]+ have none, and [0-9]+ are unknown\./) {
        split(substr($0, RSTART, RLENGTH), words, " ")
        said["Yes"] = words[1]
        said["No"] = words[7]
        said["Unknown"] = words[11]
    }
    match($0, /[A-Za-z0-9-]+ translate the event text on a second page\./) { said["Translated"] = lead(substr($0, RSTART)) }
    match($0, /[A-Za-z0-9-]+ put both languages in one field\./) { said["One field"] = lead(substr($0, RSTART)) }

    match($0, /^[0-9]+ importer classes cover [0-9]+ sources/) {
        split(substr($0, 1, RLENGTH), words, " ")
        classes = words[1]
        sources = words[5]
    }

    { prev = $0 }

    END {
        if (classes == "") {
            print "  no \"N importer classes cover M sources\" sentence opens a line" > "/dev/stderr"
            bad = 1
        } else {
            if (classes != entries) {
                printf "  the sentence says %s importer classes, and EventSource has %d entries\n", classes, entries > "/dev/stderr"
                bad = 1
            }
            if (sources != rows["-imported"] "") {
                printf "  the sentence says %s sources, and \"## %s\" holds %d rows\n", sources, heading["-imported"], rows["-imported"] > "/dev/stderr"
                bad = 1
            }
        }
        if (!("-second-language" in heading)) {
            print "  no \"## Second language\" section: the check cannot read its table" > "/dev/stderr"
            bad = 1
        } else {
            sl = heading["-second-language"]
            for (n in imported) if (!(n in languages)) {
                printf "  \"%s\" is imported, and \"## %s\" has no row for it\n", n, sl > "/dev/stderr"
                bad = 1
            }
            for (n in languages) if (!(n in imported)) {
                printf "  \"## %s\" has a row for \"%s\", which is not imported\n", sl, n > "/dev/stderr"
                bad = 1
            }
            split("Yes|No|Unknown|Translated|One field", tallied, "|")
            for (i = 1; i in tallied; i++) {
                k = tallied[i]
                if (!(k in said)) {
                    printf "  the sentence under \"## %s\" states no \"%s\" count\n", sl, k > "/dev/stderr"
                    bad = 1
                } else if (number(said[k]) != tally[k] + 0) {
                    printf "  the sentence under \"## %s\" says %s for \"%s\", and the table holds %d\n", sl, said[k], k, tally[k] > "/dev/stderr"
                    bad = 1
                }
            }
        }
        if (statuses == 0 || countcol == "") {
            print "  no status table with a Count column: the check cannot read the document" > "/dev/stderr"
            exit 1
        }
        for (i = 1; i <= statuses; i++) {
            t = target[i]
            if (!(t in heading)) {
                printf "  %s links to #%s, and no ## heading has that anchor\n", label[i], t > "/dev/stderr"
                bad = 1
            } else if (stated[i] != rows[t] "") {
                printf "  %s says %s, and \"## %s\" holds %d rows\n", label[i], stated[i], heading[t], rows[t] > "/dev/stderr"
                bad = 1
            } else {
                summary = summary (summary == "" ? "" : ", ") heading[t] " " rows[t]
            }
        }
        if (bad) exit 1
        printf "Source counts agree: %s; %s importer classes; second language %d yes, %d no, %d unknown.\n", summary, classes, tally["Yes"], tally["No"], tally["Unknown"]
    }
' "$DOC" || {
    echo >&2
    echo "${DOC#"$REPO_ROOT"/} is out of step. Write the row counts into the status table's Count column and the sentence under ✅ Imported." >&2
    echo "Give every imported source a row under 🌐 Second language, and write that table's tallies into the sentence under it." >&2
    exit 1
}

#!/usr/bin/env python3
"""Asserts what knowledge_parity.py reads from a generated API schema, and what it refuses in a note: an unknown path,
query parameter, event type or genre family, a `type-` file name off the enum, and a sourced section without a date.

Usage:
    python3 scripts/test_knowledge_parity.py

A plain script, not pytest: it counts its checks and exits non-zero on the first failure.
validate-python.yml runs it. Reaches no network.
"""

import argparse
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import knowledge_parity as kp  # noqa: E402

SCHEMA = """export interface paths {
    "/api/events": {
        parameters: {
            query?: never;
        };
        get: operations["list_9"];
        put?: never;
    };
    "/api/events/{slug}": {
        parameters: {
            query?: never;
        };
        get: operations["get_1"];
    };
}
export interface operations {
    list_9: {
        parameters: {
            query?: {
                /** @description Earliest event date */
                from?: string;
                eventType?: string[];
                family?: string[];
                page?: number;
            };
            header?: never;
        };
    };
    get_1: {
        parameters: {
            query?: never;
            path: {
                slug: string;
            };
        };
    };
}
"""

TYPES = {"CONCERT", "COMEDY"}
FAMILIES = {"rock", "hip-hop"}

checks = 0


def check(condition, message):
    global checks
    if not condition:
        print(f"FAIL: {message}", file=sys.stderr)
        sys.exit(1)
    checks += 1


def errors_for(rel, text):
    return kp.check_note(rel, text, kp.schema_operations(SCHEMA), TYPES, FAMILIES)


def main():
    argparse.ArgumentParser(description=__doc__.split("\n", 1)[0]).parse_args()

    operations = kp.schema_operations(SCHEMA)
    check(
        operations == {"/api/events": {"from", "eventType", "family", "page"}, "/api/events/{slug}": None},
        "a GET path maps to its query names, a path without query parameters to None",
    )

    good = "`GET /api/events?eventType=COMEDY&family=hip-hop&from=…&page=0`"
    check(errors_for("docs/knowledge/type-comedy.md", good) == [], "a known path, parameters and values pass")
    check(errors_for("docs/knowledge/x.md", "`/api/events/die-aerzte`") == [], "a path segment matches {slug}")
    check(errors_for("docs/knowledge/x.md", "`/api/events?q=<festival name>`") != [], "an unknown parameter fails")
    check(errors_for("docs/knowledge/x.md", "`/api/events?eventType=PARTY`") != [], "an unknown event type fails")
    check(errors_for("docs/knowledge/x.md", "`/api/events?family=techno`") != [], "an unknown family fails")
    check(errors_for("docs/knowledge/x.md", "`/api/venues`") != [], "an unknown path fails")
    check(
        errors_for("docs/knowledge/x.md", "```text\nGET /api/events?size=1\n```") != [],
        "a query inside a code fence is checked too",
    )
    check(errors_for("docs/knowledge/x.md", "`/api/events?eventType=<TYPE>`") == [], "a placeholder value passes")
    check(errors_for("docs/knowledge/type-quizz.md", "") != [], "a type- file name off the enum fails")

    dated = "## A\n\nA fact.\n\nSources: [x](https://example.de)\nChecked: 2026-12-26\n"
    rules = "## The rules for a post\n\n- Say the language.\n"
    undated = "## B\n\nA fact.\n\nSources: [x](https://example.de)\n"
    check(errors_for("docs/knowledge/x.md", dated + rules) == [], "a dated section and a rules section pass")
    check(errors_for("docs/knowledge/x.md", dated + undated) != [], "a sourced section without a date fails")
    check(
        errors_for("docs/knowledge/x.md", "## C\n\n```text\nSources: quoted\n```\n") == [],
        "a Sources line inside a code fence is not a section's sources",
    )

    note = "## Old\n\nChecked: 2026-01-01\n\n## Fresh\n\nChecked: 2026-12-01\n\n```text\nChecked: 2020-01-01\n```\n"
    check(
        kp.dated_sections("x.md", note)
        == [(kp.datetime.date(2026, 1, 1), "x.md § Old"), (kp.datetime.date(2026, 12, 1), "x.md § Fresh")],
        "dated_sections reads each section's date, and skips a date inside a code fence",
    )

    checked = kp.datetime.date(2026, 12, 26)
    day = kp.datetime.timedelta(days=1)
    many = [(checked, f"n.md § {i:02d}") for i in range(99)]
    check(kp.todays_share(many, checked + 149 * day) == (0, []), "nothing is due before 150 days")
    count, lines = kp.todays_share(many, checked + 151 * day)
    check(count == 99 and len(lines) == 5, "at 151 days, 99 are due and the floor of 5 is today's share")
    count, lines = kp.todays_share(many, checked + 176 * day)
    check(len(lines) == 25, "4 days before the deadline, the share is large enough to clear 99")
    count, lines = kp.todays_share(many, checked + 190 * day)
    check(
        len(lines) == 99 and lines[0].endswith("(overdue)"),
        "past the deadline, every section is today's share and overdue",
    )
    mixed = [(checked, "n.md § old"), (checked + 30 * day, "n.md § new")] + many[:3]
    check(kp.todays_share(mixed, checked + 160 * day)[1][0].startswith("n.md § 00"), "the oldest sections come first")

    print(f"knowledge-parity: {checks} checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())

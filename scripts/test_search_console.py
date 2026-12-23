#!/usr/bin/env python3
"""Asserts how search-console.py sums days into weeks and which detail pages it samples.

Usage:
    python3 scripts/test_search_console.py

A plain script, not pytest: it counts its checks and exits non-zero on the first failed run.
validate-python.yml runs it. Reaches no network and writes nothing.
"""

import argparse
import datetime
import importlib.util
import pathlib
import sys

HERE = pathlib.Path(__file__).resolve().parent
TODAY = datetime.date(2026, 12, 23)


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("search_console", HERE / "search-console.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def day(date, clicks, impressions, position):
    return {"keys": [date], "clicks": clicks, "impressions": impressions, "position": position}


def main():
    argparse.ArgumentParser(description=__doc__.split("\n\n")[0]).parse_args()
    sc = load()
    checks = 0

    weeks = sc.by_week(
        [
            day("2026-12-13", 1, 10, 2.0),
            day("2026-12-14", 1, 30, 4.0),
            day("2026-12-15", 0, 10, 8.0),
            day("2026-12-16", 0, 0, 0),
        ]
    )
    assert [w["week"] for w in weeks] == ["2026-W50", "2026-W51"], weeks
    checks += 1
    assert weeks[1] == {"week": "2026-W51", "days": 3, "clicks": 1, "impressions": 40, "ctr": 0.025, "position": 5.0}, (
        weeks[1]
    )
    checks += 1
    assert sc.by_week([day("2026-12-16", 0, 0, 0)])[0]["position"] is None
    checks += 1

    events = [
        "https://event-junkie.de/de/events/2026-12-22-yesterday",
        "https://event-junkie.de/de/events/2026-12-23-today",
        "https://event-junkie.de/en/events/2027-01-06-in-fourteen-days",
        "https://event-junkie.de/de/events/2027-01-07-too-late",
        "https://event-junkie.de/de/events/2025-05-24-past-exhibition",
    ]
    assert sorted(sc.pick(events, "events", 5, TODAY)) == [events[1], events[2]]
    checks += 1

    venues = [f"https://event-junkie.de/de/venues/v{n}" for n in range(50)]
    first = sc.pick(venues, "venues", 5, TODAY)
    assert len(first) == 5 and first == sc.pick(list(reversed(venues)), "venues", 5, TODAY), first
    checks += 1
    assert first != sc.pick(venues, "venues", 5, TODAY + datetime.timedelta(days=1))
    checks += 1
    assert len(sc.pick(venues[:2], "venues", 5, TODAY)) == 2
    checks += 1

    print(f"test_search_console: {checks} checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())

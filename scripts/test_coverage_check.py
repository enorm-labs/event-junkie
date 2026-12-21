#!/usr/bin/env python3
"""Asserts what coverage-check.py calls covered or missing, which pages it reads, and when a run is due.

Usage:
    python3 scripts/test_coverage_check.py

A plain script, not pytest: it counts its checks and exits non-zero on the first failed run.
validate-python.yml runs it. Reaches no network and writes nothing.
"""

import argparse
import datetime
import importlib.util
import pathlib
import sys
import urllib.error

HERE = pathlib.Path(__file__).resolve().parent
DOCUMENT = "## Blocked\n\n| Name | URL |\n| --- | --- |\n| Insomnia | — |\n"


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("coverage_check", HERE / "coverage-check.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def event(title, at, date, **fields):
    return {"title": title, "eventDate": date, "venue": {"name": at}} | fields


def verdicts(module):
    matcher = module.Matcher(
        [
            event("Roncalli Weihnachtscircus 2026/2027", "Tempodrom", "2026-12-17", endDate="2027-01-03"),
            event("Eine Hommage an Kurt Cobain", "Philharmonie Berlin", "2026-12-21"),
            event("Kaktus Comedy", "interkosmos", "2026-12-24"),
            event("Van Urst live", "Schokoladen", "2026-12-31", artistNames=["Disco"]),
            event("Silvester Party in der Pirschheide", "Pirschheide", "2026-12-31"),
            event("Manowar", "UFO im Velodrom", "2027-02-24"),
            event("Unheilig", "Uber Arena", "2027-01-07"),
        ],
        [{"name": "Tempodrom", "upcomingEventCount": 9}, {"name": "SaliGari Bar", "upcomingEventCount": 0}],
        DOCUMENT,
    )

    def of(*pick):
        return matcher.verdict(*pick)[0]

    return [
        ("a run holds a day after its first", of("2026-12-21", "Roncalli Weihnachtscircus", "Tempodrom"), "HELD"),
        ("a run does not hold a day after its last", of("2027-01-04", "Roncalli", "Tempodrom"), "OTHER DATE"),
        ("a hall's longer name is the same venue", of("2027-02-24", "Manowar", "Velodrom"), "HELD"),
        ("a pick without a venue is held by title", of("-", "Manowar", "-"), "HELD"),
        ("the same words elsewhere need a look", of("2026-12-21", "Hommage an Cobain", "Kammermusiksaal"), "CHECK"),
        ("a whole one-word title elsewhere needs a look", of("2027-01-07", "Unheilig", "Max-Halle"), "CHECK"),
        ("one shared word elsewhere is no match", of("2026-12-31", "Disco", "Wintergarten"), "NO VENUE"),
        ("a year is not a shared word", of("2026-12-31", "Loretta 2026/2027", "Loretta"), "NO VENUE"),
        ("the title on another date", of("2026-12-29", "Kaktus Comedy", "interkosmos"), "OTHER DATE"),
        ("a venue with other events", of("2026-12-21", "Gala", "Tempodrom"), "NOT LISTED"),
        ("a venue with nothing upcoming", of("2026-12-23", "Karaoke", "Saligari"), "NO EVENTS"),
        (
            "an unimported venue names its section",
            matcher.verdict("2026-12-25", "Angel", "Insomnia Club Berlin")[1],
            "recorded under: Blocked",
        ),
        ("accents and case do not matter", module.same_venue("Schaubühne", "SCHAUBUHNE am Lehniner Platz"), True),
        ("a shared filler word is no match", module.same_venue("Club der Visionäre", "Club OST"), False),
    ]


def picks(module):
    def refused(text):
        try:
            module.parse_picks(text)
        except SystemExit:
            return True
        return False

    return [
        (
            "comments and blank lines are skipped",
            module.parse_picks("# note\n\n2026-12-31\tDisco\t\ttip\n"),
            [("2026-12-31", "Disco", "-", "tip")],
        ),
        ("a short row is refused", refused("2026-12-31\tDisco\n"), True),
        ("a German date is refused", refused("31.12.2026\tDisco\t-\ttip\n"), True),
    ]


def reading(module):
    module.READ = {"site": (["https://a.example/"], r"/guide-\w+$", 1)}
    links = '<a href="/guide-new">x</a><a href="/guide-old">y</a><a href="//b.example/guide-z">z</a>'
    markup = f"<nav>Menu</nav><p>Tonight</p>{links}"

    def get(robots):
        def answer(url):
            if url.endswith("/robots.txt"):
                if isinstance(robots, int):
                    raise urllib.error.HTTPError(url, robots, "", None, None)
                return robots
            return markup

        return answer

    def read(robots):
        return module.read_site("site", get(robots), pause=0)

    first = read(404)
    return [
        ("no robots.txt allows the page", first[0][1], "Tonightxyz"),
        (
            "one link is followed, on the same host",
            [r[0] for r in first],
            ["https://a.example/", "https://a.example/guide-new"],
        ),
        ("a server error on robots.txt stops the site", read(503)[0][2], "robots.txt cannot be read"),
        ("a refused page is not read", read("User-agent: *\nDisallow: /\n")[0][1:], (None, "robots.txt forbids it")),
        (
            "a refused follow keeps the first page",
            [bool(r[1]) for r in read("User-agent: *\nDisallow: /guide\n")],
            [True, False],
        ),
        ("no browser-only site is read by script", set(load().READ) & set(module.BROWSER), set()),
    ]


def schedule(module):
    today = datetime.date(2026, 12, 21)
    return [
        ("no report is due", module.due([], today)[:4], "DUE:"),
        ("three days is due", module.due(["coverage-check-2026-12-18.md"], today)[:4], "DUE:"),
        (
            "the newest report counts",
            module.due(["coverage-check-2026-12-01.md", "coverage-check-2026-12-20.md"], today)[:7],
            "not due",
        ),
    ]


def main():
    argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter).parse_args()
    module, failed = load(), 0
    checks = verdicts(module) + picks(module) + reading(module) + schedule(module)
    for name, actual, expected in checks:
        if actual != expected:
            failed += 1
            print(f"FAIL {name}: {actual!r}, expected {expected!r}")
    print(f"{len(checks) - failed} of {len(checks)} checks passed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""Asserts which venues orphan-venues.py lists: none with an event, a source or a place on the manual list (#6754).

Usage:
    python3 scripts/test_orphan_venues.py

A plain script, not pytest: it counts its checks and exits non-zero on the first failed run.
validate-python.yml runs it. Reaches no network and writes nothing.
"""

import argparse
import importlib.util
import io
import pathlib
import sys
import urllib.parse

HERE = pathlib.Path(__file__).resolve().parent


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("orphan_venues", HERE / "orphan-venues.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def venue(id_, slug):
    return {"id": id_, "slug": slug, "name": slug.title(), "createdAt": "2026-01-01T00:00:00Z"}


VENUES = [venue(1, "with-event"), venue(2, "with-source"), venue(3, "manual"), venue(4, "orphan")]
SOURCES = [{"slug": "source", "venueId": 2}]
MANUAL = [{"id": 3, "slug": "manual", "name": "Manual"}]
EVENTS = {1: 3, 2: 0, 3: 0, 4: 0}


def fetch(base, path):
    """The canned admin API."""
    url = urllib.parse.urlsplit(path)
    query = dict(urllib.parse.parse_qsl(url.query))
    if url.path == "/api/admin/venues":
        return {"content": VENUES, "totalElements": len(VENUES)}
    if url.path == "/api/admin/event-sources":
        return {"content": SOURCES, "totalElements": len(SOURCES)}
    if url.path == "/api/admin/venues/manual":
        return MANUAL
    if url.path == "/api/admin/events":
        assert "from" not in query, "the event count must include past events"
        return {"content": [], "totalElements": EVENTS[int(query["venueId"])]}
    raise AssertionError(f"unexpected GET {path}")


def main():
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    module = load()
    listed = [v["slug"] for v in module.candidates("http://x", fetch=fetch)]
    checks = [
        ("a venue with an event is not listed", "with-event" not in listed),
        ("a venue with an event source is not listed", "with-source" not in listed),
        ("a manual venue is not listed", "manual" not in listed),
        ("a venue with none of the three is listed", listed == ["orphan"]),
    ]
    module.urllib.request.urlopen = lambda request, timeout: io.BytesIO(b'{"description": "a\tb"}')
    checks.append(("a raw tab in a description is read", module.call("http://x", "/v") == {"description": "a\tb"}))

    failed = [name for name, ok in checks if not ok]
    for name, ok in checks:
        print(f"{'ok  ' if ok else 'FAIL'} {name}")
    print(f"{len(checks) - len(failed)} of {len(checks)} checks passed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

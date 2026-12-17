#!/usr/bin/env python3
"""List the venues that hold no event, past or future, have no event source and are not manual venues (#6754).

Read-only: it deletes nothing. The operator deletes a listed venue by hand, `DELETE /api/admin/venues/{id}`.

    python3 scripts/orphan-venues.py production

A manual venue (`GET /api/admin/venues/manual`) waits for hand-entered events, so it is never listed, even with no
event. A Christmas-market venue holds its past markets' events, so it is never listed either. One line per candidate:
id, slug, name and `createdAt`.

It reads the importer through the forward `scripts/ej.sh up <env>` starts (18081 staging, 28081 production), or the
local importer on 8081, and refuses a port no `event-junkie-<env>` port-forward holds.

Exit 0 when no venue is listed, 1 when one is, 2 when it could not run.
"""

import argparse
import json
import pathlib
import sys
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from admin_api import ENVS, importer_for, pages  # noqa: E402

EXIT_LISTED = 1
EXIT_CANNOT_RUN = 2


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="List the venues with no event, no event source and not manual. Deletes nothing."
    )
    parser.add_argument(
        "env", choices=ENVS, help="the importer: local on 8081, or a cluster through `scripts/ej.sh up`"
    )
    return parser.parse_args()


def call(base: str, path: str):
    """A GET. `strict=False`, because a venue description can hold a control character a strict parser refuses."""
    request = urllib.request.Request(base + path, headers={"Accept": "application/json"})
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            return json.loads(response.read().decode(), strict=False)
    except (urllib.error.URLError, ConnectionError, TimeoutError) as error:
        raise SystemExit(f"GET {base}{path}: {error}") from error


def event_count(base: str, venue_id: int, fetch=call) -> int:
    """Every event at the venue, past ones too: the listing without `from`."""
    query = urllib.parse.urlencode({"venueId": venue_id, "page": 0, "size": 1})
    return fetch(base, f"/api/admin/events?{query}")["totalElements"]


def candidates(base: str, fetch=call) -> list:
    venues = pages(lambda url: fetch(base, url), "/api/admin/venues?sort=id,asc")
    sourced = {source["venueId"] for source in pages(lambda url: fetch(base, url), "/api/admin/event-sources")}
    manual = {venue["id"] for venue in fetch(base, "/api/admin/venues/manual")}
    return [
        venue
        for venue in venues
        if venue["id"] not in sourced and venue["id"] not in manual and event_count(base, venue["id"], fetch) == 0
    ]


def main() -> int:
    args = parse_args()
    base = importer_for(args.env)
    try:
        listed = candidates(base)
    except SystemExit as failure:
        # A failed GET or a partial listing carries its message, and would otherwise exit 1, the code for "listed".
        print(failure.code, file=sys.stderr)
        return EXIT_CANNOT_RUN
    for venue in listed:
        print(f"{venue['id']}\t{venue['slug']}\t{venue['name']}\t{venue.get('createdAt')}")
    print(
        f"{len(listed)} venue(s) on {args.env} with no event, no source and not manual. Nothing deleted.",
        file=sys.stderr,
    )
    return EXIT_LISTED if listed else 0


if __name__ == "__main__":
    sys.exit(main())

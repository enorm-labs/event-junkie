#!/usr/bin/env python3
"""Asserts that admin-write.py PUTs an event or a venue back with only the one field changed, writes nothing on a dry
run, skips a row that changed, fails on a pin or a lost field it did not mean, finds an artist before it creates one,
resolves a report with the body ResolveRequest takes, and that its field lists equal the Kotlin request classes'.

Usage:
    python3 scripts/test_admin_write.py

A plain script, not pytest: it counts its checks and exits non-zero on the first failure.
validate-python.yml runs it. Reaches no network: the admin API is a fake.
"""

import argparse
import contextlib
import copy
import importlib.util
import io
import pathlib
import re
import sys
from unittest import mock

SCRIPTS = pathlib.Path(__file__).resolve().parent
ROOT = SCRIPTS.parent
sys.path.insert(0, str(SCRIPTS))
spec = importlib.util.spec_from_file_location("admin_write", SCRIPTS / "admin-write.py")
admin_write = importlib.util.module_from_spec(spec)
spec.loader.exec_module(admin_write)
admin_api = admin_write.admin_api

API = "http://localhost:8081/api/admin"

EVENT = {
    "id": 7, "venueId": 3, "title": "Night", "subtitle": None, "description": "Text", "eventType": "PARTY",
    "status": "SCHEDULED", "eventDate": "2027-01-09", "doorsTime": None, "startTime": "23:00", "imageUrl": "https://x/i.jpg",
    "sourceUrl": "https://x/e", "sourceId": "x:1", "ticketUrl": None, "facebookEventUrl": None, "genre": "techno",
    "pricePresale": 12.0, "priceBoxOffice": None, "priceCurrency": "EUR", "priceNote": None,
    "soldOut": False, "free": False,
    "artists": [{"artistId": 11, "name": "A", "slug": "a", "role": "DJ", "billingOrder": 0, "stage": None, "slot": 1}],
    "promoterIds": [5], "endDate": "2027-01-10", "festivalId": 9, "featuredUntil": None, "spokenLanguages": ["de"],
    "extraEventTypes": [], "slug": "night", "pinnedFields": ["title"],
}  # fmt: skip
VENUE = {
    "id": 4, "name": "Club", "slug": "club", "address": "Str. 1", "city": "Berlin", "postalCode": "10245",
    "district": "friedrichshain", "latitude": 52.5, "longitude": 13.4, "websiteUrl": "https://club.de",
    "instagramUrl": None,
    "facebookUrl": None, "imageUrl": "https://x/v.jpg", "imageAttribution": "Foto: X", "imageLicenceId": "CC-BY-4.0",
    "imageSourceUrl": "https://x/src", "description": "Ein Club.", "descriptionLanguage": "de",
    "descriptionAlt": "A club.",
    "descriptionAltLanguage": "en", "venueTypes": ["club"], "capacity": 500, "programmeUrl": None, "reviewedAt": None,
    "closedOn": None, "programmeFamilies": ["electronic"],
}  # fmt: skip


class Fake:
    """The admin API: a GET answers from the rows, a PUT [answer] or the body with [pins]. It records every call."""

    def __init__(self, rows=None, artists=(), answer=None, pins=None):
        self.rows, self.artists, self.answer, self.pins, self.calls = rows or {}, list(artists), answer, pins, []

    def request(self, url, method="GET", body=None, **_):
        self.calls.append((method, url, copy.deepcopy(body)))
        if method == "GET":
            return copy.deepcopy(self.rows[url])
        if method == "POST" and url.endswith("/reports/resolve"):
            return {"resolved": 2, "notified": 1}
        if method == "POST":
            return {"id": 99, "name": body["name"], "slug": "new"}
        if self.answer is not None:
            return self.answer
        return {**body, "pinnedFields": self.pins if self.pins is not None else []}

    def get(self, url):
        self.calls.append(("GET", url, None))
        name = admin_write.urllib.parse.unquote(url.split("name=")[1].split("&")[0]).lower()
        rows = [a for a in self.artists if name in a["name"].lower()]
        return {"content": rows if "page=0" in url else [], "totalElements": len(rows)}

    def writes(self):
        return [c for c in self.calls if c[0] != "GET"]


def run(fake, *argv):
    """admin-write.py with [argv] against [fake]: (exit code, stdout, stderr)."""
    out, err = io.StringIO(), io.StringIO()
    with (
        mock.patch.object(admin_api, "http_request", fake.request),
        mock.patch.object(admin_api, "http_get", fake.get),
        contextlib.redirect_stdout(out),
        contextlib.redirect_stderr(err),
    ):
        code = admin_write.main(list(argv))
    return code, out.getvalue(), err.getvalue()


def constructor_parameters(path: pathlib.Path, cls: str) -> list:
    """The `val` names of data class [cls]'s primary constructor, read from the Kotlin source."""
    text = path.read_text()
    start = text.index(f"data class {cls}(")
    end = re.search(r"^\)", text[start:], re.MULTILINE).start() + start
    return re.findall(r"^\s+(?:override\s+)?val\s+(\w+)\s*:", text[start:end], re.MULTILINE)


def main() -> int:
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    checks = 0

    def check(condition, message):
        nonlocal checks
        if not condition:
            print(f"FAIL: {message}")
            sys.exit(1)
        checks += 1

    kotlin = ROOT / "events-importer/src/main/kotlin/de/norm/events"
    event_fields = constructor_parameters(kotlin / "event/EventRequests.kt", "EventRequest")
    check(
        sorted(event_fields) == sorted(admin_write.EVENT_FIELDS + admin_write.EVENT_KEPT_WHEN_OMITTED),
        "event fields equal EventRequest's",
    )
    venue_fields = constructor_parameters(kotlin / "venue/VenueRequest.kt", "VenueRequest")
    check(sorted(venue_fields) == sorted(admin_write.VENUE_FIELDS), "venue fields equal VenueRequest's")
    entry = constructor_parameters(kotlin / "event/EventRequests.kt", "EventArtistRequest")
    check(sorted(entry) == sorted(admin_write.ARTIST_ENTRY_FIELDS + ("slot",)), "an artist entry sends all but slot")

    event_url = f"{API}/events/7"
    fake = Fake({event_url: EVENT})
    code, out, _ = run(fake, "event", "7", "--set", 'startTime="20:00"')
    check(code == 0 and not fake.writes(), "an event dry run writes nothing")
    check('- "23:00"' in out and '+ "20:00"' in out and "dry run" in out, "the dry run prints the diff")

    fake = Fake({event_url: EVENT}, pins=["title", "startTime"])
    code, out, _ = run(fake, "event", "7", "--set", 'startTime="20:00"', "--apply")
    method, url, body = fake.writes()[0]
    check(code == 0 and method == "PUT" and url == event_url, "--apply PUTs the event")
    check(
        body["startTime"] == "20:00" and body["title"] == "Night", "the body is the stored event with the one field set"
    )
    check(set(body) == set(admin_write.EVENT_FIELDS), "the body holds every always-sent field and nothing else")
    check(
        body["artists"] == [{"artistId": 11, "role": "DJ", "billingOrder": 0, "stage": None}],
        "an act loses its name and keeps its slot",
    )
    check("endDate" not in body and "festivalId" not in body, "a field kept when omitted is left out")
    check("pinned: startTime" in out, "the new pin is reported")

    fake = Fake({event_url: EVENT}, pins=["title"])
    code, out, _ = run(fake, "event", "7", "--set", "endDate=null", "--apply")
    check(code == 0 and fake.writes()[0][2]["endDate"] is None, "--set on a kept field sends it, null to clear")
    check("already held the value" in out, "a PUT that pins nothing says so")

    fake = Fake({event_url: EVENT}, pins=["title", "lineup"])
    code, _, _ = run(
        fake, "event", "7", "--set", 'artists=[{"artistId": 11, "role": "LIVE", "billingOrder": 0}]', "--apply"
    )
    check(code == 0, "a line-up change pins lineup, not artists")

    fake = Fake({event_url: EVENT}, pins=["title", "startTime", "imageUrl"])
    code, _, err = run(fake, "event", "7", "--set", 'startTime="20:00"', "--apply")
    check(code == 4 and "imageUrl" in err and "/pins/<pin>" in err, "an unexpected pin fails and names it")

    fake = Fake({event_url: EVENT})
    code, _, err = run(fake, "event", "7", "--set", 'startTime="20:00"', "--expect", '"21:00"', "--apply")
    check(code == 3 and not fake.writes() and '"23:00"' in err, "--expect skips a changed event")
    code, _, _ = run(
        Fake({event_url: EVENT}, pins=["title", "startTime"]),
        "event",
        "7",
        "--set",
        'startTime="20:00"',
        "--expect",
        '"23:00"',
        "--apply",
    )
    check(code == 0, "--expect equal to the stored value writes")

    code, _, err = run(Fake({event_url: EVENT}), "event", "7", "--set", "startTime=20:00")
    check(code == 2 and "Quote a string" in err, "an unquoted string is a usage error")
    code, _, err = run(Fake({event_url: EVENT}), "event", "7", "--set", 'features=["x"]')
    check(code == 2 and "not a request field of the event" in err, "a field outside the request is refused")
    code, _, err = run(
        Fake({event_url: {k: v for k, v in EVENT.items() if k != "promoterIds"}}),
        "event",
        "7",
        "--set",
        "free=true",
        "--apply",
    )
    check(code == 1 and "promoterIds" in err, "a GET that lacks a field is refused, not sent as null")

    venue_url = f"{API}/venues/4"
    fake = Fake({venue_url: VENUE})
    code, _, _ = run(fake, "venue", "4", "--set", 'reviewedAt="2026-12-27T12:00:00Z"', "--apply")
    body = fake.writes()[0][2]
    check(code == 0 and set(body) == set(admin_write.VENUE_FIELDS), "the venue body is every VenueRequest field")
    check(
        body["imageLicenceId"] == "CC-BY-4.0" and body["reviewedAt"] == "2026-12-27T12:00:00Z",
        "the image is kept, the field set",
    )
    check("programmeFamilies" not in body, "a derived field is left out")
    fake = Fake({venue_url: VENUE}, answer={**VENUE, "imageUrl": None})
    code, _, err = run(fake, "venue", "4", "--set", "capacity=600", "--apply")
    check(code == 4 and "imageUrl" in err, "a lost image fails")
    fake = Fake({venue_url: VENUE}, answer={**VENUE, "description": None})
    code, _, _ = run(fake, "venue", "4", "--set", "description=null", "--apply")
    check(code == 0, "clearing the description on purpose is not a loss")

    artists = [{"id": 1, "name": "Two Dots", "slug": "two-dots"}, {"id": 2, "name": "Two Dots Live", "slug": "tdl"}]
    fake = Fake(artists=artists)
    code, out, _ = run(fake, "artist", "Two Dots", "--apply")
    check(code == 0 and "found 1" in out and not fake.writes(), "an exact match is found, nothing created")
    fake = Fake(artists=artists)
    code, out, _ = run(fake, "artist", "two dots")
    check(code == 0 and "would create" in out and not fake.writes(), "a match in another letter case is not exact")
    fake = Fake(artists=artists)
    code, out, _ = run(fake, "artist", "Amo", "--apply")
    check(
        code == 0 and fake.writes() == [("POST", f"{API}/artists", {"name": "Amo"})] and "created 99" in out,
        "no match creates",
    )
    fake = Fake(artists=artists)
    code, _, err = run(fake, "artist", "Two Dots (FR)", "--apply")
    check(code == 3 and not fake.writes() and "1 two-dots" in err, "an RA tag lists the bare name and creates nothing")
    fake = Fake(artists=artists)
    code, out, _ = run(fake, "artist", "Two Dots (FR)", "--as", "Two Dots", "--apply")
    check(code == 0 and "found 1" in out, "--as finds the chosen spelling")
    fake = Fake(artists=[*artists, {"id": 3, "name": "Two Dots", "slug": "two-dots-2"}])
    code, _, err = run(fake, "artist", "Two Dots", "--apply")
    check(code == 3 and "1, 3" in err, "two exact matches need a choice")

    controller = kotlin / "account/ReportAdminController.kt"
    check(
        sorted(constructor_parameters(controller, "ResolveRequest")) == sorted(admin_write.RESOLVE_FIELDS),
        "resolve fields equal ResolveRequest's",
    )
    limit = re.search(r"const val MAX_REPLY = (\d+)", controller.read_text())
    check(limit and int(limit.group(1)) == admin_write.MAX_REPLY, "the reply limit equals MAX_REPLY")

    resolve_url = f"{API}/reports/resolve"
    fake = Fake({event_url: EVENT})
    code, out, _ = run(fake, "resolve", "7")
    check(code == 0 and not fake.writes() and "dry run" in out, "a resolve dry run writes nothing")
    check("pins title" in out, "an event's pins are printed before the resolve")
    fake = Fake({event_url: EVENT})
    code, out, _ = run(fake, "resolve", "7", "--apply")
    check(
        fake.writes() == [("POST", resolve_url, {"kind": "events", "id": 7, "outcome": "fixed"})],
        "a bare id resolves an event as fixed, with no reply key",
    )
    check("resolved 2, notified 1" in out, "the counts are printed")
    fake = Fake()
    reply = 'Die Seite sagt "ab 20 Uhr".'
    code, _, _ = run(fake, "resolve", "venues/42", "--outcome", "unchanged", "--reply", reply, "--apply")
    check(
        code == 0 and fake.writes()[0][2] == {"kind": "venues", "id": 42, "outcome": "unchanged", "reply": reply},
        "a kind, an outcome and a reply with quotes go into the body as given",
    )
    check(not [c for c in fake.calls if c[0] == "GET"], "a venue resolve reads no event")
    code, _, err = run(Fake(), "resolve", "venues/42", "--reply", "x" * 501, "--apply")
    check(code == 2 and "501" in err, "a reply over the limit is refused before any call")
    code, _, err = run(Fake(), "resolve", "flyers/3")
    check(code == 2 and "not a subject" in err, "an unknown kind is refused")
    code, _, _ = run(Fake(), "resolve", "artists/x")
    check(code == 2, "an id that is not a number is refused")

    print(f"admin-write: {checks} checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())

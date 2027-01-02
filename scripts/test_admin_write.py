#!/usr/bin/env python3
"""Asserts that admin-write.py PATCHes an event, a venue, a promoter or an artist with only the one field changed,
writes nothing on a dry run, skips a row that changed, fails on a pin or a lost field it did not mean, prints the
undo, finds an artist before it creates one, enables or disables a source and reads it back, creates an event only
after its checks and the duplicate check, and resolves a report with the body ResolveRequest takes.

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
import json
import pathlib
import re
import sys
import tempfile
import urllib.error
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
    """The admin API: a GET reads the rows, a PATCH answers [answer] or the patched row, with [pins], or [dry_pins] on
    a dry run. A PATCH that is no dry run and has no [answer] stores the row. A field in [refused] is a 400. It records
    all calls."""

    def __init__(
        self, rows=None, artists=(), answer=None, pins=None, dry_pins=None, refused=(), night=(), create_error=None
    ):
        self.rows, self.artists, self.answer, self.calls = copy.deepcopy(rows or {}), list(artists), answer, []
        self.refused, self.night, self.create_error = set(refused), list(night), create_error
        self.pins, self.dry_pins = pins, dry_pins if dry_pins is not None else pins

    def request(self, url, method="GET", body=None, **_):
        self.calls.append((method, url, copy.deepcopy(body)))
        url, _, query = url.partition("?")
        dry_run = "dryRun=true" in query
        if method == "GET":
            if url not in self.rows:
                raise urllib.error.HTTPError(url, 404, "Not Found", {}, io.BytesIO(b"{}"))
            return copy.deepcopy(self.rows[url])
        if method == "POST" and url.endswith("/events"):
            if self.create_error:
                raise urllib.error.HTTPError(url, 400, "Bad Request", {}, io.BytesIO(self.create_error.encode()))
            return {"id": 501, "slug": "new-night", **body}
        if method == "POST" and url.endswith("/reports/resolve"):
            return {"resolved": 2, "notified": 1}
        if method == "POST":
            return {"id": 99, "name": body["name"], "slug": "new"}
        if self.refused & set(body):
            detail = f"Unknown field '{next(iter(self.refused & set(body)))}'."
            raise urllib.error.HTTPError(
                url, 400, "Bad Request", {}, io.BytesIO(json.dumps({"detail": detail}).encode())
            )
        stale = {f: v for f, v in body.get("expect", {}).items() if self.rows.get(url, {}).get(f) != v}
        if stale:
            field = next(iter(stale))
            stored, expected = json.dumps(self.rows[url][field]), json.dumps(stale[field])
            detail = f"Field '{field}' is {stored} now, not the expected {expected}."
            raise urllib.error.HTTPError(url, 409, "Conflict", {}, io.BytesIO(json.dumps({"detail": detail}).encode()))
        if self.answer is not None:
            return self.answer
        fields = {f: v for f, v in body.items() if f != "expect"}
        pins = self.dry_pins if dry_run else self.pins
        row = {**self.rows.get(url, {}), **fields, "pinnedFields": pins if pins is not None else []}
        if not dry_run:
            self.rows[url] = row
        return row

    def get(self, url):
        """`exactName` keeps the exact name, `name` the names that contain it in any letter case."""
        self.calls.append(("GET", url, None))
        query = admin_write.urllib.parse.parse_qs(admin_write.urllib.parse.urlsplit(url).query)
        if "/events?" in url:
            rows = self.night
        elif "exactName" in query:
            rows = [a for a in self.artists if a["name"] == query["exactName"][0]]
        else:
            rows = [a for a in self.artists if query["name"][0].lower() in a["name"].lower()]
        return {"content": rows if "page=0" in url else [], "totalElements": len(rows)}

    def writes(self):
        """The calls that store: neither a GET nor a dry run."""
        return [c for c in self.calls if c[0] != "GET" and "?dryRun=true" not in c[1]]

    def dry_runs(self):
        return [c for c in self.calls if "?dryRun=true" in c[1]]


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

    event_url = f"{API}/events/7"
    fake = Fake({event_url: EVENT})
    code, out, _ = run(fake, "event", "7", "--set", 'startTime="20:00"')
    check(code == 0 and not fake.writes(), "an event dry run writes nothing")
    check(
        fake.dry_runs() == [("PATCH", f"{event_url}?dryRun=true", {"startTime": "20:00"})],
        "the dry run asks the importer's dryRun",
    )
    check('- "23:00"' in out and '+ "20:00"' in out and "dry run" in out, "the dry run prints the diff")
    fake = Fake({event_url: EVENT}, pins=["title", "startTime", "imageUrl"])
    code, out, _ = run(fake, "event", "7", "--set", 'startTime="20:00"')
    check("pins it adds: imageUrl, startTime" in out, "the dry run shows the pins the importer would add")

    fake = Fake({event_url: EVENT}, pins=["title", "startTime"])
    code, out, _ = run(fake, "event", "7", "--set", 'startTime="20:00"', "--apply")
    check(
        fake.writes() == [("PATCH", event_url, {"startTime": "20:00"})],
        "--apply PATCHes the one field and nothing else",
    )
    check("pinned: startTime" in out, "the new pin is reported")

    fake = Fake({event_url: EVENT}, pins=["title", "eventDate"])
    code, out, _ = run(fake, "event", "7", "--set", "endDate=null", "--apply")
    check(code == 0 and fake.writes()[0][2] == {"endDate": None}, "null clears, sent as null")
    code, out, _ = run(Fake({event_url: EVENT}, pins=["title"]), "event", "7", "--set", 'startTime="23:00"', "--apply")
    check("already held the value" in out, "a PATCH of the stored value says it pinned nothing")
    code, out, _ = run(Fake({event_url: EVENT}, pins=["title"]), "event", "7", "--set", 'title="Day"', "--apply")
    check("already pinned" in out, "a change of a pinned field says so")

    fake = Fake({event_url: EVENT}, pins=["title", "lineup"])
    code, _, _ = run(
        fake, "event", "7", "--set", 'artists=[{"artistId": 11, "role": "LIVE", "billingOrder": 0}]', "--apply"
    )
    check(code == 0, "a line-up change pins lineup, not artists")

    fake = Fake({event_url: EVENT}, pins=["title", "startTime", "imageUrl"], dry_pins=["title", "startTime"])
    code, _, err = run(fake, "event", "7", "--set", 'startTime="20:00"', "--apply")
    check(code == 4 and "imageUrl" in err and "/pins/<pin>" in err, "a pin the dry run did not show fails and names it")
    fake = Fake({event_url: EVENT}, pins=["title", "startTime", "imageUrl"])
    code, _, _ = run(fake, "event", "7", "--set", 'startTime="20:00"', "--apply")
    check(code == 0, "a pin the dry run showed is no surprise")

    fake = Fake({event_url: EVENT})
    code, _, err = run(fake, "event", "7", "--set", 'startTime="20:00"', "--expect", '"21:00"', "--apply")
    check(
        code == 3
        and fake.dry_runs()[0][2] == {"startTime": "20:00", "expect": {"startTime": "21:00"}}
        and not fake.writes()
        and '"23:00"' in err,
        "--expect goes in the PATCH, and the importer's 409 on the dry run skips the changed event",
    )
    fake = Fake({event_url: EVENT}, pins=["title", "startTime"])
    code, _, _ = run(
        fake,
        "event",
        "7",
        "--set",
        'startTime="20:00"',
        "--expect",
        '"23:00"',
        "--apply",
    )
    check(
        code == 0 and fake.writes()[0][2] == {"startTime": "20:00", "expect": {"startTime": "23:00"}},
        "--expect equal to the stored value writes",
    )

    fake = Fake({event_url: EVENT}, pins=["title", "startTime"])
    code, out, _ = run(fake, "event", "7", "--set", 'startTime="20:00"', "--apply")
    check(
        "undo: python3 scripts/admin-write.py event 7 --set 'startTime=\"23:00\"' --expect '\"20:00\"'" in out
        and "keeps the pin" in out,
        "an event write prints its undo, which keeps the pin",
    )

    code, _, err = run(Fake({event_url: EVENT}), "event", "7", "--set", "startTime=20:00")
    check(code == 2 and "Quote a string" in err, "an unquoted string is a usage error")

    venue_url = f"{API}/venues/4"
    fake = Fake({venue_url: VENUE})
    code, _, _ = run(fake, "venue", "4", "--set", 'reviewedAt="2026-12-27T12:00:00Z"', "--apply")
    check(
        code == 0 and fake.writes() == [("PATCH", venue_url, {"reviewedAt": "2026-12-27T12:00:00Z"})],
        "a venue PATCH sends the one field",
    )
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
    check(f"{API}/artists?exactName=Two%20Dots&page=0" in fake.calls[0][1], "the lookup asks for the exact name")
    fake = Fake(artists=artists)
    code, out, _ = run(fake, "artist", "two dots")
    check(code == 0 and 'found 1 "Two Dots"' in out, "a name in another letter case finds the stored spelling")
    check(
        f"{API}/artists?name=two%20dots&page=0" in fake.calls[1][1], "the second lookup asks for the name in any case"
    )
    fake = Fake(artists=[{"id": 537, "name": "Luiselle", "slug": "luiselle"}])
    code, out, _ = run(fake, "artist", "LUISELLE", "--apply")
    check(
        code == 0 and "found 537" in out and not fake.writes(), "an artist stored in another case is not created again"
    )
    fake = Fake(artists=[{"id": 5, "name": "Amo", "slug": "amo"}, {"id": 6, "name": "AMO", "slug": "amo-2"}])
    code, _, err = run(fake, "artist", "amo", "--apply")
    check(
        code == 3 and '5 "Amo"' in err and '6 "AMO"' in err and not fake.writes(),
        "two names in another case need a choice",
    )
    fake = Fake(artists=artists)
    run(fake, "artist", "Two Dots", "--apply")
    check(len(fake.calls) == 1, "an exact match needs no second lookup")
    fake = Fake(artists=artists)
    code, out, _ = run(fake, "artist", "Amo", "--apply")
    check(
        code == 0 and fake.writes() == [("POST", f"{API}/artists", {"name": "Amo"})] and "created 99" in out,
        "no match creates",
    )
    fake = Fake(artists=artists)
    code, _, err = run(fake, "artist", "Two Dots (FR)", "--apply")
    check(code == 3 and not fake.writes() and "1 two-dots" in err, "an RA tag lists the bare name and creates nothing")
    fake = Fake(artists=[{"id": 14995, "name": "Laurix", "slug": "laurix"}])
    code, _, err = run(fake, "artist", "LAURIX (DE)", "--apply")
    check(code == 3 and "14995 laurix" in err, "an RA tag lists the bare name in another letter case")
    fake = Fake(artists=[{"id": 14995, "name": "Laurix", "slug": "laurix"}])
    code, out, _ = run(fake, "artist", "LAURIX (DE)", "--as", "LAURIX", "--apply")
    check(
        code == 0 and "found 14995" in out and not fake.writes(), "--as in another letter case finds the stored artist"
    )
    fake = Fake(artists=artists)
    code, out, _ = run(fake, "artist", "Two Dots (FR)", "--as", "Two Dots", "--apply")
    check(code == 0 and "found 1" in out, "--as finds the chosen spelling")
    fake = Fake(artists=[*artists, {"id": 3, "name": "Two Dots", "slug": "two-dots-2"}])
    code, _, err = run(fake, "artist", "Two Dots", "--apply")
    check(code == 3 and '1 "Two Dots", 3 "Two Dots"' in err, "two exact matches need a choice")

    artist_url = f"{API}/artists/17785"
    stored_artist = {"id": 17785, "name": "Wutu", "slug": "wutu", "instagramUrl": None, "soundcloudUrl": None}
    ig = "https://www.instagram.com/wutu/"
    fake = Fake({artist_url: stored_artist})
    code, out, _ = run(fake, "artist", "17785", "--set", f'instagramUrl="{ig}"', "--expect", "null")
    check(code == 0 and not fake.writes(), "an artist field dry run writes nothing")
    check(
        fake.dry_runs()
        == [("PATCH", f"{artist_url}?dryRun=true", {"instagramUrl": ig, "expect": {"instagramUrl": None}})],
        "the artist dry run asks the importer's dryRun with the expect",
    )
    check(f'+ "{ig}"' in out and "- null" in out and "pins it adds" not in out, "the artist dry run prints the diff")
    fake = Fake({artist_url: stored_artist})
    code, out, _ = run(fake, "artist", "17785", "--set", f'instagramUrl="{ig}"', "--expect", "null", "--apply")
    check(
        code == 0 and fake.writes() == [("PATCH", artist_url, {"instagramUrl": ig, "expect": {"instagramUrl": None}})],
        "--apply PATCHes the artist's one field",
    )
    check(
        f"undo: python3 scripts/admin-write.py artist 17785 --set instagramUrl=null --expect '\"{ig}\"'" in out,
        "an artist write prints its undo",
    )
    fake = Fake({artist_url: {**stored_artist, "instagramUrl": "https://www.instagram.com/other/"}})
    code, _, err = run(fake, "artist", "17785", "--set", f'instagramUrl="{ig}"', "--expect", "null", "--apply")
    check(
        code == 3 and not fake.writes() and "other" in err, "a stale expect on an artist is the importer's 409, a skip"
    )
    fake = Fake({artist_url: stored_artist}, refused=["slug"])
    code, _, err = run(fake, "artist", "17785", "--set", 'slug="x"', "--apply")
    check(
        code == 1 and "400" in err and "Unknown field 'slug'" in err and not fake.writes(), "a refused field is the 400"
    )
    code, _, err = run(Fake(), "artist", "Wutu", "--set", "instagramUrl=null")
    check(code == 2 and "needs an artist id" in err, "--set with a name is a usage error")
    code, _, err = run(Fake(), "artist", "Wutu", "--expect", "null")
    check(code == 2 and "--expect goes with --set" in err, "--expect without --set is a usage error")
    fake = Fake(artists=[{"id": 808, "name": "808", "slug": "808"}])
    code, out, _ = run(fake, "artist", "808", "--as", "808")
    check(code == 0 and "found 808" in out, "a name of digits is found with --as")
    fake = Fake(artists=[])
    code, out, _ = run(fake, "artist", "808")
    check(code == 0 and 'would create "808"' in out, "a name of digits without --set is still a name")

    romero = {"id": 939, "name": "Romero", "slug": "romero"}
    fake = Fake(artists=[romero])
    code, out, _ = run(fake, "artist", "Romero", "--homonym")
    check(
        code == 0 and not fake.writes() and '939 "Romero" romero' in out and 'would create "Romero"' in out,
        "a homonym dry run names the row beside it and writes nothing",
    )
    fake = Fake(artists=[romero, {"id": 940, "name": "Romero", "slug": "romero-2"}])
    code, out, _ = run(fake, "artist", "Romero", "--homonym", "--apply")
    check(
        code == 0 and fake.writes() == [("POST", f"{API}/artists?homonym=true", {"name": "Romero"})],
        "--homonym creates a further row with the flag",
    )
    check("beside 939" in out and "beside 940" in out and "created 99" in out, "it prints every row it sits beside")
    fake = Fake(artists=[romero])
    code, out, _ = run(fake, "artist", "Romero (BO)", "--as", "Romero", "--homonym", "--apply")
    check(code == 0 and fake.writes()[0][2] == {"name": "Romero"}, "--as with --homonym creates the chosen spelling")
    code, _, _ = run(Fake(artists=[romero]), "artist", "Romero (BO)", "--homonym", "--apply")
    check(code == 3, "an RA tag still needs --as with --homonym")

    tagged_url = f"{API}/artists/18142"
    tagged = {"id": 18142, "name": "Romero (BO)", "slug": "romero-bo"}
    fake = Fake({tagged_url: tagged})
    code, out, _ = run(fake, "artist", "18142", "--set", 'name="Romero"', "--homonym", "--apply")
    check(
        code == 0
        and [c[1] for c in fake.dry_runs()] == [f"{tagged_url}?dryRun=true&homonym=true"]
        and fake.writes() == [("PATCH", f"{tagged_url}?homonym=true", {"name": "Romero"})],
        "--set name with --homonym sends the flag on the dry run and the write",
    )
    check("--homonym" not in out, "the undo to a name of its own needs no flag")
    fake = Fake({tagged_url: {**tagged, "name": "Romero", "slug": "romero-2"}})
    _, out, _ = run(fake, "artist", "18142", "--set", 'name="Romero (BO)"', "--apply")
    check(fake.writes()[0][1] == tagged_url and "--homonym --env" in out, "the undo to a shared name carries the flag")
    taken = json.dumps({"detail": "An artist with slug 'romero' already exists. Send homonym=true."}).encode()
    clash = urllib.error.HTTPError(tagged_url, 409, "Conflict", {}, io.BytesIO(taken))
    with mock.patch.object(admin_api, "http_request", side_effect=clash):
        try:
            admin_write.send_patch(tagged_url, {"name": "Romero"})
        except admin_write.Refused as refused:
            check(
                refused.code == 3 and "Pass --homonym." in refused.message and "proposal" not in refused.message,
                "a taken name points at --homonym, not at a changed row",
            )
        else:
            check(False, "a taken name is a skip")

    promoter_url = f"{API}/promoters/812"
    stored_promoter = {"id": 812, "name": "Spoken Collective", "slug": "spoken-collective", "kind": None}
    fake = Fake({promoter_url: stored_promoter})
    code, out, _ = run(fake, "promoter", "812", "--set", 'kind="collective"', "--expect", "null")
    check(
        code == 0
        and not fake.writes()
        and fake.dry_runs()
        == [("PATCH", f"{promoter_url}?dryRun=true", {"kind": "collective", "expect": {"kind": None}})],
        "a promoter dry run asks the importer's dryRun and writes nothing",
    )
    check("- null" in out and '+ "collective"' in out, "the promoter dry run prints the diff")
    fake = Fake({promoter_url: stored_promoter})
    code, out, _ = run(fake, "promoter", "812", "--set", 'kind="collective"', "--expect", "null", "--apply")
    check(
        code == 0 and fake.writes() == [("PATCH", promoter_url, {"kind": "collective", "expect": {"kind": None}})],
        "--apply PATCHes the promoter's one field",
    )
    check(
        "undo: python3 scripts/admin-write.py promoter 812 --set kind=null --expect '\"collective\"'" in out,
        "a promoter write prints its undo",
    )
    fake = Fake({promoter_url: {**stored_promoter, "kind": "label"}})
    code, _, err = run(fake, "promoter", "812", "--set", 'kind="collective"', "--expect", "null", "--apply")
    check(code == 3 and not fake.writes() and '"label"' in err, "a stale expect on a promoter is a skip")
    fake = Fake({promoter_url: stored_promoter}, refused=["name"])
    code, _, err = run(fake, "promoter", "812", "--set", 'name="Renamed"', "--apply")
    check(code == 1 and "400" in err and not fake.writes(), "a promoter rename is the importer's 400")

    source_url = f"{API}/event-sources/badehaus"
    fake = Fake({source_url: {"slug": "badehaus", "enabled": True}})
    code, out, _ = run(fake, "source", "badehaus", "--disable")
    check(
        code == 0 and not fake.writes() and "- true" in out and "+ false" in out,
        "a source dry run reads and writes nothing",
    )
    fake = Fake({source_url: {"slug": "badehaus", "enabled": True}})
    code, out, _ = run(fake, "source", "badehaus", "--disable", "--env", "local", "--apply")
    check(
        code == 0 and fake.writes() == [("PATCH", source_url, {"enabled": False})] and fake.calls[-1][0] == "GET",
        "--disable PATCHes enabled false and reads the source again",
    )
    check(
        "undo: python3 scripts/admin-write.py source badehaus --enable --env local --apply" in out, "the disable's undo"
    )
    fake = Fake({source_url: {"slug": "badehaus", "enabled": False}})
    code, out, _ = run(fake, "source", "badehaus", "--enable", "--apply")
    check(code == 0 and fake.writes()[0][2] == {"enabled": True} and "--disable" in out, "--enable, and its undo")
    fake = Fake({source_url: {"slug": "badehaus", "enabled": True}}, answer={"slug": "badehaus", "enabled": True})
    code, _, err = run(fake, "source", "badehaus", "--disable", "--apply")
    check(code == 4 and "enabled=true" in err, "a source that reads unchanged after the write fails")
    try:
        with contextlib.redirect_stderr(io.StringIO()):
            admin_write.parser().parse_args(["source", "badehaus"])
        check(False, "a source needs --enable or --disable")
    except SystemExit as exit_:
        check(exit_.code == 2, "a source needs --enable or --disable")

    scratch = pathlib.Path(tempfile.mkdtemp())

    def body_file(**fields):
        body = {
            "venueId": 3, "title": "Sameheads presents: Dub Session", "eventDate": "2027-01-09", "startTime": "22:00",
            "sourceId": "manual:sameheads:2027-01-09-dub-session", "eventType": "PARTY",
            "artists": [{"artistId": 11, "role": "DJ", "billingOrder": 0}],
        } | fields  # fmt: skip
        path = scratch / f"body-{len(list(scratch.iterdir()))}.json"
        path.write_text(json.dumps(body))
        return str(path)

    known = {f"{API}/venues/3": {"id": 3}, f"{API}/artists/11": {"id": 11}}
    other_night = {"id": 40, "title": "Techno Tuesday", "startTime": "23:30", "eventDate": "2027-01-09"}
    same_word = {"id": 41, "title": "DUB SESSION w/ Guests", "startTime": "20:00", "eventDate": "2027-01-09"}
    same_start = {"id": 42, "title": "Jazz Jam", "startTime": "22:00:00", "eventDate": "2027-01-09"}

    fake = Fake(known, night=[other_night])
    code, out, _ = run(fake, "event-create", body_file())
    check(code == 0 and not fake.writes() and "no likely duplicate" in out, "a create dry run writes nothing")
    check("40  23:30  Techno Tuesday" in out, "the dry run lists the venue's events that date")
    check(
        any(c[1].startswith(f"{API}/events?venueId=3&date=2027-01-09&page=0") for c in fake.calls),
        "the night is read by venue and date, paged",
    )
    fake = Fake(known, night=[other_night])
    code, out, _ = run(fake, "event-create", body_file(), "--apply")
    check(
        code == 0 and [(c[0], c[1]) for c in fake.writes()] == [("POST", f"{API}/events")],
        "a clean create POSTs the body once",
    )
    check(fake.writes()[0][2]["sourceId"] == "manual:sameheads:2027-01-09-dub-session", "the body goes as written")
    check("created 501 new-night" in out and f"undo: curl -X DELETE {API}/events/501" in out, "id, slug and the undo")

    fake = Fake(known, night=[other_night, same_word])
    code, out, err = run(fake, "event-create", body_file(), "--apply")
    check(code == 3 and not fake.writes() and "41" in err, "a same-date, same-word duplicate is refused")
    check("41  20:00  DUB SESSION w/ Guests  LIKELY DUPLICATE" in out, "the dry run marks the duplicate")
    fake = Fake(known, night=[same_word])
    code, _, _ = run(fake, "event-create", body_file(), "--apply", "--allow-duplicate")
    check(code == 0 and len(fake.writes()) == 1, "--allow-duplicate creates it")
    fake = Fake(known, night=[same_start])
    code, out, _ = run(fake, "event-create", body_file())
    check("42  22:00  Jazz Jam  LIKELY DUPLICATE" in out, "the same start time is a likely duplicate")
    fake = Fake(known, night=[{"id": 43, "title": "Berlin Party Night", "startTime": "18:00"}])
    code, out, _ = run(fake, "event-create", body_file(title="Berlin Live Party"))
    check("no likely duplicate" in out, "common words alone match nothing")

    fake = Fake({f"{API}/artists/11": {"id": 11}})
    code, _, err = run(fake, "event-create", body_file(), "--apply")
    check(code == 2 and "venue 3 does not exist" in err and not fake.writes(), "an unknown venue is refused")
    fake = Fake(known)
    code, _, err = run(fake, "event-create", body_file(artists=[{"artistId": 12}]), "--apply")
    check(code == 2 and "artist 12 does not exist" in err and not fake.writes(), "an unknown artist id is refused")
    fake = Fake(known)
    code, _, err = run(fake, "event-create", body_file(eventDate="9.1.2027", startTime="22 Uhr", sourceId=""))
    check(
        code == 2 and "eventDate" in err and "startTime" in err and "sourceId" in err,
        "every problem in the body is listed",
    )
    detail = '{"detail":"Field \'priceCurrency\' must not be null."}'
    fake = Fake(known, create_error=detail)
    code, _, err = run(fake, "event-create", body_file(priceCurrency=None), "--apply")
    check(code == 1 and "400" in err and "priceCurrency" in err, "the importer's 400 is printed as it comes")
    (scratch / "broken.json").write_text("{")
    code, _, err = run(Fake(), "event-create", str(scratch / "broken.json"))
    check(code == 2 and "broken.json" in err, "a file that is not JSON is a usage error")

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

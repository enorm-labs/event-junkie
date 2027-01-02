#!/usr/bin/env python3
"""Asserts that lineup-apply.py refuses a bad plan before it sends anything, writes nothing on a dry run, runs only the
chosen steps, creates an act or a promoter once, stops at the first refusal and names the steps it did not write, and
compares the stored rows with the plan.

Usage:
    python3 scripts/test_lineup_apply.py

A plain script, not pytest: it counts its checks and exits non-zero on a failure.
validate-python.yml runs it. Reaches no network: the admin API is a fake.
"""

import argparse
import contextlib
import copy
import importlib.util
import io
import json
import pathlib
import sys
import tempfile
import urllib.error
import urllib.parse
from unittest import mock

SCRIPTS = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("lineup_apply", SCRIPTS / "lineup-apply.py")
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)

API = "http://importer/api/admin"


def act(artist_id, order=0, role="DJ", stage=None):
    return {
        "artistId": artist_id, "role": role, "billingOrder": order, "stage": stage, "slot": None, "slotJoin": None,
        "setStart": None, "setEnd": None,
    }  # fmt: skip


def http_error(url, code, detail):
    return urllib.error.HTTPError(url, code, "", {}, io.BytesIO(json.dumps({"detail": detail}).encode()))


class Importer:
    """The admin API with its rows in memory. A field in [refused] is a 400. It records each call that is no GET."""

    def __init__(self, refused=()):
        self.events = {
            7: {
                "id": 7,
                "startTime": None,
                "endTime": None,
                "promoterIds": [5],
                "pinnedFields": [],
                "artists": [act(1)],
            }
        }
        self.artists = {1: {"id": 1, "name": "Rafon", "slug": "rafon", "instagramUrl": None, "soundcloudUrl": None}}
        self.promoters = {5: {"id": 5, "name": "House", "instagramUrl": None}}
        self.refused, self.calls = set(refused), []

    def writes(self):
        return [(method, path) for method, path, query in self.calls if "dryRun=true" not in query]

    def request(self, url, method="GET", body=None, **_):
        parts = urllib.parse.urlsplit(url)
        path, query = parts.path.removeprefix("/api/admin/"), parts.query
        table, _, rest = path.partition("/")
        rows = getattr(self, table)
        if method != "GET":
            self.calls.append((method, path, query))
        if method == "GET" and not rest:
            wanted = (urllib.parse.parse_qs(query).get("exactName") or urllib.parse.parse_qs(query)["name"])[0]
            found = [r for r in rows.values() if wanted.casefold() in r["name"].casefold()]
            return {"content": copy.deepcopy(found), "totalElements": len(found)}
        if method == "POST":
            new = max(rows) + 100
            rows[new] = {"id": new, "slug": f"s{new}", "instagramUrl": None, "soundcloudUrl": None, **body}
            return copy.deepcopy(rows[new])
        row = rows[int(rest.split("/")[0])]
        if method == "PUT":
            self.put_times(row, body["slots"])
            return {}
        if method == "PATCH":
            row = self.patched(url, row, body)
            if "dryRun=true" not in query:
                rows[row["id"]] = row
        return copy.deepcopy(row)

    def patched(self, url, row, body):
        row, expected = copy.deepcopy(row), body.get("expect") or {}
        for field, value in body.items():
            if field == "expect":
                continue
            if field in self.refused:
                raise http_error(url, 400, f"{field} refused")
            if field in expected and expected[field] != row[field]:
                raise http_error(url, 409, f"{field} is {row[field]}")
            row[field] = [{**act(0), **a} for a in value] if field == "artists" else value
            pin = {"artists": "lineup", "promoterIds": "promoters"}.get(field, field)
            if "pinnedFields" in row:
                row["pinnedFields"] = sorted({*row["pinnedFields"], pin})
        return row

    @staticmethod
    def put_times(row, slots):
        for entry in row["artists"]:
            slot = next((s for s in slots if s["artistId"] == entry["artistId"]), None)
            # Berlin is UTC+1 in January, so 23:00 is 22:00Z.
            entry["setStart"] = f"2027-01-09T{int(slot['start'][:2]) - 1:02d}{slot['start'][2:]}:00Z" if slot else None


def run(steps, *flags, importer=None, event=7):
    """main() on a plan against the fake: (exit code, output, the importer)."""
    importer, out = importer or Importer(), io.StringIO()
    with tempfile.TemporaryDirectory() as folder:
        plan = pathlib.Path(folder) / "plan.json"
        plan.write_text(json.dumps({"event": event, "steps": steps}))
        with (
            mock.patch.object(m.admin_api, "http_request", importer.request),
            mock.patch.object(m.admin_api, "http_get", importer.request),
            mock.patch.object(m.admin_api, "importer_for", lambda env: "http://importer"),
            contextlib.redirect_stdout(out),
            contextlib.redirect_stderr(out),
        ):
            code = m.main([str(plan), *flags])
    return code, out.getvalue(), importer


NEW_ACT = {"n": 1, "artists": [{"name": "Ethereal Logic"}]}
LINEUP = {
    "n": 2, "expect": [1],
    "lineup": [
        {"artist": 1, "role": "DJ", "stage": "Up"}, {"artist": "Ethereal Logic", "role": "LIVE", "stage": "Low"},
    ],
}  # fmt: skip
TIMES = {"n": 3, "timetable": [{"artist": "Ethereal Logic", "start": "23:00", "end": None}]}
START = {"n": 4, "fields": {"startTime": "22:00"}, "expect": {"startTime": None}}
PROMOTER = {"n": 5, "promoter": {"name": "Slow Life", "kind": "party", "instagramUrl": "https://www.instagram.com/s/"}}
LINKS = {"n": 6, "links": [{"artist": 1, "field": "soundcloudUrl", "value": "https://soundcloud.com/rafon"}]}
ALL = [NEW_ACT, LINEUP, TIMES, START, PROMOTER, LINKS]


def main():
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    checks, failures = 0, []

    def expect(label, got, want):
        nonlocal checks
        checks += 1
        if got != want:
            failures.append(f"{label}: got {got!r}, want {want!r}")

    code, out, importer = run(ALL)
    expect("a dry run exits 0 and writes nothing", (code, importer.writes()), (0, []))
    expect("a dry run says so", "nothing written" in out, True)

    code, out, importer = run(ALL, "--apply")
    event = importer.events[7]
    expect("the whole plan is written", code, 0)
    expect("the start time goes first and the timetable after the lineup", importer.writes(), [
        ("PATCH", "events/7"), ("POST", "artists"), ("PATCH", "events/7"), ("PUT", "events/7/timetable"),
        ("POST", "promoters"), ("PATCH", "events/7"), ("PATCH", "artists/1"),
    ])  # fmt: skip
    rows = [(a["artistId"], a["role"], a["billingOrder"], a["stage"]) for a in event["artists"]]
    expect("the lineup holds the created act", rows, [(1, "DJ", 0, "Up"), (101, "LIVE", 1, "Low")])
    expect("the new promoter is credited beside the stored one", event["promoterIds"], [5, 105])
    expect("the rows read back as planned", "Read back: as planned" in out, True)

    importer.calls.clear()
    code, out, importer = run([NEW_ACT, LINEUP, START, PROMOTER, LINKS], "--apply", importer=importer)
    expect("a second run writes nothing again", (code, importer.writes()), (0, []))

    code, _, importer = run(ALL, "--only", "4,6", "--apply")
    expect("--only runs the approved steps", (code, importer.writes()), (
        0, [("PATCH", "events/7"), ("PATCH", "artists/1")],
    ))  # fmt: skip
    code, out, importer = run(ALL, "--only", "2", "--apply")
    expect("a lineup without its new act's step is refused", (code, importer.calls), (2, []))
    expect("the refusal names the act", "'Ethereal Logic'" in out, True)

    code, out, importer = run(ALL, "--apply", importer=Importer(refused=["artists"]))
    expect("a refusal stops the run", (code, importer.writes()), (1, [("PATCH", "events/7"), ("POST", "artists")]))
    expect("the refusal names what was written", "Written: 4, 1." in out, True)
    expect("the refusal names what was not written", "Not written: 3, 5, 6." in out, True)

    changed = Importer()
    changed.events[7]["artists"] = [act(1), act(9, 1)]
    code, out, _ = run([NEW_ACT, LINEUP], "--apply", importer=changed)
    expect("a lineup that changed since is refused", (code, len(changed.events[7]["artists"])), (1, 2))
    expect("the refusal says so", "changed since the proposal" in out, True)

    linked = Importer()
    linked.artists[1]["soundcloudUrl"] = "https://soundcloud.com/other"
    code, _, _ = run([LINKS], "--apply", importer=linked)
    expect("a stored link is kept", (code, linked.artists[1]["soundcloudUrl"]), (1, "https://soundcloud.com/other"))

    other = {"n": 1, "artists": [{"name": "Rafon", "beside": [1]}]}
    code, _, importer = run([other], "--apply")
    expect("beside creates a second act of the name", (code, len(importer.artists)), (0, 2))
    expect("with --homonym", importer.calls[0], ("POST", "artists", "homonym=true"))
    code, _, importer = run([other], "--apply", importer=importer)
    expect("and a second run creates no third", (code, len(importer.artists)), (0, 2))

    known = Importer()
    known.promoters[6] = {"id": 6, "name": "slow life", "instagramUrl": "https://www.instagram.com/s"}
    code, _, _ = run([PROMOTER], "--apply", importer=known)
    expect("a stored promoter is credited, not created", (code, known.events[7]["promoterIds"]), (0, [5, 6]))
    known = Importer()
    known.promoters[6] = {"id": 6, "name": "Slow Life", "instagramUrl": "https://www.instagram.com/namesake/"}
    code, _, _ = run([PROMOTER], "--apply", importer=known)
    expect("a promoter with another account is refused", (code, known.events[7]["promoterIds"]), (1, [5]))

    off = {"n": 1, "timetable": [{"artist": 9, "start": "23:00", "end": None}]}
    code, _, importer = run([off], "--apply")
    expect("a set of an act off the lineup is refused", (code, importer.writes()), (1, []))
    wrong = {"n": 1, "timetable": [{"artist": 1, "start": "23:00", "end": "02:00"}]}
    code, out, _ = run([wrong], "--apply")
    expect("a row that reads back different fails the run", (code, "different" in out), (1, True))

    for label, steps in (
        ("two kinds in a step", [{**START, **LINKS}]),
        ("a number used twice", [START, {**LINKS, "n": 4}]),
        ("a field without its stored value", [{"n": 1, "fields": {"endTime": "06:00"}}]),
        ("a lineup without expect", [{"n": 1, "lineup": [{"artist": 1, "role": "DJ"}]}]),
        ("an unknown role", [{"n": 1, "expect": [1], "lineup": [{"artist": 1, "role": "VJ"}]}]),
        ("an act twice", [{"n": 1, "expect": [1], "lineup": [{"artist": 1, "role": "DJ"}] * 2}]),
        ("a promoter without a kind", [{"n": 1, "promoter": {"name": "X"}}]),
        ("a name no step creates", [TIMES]),
        ("no steps", []),
    ):
        code, _, importer = run(steps, "--apply")
        expect(f"{label} is refused before anything is sent", (code, importer.calls), (2, []))
    expect("an unknown --only is refused", run(ALL, "--only", "9")[0], 2)
    expect("--only takes numbers", run(ALL, "--only", "a")[0], 2)

    expect("a summer set reads as Berlin time", m.clock("2026-09-26T21:00:00Z"), "23:00")
    expect("06:00 equals 06:00:00", (m.same("06:00", "06:00:00"), m.same("06:00", None)), (True, False))

    for failure in failures:
        print(f"FAIL {failure}")
    print(f"{checks - len(failures)}/{checks} checks passed")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())

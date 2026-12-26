#!/usr/bin/env python3
"""Review the AMBIGUOUS MusicBrainz matches of artists who play soon, and apply the ones a person chose.

    python3 scripts/musicbrainz-review.py collect production     # temp/musicbrainz-review-production-<date>.tsv
    python3 scripts/musicbrainz-review.py collect staging --days 30
    python3 scripts/musicbrainz-review.py collect production --source api   # ask musicbrainz.org, not the mirror
    python3 scripts/musicbrainz-review.py apply production temp/musicbrainz-review-production-<date>.tsv
    python3 scripts/musicbrainz-review.py apply production <tsv> --apply   # writes

`collect` is read-only. It reads the events of the next `--days` from the BFF and every artist from
the admin API, keeps the AMBIGUOUS ones the billing names, and asks MusicBrainz for the candidates
whose name, sort name or alias equals ours, by the rule of musicbrainz-match.py. `--source` says who
answers, as there: the local mirror when it is fresh, else the API at one request a second. The TSV
has an empty `decision` and `mbid` column per artist; the JSON beside it holds the same rows
unflattened, for a reader that judges them. A name whose lookup still fails after the matcher's
retries keeps its row, with no candidates and `lookup failed: <cause>` in the `candidates` column
(`lookup_failed` in the JSON), and `apply` never writes that row. The AMBIGUOUS rows visitors
wait for come first, with their count in a `watchers` column, a watched row the window does not bill
too, with no events (#5214). An importer without the watched list leaves every count at 0. `collect`
refuses, before any request, to write over a TSV with a non-empty `decision`, unless given `--force`.

`apply` reads the rows marked `PROPOSE` with an `mbid`, and is a dry run unless given `--apply`.
Both read each artist's match first and skip a row no longer AMBIGUOUS, because someone settled it
since the file was written; a skip does not fail the run. For each other row, `--apply` sends one
`PUT /api/admin/artists/{id}/musicbrainz-id` with the lowercase MBID, which stores it as the EXACT
match and changes no other field. The read only decides the skip: nothing from it goes into the write.
A row the importer refuses (404 for an unknown id, 400 for an MBID that is not a UUID) fails the run.

Both talk to the forwards `scripts/ej.sh up <env>` starts, and `apply` refuses to write unless a
`kubectl --context event-junkie-<env>` port-forward holds the importer port.

Exit 0 on success, 1 when `collect` saw a failed lookup or `apply` a failed write, 2 when it could not run.
"""

import argparse
import csv
import datetime
import importlib.util
import json
import pathlib
import sys
import urllib.error

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from admin_api import PORTS, forward_refusal, http_request, pages  # noqa: E402

REPO = pathlib.Path(__file__).resolve().parent.parent
BFF_PORTS = {"staging": 18080, "production": 28080}
EXIT_FAILED = 1
EXIT_CANNOT_RUN = 2
COLUMNS = ["decision", "artist_id", "slug", "name", "watchers", "mbid", "candidates", "events"]
LOOKUP_FAILED = "lookup failed: "


def parse_args(argv=None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Review AMBIGUOUS MusicBrainz matches, then apply the chosen ones.")
    sub = parser.add_subparsers(dest="command", required=True)
    collect = sub.add_parser("collect", help="write the review file; read-only")
    collect.add_argument("env", choices=sorted(PORTS))
    collect.add_argument("--days", type=int, default=14, help="how far ahead the billing is read (default 14)")
    collect.add_argument("--out", type=pathlib.Path, help="the TSV path; the JSON goes beside it")
    collect.add_argument("--force", action="store_true", help="write over a TSV that holds a decision")
    collect.add_argument(
        "--source", choices=("auto", "local", "api"), default="auto", help="who answers (default: auto)"
    )
    apply = sub.add_parser("apply", help="store the PROPOSE rows' MBIDs; dry run without --apply")
    apply.add_argument("env", choices=sorted(PORTS))
    apply.add_argument("tsv", type=pathlib.Path)
    apply.add_argument("--apply", action="store_true", help="write; without it nothing is written")
    return parser.parse_args(argv)


def matcher():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("musicbrainz_match", REPO / "scripts" / "musicbrainz-match.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def http(method: str, url: str, body=None):
    return http_request(url, method, body, timeout=60)


def billed_ambiguous(events: list, artists: list) -> list:
    """AMBIGUOUS artists the billing names, each with its events. Matched on the name, as the BFF gives no slug."""
    by_name = {}
    for event in events:
        for name in event.get("artistNames") or []:
            by_name.setdefault(name.casefold(), []).append(event)
    rows = []
    for artist in artists:
        if artist["musicbrainzMatch"] != "AMBIGUOUS" or artist["name"].casefold() not in by_name:
            continue
        rows.append(
            {
                "artist_id": artist["id"],
                "slug": artist["slug"],
                "name": artist["name"],
                "events": [
                    {
                        "slug": e["slug"],
                        "date": e["eventDate"],
                        "type": e.get("eventType"),
                        "venue": (e.get("venue") or {}).get("name"),
                        "title": e.get("title"),
                        "billing": e.get("artistNames"),
                        "genres": [g.get("name") if isinstance(g, dict) else g for g in e.get("genreTags") or []],
                    }
                    for e in by_name[artist["name"].casefold()]
                ],
            }
        )
    return sorted(rows, key=lambda r: (min(e["date"] for e in r["events"]), r["slug"]))


def with_watched(rows: list, watched: list) -> list:
    """Each row with how many visitors wait for an act of its name (#5214), and the watched rows the window does not
    bill, with no events. The most watched first; the order is otherwise kept, so the billing stays by date."""
    counts = {w["id"]: w["watchers"] for w in watched}
    listed = {r["artist_id"] for r in rows}
    unbilled = [
        {"artist_id": w["id"], "slug": w["slug"], "name": w["name"], "events": []}
        for w in watched
        if w["id"] not in listed
    ]
    counted = [{**r, "watchers": counts.get(r["artist_id"], 0)} for r in rows + unbilled]
    return sorted(counted, key=lambda r: -r["watchers"])


def watched_artists(get, importer: str) -> list:
    """The AMBIGUOUS artists visitors wait for, or none from an importer that predates the endpoint."""
    try:
        return get(f"{importer}/api/admin/artists/watched")
    except urllib.error.HTTPError as error:
        if error.code != 404:
            raise
        print("no /api/admin/artists/watched on this importer; the watchers column stays 0", file=sys.stderr)
        return []


def candidates(mb, name: str) -> list:
    wanted = mb.fold(name)
    return [
        {
            "mbid": c["id"],
            "name": c.get("name"),
            "type": c.get("type"),
            "country": c.get("country"),
            "area": (c.get("area") or {}).get("name"),
            "disambiguation": c.get("disambiguation"),
            "begin": (c.get("life-span") or {}).get("begin"),
            "ended": (c.get("life-span") or {}).get("ended"),
            "tags": [t["name"] for t in sorted(c.get("tags", []), key=lambda t: -t.get("count", 0))][:6],
        }
        for c in mb.search(name)
        if any(mb.fold(n) == wanted for n in mb.names_of(c) if n)
    ]


def ask_musicbrainz(mb, rows: list) -> int:
    """Sets each row's candidates; returns how many lookups failed. A failed row is marked, and the run goes on."""
    failed = 0
    for row in rows:
        try:
            row["candidates"] = candidates(mb, row["name"])
        except (urllib.error.URLError, OSError) as error:
            failed += 1
            cause = f"HTTP {error.code}" if isinstance(error, urllib.error.HTTPError) else str(error)
            row["candidates"], row["lookup_failed"] = [], cause
            print(f"skipped {row['name']}: {cause}", file=sys.stderr)
    return failed


def flat_candidates(row: dict) -> str:
    if "lookup_failed" in row:
        return LOOKUP_FAILED + row["lookup_failed"]
    return " ;; ".join(flat_candidate(c) for c in row["candidates"])


def flat_candidate(c: dict) -> str:
    parts = [c["mbid"], c.get("type"), c.get("country") or c.get("area"), c.get("disambiguation"), c.get("begin")]
    return " · ".join(str(p) for p in parts if p) + (f" [{', '.join(c['tags'])}]" if c.get("tags") else "")


def flat_event(e: dict) -> str:
    return f"{e['date']} {e['venue']}: {e['title']}"


def judged_rows(tsv: pathlib.Path) -> int:
    """How many rows of [tsv] carry a decision; 0 when there is no such file."""
    if not tsv.is_file():
        return 0
    with tsv.open(newline="") as f:
        return sum(1 for r in csv.DictReader(f, delimiter="\t") if (r.get("decision") or "").strip())


def collect(args) -> int:
    importer, bff = f"http://localhost:{PORTS[args.env]}", f"http://localhost:{BFF_PORTS[args.env]}"
    today = datetime.date.today()
    out = args.out or REPO / "temp" / f"musicbrainz-review-{args.env}-{today}.tsv"
    if not args.force and (judged := judged_rows(out)):
        print(
            f"musicbrainz-review: {out} holds {judged} judged rows — pass --out <path> for a new file, or --force",
            file=sys.stderr,
        )
        return EXIT_CANNOT_RUN
    get = lambda url: http("GET", url)  # noqa: E731
    try:
        events = pages(get, f"{bff}/api/events?from={today}&to={today + datetime.timedelta(days=args.days)}")
        artists = pages(get, f"{importer}/api/admin/artists")
        watched = watched_artists(get, importer)
    except (urllib.error.URLError, OSError) as error:
        print(f"musicbrainz-review: the {args.env} forwards do not answer ({error}) — run scripts/ej.sh up {args.env}")
        return EXIT_CANNOT_RUN

    rows = with_watched(billed_ambiguous(events, artists), watched)
    waiting = sum(1 for r in rows if r["watchers"])
    print(f"{len(events)} events in {args.days} days, {len(rows)} AMBIGUOUS artists, {waiting} watched")
    mb = matcher()
    print(f"asking MusicBrainz ({mb.use_source(args.source)})")
    failed = ask_musicbrainz(mb, rows)

    out.parent.mkdir(parents=True, exist_ok=True)
    with out.open("w", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=COLUMNS, delimiter="\t")
        writer.writeheader()
        for row in rows:
            writer.writerow(
                {
                    "decision": "",
                    "artist_id": row["artist_id"],
                    "slug": row["slug"],
                    "name": row["name"],
                    "watchers": row["watchers"],
                    "mbid": "",
                    "candidates": flat_candidates(row),
                    "events": " ;; ".join(flat_event(e) for e in row["events"]),
                }
            )
    out.with_suffix(".json").write_text(json.dumps(rows, indent=1, ensure_ascii=False))
    print(f"wrote {out} and {out.with_suffix('.json').name}")
    if failed:
        print(f"{failed} of {len(rows)} lookups failed; run collect again to fill their rows", file=sys.stderr)
        return EXIT_FAILED
    return 0


def proposals(tsv: pathlib.Path) -> list:
    with tsv.open(newline="") as f:
        return [
            (int(r["artist_id"]), r["mbid"].strip())
            for r in csv.DictReader(f, delimiter="\t")
            if r["decision"].strip().upper() == "PROPOSE"
            and r["mbid"].strip()
            and not r["candidates"].startswith(LOOKUP_FAILED)
        ]


def apply_rows(rows: list, get, put, write: bool) -> int:
    """Stores each (artist id, MBID) still AMBIGUOUS; returns how many rows failed. A skipped row is no failure."""
    bad = skipped = 0
    for artist_id, mbid in rows:
        mbid = mbid.lower()
        try:
            current = get(artist_id)
            match = current["musicbrainzMatch"]
            if match != "AMBIGUOUS":
                skipped += 1
                print(f"skipped {artist_id}: no longer AMBIGUOUS ({match})")
                continue
            if not write:
                print(f"{artist_id} {current['name']}: would store {mbid}")
                continue
            after = put(artist_id, {"musicbrainzId": mbid})
        except urllib.error.HTTPError as error:
            bad += 1
            print(f"{artist_id}: NOT stored {mbid}, the importer answered {error.code}")
            continue
        stored = after.get("musicbrainzMatch") == "EXACT" and after.get("musicbrainzId") == mbid
        if not stored:
            bad += 1
        state = "stored" if stored else f"NOT stored ({after.get('musicbrainzMatch')})"
        print(f"{artist_id} {after['name']}: {state} {mbid}")
    print(f"{len(rows)} rows: {skipped} skipped, {bad} failed")
    return bad


def apply(args) -> int:
    if args.apply and (refusal := forward_refusal(args.env)):
        print(f"musicbrainz-review: {refusal}", file=sys.stderr)
        return EXIT_CANNOT_RUN
    rows = proposals(args.tsv)
    print(f"{len(rows)} PROPOSE rows in {args.tsv}" + ("" if args.apply else " — dry run, nothing is written"))
    base = f"http://localhost:{PORTS[args.env]}/api/admin/artists/"
    try:
        bad = apply_rows(
            rows,
            lambda i: http("GET", f"{base}{i}"),
            lambda i, b: http("PUT", f"{base}{i}/musicbrainz-id", b),
            args.apply,
        )
    except (urllib.error.URLError, OSError) as error:
        print(f"musicbrainz-review: the importer on {PORTS[args.env]} does not answer ({error})")
        return EXIT_CANNOT_RUN
    return EXIT_FAILED if bad else 0


def main() -> int:
    args = parse_args()
    return collect(args) if args.command == "collect" else apply(args)


if __name__ == "__main__":
    sys.exit(main())

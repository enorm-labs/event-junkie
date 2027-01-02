#!/usr/bin/env python3
"""One hand fix through the admin API: an event, a venue, an artist, a source or the reports on one subject.

    python3 scripts/admin-write.py event 20469 --set startTime='"20:00"' --env production   # a dry run: the diff
    python3 scripts/admin-write.py event 20469 --set startTime='"20:00"' --expect '"21:00"' --apply   # writes
    python3 scripts/admin-write.py venue 42 --set reviewedAt='"2026-12-27T12:00:00Z"' --apply
    python3 scripts/admin-write.py artist 'Two Dots (FR)'            # found, or a dry-run create
    python3 scripts/admin-write.py artist 'Two Dots (FR)' --as 'Two Dots' --apply
    python3 scripts/admin-write.py artist 'Romero' --homonym --apply   # a second act of a stored name
    python3 scripts/admin-write.py artist 17785 --set instagramUrl='"https://www.instagram.com/wutu/"' --expect null
    python3 scripts/admin-write.py promoter 812 --set kind='"collective"' --expect null
    python3 scripts/admin-write.py source badehaus --disable --env production --apply
    python3 scripts/admin-write.py event-create temp/sameheads-0109.json --env production     # the duplicate check
    python3 scripts/admin-write.py resolve 20469 --env production --apply                 # an event's reports, fixed
    python3 scripts/admin-write.py resolve venues/42 --outcome unchanged --reply 'The venue lists it so.' --apply

`event`, `venue` and `artist <id> --set` read the row, then send the PATCH of the one field (#7507) with
`?dryRun=true` (#7511): the importer runs the write, answers, and rolls it back. The diff shows that answer, and for
an event the pins the write adds. The rest of the row stays as stored. `--expect` goes in the PATCH as `expect`, and
the importer refuses a stale value with a 409 inside the write (#7508), on the dry run too. `--set` takes JSON: a
string is quoted, `null` clears, and `--expect null` guards an empty field. A field the PATCH does not take
is the importer's 400, which names the fields it accepts.

With `--apply` the dry run comes first, then the write. A pin the write adds that the dry run did not show fails the
run and names it, for the operator to remove with `DELETE /api/admin/events/<id>/pins/<pin>`. A PATCH that adds no pin
says whether the event already held the value or the field was already pinned.
After a venue PATCH, an image or a description the response lost fails the run. Each write prints the command that
undoes it: the stored value back, with the written one as `--expect`. An event's undo keeps the pin the write added.

`artist` with a number and `--set` is the field write: `PATCH /api/admin/artists/<id>` takes the link fields, `name`,
`description`, `musicbrainzId` and the image fields. Without `--set` the argument is a name to find or create. A
name made only of digits, such as `808`, is found or created with `--as 808`.

`promoter <id> --set` is the same field write through `PATCH /api/admin/promoters/<id>` (#7765): the website and
Instagram links, the descriptions, the image fields and `kind`. Not the name: a rename changes the slug, so it stays a
migration, and the importer answers a 400.

`source <slug> --enable` or `--disable` sends `PATCH /api/admin/event-sources/<slug>` with `enabled`. That PATCH has
no dry run, so the dry run reads the source and prints the change. `--apply` writes it and reads the source again. A
forced import goes through `scripts/force-import.py`, which waits for the import and reports whether it refreshed.

`artist` reads `GET /artists?exactName=` (#7510) and keeps the rows of exactly that name. A cluster without #7510
ignores the parameter and lists every artist, which the filter still gets right, only slower. With none it reads
`GET /artists?name=` and keeps the rows whose name differs only in letter case, `Laurix` for `LAURIX`: one is found
under its stored spelling, more than one needs a choice. With none of those either it creates the artist. A name
that ends in a Resident Advisor tag, `Two Dots (FR)`, also lists the rows under the bare name and creates nothing
until `--as` names the spelling to find or create: which one is a judgement for the caller (`/admin-review` Step 8).

`artist <name> --homonym` creates a second act under a name another artist holds (#8000), and prints the rows it sits
beside. The importer gives it the first free numbered slug, `romero-2`. With `--set name=` the flag allows a rename to
such a name. The import still bills the bare name on the first act.

`event-create` takes the `POST /api/admin/events` body (`EventRequest`) from a file. It checks the body first: the
`venueId` and each `artists[].artistId` exist, `title` and `sourceId` are there, `eventDate` is `YYYY-MM-DD`,
`startTime` and `doorsTime` are `HH:mm`. Every problem is listed, and none is sent. The dry run is the duplicate
check: it lists the venue's events on that date, every page, with id, start time and title. A row whose title
shares a word with the new one, or that starts at the same time, is a likely duplicate. `--apply` refuses one unless
given `--allow-duplicate`. It prints the new event's id and slug, and the `DELETE` that undoes it. The importer's 400
is printed as it comes.

`resolve` closes the "Report a problem" reports on one subject: a bare id is an event, `artists/<id>`, `promoters/<id>`
and `venues/<id>` the others. Every reporter on the subject reads `--reply`, so the operator sees it first. For an event
it prints the stored pins first: a pin keeps an import's fix out of the row (ADR-042). It prints the `resolved` and
`notified` counts; a 0 means someone resolved the subject in the admin app first.

Every verb is a dry run unless given `--apply`. Exit codes: 0 done, 1 a refused request, 2 a usage error or another
cluster's forward on the port or a body the importer would refuse, 3 skipped (`--expect` differs, the artist needs a
choice, or a likely duplicate), 4 an unexpected pin, a lost field or a source that did not change after the write.
"""

import argparse
import datetime
import json
import pathlib
import re
import shlex
import sys
import unicodedata
import urllib.error
import urllib.parse

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import admin_api  # noqa: E402

VENUE_KEPT_AFTER_WRITE = ("imageUrl", "description", "descriptionAlt")

# The fields of ResolveRequest and MAX_REPLY in ReportAdminController.kt; test_admin_write.py checks both.
RESOLVE_FIELDS = ("kind", "id", "outcome", "reply")
REPORT_KINDS = ("events", "artists", "promoters", "venues")
OUTCOMES = ("fixed", "unchanged")
MAX_REPLY = 500

RA_TAG = re.compile(r"\s\((?:[A-Z]{2}|\d+)\)$")

# `--expect null` guards an empty field, so a missing `--expect` cannot be None.
NO_EXPECT = object()
# Words that two unrelated nights at one venue share; a title made of them alone matches nothing.
COMMON_WORDS = {
    "and", "und", "the", "der", "die", "das", "mit", "with", "feat", "pres", "presents", "night", "nacht",
    "party", "live", "berlin", "club", "special", "guest", "guests",
}  # fmt: skip
CLOCK = re.compile(r"^([01]\d|2[0-3]):[0-5]\d$")

EXIT_REFUSED, EXIT_USAGE, EXIT_SKIPPED, EXIT_AFTER_WRITE = 1, 2, 3, 4


class Refused(SystemExit):
    """A precondition or a check after the write failed. Carries the exit code; the message is printed."""

    def __init__(self, code: int, message: str):
        super().__init__(code)
        self.message = message


def parse_set(value: str) -> tuple[str, object]:
    field, sep, raw = value.partition("=")
    if not sep or not field:
        raise Refused(EXIT_USAGE, f"--set takes <field>=<json>, got {value!r}")
    try:
        return field, json.loads(raw)
    except json.JSONDecodeError:
        raise Refused(EXIT_USAGE, f"--set {field}: {raw!r} is not JSON. Quote a string: {field}='\"{raw}\"'") from None


def parse_expect(raw: str | None):
    """`--expect` as JSON, or NO_EXPECT when it was not given."""
    if raw is None:
        return NO_EXPECT
    try:
        return json.loads(raw)
    except json.JSONDecodeError:
        raise Refused(EXIT_USAGE, f"--expect: {raw!r} is not JSON. Quote a string: '\"{raw}\"'") from None


def show(value) -> str:
    return json.dumps(value, ensure_ascii=False)


def send_patch(url: str, body: dict) -> dict:
    """A PATCH; the importer's 409 for a stale `expect` (#7508) or a taken artist name is a skip."""
    try:
        return admin_api.http_request(url, "PATCH", body)
    except urllib.error.HTTPError as error:
        if error.code != 409:
            raise
        detail = json.loads(error.read().decode(errors="replace") or "{}").get("detail", "")
        hint = "Pass --homonym." if "homonym=true" in detail else "Changed since the proposal?"
        raise Refused(EXIT_SKIPPED, f"skipped: {detail} {hint}") from error


def undo(kind: str, row_id, field: str, stored: dict, answer: dict, env: str) -> str:
    """The command that puts [field] back to its [stored] value, guarded by the value the write left."""
    words = ["python3", "scripts/admin-write.py", kind, str(row_id), "--set", f"{field}={show(stored.get(field))}"]
    words += ["--expect", show(answer.get(field))]
    # The name of a numbered slug can be another artist's too, so taking it back needs the flag.
    if kind == "artist" and field == "name" and re.search(r"-\d+$", stored.get("slug") or ""):
        words.append("--homonym")
    words += ["--env", env, "--apply"]
    return "undo: " + " ".join(shlex.quote(w) for w in words)


def new_pins(stored: dict, answer: dict) -> list:
    return sorted(set(answer.get("pinnedFields") or []) - set(stored.get("pinnedFields") or []))


def write_row(kind: str, api: str, row_id: int, field: str, value, expect, apply: bool, homonym: bool = False):
    """The GET, the importer's dry run (#7511) and the PATCH `event` and `venue` share.

    (stored, preview, answer), the answer None on a dry run.
    """
    url = f"{api}/{kind}s/{row_id}"
    stored = admin_api.http_request(url)
    body = {field: value} if expect is NO_EXPECT else {field: value, "expect": {field: expect}}
    preview = send_patch(f"{url}?dryRun=true{'&homonym=true' if homonym else ''}", body)
    print(f"{kind} {row_id}: {field}")
    print(f"  - {show(stored.get(field))}")
    print(f"  + {show(preview.get(field))}")
    if kind == "event":
        print(f"  pins it adds: {', '.join(new_pins(stored, preview)) or 'none'}")
    if not apply:
        print("dry run: nothing written. Add --apply to write.")
        return stored, preview, None
    return stored, preview, send_patch(f"{url}{'?homonym=true' if homonym else ''}", body)


def event(api: str, args) -> None:
    field, value = parse_set(args.set)
    expect = parse_expect(args.expect)
    stored, preview, answer = write_row("event", api, args.id, field, value, expect, args.apply)
    if answer is None:
        return
    unexpected = sorted(set(new_pins(stored, answer)) - set(new_pins(stored, preview)))
    if unexpected:
        raise Refused(
            EXIT_AFTER_WRITE,
            f"written, but it also pinned {', '.join(unexpected)}, which the dry run did not show. "
            f"Remove each with DELETE /api/admin/events/{args.id}/pins/<pin> unless it was meant.",
        )
    pinned = new_pins(stored, answer)
    if pinned:
        print(f"written, pinned: {', '.join(pinned)}.")
    else:
        held = "the event already held the value" if stored.get(field) == answer.get(field) else "already pinned"
        print(f"written, no new pin: {held}.")
    print(undo("event", args.id, field, stored, answer, args.env))
    if pinned:
        print(
            f"  The undo keeps the pin. Remove it with DELETE /api/admin/events/{args.id}/pins/<pin> to let imports in."
        )


def venue(api: str, args) -> None:
    field, value = parse_set(args.set)
    stored, _, answer = write_row("venue", api, args.id, field, value, parse_expect(args.expect), args.apply)
    if answer is None:
        return
    lost = [f for f in VENUE_KEPT_AFTER_WRITE if f != field and stored.get(f) and not answer.get(f)]
    if lost:
        raise Refused(
            EXIT_AFTER_WRITE, f"written, but the venue lost {', '.join(lost)}. Restore it from the dry run's GET."
        )
    print("written.")
    print(undo("venue", args.id, field, stored, answer, args.env))


def promoter(api: str, args) -> None:
    field, value = parse_set(args.set)
    stored, _, answer = write_row("promoter", api, args.id, field, value, parse_expect(args.expect), args.apply)
    if answer is None:
        return
    print("written.")
    print(undo("promoter", args.id, field, stored, answer, args.env))


def artist_field(api: str, args) -> None:
    if not args.name.isdigit():
        raise Refused(
            EXIT_USAGE, f"--set needs an artist id, got {args.name!r}. Find the id with: artist {show(args.name)}"
        )
    if args.chosen is not None:
        raise Refused(EXIT_USAGE, "--as names an artist to find or create, not one to change: leave it out with --set")
    field, value = parse_set(args.set)
    artist_id = int(args.name)
    stored, _, answer = write_row(
        "artist", api, artist_id, field, value, parse_expect(args.expect), args.apply, args.homonym
    )
    if answer is None:
        return
    print("written.")
    print(undo("artist", artist_id, field, stored, answer, args.env))


def source(api: str, args) -> None:
    url = f"{api}/event-sources/{urllib.parse.quote(args.slug)}"
    stored = admin_api.http_request(url)
    wanted = args.enabled
    print(f"source {args.slug}: enabled")
    print(f"  - {show(stored.get('enabled'))}")
    print(f"  + {show(wanted)}")
    if not args.apply:
        print("dry run: nothing written. Add --apply to write.")
        return
    admin_api.http_request(url, "PATCH", {"enabled": wanted})
    read_back = admin_api.http_request(url)
    if read_back.get("enabled") != wanted:
        raise Refused(EXIT_AFTER_WRITE, f"written, but the source reads enabled={show(read_back.get('enabled'))}.")
    print("written.")
    flag = "--disable" if wanted else "--enable"
    print(f"undo: python3 scripts/admin-write.py source {shlex.quote(args.slug)} {flag} --env {args.env} --apply")


def exact(api: str, name: str) -> list:
    """The rows named [name], else the rows whose name differs only in letter case (#7547).

    The slug ignores case, so creating `LAURIX` beside a stored `Laurix` is the importer's 409.
    """
    url = f"{api}/artists?exactName={urllib.parse.quote(name)}"
    rows = [a for a in admin_api.pages(admin_api.http_get, url) if a.get("name") == name]
    if rows:
        return rows
    folded = name.casefold()
    url = f"{api}/artists?name={urllib.parse.quote(name)}"
    return [a for a in admin_api.pages(admin_api.http_get, url) if (a.get("name") or "").casefold() == folded]


def artist(api: str, args) -> None:
    if args.set is not None:
        artist_field(api, args)
        return
    if args.expect is not None:
        raise Refused(EXIT_USAGE, "--expect goes with --set")
    name = args.chosen or args.name
    found = exact(api, name)
    if len(found) > 1 and not args.homonym:
        listed = ", ".join(f"{a['id']} {show(a['name'])}" for a in found)
        raise Refused(EXIT_SKIPPED, f"skipped: {len(found)} artists match {name!r} ({listed}). Pick one by id.")
    if found and not args.homonym:
        print(f"found {found[0]['id']} {show(found[0]['name'])} {found[0].get('slug', '')}".rstrip())
        return
    if args.chosen is None and RA_TAG.search(name):
        bare = RA_TAG.sub("", name)
        rows = exact(api, bare)
        under = ", ".join(f"{a['id']} {a.get('slug', '')}".rstrip() for a in rows) or "none"
        raise Refused(
            EXIT_SKIPPED,
            f"skipped: {name!r} ends in a Resident Advisor tag. Under {bare!r}: {under}. "
            f"Pass --as with the name to find or create: --as {show(bare)} or --as {show(name)}.",
        )
    for row in found:
        print(f"beside {row['id']} {show(row['name'])} {row.get('slug', '')}".rstrip())
    if not args.apply:
        print(f"dry run: would create {show(name)}. Add --apply to write.")
        return
    query = "?homonym=true" if args.homonym else ""
    created = admin_api.http_request(f"{api}/artists{query}", "POST", {"name": name})
    print(f"created {created['id']} {show(created['name'])} {created.get('slug', '')}".rstrip())


def title_words(title: str) -> set:
    """The words of [title] that can tell two nights apart: folded, three letters or more, not in COMMON_WORDS."""
    text = unicodedata.normalize("NFKD", (title or "").casefold())
    text = "".join(c for c in text if not unicodedata.combining(c))
    return {w for w in re.findall(r"[a-z0-9]+", text) if len(w) >= 3 and w not in COMMON_WORDS}


def exists(url: str) -> bool:
    try:
        admin_api.http_request(url)
    except urllib.error.HTTPError as error:
        if error.code == 404:
            return False
        raise
    return True


def body_problems(api: str, body: dict) -> list:
    """What the importer would refuse in [body], or a reference to a row that does not exist."""
    problems = []
    for field in ("title", "sourceId"):
        if not isinstance(body.get(field), str) or not body[field].strip():
            problems.append(f"{field} is missing or blank")
    try:
        datetime.date.fromisoformat(str(body.get("eventDate")))
        if not re.fullmatch(r"\d{4}-\d{2}-\d{2}", str(body.get("eventDate"))):
            raise ValueError
    except ValueError:
        problems.append(f"eventDate {show(body.get('eventDate'))} is not a date, YYYY-MM-DD")
    for field in ("startTime", "doorsTime"):
        if body.get(field) is not None and not CLOCK.match(str(body[field])):
            problems.append(f"{field} {show(body[field])} is not HH:mm")
    venue_id = body.get("venueId")
    if not isinstance(venue_id, int) or isinstance(venue_id, bool):
        problems.append(f"venueId {show(venue_id)} is not an id")
    elif not exists(f"{api}/venues/{venue_id}"):
        problems.append(f"venue {venue_id} does not exist")
    for act in body.get("artists") or []:
        artist_id = act.get("artistId") if isinstance(act, dict) else None
        if not isinstance(artist_id, int) or isinstance(artist_id, bool):
            problems.append(f"artists entry {show(act)} has no artistId")
        elif not exists(f"{api}/artists/{artist_id}"):
            problems.append(f"artist {artist_id} does not exist")
    return problems


def likely_duplicates(body: dict, rows: list) -> list:
    """The rows on the night's date that share a title word with [body], or its start time."""
    words, start = title_words(body["title"]), body.get("startTime")
    return [
        row
        for row in rows
        if words & title_words(row.get("title")) or (start is not None and (row.get("startTime") or "")[:5] == start)
    ]


def event_create(api: str, args) -> None:
    try:
        body = json.loads(pathlib.Path(args.file).read_text())
    except (OSError, json.JSONDecodeError) as error:
        raise Refused(EXIT_USAGE, f"{args.file}: {error}") from None
    if not isinstance(body, dict):
        raise Refused(EXIT_USAGE, f"{args.file}: the body is a JSON object, the POST /api/admin/events body")
    problems = body_problems(api, body)
    if problems:
        raise Refused(EXIT_USAGE, "not sent:\n" + "\n".join(f"  {p}" for p in problems))
    url = f"{api}/events?venueId={body['venueId']}&date={body['eventDate']}"
    rows = sorted(admin_api.pages(admin_api.http_get, url), key=lambda r: r.get("startTime") or "")
    duplicates = likely_duplicates(body, rows)
    print(f"venue {body['venueId']} on {body['eventDate']}: {len(rows)} events")
    for row in rows:
        mark = "  LIKELY DUPLICATE" if row in duplicates else ""
        print(f"  {row['id']}  {(row.get('startTime') or '--:--')[:5]}  {row.get('title')}{mark}")
    print(f"new: {body.get('startTime') or '--:--'}  {body['title']}")
    if not args.apply:
        verdict = f"{len(duplicates)} likely duplicate(s)" if duplicates else "no likely duplicate"
        print(f"dry run: {verdict}, nothing written. Add --apply to write.")
        return
    if duplicates and not args.allow_duplicate:
        ids = ", ".join(str(r["id"]) for r in duplicates)
        raise Refused(EXIT_SKIPPED, f"skipped: likely a duplicate of {ids}. Add --allow-duplicate if it is not.")
    created = admin_api.http_request(f"{api}/events", "POST", body)
    print(f"created {created['id']} {created.get('slug', '')}".rstrip())
    print(f"undo: curl -X DELETE {api}/events/{created['id']}")


def parse_subject(subject: str) -> tuple[str, int]:
    kind, sep, raw = subject.rpartition("/")
    kind = kind if sep else "events"
    if kind not in REPORT_KINDS or not raw.isdigit():
        raise Refused(
            EXIT_USAGE, f"{subject!r} is not a subject: <id> for an event, or <kind>/<id> with a kind of {REPORT_KINDS}"
        )
    return kind, int(raw)


def resolve(api: str, args) -> None:
    kind, subject_id = parse_subject(args.subject)
    reply = (args.reply or "").strip()
    if len(reply) > MAX_REPLY:
        raise Refused(EXIT_USAGE, f"--reply has {len(reply)} characters; the importer takes at most {MAX_REPLY}")
    if kind == "events":
        pins = admin_api.http_request(f"{api}/events/{subject_id}").get("pinnedFields") or []
        if pins:
            print(f"event {subject_id} pins {', '.join(pins)}: an import keeps them. Check the fix reached the row.")
    body = {"kind": kind, "id": subject_id, "outcome": args.outcome} | ({"reply": reply} if reply else {})
    print(f"resolve {show(body)}")
    if not args.apply:
        print("dry run: nothing written. Add --apply to write.")
        return
    answer = admin_api.http_request(f"{api}/reports/resolve", "POST", body)
    print(f"resolved {answer.get('resolved')}, notified {answer.get('notified')}")


def parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(
        description=__doc__.split("\n", 1)[0], formatter_class=argparse.RawDescriptionHelpFormatter
    )
    p.epilog = __doc__.split("\n", 2)[2]
    verbs = p.add_subparsers(dest="verb", required=True)
    for verb, kind in (("event", "event"), ("venue", "venue"), ("promoter", "promoter")):
        v = verbs.add_parser(verb, help=f"PATCH one field of one {kind}")
        v.add_argument("id", type=int)
        v.add_argument("--set", required=True, metavar="FIELD=JSON", help="the field and its new value, as JSON")
        v.add_argument("--expect", metavar="JSON", help="skip unless the stored value equals this, as JSON")
    a = verbs.add_parser(
        "artist", help="find an artist by its exact name, else create it; or, with an id and --set, PATCH one field"
    )
    a.add_argument("name", help="a name to find or create, or an artist id with --set")
    a.add_argument(
        "--as",
        dest="chosen",
        metavar="NAME",
        help="the spelling to find or create: for a name with an RA tag, or a name of digits only",
    )
    a.add_argument("--set", metavar="FIELD=JSON", help="with an artist id: the field and its new value, as JSON")
    a.add_argument("--expect", metavar="JSON", help="with --set: skip unless the stored value equals this, as JSON")
    a.add_argument(
        "--homonym",
        action="store_true",
        help="another act holds the name: create a second row, or with --set name= rename to it",
    )
    s = verbs.add_parser("source", help="enable or disable one event source")
    s.add_argument("slug", help="the source's slug, from GET /api/admin/event-sources")
    switch = s.add_mutually_exclusive_group(required=True)
    switch.add_argument("--enable", dest="enabled", action="store_true", default=None, help="enable the source")
    switch.add_argument("--disable", dest="enabled", action="store_false", help="disable the source")
    c = verbs.add_parser("event-create", help="create an event by hand, after a duplicate check")
    c.add_argument("file", help="a JSON file with the POST /api/admin/events body")
    c.add_argument("--allow-duplicate", action="store_true", help="create it even beside a likely duplicate")
    r = verbs.add_parser("resolve", help="resolve the reports on one event, act, promoter or venue")
    r.add_argument("subject", help="<id> for an event, or artists/<id>, promoters/<id>, venues/<id>")
    r.add_argument("--outcome", choices=OUTCOMES, default="fixed", help="fixed (default), or unchanged")
    r.add_argument("--reply", metavar="TEXT", help=f"an answer every reporter reads, at most {MAX_REPLY} characters")
    for v in verbs.choices.values():
        admin_api.add_env_argument(v)
        v.add_argument("--apply", action="store_true", help="write; without it, a dry run")
    return p


def main(argv=None) -> int:
    args = parser().parse_args(argv)
    api = f"{admin_api.importer_for(args.env)}/api/admin"
    try:
        verbs = {
            "event": event, "venue": venue, "promoter": promoter, "artist": artist, "source": source,
            "event-create": event_create, "resolve": resolve,
        }  # fmt: skip
        verbs[args.verb](api, args)
    except Refused as refused:
        print(refused.message, file=sys.stderr)
        return refused.code
    except urllib.error.HTTPError as error:
        print(f"{error.code} from {error.url}: {error.read().decode(errors='replace')[:500]}", file=sys.stderr)
        return EXIT_REFUSED
    return 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""One hand fix through the admin API: an event or a venue changed, an artist found or created, or a report resolved.

    python3 scripts/admin-write.py event 20469 --set startTime='"20:00"' --env production   # a dry run: the diff
    python3 scripts/admin-write.py event 20469 --set startTime='"20:00"' --expect '"21:00"' --apply   # writes
    python3 scripts/admin-write.py venue 42 --set reviewedAt='"2026-12-27T12:00:00Z"' --apply
    python3 scripts/admin-write.py artist 'Two Dots (FR)'            # found, or a dry-run create
    python3 scripts/admin-write.py artist 'Two Dots (FR)' --as 'Two Dots' --apply
    python3 scripts/admin-write.py resolve 20469 --env production --apply                 # an event's reports, fixed
    python3 scripts/admin-write.py resolve venues/42 --outcome unchanged --reply 'The venue lists it so.' --apply

`event` and `venue` read the row, project it to the request fields, set the one field and PUT it back. The PUT
replaces the whole row (ADR-042), so a field the body left out would be cleared: the projection is the one
`toEventRequest` and `toVenueRequest` in events-admin/src/api/ build. An event keeps each act's `slot`, and the
fields an update keeps when the body leaves them out (`EVENT_KEPT_WHEN_OMITTED`) are sent only when `--set` names one.
`--set` takes JSON: a string is quoted, `null` clears.

After an event PUT, a pin other than the one for the field set fails the run and names it, for the operator to
remove with `DELETE /api/admin/events/<id>/pins/<pin>`. A PUT that adds no pin says the event already held the value.
After a venue PUT, an image or a description the response lost fails the run.

`artist` reads every page of `GET /artists?name=` and takes the exact name. With none it creates the artist. A name
that ends in a Resident Advisor tag, `Two Dots (FR)`, also lists the rows under the bare name and creates nothing
until `--as` names the spelling to find or create: which one is a judgement for the caller (`/admin-review` Step 8).

`resolve` closes the "Report a problem" reports on one subject: a bare id is an event, `artists/<id>`, `promoters/<id>`
and `venues/<id>` the others. Every reporter on the subject reads `--reply`, so the operator sees it first. For an event
it prints the stored pins first: a pin keeps an import's fix out of the row (ADR-042). It prints the `resolved` and
`notified` counts; a 0 means someone resolved the subject in the admin app first.

Every verb is a dry run unless given `--apply`. Exit codes: 0 done, 1 a refused request, 2 a usage error or another
cluster's forward on the port, 3 skipped (`--expect` differs, or the artist needs a choice), 4 an unexpected pin or a
lost field after the write.
"""

import argparse
import json
import pathlib
import re
import sys
import urllib.error
import urllib.parse

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import admin_api  # noqa: E402

# The constructor parameters of EventRequest (EventRequests.kt) and VenueRequest; test_admin_write.py checks both.
EVENT_FIELDS = (
    "venueId", "title", "subtitle", "description", "eventType", "status", "eventDate", "doorsTime", "startTime",
    "imageUrl", "sourceUrl", "sourceId", "ticketUrl", "facebookEventUrl", "genre", "pricePresale", "priceBoxOffice",
    "priceCurrency", "priceNote", "soldOut", "free", "artists", "promoterIds",
)  # fmt: skip
EVENT_KEPT_WHEN_OMITTED = (
    "featuredUntil", "festivalId", "relocatedTo", "relocatedOn", "endDate", "spokenLanguages", "extraEventTypes",
)  # fmt: skip
VENUE_FIELDS = (
    "name", "address", "city", "postalCode", "district", "latitude", "longitude", "websiteUrl", "instagramUrl",
    "facebookUrl", "imageUrl", "imageAttribution", "imageLicenceId", "imageSourceUrl", "description",
    "descriptionLanguage", "descriptionAlt", "descriptionAltLanguage", "venueTypes", "capacity", "programmeUrl",
    "reviewedAt", "closedOn",
)  # fmt: skip
ARTIST_ENTRY_FIELDS = ("artistId", "role", "billingOrder", "stage")
VENUE_KEPT_AFTER_WRITE = ("imageUrl", "description", "descriptionAlt")

# The pins a change of a request field adds, after PinnedField.kt: a field is its own pin unless named here.
PINS_OF = {
    "artists": {"lineup"},
    "promoterIds": {"promoters"},
    "genre": {"genre", "genres"},
    "endDate": {"eventDate"},
    "relocatedTo": {"status"},
    "relocatedOn": {"status"},
    "featuredUntil": set(),
    "festivalId": set(),
}

# The fields of ResolveRequest and MAX_REPLY in ReportAdminController.kt; test_admin_write.py checks both.
RESOLVE_FIELDS = ("kind", "id", "outcome", "reply")
REPORT_KINDS = ("events", "artists", "promoters", "venues")
OUTCOMES = ("fixed", "unchanged")
MAX_REPLY = 500

RA_TAG = re.compile(r"\s\((?:[A-Z]{2}|\d+)\)$")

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


def parse_json(name: str, raw: str | None):
    if raw is None:
        return None
    try:
        return json.loads(raw)
    except json.JSONDecodeError:
        raise Refused(EXIT_USAGE, f"{name}: {raw!r} is not JSON. Quote a string: '\"{raw}\"'") from None


def project(row: dict, fields: tuple, kind: str) -> dict:
    """[row]'s request fields. A field the GET lacks is refused, because sending it as null would clear it."""
    missing = [f for f in fields if f not in row]
    if missing:
        raise Refused(
            EXIT_REFUSED, f"The {kind} GET has no {', '.join(missing)}. Refusing to PUT a body that would clear them."
        )
    body = {f: row[f] for f in fields}
    if "artists" in body:
        body["artists"] = [{k: a.get(k) for k in ARTIST_ENTRY_FIELDS} for a in row["artists"]]
    return body


def show(value) -> str:
    return json.dumps(value, ensure_ascii=False)


def check_expect(row: dict, field: str, expect) -> None:
    if expect is not None and row.get(field) != expect:
        raise Refused(
            EXIT_SKIPPED,
            f"skipped: {field} is {show(row.get(field))}, not the expected {show(expect)}. Changed since the proposal?",
        )


def write_row(
    kind: str, api: str, row_id: int, field: str, value, expect, apply: bool, fields: tuple, kept: tuple = ()
):
    """The GET, projection, diff and PUT `event` and `venue` share. (stored, answer), the answer None on a dry run."""
    if field not in fields and field not in kept:
        raise Refused(EXIT_USAGE, f"{field} is not a request field of the {kind}. One of: {', '.join(fields + kept)}")
    url = f"{api}/{kind}s/{row_id}"
    stored = admin_api.http_request(url)
    check_expect(stored, field, expect)
    body = project(stored, fields, kind)
    body[field] = value
    print(f"{kind} {row_id}: {field}")
    print(f"  - {show(stored.get(field))}")
    print(f"  + {show(value)}")
    if not apply:
        print("dry run: nothing written. Add --apply to write.")
        return stored, None
    return stored, admin_api.http_request(url, "PUT", body)


def event(api: str, args) -> None:
    field, value = parse_set(args.set)
    stored, answer = write_row(
        "event",
        api,
        args.id,
        field,
        value,
        parse_json("--expect", args.expect),
        args.apply,
        EVENT_FIELDS,
        EVENT_KEPT_WHEN_OMITTED,
    )
    if answer is None:
        return
    before, after = set(stored.get("pinnedFields") or []), set(answer.get("pinnedFields") or [])
    allowed = PINS_OF.get(field, {field})
    unexpected = sorted((after - before) - allowed)
    if unexpected:
        raise Refused(
            EXIT_AFTER_WRITE,
            f"written, but it also pinned {', '.join(unexpected)}. "
            f"Remove each with DELETE /api/admin/events/{args.id}/pins/<pin> unless it was meant.",
        )
    if allowed and not (after - before):
        held = "already pinned" if allowed & before else "the event already held the value"
        print(f"written, no new pin: {held}.")
    else:
        print(f"written, pinned: {', '.join(sorted(after - before)) or 'nothing'}.")


def venue(api: str, args) -> None:
    field, value = parse_set(args.set)
    stored, answer = write_row(
        "venue", api, args.id, field, value, parse_json("--expect", args.expect), args.apply, VENUE_FIELDS
    )
    if answer is None:
        return
    lost = [f for f in VENUE_KEPT_AFTER_WRITE if f != field and stored.get(f) and not answer.get(f)]
    if lost:
        raise Refused(
            EXIT_AFTER_WRITE, f"written, but the venue lost {', '.join(lost)}. Restore it from the dry run's GET."
        )
    print("written.")


def exact(api: str, name: str) -> list:
    url = f"{api}/artists?name={urllib.parse.quote(name)}"
    return [a for a in admin_api.pages(admin_api.http_get, url) if a.get("name") == name]


def artist(api: str, args) -> None:
    name = args.chosen or args.name
    found = exact(api, name)
    if len(found) > 1:
        ids = ", ".join(str(a["id"]) for a in found)
        raise Refused(EXIT_SKIPPED, f"skipped: {len(found)} artists are named {name!r} ({ids}). Pick one by id.")
    if found:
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
    if not args.apply:
        print(f"dry run: would create {show(name)}. Add --apply to write.")
        return
    created = admin_api.http_request(f"{api}/artists", "POST", {"name": name})
    print(f"created {created['id']} {show(created['name'])} {created.get('slug', '')}".rstrip())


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
    for verb, kind in (("event", "event"), ("venue", "venue")):
        v = verbs.add_parser(verb, help=f"PUT one {kind} back with one field changed")
        v.add_argument("id", type=int)
        v.add_argument("--set", required=True, metavar="FIELD=JSON", help="the field and its new value, as JSON")
        v.add_argument("--expect", metavar="JSON", help="skip unless the stored value equals this, as JSON")
    a = verbs.add_parser("artist", help="find an artist by its exact name, else create it")
    a.add_argument("name")
    a.add_argument(
        "--as", dest="chosen", metavar="NAME", help="the spelling to find or create, for a name with an RA tag"
    )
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
        {"event": event, "venue": venue, "artist": artist, "resolve": resolve}[args.verb](api, args)
    except Refused as refused:
        print(refused.message, file=sys.stderr)
        return refused.code
    except urllib.error.HTTPError as error:
        print(f"{error.code} from {error.url}: {error.read().decode(errors='replace')[:500]}", file=sys.stderr)
        return EXIT_REFUSED
    return 0


if __name__ == "__main__":
    sys.exit(main())

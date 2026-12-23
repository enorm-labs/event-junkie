#!/usr/bin/env python3
"""The accounts @eventjunkie.berlin follows next, 10 a day: the operator presses Follow in the app (#7083).

    python3 scripts/instagram-follow.py refresh                # the queue, over `scripts/ej.sh up production`
    python3 scripts/instagram-follow.py next                   # the next 10 links; no forward needed
    python3 scripts/instagram-follow.py followed --today       # what `next` printed last is followed now
    python3 scripts/instagram-follow.py followed so36_club @clubcommission

The queue takes the hand list `docs/instagram/follow-extra.tsv` first, then the venues and the promoters with events
ahead, the most events in the next 30 days first, then the acts billed in the next 14 days, then in the next 90. A
link to a post names no account and is left out, and so is a handle seen before.

No script presses Follow: Instagram's API has no call for it, and Meta's terms forbid automating it. The queue and the
followed list are in `~/.local/state/event-junkie/instagram/follow/`, beside post-slides.py's posts, never in the
repository, because an act's handle is personal data.
"""

import argparse
import csv
import datetime
import functools
import importlib.util
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from admin_api import add_env_argument, http_get, http_request, importer_for, pages  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parent.parent
EXTRA = ROOT / "docs/instagram/follow-extra.tsv"
STATE = pathlib.Path.home() / ".local/state/event-junkie/instagram/follow"
SITE = "https://event-junkie.de"
USER_AGENT = "event-junkie-spike/0.1 ( https://github.com/enorm-labs/event-junkie )"
PER_DAY = 10
STALE_DAYS = 7
SOON_DAYS = 14
LATER_DAYS = 90
PAUSE = 0.2
FIELDS = ("type", "handle", "name", "slug")


@functools.cache
def load_slides():
    # The hyphen in the file name rules out a plain import. post-slides.py owns which link names an account.
    spec = importlib.util.spec_from_file_location("post_slides", ROOT / "scripts/post-slides.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def handle(url):
    return load_slides().handle(url)


def bare(text):
    """A handle as the operator may type it: with an @, as a link, or in capitals."""
    text = text.strip().lower().removeprefix("@").removeprefix("https://").removeprefix("http://")
    return text.removeprefix("www.").removeprefix("instagram.com/").split("?")[0].strip("/")


def ranked(extra, venues, promoters, acts, account=handle):
    """The queue rows, in order. [extra] holds (handle, note) pairs, the others (type, name, slug, link) rows."""
    rows, seen = [], set()
    candidates = [("other", h, note, "") for h, note in extra]
    candidates += [(kind, account(link), name, slug) for kind, name, slug, link in [*venues, *promoters, *acts]]
    for kind, name_of_account, name, slug in candidates:
        key = (name_of_account or "").lower()
        if key and key not in seen:
            seen.add(key)
            rows.append({"type": kind, "handle": key, "name": name, "slug": slug})
    return rows


def due(queue, followed, n=PER_DAY):
    return [row for row in queue if row["handle"] not in followed][:n]


def read_tsv(path, fields):
    if not path.exists():
        return []
    lines = [x for x in path.read_text().splitlines() if x.strip() and not x.startswith("#")]
    return list(csv.DictReader(lines, fieldnames=fields, delimiter="\t"))[1:]


def write_tsv(path, fields, rows):
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=fields, delimiter="\t", lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)


def followed_handles(state):
    return {row["handle"] for row in read_tsv(state / "followed.tsv", ("date", "handle"))}


def public(path):
    """Every row of a list on the public site, in the order the site gives."""
    return pages(lambda url: http_request(url, headers={"User-Agent": USER_AGENT}), f"{SITE}/api/{path}", pause=PAUSE)


def by_activity(kind, path, links):
    """The (type, name, slug, link) rows of the venues or promoters with events ahead, the busiest first."""
    order = public(f"{path}?sort=upcomingEvents,desc")
    return [(kind, x["name"], x["slug"], links.get(x["slug"])) for x in order if x.get("upcomingEventCount")]


def refresh(env, state):
    importer = importer_for(env)

    def admin(path):
        return pages(http_get, f"{importer}/api/admin/{path}", pause=PAUSE)

    venue_links = {x["slug"]: x.get("instagramUrl") for x in admin("venues")}
    promoter_links = {x["slug"]: x.get("instagramUrl") for x in admin("promoters")}
    acts = [
        ("artist", x["name"], x["slug"], x.get("instagramUrl"))
        for days in (SOON_DAYS, LATER_DAYS)
        for x in admin(f"artists?upcomingWithinDays={days}&sort=name")
    ]
    extra = [(row["handle"], row["note"]) for row in read_tsv(EXTRA, ("handle", "note"))]
    queue = ranked(
        extra, by_activity("venue", "venues", venue_links), by_activity("promoter", "promoters", promoter_links), acts
    )
    write_tsv(state / "queue.tsv", FIELDS, queue)
    counts = {kind: sum(1 for row in queue if row["type"] == kind) for kind in ("other", "venue", "promoter", "artist")}
    left = len(due(queue, followed_handles(state), n=len(queue)))
    print(f"{len(queue)} accounts in the queue ({', '.join(f'{v} {k}' for k, v in counts.items())}), {left} to follow")


def show_next(n, state, today):
    queue_file = state / "queue.tsv"
    if not queue_file.exists():
        print("Follow today: no queue yet. Run: scripts/ej.sh up production, then instagram-follow.py refresh")
        return
    rows = due(read_tsv(queue_file, FIELDS), followed_handles(state), n)
    (state / "last.txt").write_text("".join(f"{row['handle']}\n" for row in rows))
    age = (today - datetime.date.fromtimestamp(queue_file.stat().st_mtime)).days
    stale = f" The queue is {age} days old: run refresh." if age > STALE_DAYS else ""
    if not rows:
        print(f"Follow today: every account in the queue is followed.{stale or ' Run refresh for new ones.'}")
        return
    print(f"Follow today: {len(rows)} accounts. Then: instagram-follow.py followed --today.{stale}")
    for i, row in enumerate(rows, 1):
        print(f"{i:2}. https://www.instagram.com/{row['handle']}/  {row['type']}  {row['name']}")


def mark(handles, use_last, state, today):
    if use_last:
        last = state / "last.txt"
        handles = last.read_text().split() if last.exists() else []
    known = followed_handles(state)
    new = [h for h in dict.fromkeys(bare(x) for x in handles) if h and h not in known]
    rows = read_tsv(state / "followed.tsv", ("date", "handle"))
    write_tsv(state / "followed.tsv", ("date", "handle"), rows + [{"date": str(today), "handle": h} for h in new])
    print(f"{len(new)} marked as followed, {len(known) + len(new)} in all")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    add_env_argument(commands.add_parser("refresh", help="build the queue over the forward"), default="production")
    commands.add_parser("next", help="print the next accounts to follow").add_argument(
        "n", nargs="?", type=int, default=PER_DAY
    )
    followed = commands.add_parser("followed", help="record accounts as followed")
    followed.add_argument("handles", nargs="*")
    followed.add_argument("--today", action="store_true", help="the accounts `next` printed last")
    args = parser.parse_args(argv)
    today = datetime.date.today()
    if args.command == "refresh":
        refresh(args.env, STATE)
    elif args.command == "next":
        show_next(args.n, STATE, today)
    elif not args.handles and not args.today:
        parser.error("followed needs handles or --today")
    else:
        mark(args.handles, args.today, STATE, today)


if __name__ == "__main__":
    main()

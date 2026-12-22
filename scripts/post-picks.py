#!/usr/bin/env python3
"""Suggests events for an Instagram post: the operator's own picks first, then a varied mix for every day.

Read-only, and it posts nothing. The events come from the public API, the picks (the button on the event page) from
the importer's admin API, which `scripts/ej.sh up <env>` opens. Without that forward it says so and suggests the rest.

    python3 scripts/post-picks.py week                              # Monday to Sunday, 3 a day
    python3 scripts/post-picks.py weekend                           # Friday to Sunday, 8 a day
    python3 scripts/post-picks.py gems                              # the week, venues with few events, 2 a day
    python3 scripts/post-picks.py fresh                             # added to the site in the last 7 days, 9 in all
    python3 scripts/post-picks.py week --from 2026-12-31 --to 2026-12-31 --per-day 20
    python3 scripts/post-picks.py weekend --json > temp/weekend.json

`week` and `gems` start today, or on a Sunday with the next Monday. `weekend` is the next one, or what is left of it.
`fresh` takes the events the importer first stored in the last 7 days, on any later date, and `--per-day` is their
count. Only the admin API tells when an event was stored, so `fresh` needs the forward. It leaves out every venue whose
first event is that new too: a source added this week is not a week of announcements.

An event scores for being a one-off in the next four weeks, for a stated price and for a genre; `gems` adds points for
a venue with few events. Within a day each venue comes once, and a repeated type, genre or district costs points, so
ten techno nights do not fill the list. A cancelled, sold-out or untimed event is never suggested. A pick is always
listed, with a warning when it is one of those. The score knows nothing about taste: choose from the list.

`post-slides.py` turns the same suggestions into the slides and the caption.
"""

import argparse
import datetime
import hashlib
import json
import pathlib
import sys
import urllib.error
import zoneinfo

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from admin_api import ENVS, PAGE_SIZE, forward_refusal, http_request, importer_url, pages  # noqa: E402

USER_AGENT = "event-junkie-spike/0.1 ( https://github.com/enorm-labs/event-junkie )"
SITE = "https://event-junkie.de"
PAUSE = 0.2
HORIZON = 28
PER_DAY = {"week": 3, "weekend": 8, "gems": 2, "fresh": 9}
FRESH_DAYS = 7
# A venue with more new events than this in a week was more likely re-keyed than busy announcing.
MANY_NEW = 20
TYPES = {"CONCERT", "PARTY", "COMEDY", "SHOW", "READING", "QUIZ", "SCREENING"}
EARLIEST = "12:00"
FEW_EVENTS = 8
SOME_EVENTS = 15
SUNDAY = 6
FRIDAY = 4


def window(kind, today):
    """The first and last day a post of this kind covers when it is made [today]."""
    weekday = today.weekday()
    if kind == "fresh":
        return today, today
    if kind == "weekend":
        start = today if weekday >= FRIDAY else today + datetime.timedelta(days=FRIDAY - weekday)
    else:
        start = today + datetime.timedelta(days=1) if weekday == SUNDAY else today
    return start, start + datetime.timedelta(days=SUNDAY - start.weekday())


def clock(event):
    return (event.get("startTime") or event.get("doorsTime") or "")[:5]


def problem(event):
    """Why the event cannot go into a post, or None."""
    if event.get("status") != "SCHEDULED":
        return (event.get("status") or "no status").lower()
    if event.get("soldOut"):
        return "sold out"
    return None if clock(event) else "no start time"


def venue(event):
    return event.get("venue") or {}


def night(event):
    """One night at one venue, whatever its date."""
    return venue(event).get("slug"), " ".join((event.get("title") or "").lower().split())


def money(value):
    return f"€{value:.0f}" if float(value).is_integer() else f"€{value:.2f}"


def price(event):
    if event.get("free"):
        return "free"
    known = sorted({p for p in (event.get("pricePresale"), event.get("priceBoxOffice")) if p})
    return "–".join(money(p) for p in known) or event.get("priceNote") or ""


class Suggester:
    """Scores events against everything listed in the horizon."""

    def __init__(self, events, kind):
        self.kind = kind
        self.dates = {}
        self.at_venue = {}
        for e in events:
            self.dates.setdefault(night(e), set()).add(e["eventDate"])
            self.at_venue[venue(e).get("slug")] = self.at_venue.get(venue(e).get("slug"), 0) + 1

    def score(self, event):
        points = {1: 3, 2: 1}.get(len(self.dates[night(event)]), 0)
        points += bool(price(event)) + bool(event.get("genreTags"))
        if self.kind == "gems":
            count = self.at_venue[venue(event).get("slug")]
            points += 4 if count <= FEW_EVENTS else 1 if count <= SOME_EVENTS else -3
        return points

    def day(self, events, picked, count, used):
        """The picks of one day, then suggestions up to [count]. [used] holds the venues of the other days."""
        chosen = [e for e in events if e["slug"] in picked]
        rest = [
            e
            for e in events
            if e["slug"] not in picked and not problem(e) and e.get("eventType") in TYPES and clock(e) >= EARLIEST
        ]
        while rest and len(chosen) < count:
            taken = {venue(c).get("slug") for c in chosen}
            rest = [e for e in rest if venue(e).get("slug") not in taken]
            if not rest:
                break
            best = max(rest, key=lambda e: (self.score(e) - repeats(e, chosen, used), tie_break(e)))
            chosen.append(best)
            rest.remove(best)
        return sorted(chosen, key=lambda e: (e["slug"] not in picked, clock(e)))


def repeats(event, chosen, used):
    """What the event costs for repeating what the list already has."""
    cost = 2 if venue(event).get("slug") in used else 0
    for other in chosen:
        cost += event.get("eventType") == other.get("eventType")
        cost += bool(set(event.get("genreTags") or []) & set(other.get("genreTags") or []))
        cost += 0.5 * (venue(event).get("district") == venue(other).get("district"))
    return cost


def tie_break(event):
    """A fixed order that favours no letter of the alphabet."""
    return hashlib.sha256(event["slug"].encode()).hexdigest()


def suggest(events, kind, start, end, picked=frozenset(), per_day=None):
    suggester = Suggester(events, kind)
    used, days = set(), {}
    day = start
    while day <= end:
        listed = [e for e in events if e["eventDate"] == day.isoformat()]
        days[day] = suggester.day(listed, picked, per_day or PER_DAY[kind], used)
        used |= {venue(e).get("slug") for e in days[day]}
        day += datetime.timedelta(days=1)
    return days


def row(event, picked, site):
    return {
        "picked": event["slug"] in picked,
        "warning": problem(event),
        "date": event["eventDate"],
        "time": clock(event),
        "title": event["title"],
        "venue": venue(event).get("name"),
        "district": venue(event).get("district"),
        "type": event.get("eventType"),
        "genres": (event.get("genreTags") or [])[:2],
        "price": price(event),
        "url": f"{site}/en/events/{event['slug']}",
    }


def print_days(days, picked, site):
    for day, events in days.items():
        print(f"\n{day:%A %d %B}" + ("" if events else ": nothing to suggest"))
        for event in events:
            r = row(event, picked, site)
            detail = " · ".join(x for x in (r["venue"], r["district"], ", ".join(r["genres"]), r["price"]) if x)
            when = (r["time"] or "--:--") if r["date"] == day.isoformat() else f"{r['date']} {r['time'] or '--:--'}"
            print(f"  {'★' if r['picked'] else ' '} {when}  {r['title']}  ({r['type'].lower()})")
            print(f"           {detail}")
            print(f"           {r['url']}")
            if r["warning"]:
                print(f"           WARNING: {r['warning']}")


def fetch_picks(env, start):
    """The slugs picked on the site, or none when the importer cannot be reached."""
    reason = forward_refusal(env)
    if not reason:
        try:
            return {p["slug"] for p in http_request(f"{importer_url(env)}/api/admin/post-picks?from={start}")}
        except (urllib.error.URLError, OSError) as error:
            reason = f"cannot read the picks: {error}"
    print(f"Without your picks: {reason}", file=sys.stderr)
    return set()


def fetch_events(site, start, end):
    """Every event listed from [start] to [end]."""
    return pages(
        lambda url: http_request(url, headers={"User-Agent": USER_AGENT}),
        f"{site}/api/events?from={start}&to={end}",
        pause=PAUSE,
    )


def added_since(get, url, cutoff):
    """The rows of the admin list [url], newest first, that the importer stored at [cutoff] or later."""
    rows, page = [], 0
    while True:
        content = get(f"{url}&sort=createdAt,desc&page={page}&size={PAGE_SIZE}")["content"]
        new = [r for r in content if datetime.datetime.fromisoformat(r["createdAt"]) >= cutoff]
        rows += new
        if len(new) < len(content) or not content:
            return rows
        page += 1


def new_venues(venue_ids, first_stored, cutoff):
    """The venues whose first event the importer stored at [cutoff] or later: a new source, not new announcements."""
    return {v for v in venue_ids if datetime.datetime.fromisoformat(first_stored(v)) >= cutoff}


def newest_listed(get, url, wanted):
    """The public events of [url] whose slug is [wanted], read newest first until every one is found.
    A cancelled event is not listed, so the read also ends at the end of the list."""
    found, page = {}, 0
    while len(found) < len(wanted):
        content = get(f"{url}&sort=createdAt,desc&page={page}&size={PAGE_SIZE}")["content"]
        if not content:
            break
        found |= {e["slug"]: e for e in content if e["slug"] in wanted}
        page += 1
    return list(found.values())


def suggest_fresh(events, picked=frozenset(), count=None):
    """[count] of [events] by the week's score, one per venue, in date order."""
    chosen = Suggester(events, "fresh").day(events, picked, count or PER_DAY["fresh"], set())
    return sorted(chosen, key=lambda e: (e["eventDate"], clock(e)))


def fetch_fresh(env, site, today):
    """The public events stored in the last [FRESH_DAYS] days, less those of a new venue, and the venues left out."""
    if reason := forward_refusal(env):
        raise SystemExit(f"fresh reads when an event was stored from the admin API: {reason}")
    cutoff = datetime.datetime.now(datetime.UTC) - datetime.timedelta(days=FRESH_DAYS)
    admin = f"{importer_url(env)}/api/admin/events"
    try:
        rows = added_since(http_request, f"{admin}?from={today}", cutoff)
        counts = {}
        for r in rows:
            counts[r["venueId"]] = counts.get(r["venueId"], 0) + 1

        def first_stored(venue_id):
            return http_request(f"{admin}?venueId={venue_id}&sort=createdAt,asc&size=1")["content"][0]["createdAt"]

        fresh = new_venues(counts, first_stored, cutoff)
        wanted = {r["slug"] for r in rows if r["venueId"] not in fresh}
        public = lambda u: http_request(u, headers={"User-Agent": USER_AGENT})  # noqa: E731
        events = newest_listed(public, f"{site}/api/events?from={today}", wanted)
    except (urllib.error.URLError, OSError) as error:
        raise SystemExit(f"cannot read the new events: {error}") from error
    names = {e["slug"]: venue(e).get("name") for e in events}
    busy = sorted({names[r["slug"]] for r in rows if counts[r["venueId"]] > MANY_NEW and r["slug"] in names})
    print(f"{len(rows)} events stored since {cutoff:%Y-%m-%d}, {len(fresh)} new venues left out", file=sys.stderr)
    if busy:
        print(f"More than {MANY_NEW} new events, check they are not re-keyed: {', '.join(busy)}", file=sys.stderr)
    return events


def add_arguments(parser, extra=()):
    """The arguments of a suggestion. [extra] adds post kinds that take the window but no picks."""
    parser.add_argument("kind", choices=sorted([*PER_DAY, *extra]), help="the post to suggest for")
    parser.add_argument("--from", dest="start", type=datetime.date.fromisoformat, metavar="DATE", help="first day")
    parser.add_argument("--to", dest="end", type=datetime.date.fromisoformat, metavar="DATE", help="last day")
    parser.add_argument("--per-day", type=int, metavar="N", help="events a day, your picks included")
    parser.add_argument("--env", choices=ENVS, default="production", help="whose picks to read (default production)")


def suggestions(args, site):
    """The picked slugs and the days with their events, for the arguments [add_arguments] reads."""
    start, end = window(args.kind, datetime.datetime.now(zoneinfo.ZoneInfo("Europe/Berlin")).date())
    if args.kind == "fresh":
        events = fetch_fresh(args.env, site, start)
        picked = fetch_picks(args.env, start)
        return picked, {start: suggest_fresh(events, picked, args.per_day)}
    if args.start:
        start, end = args.start, args.start + datetime.timedelta(days=SUNDAY - args.start.weekday())
    end = args.end or end
    if end < start:
        raise SystemExit("--to is before the first day")
    try:
        events = fetch_events(site, start, max(end, start + datetime.timedelta(days=HORIZON - 1)))
    except (urllib.error.URLError, OSError) as error:
        raise SystemExit(f"cannot read {site}: {error}") from error
    picked = fetch_picks(args.env, start)
    return picked, suggest(events, args.kind, start, end, picked, args.per_day)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    add_arguments(parser)
    parser.add_argument("--site", default=SITE, help=f"public read API (default {SITE})")
    parser.add_argument("--json", action="store_true", help="print a JSON list instead")
    args = parser.parse_args()

    picked, days = suggestions(args, args.site)
    if args.json:
        print(json.dumps([row(e, picked, args.site) for d in days.values() for e in d], ensure_ascii=False, indent=2))
    else:
        print_days(days, picked, args.site)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

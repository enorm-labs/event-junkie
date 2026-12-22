#!/usr/bin/env python3
"""Suggests events for an Instagram post: the operator's own picks first, then a varied mix for every day.

Read-only, and it posts nothing. The events come from the public API, the picks (the button on the event page) from
the importer's admin API, which `scripts/ej.sh up <env>` opens. Without that forward it says so and suggests the rest.

    python3 scripts/post-picks.py week                              # Monday to Sunday, 3 a day
    python3 scripts/post-picks.py weekend                           # Friday to Sunday, 8 a day
    python3 scripts/post-picks.py gems                              # the week, venues with few events, 2 a day
    python3 scripts/post-picks.py fresh                             # added to the site in the last 7 days, 9 in all
    python3 scripts/post-picks.py spotlight comedy                  # one type or genre, four weeks, 2 a week
    python3 scripts/post-picks.py tonight                           # today from 17:00, 4 events, for a story
    python3 scripts/post-picks.py month                             # the next month, by week, 3 a week
    python3 scripts/post-picks.py week --from 2026-12-31 --to 2026-12-31 --per-day 20
    python3 scripts/post-picks.py weekend --json > temp/weekend.json

`week` and `gems` start today, or on a Sunday with the next Monday. `weekend` is the next one, or what is left of it.
`fresh` takes the events the importer first stored in the last 7 days, on any later date, and `--per-day` is their
count. Only the admin API tells when an event was stored, so `fresh` needs the forward. It leaves out every venue
whose first event is that new too: a source added this week is not a week of announcements.

`spotlight` takes free (the free events of every type), an event type (comedy, reading), a genre family as the
site's filter names it (rock is Rock & Indie, hip-hop is Hip-Hop & R&B) or a genre's slug (jazz, techno). It covers
four weeks from the next Monday, two events a week, and each venue once where it can.

`tonight` takes today, or the day of `--from`, and only what starts at 17:00 or later: the story goes out between
16:00 and 17:00.

`month` takes the next month, or the month of `--from`, week by week: Monday to Sunday, and a stub of three days or
fewer at the start or the end of the month goes with the week beside it. `--per-day` is the count a week.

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

MESSAGES = pathlib.Path(__file__).resolve().parent.parent / "events-frontend/src/i18n/messages/en/events.json"
USER_AGENT = "event-junkie-spike/0.1 ( https://github.com/enorm-labs/event-junkie )"
SITE = "https://event-junkie.de"
PAUSE = 0.2
HORIZON = 28
PER_DAY = {"week": 3, "weekend": 8, "gems": 2, "fresh": 9, "tonight": 4}
FRESH_DAYS = 7
SPOTLIGHT_WEEKS = 4
PER_WEEK = 2
# A month post has a slide a week, and three events leave room for the date on each row.
PER_MONTH_WEEK = 3
# A week of the month this short is no slide of its own: it goes with the week beside it.
SHORT_WEEK = 3
# A venue with more new events than this in a week was more likely re-keyed than busy announcing.
MANY_NEW = 20
TYPES = {"CONCERT", "PARTY", "COMEDY", "SHOW", "READING", "QUIZ", "SCREENING"}
EARLIEST = "12:00"
# The tonight story goes out between 16:00 and 17:00, so an event that starts before it is half over.
TONIGHT = "17:00"
FEW_EVENTS = 8
SOME_EVENTS = 15
SUNDAY = 6
FRIDAY = 4


def window(kind, today):
    """The first and last day a post of this kind covers when it is made [today]."""
    weekday = today.weekday()
    if kind in ("fresh", "tonight"):
        return today, today
    if kind == "month":
        return month_of(month_of(today)[1] + datetime.timedelta(days=1))
    if kind == "spotlight":
        start = today + datetime.timedelta(days=1) if weekday == SUNDAY else today
        return start, start + datetime.timedelta(days=7 * SPOTLIGHT_WEEKS - 1)
    if kind == "weekend":
        start = today if weekday >= FRIDAY else today + datetime.timedelta(days=FRIDAY - weekday)
    else:
        start = today + datetime.timedelta(days=1) if weekday == SUNDAY else today
    return start, start + datetime.timedelta(days=SUNDAY - start.weekday())


def month_of(day):
    """The first and the last day of the month of [day]."""
    first = day.replace(day=1)
    following = (first + datetime.timedelta(days=31)).replace(day=1)
    return first, following - datetime.timedelta(days=1)


def month_weeks(start, end):
    """The weeks from [start] to [end] as (first, last) days, Monday to Sunday. A week of [SHORT_WEEK] days or fewer
    at either end goes with the week beside it, so no slide holds a stub."""
    weeks, first = [], start
    while first <= end:
        last = min(first + datetime.timedelta(days=SUNDAY - first.weekday()), end)
        weeks.append([first, last])
        first = last + datetime.timedelta(days=1)
    if len(weeks) > 1 and (weeks[0][1] - weeks[0][0]).days < SHORT_WEEK:
        stub = weeks.pop(0)
        weeks[0][0] = stub[0]
    if len(weeks) > 1 and (weeks[-1][1] - weeks[-1][0]).days < SHORT_WEEK:
        stub = weeks.pop()
        weeks[-1][1] = stub[1]
    return [tuple(w) for w in weeks]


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
        if kind == "tonight":
            listed = [e for e in listed if e["slug"] in picked or clock(e) >= TONIGHT]
        days[day] = suggester.day(listed, picked, per_day or PER_DAY[kind], used)
        used |= {venue(e).get("slug") for e in days[day]}
        day += datetime.timedelta(days=1)
    return days


def subjects(genres, families):
    """What a spotlight can be about, by the name the command takes: each event type in [TYPES], lower case, each genre
    family in [families] (slug to label), and the slug of each of [genres] (the site's /api/genres). The value is
    (field, value): free, an event type, a family as (its label, its genres' names), or a genre's name. A family takes
    the place of a genre of its slug: `rock` is Rock & Indie, every genre of the family."""
    found = {t.lower(): ("eventType", t) for t in TYPES} | {"free": ("free", True)}
    for slug, label in families.items():
        found[slug] = ("family", (label, tuple(sorted(g["name"] for g in genres if g.get("family") == slug))))
    return found | {g["slug"]: ("genreTags", g["name"]) for g in genres if g["slug"] not in found}


def matches(event, subject):
    field, value = subject
    tags = set(event.get("genreTags") or [])
    if field == "family":
        return bool(tags & set(value[1]))
    if field == "free":
        return bool(event.get("free"))
    return event.get(field) == value if field == "eventType" else value in tags


def suggest_spotlight(events, subject, start, end, picked=frozenset(), per_week=None):
    """[per_week] events of [subject] a week from [start] to [end], by week, each venue once if it can be."""
    events = [e for e in events if matches(e, subject)]
    suggester = Suggester(events, "spotlight")
    used, weeks = set(), {}
    week = start
    while week <= end:
        last = min(week + datetime.timedelta(days=6), end)
        listed = [e for e in events if week.isoformat() <= e["eventDate"] <= last.isoformat()]
        chosen = suggester.day(listed, picked, per_week or PER_WEEK, used)
        weeks[week] = sorted(chosen, key=lambda e: (e["eventDate"], clock(e)))
        used |= {venue(e).get("slug") for e in chosen}
        week += datetime.timedelta(days=7)
    return weeks


def suggest_month(events, start, end, picked=frozenset(), per_week=None):
    """[per_week] events a week of [month_weeks], by the week's first day, each venue once if it can be."""
    suggester = Suggester(events, "month")
    used, weeks = set(), {}
    for first, last in month_weeks(start, end):
        listed = [e for e in events if first.isoformat() <= e["eventDate"] <= last.isoformat()]
        chosen = suggester.day(listed, picked, per_week or PER_MONTH_WEEK, used)
        weeks[first] = sorted(chosen, key=lambda e: (e["eventDate"], clock(e)))
        used |= {venue(e).get("slug") for e in chosen}
    return weeks


def family_labels():
    """The name of each genre family, as the site's filters show it."""
    messages = json.loads(MESSAGES.read_text(encoding="utf-8"))
    return messages["filters"]["families"]


def fetch_subject(site, name):
    """The (field, value) a spotlight on [name] filters by. Stops with the names it takes when [name] is none."""
    try:
        genres = http_request(f"{site}/api/genres", headers={"User-Agent": USER_AGENT})
    except (urllib.error.URLError, OSError) as error:
        raise SystemExit(f"cannot read the genres on {site}: {error}") from error
    known = subjects(genres, family_labels())
    if name not in known:
        raise SystemExit(f"spotlight takes a type or a genre, such as {', '.join(sorted(known)[:12])}, …")
    return known[name]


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
    kinds = [*PER_DAY, "spotlight", "month", *extra]
    parser.add_argument("kind", choices=sorted(kinds), help="the post to suggest for")
    parser.add_argument("subject", nargs="?", help="a spotlight's event type or genre, such as comedy or jazz")
    parser.add_argument("--from", dest="start", type=datetime.date.fromisoformat, metavar="DATE", help="first day")
    parser.add_argument("--to", dest="end", type=datetime.date.fromisoformat, metavar="DATE", help="last day")
    parser.add_argument(
        "--per-day", type=int, metavar="N", help="events a day (a week in a spotlight or a month), your picks included"
    )
    parser.add_argument("--env", choices=ENVS, default="production", help="whose picks to read (default production)")


def suggestions(args, site):
    """The picked slugs and the days with their events, for the arguments [add_arguments] reads."""
    start, end = window(args.kind, datetime.datetime.now(zoneinfo.ZoneInfo("Europe/Berlin")).date())
    if args.kind == "fresh":
        events = fetch_fresh(args.env, site, start)
        picked = fetch_picks(args.env, start)
        return picked, {start: suggest_fresh(events, picked, args.per_day)}
    if args.kind == "spotlight" and not args.subject:
        raise SystemExit("spotlight needs a type or a genre, such as: spotlight comedy")
    if args.start and args.kind == "spotlight":
        start, end = window("spotlight", args.start)
    elif args.start and args.kind == "month":
        start, end = month_of(args.start)
    elif args.start and args.kind == "tonight":
        start, end = args.start, args.start
    elif args.start:
        start, end = args.start, args.start + datetime.timedelta(days=SUNDAY - args.start.weekday())
    end = args.end or end
    if end < start:
        raise SystemExit("--to is before the first day")
    try:
        events = fetch_events(site, start, max(end, start + datetime.timedelta(days=HORIZON - 1)))
    except (urllib.error.URLError, OSError) as error:
        raise SystemExit(f"cannot read {site}: {error}") from error
    picked = fetch_picks(args.env, start)
    if args.kind == "spotlight":
        return picked, suggest_spotlight(events, fetch_subject(site, args.subject), start, end, picked, args.per_day)
    if args.kind == "month":
        return picked, suggest_month(events, start, end, picked, args.per_day)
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

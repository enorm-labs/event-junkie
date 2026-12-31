#!/usr/bin/env python3
"""Instagram posts about events we list, each with a friendly draft comment; the operator comments by hand (#7279).

    python3 scripts/instagram-comments.py refresh               # over `scripts/ej.sh up production`
    python3 scripts/instagram-comments.py refresh --limit 20    # read 20 accounts at most
    python3 scripts/instagram-comments.py next                  # the next 5 posts to comment on
    python3 scripts/instagram-comments.py done <permalink>…     # commented: never shown again
    python3 scripts/instagram-comments.py skip <permalink>…     # passed over: never shown again

`refresh` reads two kinds of post from the last day, because a comment under an older post looks late. The venues
and promoters with an event in the next 14 days, through Business Discovery (ADR-048): about 100 accounts a run, the
longest unread and those with an event in the next 3 days first. And the recent posts under the hashtags below. A
post matches an event of ours when its caption names the event's date and the post is the venue's or the promoter's
own, or, under a hashtag, names its act or its venue. `next` leaves out a post nobody has commented on yet, because a
stranger's first comment looks out of place.

A post is kept only when its caption lacks a fact our page has (`missing_fact`). The comment does not state that fact:
its aim is to be seen, friendly and laid back, never to advertise. `draft` writes `<act> at <venue>` with one emoji for
the night, such as `Richie at Tresor 🔥`, and names no site. The row's `fact` is there for a helpful line instead: the
start time or a line-up name in the same voice, never a sales line. The operator posts either, or writes a longer one,
after reading the comments already there: ours fits their tone and language, and repeats none of them.

The nightly Instagram pass shares the rate limit, so a run stops when Meta reports 60 % of it used. Business
Discovery counts against the app's own limit (`x-app-usage`), a window that rolls over one hour: Graph test calls in
the hour before make a `refresh` stop at once, so wait an hour after them. No script
comments or likes: the Graph API cannot comment on another account's post, and Meta's terms forbid automating it.
Captions are read in memory and never stored. The queue keeps the link, the account and the match, in
~/.local/state/event-junkie/instagram/comments/, and a handled link is deleted after 30 days. `/daily-check` runs
`refresh` and `next`, never `done` or `skip`.

Exit code: 0 after a full run, 2 when `refresh` stopped early.
"""

import argparse
import csv
import datetime
import functools
import importlib.util
import json
import pathlib
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
import zoneinfo

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from admin_api import add_env_argument, http_get, http_request, importer_for, pages  # noqa: E402

# The tags our busiest venue and promoter accounts use, plus #berlintechno for its volume.
HASHTAGS = (
    "berlinevents",
    "berlinnightlife",
    "berlintechno",
    "berlinclubs",
    "livemusicberlin",
    "livemusikberlin",
    "berlinconcert",
    "comedyberlin",
    "theaterberlin",
)
SITE = "https://event-junkie.de"
USER_AGENT = "event-junkie-spike/0.1 ( https://github.com/enorm-labs/event-junkie )"
STATE = pathlib.Path.home() / ".local/state/event-junkie/instagram/comments"
BERLIN = zoneinfo.ZoneInfo("Europe/Berlin")
ACCOUNTS_PER_RUN = 100
MAX_USAGE = 60
POST_DAYS = 1
# A handled link is needed only until its event has passed: posts are a day back, events 14 days ahead.
HANDLED_DAYS = 30
DAYS_AHEAD = 14
SOON_DAYS = 3
OVERNIGHT_DAYS = 2
PER_RUN = 5
PAUSE = 0.2
FIELDS = ("permalink", "kind", "account", "posted", "event", "date", "starts", "fact", "draft", "comments")
KINDS = ("venue", "promoter", "hashtag")
READ_FIELDS = ("handle", "date", "state")
HANDLED_FIELDS = ("date", "permalink", "outcome", "account", "event")
TAG_FIELDS = ("tag", "id")

# Names that are also everyday words: such an act needs its venue beside it, and such a venue never counts.
COMMON = {
    "abstand", "air", "ausland", "berlin", "birgit", "clash", "club", "dj", "drugstore", "else", "erreichbar",
    "friends", "guests", "home", "jazz", "live", "love", "music", "night", "open air", "party", "people",
    "special guest", "spy", "sunday", "tba", "techno", "the band", "today", "tonight", "weekend",
}  # fmt: skip
SHORT = 5
MONTHS = {
    "jan": 1, "januar": 1, "january": 1, "jänner": 1, "jän": 1,
    "feb": 2, "februar": 2, "february": 2,
    "mar": 3, "mär": 3, "märz": 3, "march": 3,
    "apr": 4, "april": 4,
    "may": 5, "mai": 5,
    "jun": 6, "juni": 6, "june": 6,
    "jul": 7, "juli": 7, "july": 7,
    "aug": 8, "august": 8,
    "sep": 9, "sept": 9, "september": 9,
    "oct": 10, "okt": 10, "oktober": 10, "october": 10,
    "nov": 11, "november": 11,
    "dec": 12, "dez": 12, "dezember": 12, "december": 12,
}  # fmt: skip
WEEKDAYS = (
    ("monday", "montag"),
    ("tuesday", "dienstag"),
    ("wednesday", "mittwoch"),
    ("thursday", "donnerstag"),
    ("friday", "freitag"),
    ("saturday", "samstag"),
    ("sunday", "sonntag"),
)
GERMAN = re.compile(r"\b(und|mit|der|die|das|heute|morgen|uhr|tickets gibt|einlass|ab|wir|euch|ist)\b")
MONTH_WORD = "|".join(sorted(MONTHS, key=len, reverse=True))


class Stopped(Exception):
    """A Graph answer that must end the run: an expired token, an unknown error, the rate limit."""


@functools.cache
def links_module():
    # The hyphen in the file name rules out a plain import. instagram-links.py owns the Graph call's shape.
    spec = importlib.util.spec_from_file_location(
        "instagram_links", pathlib.Path(__file__).parent / "instagram-links.py"
    )
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def contains(text, phrase):
    return re.search(rf"(?<!\w){re.escape(phrase)}(?!\w)", text) is not None


def weak(name):
    return len(name) <= SHORT or name in COMMON


def dated(posted, month, day, year=None):
    """The date a caption means by [day].[month]: a date a month before the post is next year's."""
    try:
        date = datetime.date(int(year) if year else posted.year, month, day)
    except ValueError:
        return None
    if year is None and date < posted - datetime.timedelta(days=30):
        date = date.replace(year=date.year + 1)
    return date


def named_dates(text, posted):
    """The dates a caption writes out with a day and a month: `02/01`, `2. Januar`, `Jan 2nd`."""
    text = text.casefold()
    found = set()
    for day, month, year in re.findall(r"(?<![\d.:/])(\d{1,2})[./](\d{1,2})(?:[./](20\d\d|\d\d))?(?![\d:/])", text):
        found.add(dated(posted, int(month), int(day), ("20" + year if len(year) == 2 else year) or None))
    for day, month in re.findall(rf"(?<!\d)(\d{{1,2}})(?:\.|st|nd|rd|th)?\s+({MONTH_WORD})\b", text):
        found.add(dated(posted, MONTHS[month], int(day)))
    for month, day in re.findall(rf"\b({MONTH_WORD})\.?\s+(\d{{1,2}})(?:st|nd|rd|th)?(?!\d)", text):
        found.add(dated(posted, MONTHS[month], int(day)))
    return {d for d in found if d}


def caption_dates(text, posted):
    """The dates a caption names, relative to the Berlin day it was posted."""
    found = named_dates(text, posted)
    text = text.casefold()
    if any(contains(text, w) for w in ("tonight", "today", "heute", "heute abend")):
        found.add(posted)
    if contains(text, "tomorrow") or re.search(r"(?<!guten )(?<!\w)morgen(?!\w)", text):
        found.add(posted + datetime.timedelta(days=1))
    for i, names in enumerate(WEEKDAYS):
        if any(contains(text, n) for n in names):
            found.add(posted + datetime.timedelta(days=(i - posted.weekday()) % 7))
    return found


def date_of(event):
    return datetime.date.fromisoformat(event["eventDate"])


def on(event, days):
    """Whether [event] runs on one of [days]: a Saturday Klubnacht still runs on the Sunday, a musical's run never."""
    start = date_of(event)
    end = datetime.date.fromisoformat(event["endDate"]) if event.get("endDate") else start
    if (end - start).days > OVERNIGHT_DAYS:
        end = start
    return any(start <= d <= end for d in days)


def bookable(event):
    return event.get("status") != "CANCELLED"


def index(events):
    """The act names and the venue names of [events], case-folded, each to its events."""
    acts, venues = {}, {}
    for event in filter(bookable, events):
        for name in event.get("artistNames") or []:
            acts.setdefault(name.casefold().strip(), []).append(event)
        venue = event["venue"]["name"].casefold().strip()
        if venue not in COMMON:
            venues.setdefault(venue, []).append(event)
    return acts, venues


def own_post(caption, posted, events):
    """The event of a venue's or a promoter's own post: the first of [events] on a date the caption names."""
    days = caption_dates(caption, posted)
    held = sorted((e for e in filter(bookable, events) if on(e, days)), key=lambda e: e["eventDate"])
    return held[0] if held else None


def tagged_post(caption, posted, acts, venues):
    """The event of a hashtag post: an act or a venue the caption names, on a date it names."""
    text = caption.casefold()
    days = caption_dates(caption, posted)
    if not days:
        return None
    named_venues = {v for v in venues if contains(text, v)}
    held = [
        e
        for name, events in acts.items()
        if name and contains(text, name)
        for e in events
        if on(e, days) and (not weak(name) or e["venue"]["name"].casefold().strip() in named_venues)
    ]
    held += [e for v in named_venues for e in venues[v] if on(e, days)]
    return min(held, key=lambda e: e["eventDate"]) if held else None


def clock(event):
    return (event.get("startTime") or "")[:5]


def missing_fact(event, caption):
    """One thing our page has that the caption lacks, as (English, German), or None when it has them all."""
    text = caption.casefold()
    acts = [a for a in event.get("artistNames") or [] if not contains(text, a.casefold())]
    if len(event.get("artistNames") or []) >= 2 and acts:
        names = ", ".join(acts[:4]) + (" …" if len(acts) > 4 else "")
        return f"Also on the line-up: {names}", f"Außerdem im Line-up: {names}"
    start = clock(event)
    if start and start not in text and f"{int(start[:2])} uhr" not in text and start.replace(":", ".") not in text:
        return f"Starts at {start}", f"Beginn {start} Uhr"
    price = event.get("pricePresale")
    if price and "€" not in text and "eur" not in text:
        amount = f"{price:.2f}".replace(".00", "")
        return f"Presale €{amount}", f"Vorverkauf {amount.replace('.', ',')} €"
    if event.get("soldOut") and "sold out" not in text and "ausverkauft" not in text:
        return "Sold out", "Ausverkauft"
    return None


# One emoji for the kind of night. Any other, such as 🖤, is the operator's choice for one post.
NIGHT_EMOJI = {"PARTY": "🔥", "CONCERT": "🎶", "COMEDY": "😄", "SHOW": "✨", "READING": "📖", "FESTIVAL": "🎉"}


def draft(event, caption):
    """A friendly line for the operator to post or rewrite: who plays where, and one emoji.

    The comment is there to be seen, not to sell, so it names no site and no price. New Year's Eve gets 🥂. A German
    caption gets `im` for `at`. A longer, playful line is the operator's to write; this one only starts it.
    """
    acts = event.get("artistNames") or []
    who = acts[0] if acts else event.get("title", "")
    venue = event["venue"]["name"]
    emoji = "🥂" if event["eventDate"][5:] == "12-31" else NIGHT_EMOJI.get(event.get("eventType") or "", "✨")
    at = "im" if len(GERMAN.findall(caption.casefold())) >= 3 else "at"
    return f"{who} {at} {venue} {emoji}"


def bare(link):
    return link.split("?")[0].rstrip("/") + "/"


def posted_day(timestamp):
    return datetime.datetime.fromisoformat(timestamp).astimezone(BERLIN).date()


def fresh(timestamp, now):
    return datetime.datetime.fromisoformat(timestamp) >= now - datetime.timedelta(days=POST_DAYS)


def recent(media, now):
    return [m for m in media if m.get("caption") and fresh(m["timestamp"], now)]


def row(kind, account, media, event):
    caption = media["caption"]
    fact = missing_fact(event, caption)
    if not fact:
        return None
    return {
        "permalink": bare(media["permalink"]),
        "kind": kind,
        "account": account,
        "posted": media["timestamp"],
        "event": event["slug"],
        "date": event["eventDate"],
        "starts": f"{event['eventDate']}T{clock(event) or '23:59'}",
        "fact": fact[0],
        "draft": draft(event, caption),
        "comments": "" if media.get("comments_count") is None else str(media["comments_count"]),
    }


def account_rows(kind, handle, media, events, now):
    rows = []
    for m in recent(media, now):
        event = own_post(m["caption"], posted_day(m["timestamp"]), events)
        if event and (found := row(kind, f"@{handle}", m, event)):
            rows.append(found)
    return rows


def tag_rows(tag, media, acts, venues, now):
    rows = []
    for m in recent(media, now):
        event = tagged_post(m["caption"], posted_day(m["timestamp"]), acts, venues)
        if event and (found := row("hashtag", f"#{tag}", m, event)):
            rows.append(found)
    return rows


def picked(accounts, last_read, today, n=ACCOUNTS_PER_RUN):
    """The accounts to read this run: never read or read longest ago first, an event in the next days first."""
    soon = today + datetime.timedelta(days=SOON_DAYS)

    def order(account):
        read = last_read.get(account["handle"])
        return (read or "", min(account["dates"]) > str(soon), -len(account["dates"]), account["handle"])

    return sorted((a for a in accounts if last_read.get(a["handle"]) != str(today)), key=order)[:n]


def merged(old, new, handled, now, done=frozenset()):
    """The queue after a refresh: one post per account and event, the newest, none handled, none started, none old.

    [done] holds the (account, event) pairs already handled through another post.
    """
    local = now.astimezone(BERLIN).strftime("%Y-%m-%dT%H:%M")
    rows = {}
    for r in sorted([*old, *new], key=lambda r: r["posted"]):
        key = (r["account"], r["event"])
        if r["permalink"] not in handled and key not in done and r["starts"] > local and fresh(r["posted"], now):
            rows[key] = r
    return list(rows.values())


def due(queue, handled, now, n=PER_RUN):
    rows = [
        r for r in queue if r["permalink"] not in handled and fresh(r["posted"], now) and str(r.get("comments")) != "0"
    ]
    rows.sort(key=lambda r: r["posted"], reverse=True)
    rows.sort(key=lambda r: (r["date"], KINDS.index(r["kind"])))
    return rows[:n]


def read_rows(path, fields):
    if not path.exists():
        return []
    with path.open(newline="") as f:
        return list(csv.DictReader(f, fieldnames=fields, delimiter="\t"))[1:]


def write_rows(path, fields, rows):
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=fields, delimiter="\t", lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)


def handled_rows(state):
    return read_rows(state / "handled.tsv", HANDLED_FIELDS)


def forget_old(state, today):
    """Deletes the handled rows older than HANDLED_DAYS: a post link can lead to a person."""
    cutoff = str(today - datetime.timedelta(days=HANDLED_DAYS))
    rows = handled_rows(state)
    kept = [r for r in rows if r["date"] >= cutoff]
    if len(kept) < len(rows):
        write_rows(state / "handled.tsv", HANDLED_FIELDS, kept)


def handled_links(state):
    return {r["permalink"] for r in handled_rows(state)}


def handled_pairs(state):
    return {(r["account"], r["event"]) for r in handled_rows(state) if r.get("event")}


def graph(path, params, token):
    """A Graph GET: (body, usage). An unreadable account answers None; any other error stops the run."""
    links = links_module()
    url = f"https://graph.facebook.com/v26.0/{path}?{urllib.parse.urlencode(params)}"
    request = urllib.request.Request(url, headers={"Authorization": f"Bearer {token}"})
    try:
        with urllib.request.urlopen(request, timeout=30) as answer:
            return json.loads(answer.read()), links.usage(answer.headers)
    except urllib.error.HTTPError as e:
        try:
            error = json.loads(e.read()).get("error") or {}
        except ValueError:
            raise Stopped(f"HTTP {e.code} without a JSON answer") from e
        if error.get("code") == links.UNREADABLE:
            return None, links.usage(e.headers)
        raise Stopped(f"Graph error {error.get('code')}/{error.get('error_subcode')}: {error.get('message')}") from e
    except (urllib.error.URLError, TimeoutError) as e:
        raise Stopped(f"no answer: {e}") from e


def public(path):
    return pages(lambda url: http_request(url, headers={"User-Agent": USER_AGENT}), f"{SITE}/api/{path}", pause=PAUSE)


def accounts_ahead(importer, events, today, end):
    """The venues and promoters with an Instagram account and an event ahead, each with its events."""
    handle = links_module().follow.handle
    by_venue = {}
    for e in filter(bookable, events):
        by_venue.setdefault(e["venue"].get("slug"), []).append(e)
    accounts = []
    for x in pages(http_get, f"{importer}/api/admin/venues", pause=PAUSE):
        name = handle(x.get("instagramUrl"))
        if name and by_venue.get(x["slug"]):
            accounts.append({"kind": "venue", "handle": name.lower(), "events": by_venue[x["slug"]]})
    ahead = {x["slug"] for x in public("promoters?sort=upcomingEvents,desc") if x.get("upcomingEventCount")}
    for x in pages(http_get, f"{importer}/api/admin/promoters", pause=PAUSE):
        name = handle(x.get("instagramUrl"))
        if name and x["slug"] in ahead:
            held = public(f"events?promoter={x['slug']}&from={today}&to={end}")
            if held:
                accounts.append({"kind": "promoter", "handle": name.lower(), "events": held})
    for a in accounts:
        a["dates"] = sorted({e["eventDate"] for e in a["events"]})
    return accounts


def refresh(env, state, limit, now):
    links = links_module()
    importer, token = importer_for(env), links.read_token()
    today = now.astimezone(BERLIN).date()
    end = today + datetime.timedelta(days=DAYS_AHEAD)
    events = public(f"events?from={today}&to={end}")
    acts, venues = index(events)
    accounts = accounts_ahead(importer, events, today, end)
    read_log = {r["handle"]: r for r in read_rows(state / "read.tsv", READ_FIELDS)}
    last_read = {h: r["date"] for h, r in read_log.items()}
    tag_ids = {r["tag"]: r["id"] for r in read_rows(state / "tags.tsv", TAG_FIELDS)}
    new, highest, stopped, read = [], 0, None, 0
    try:
        for account in picked(accounts, last_read, today, limit):
            media_fields = "media.limit(10){caption,permalink,timestamp,comments_count}"
            fields = "business_discovery.username(%s){%s}" % (account["handle"], media_fields)
            body, used = graph(links.GRAPH.rsplit("/", 1)[1], {"fields": fields}, token)
            highest, read = max(highest, used), read + 1
            media = ((body or {}).get("business_discovery") or {}).get("media", {}).get("data", [])
            state_now = "alive" if body else "unreadable"
            read_log[account["handle"]] = {"handle": account["handle"], "date": str(today), "state": state_now}
            new += account_rows(account["kind"], account["handle"], media, account["events"], now)
            if highest >= MAX_USAGE:
                stopped = f"Meta reports {highest} % of the rate limit used"
                break
        user = links.GRAPH.rsplit("/", 1)[1]
        for tag in HASHTAGS if not stopped else ():
            if tag not in tag_ids:
                body, used = graph("ig_hashtag_search", {"user_id": user, "q": tag}, token)
                tag_ids[tag] = (body or {}).get("data", [{}])[0].get("id", "")
            if tag_ids[tag]:
                params = {"user_id": user, "fields": "caption,permalink,timestamp,comments_count", "limit": 50}
                body, used = graph(f"{tag_ids[tag]}/recent_media", params, token)
                highest = max(highest, used)
                new += tag_rows(tag, (body or {}).get("data", []), acts, venues, now)
    except Stopped as e:
        stopped = str(e)
    write_rows(state / "read.tsv", READ_FIELDS, list(read_log.values()))
    write_rows(state / "tags.tsv", TAG_FIELDS, [{"tag": t, "id": i} for t, i in tag_ids.items()])
    forget_old(state, today)
    handled = handled_links(state)
    queue = merged(read_rows(state / "queue.tsv", FIELDS), new, handled, now, handled_pairs(state))
    write_rows(state / "queue.tsv", FIELDS, queue)
    counts = ", ".join(f"{sum(r['kind'] == k for r in queue)} {k}" for k in KINDS)
    print(f"{read} of {len(accounts)} accounts read, {len(new)} new matches, usage {highest} %")
    print(f"The queue holds {len(queue)} ({counts})")
    if stopped:
        print(f"Stopped early: {stopped}. Run it again later.", file=sys.stderr)
        return 2
    return 0


def show_next(n, state):
    queue_file = state / "queue.tsv"
    if not queue_file.exists():
        print("No queue yet. Run: scripts/ej.sh up production, then instagram-comments.py refresh")
        return
    rows = due(read_rows(queue_file, FIELDS), handled_links(state), datetime.datetime.now(datetime.UTC), n)
    if not rows:
        print("Nothing to comment on. Run refresh for new posts.")
        return
    for i, r in enumerate(rows, 1):
        comments = f" · {r['comments']} comments" if r.get("comments") else ""
        print(
            f"{i}. [{r['kind']}] {r['account']} · posted {r['posted'][:16].replace('T', ' ')} UTC{comments}"
            f" · event {r['date']}"
        )
        print(f"   {r['permalink']}")
        print(f"   ours: {SITE}/en/events/{r['event']}")
        print(f"   draft: {r['draft']}\n")
    print("Then: instagram-comments.py done <permalink>… or skip <permalink>…")


def mark(links, outcome, state, today):
    forget_old(state, today)
    handled = handled_links(state)
    queued = {r["permalink"]: r for r in read_rows(state / "queue.tsv", FIELDS)}
    new = [x for x in dict.fromkeys(bare(link) for link in links) if x not in handled]
    rows = handled_rows(state)
    for x in new:
        r = queued.get(x, {})
        rows.append(
            {
                "date": str(today),
                "permalink": x,
                "outcome": outcome,
                "account": r.get("account", ""),
                "event": r.get("event", ""),
            }
        )
    write_rows(state / "handled.tsv", HANDLED_FIELDS, rows)
    print(f"{len(new)} marked as {outcome}, {len(handled) + len(new)} handled in all")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    refresh_parser = commands.add_parser("refresh", help="read the accounts and the hashtags, match them to our events")
    add_env_argument(refresh_parser, default="production")
    refresh_parser.add_argument("--limit", type=int, default=ACCOUNTS_PER_RUN, help="read this many accounts at most")
    commands.add_parser("next", help="print the next posts").add_argument("n", nargs="?", type=int, default=PER_RUN)
    for outcome in ("done", "skip"):
        commands.add_parser(outcome, help=f"mark posts as {outcome}").add_argument("links", nargs="+")
    args = parser.parse_args(argv)
    if args.command == "refresh":
        return refresh(args.env, STATE, args.limit, datetime.datetime.now(datetime.UTC))
    if args.command == "next":
        show_next(args.n, STATE)
    else:
        mark(args.links, args.command, STATE, datetime.date.today())
    return 0


if __name__ == "__main__":
    sys.exit(main())

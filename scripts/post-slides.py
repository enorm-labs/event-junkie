#!/usr/bin/env python3
"""Builds an Instagram post, the slides and the caption, in Event Junkie's design. It publishes nothing.

    python3 scripts/post-slides.py draft weekend                    # 1. your picks and suggestions, to a post file
    python3 scripts/post-slides.py build temp/instagram/<post>      # 2. slide-N.jpg and caption.txt beside it
    python3 scripts/post-slides.py posted temp/instagram/<post>     # 3. after the upload, so `due` stops naming it
    python3 scripts/post-slides.py due                              # which post today is for, and what it still needs

`draft` takes the same arguments as `post-picks.py` and writes `temp/instagram/<first day>-<kind>/post.json`. Edit that
file: swap an event by its slug, shorten a title, change the headline or the caption. It never overwrites one.

`build` reads every event again from the public site and stops when one is cancelled, sold out, untimed, gone or on a
day outside the post, so run it again right before the upload. Texts can hold {total} (events in those days, rounded
down to tens), {picks} (events on the slides), {list} (one line per event), {venues} (the Instagram accounts of the
venues, from their pages on the site) and {artists} (the accounts of the acts: up to three per concert or comedy night,
the first-billed act of anything else). With {list} in the caption, each line mentions its own venue and acts, and
{venues} and {artists} hold none.

An event needs only its "slug". "title" replaces the event's own, "note" the genres, "line" adds a sentence under the
title, and "time" and "price" replace what the event says: `build` does not check those two. "look" is ink, paper or uv.

`due` follows the weekly rhythm: Monday `week`, Wednesday `gems`, Thursday `weekend`. What differs is in
`docs/instagram/calendar.tsv`: a `post` row is a big date, due from its day until it is posted or over, in place of the
weekly post. A `skip` row leaves out the weekly post of its day. The folder of a big date is `<from>-<name>`.

`build` requires Node and the frontend's node_modules with Playwright's Chromium (`npx playwright install chromium`).
"""

import argparse
import csv
import datetime
import html
import importlib.util
import json
import pathlib
import re
import subprocess
import sys
import tempfile
import urllib.error
import zoneinfo

ROOT = pathlib.Path(__file__).resolve().parent.parent
FRONTEND = ROOT / "events-frontend"
FONTS = FRONTEND / "node_modules/@fontsource-variable/geist/files"
STAMP = ROOT / "docs/branding/lockup-club-stamp-tagline-en.svg"
STYLES = ROOT / "scripts/post-slides.css"
OUT = ROOT / "temp/instagram"
CALENDAR = ROOT / "docs/instagram/calendar.tsv"
PER_DAY = {"week": 1, "weekend": 5, "gems": 1}
RHYTHM = {0: "week", 2: "gems", 3: "weekend"}
LONG_TITLE = 32
PER_SLIDE = 4
COVER_SIZES = {1: 400, 2: 400}
MAX_SLIDES = 10
MAX_CAPTION = 2200
MAX_MENTIONS = 20
LOOKS = {
    "ink": "--bg:#0b0b0c;--fg:#fff;--dim:#b9b9c0;--hit:#b388ff;--line:#ffffff30",
    "paper": "--bg:#fff;--fg:#0b0b0c;--dim:#55555c;--hit:#7a2be0;--line:#0b0b0c30",
    "uv": "--bg:#7a2be0;--fg:#fff;--dim:#fff;--hit:#fff;--line:#ffffff55",
}
CLOSING = "Times and prices can change, so check with the venue.\n\n{venues}\n{artists}"
# A concert or a comedy night bills few acts. A party can bill a dozen DJs, so it mentions only the first.
ACTS_MENTIONED = {"CONCERT": 3, "COMEDY": 3}
DRAFTS = {
    "week": {
        "look": "ink",
        "inner": ["paper"],
        "text": "One pick a day in Berlin.",
        "end": ("What's\nyour\npick?", "More than {total} events this week. Link in bio."),
        "caption": "This week in Berlin, one pick a day:\n\n{list}\n\n--\nWhat would you pick?\n\n"
        f"More than {{total}} events this week: link in bio.\n{CLOSING}\n\n#berlin #berlinevents #berlinthisweek",
    },
    "weekend": {
        "look": "ink",
        "inner": ["paper", "uv"],
        "text": "{picks} picks for the weekend in Berlin.",
        "end": ("Where\nare you\ngoing?", "More than {total} events this weekend. Link in bio."),
        "caption": "{picks} picks for the weekend in Berlin.\n\nWhere are you going?\n\n"
        f"More than {{total}} events this weekend: link in bio.\n{CLOSING}\n\n#berlin #berlinweekend #berlinnightlife",
    },
    "gems": {
        "look": "paper",
        "inner": ["ink"],
        "title": "Hidden\ngems",
        "text": "{picks} nights this week that are easy to overlook.",
        "end": ("Your\nbest small\nvenue?", "The one that deserves more people."),
        "caption": "{picks} Berlin nights that are easy to overlook:\n\n{list}\n\n--\n"
        f"Which small venue deserves more people?\n\nMore like these: link in bio.\n{CLOSING}\n\n"
        "#berlin #berlintips #berlinkultur #hiddenberlin",
    },
}


def load_picks():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("post_picks", ROOT / "scripts/post-picks.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


picks = load_picks()


def day_of(event):
    return datetime.date.fromisoformat(event["eventDate"])


def span(start, end):
    """The days of a post as its headline: `25–27` over `DEC`, or both months when they differ."""
    if start == end:
        return f"{start.day}\n{start:%b}".upper()
    if start.month == end.month:
        return f"{start.day}–{end.day}\n{start:%b}".upper()
    return f"{start.day} {start:%b}–\n{end.day} {end:%b}".upper()


def draft(kind, days):
    """The post file for the suggested [days]: a slide per day at the weekend, else four events a slide."""
    text = DRAFTS[kind]
    events = [e for day in days.values() for e in day]
    if kind == "weekend":
        groups = [(f"{day:%A} {day.day}", listed) for day, listed in days.items() if listed]
    else:
        chunks = [events[i : i + PER_SLIDE] for i in range(0, len(events), PER_SLIDE)]
        groups = [(heading(day_of(c[0]), day_of(c[-1])), c) for c in chunks]
    inner = text["inner"]
    return {
        "from": min(days).isoformat(),
        "to": max(days).isoformat(),
        "cover": {"look": text["look"], "title": text.get("title") or span(min(days), max(days)), "text": text["text"]},
        "slides": [
            {
                "look": inner[i % len(inner)],
                "title": title,
                "showDay": kind != "weekend",
                "events": [{"slug": e["slug"], "title": e["title"]} for e in listed],
            }
            for i, (title, listed) in enumerate(groups)
        ],
        "end": {"look": text["look"], "title": text["end"][0], "text": text["end"][1]},
        "caption": text["caption"],
    }


def heading(first, last):
    return f"{first:%A}" if first == last else f"{first:%a} to {last:%a}"


def entries(post):
    return [entry for slide in post["slides"] for entry in slide["events"]]


def refusals(post, found):
    """Why the post must not go out as it is, one line per reason."""
    reasons = []
    for entry in entries(post):
        event = found.get(entry["slug"])
        if event is None or not post["from"] <= event["eventDate"] <= post["to"]:
            reasons.append(f"{entry['slug']}: not listed from {post['from']} to {post['to']}")
        elif reason := picks.problem(event):
            # A hand-written time stands in for a missing one, and for nothing else.
            if not (reason == "no start time" and entry.get("time")):
                reasons.append(f"{entry['slug']}: {reason}")
    if len(post["slides"]) + 2 > MAX_SLIDES:
        reasons.append(f"{len(post['slides']) + 2} slides, and Instagram takes {MAX_SLIDES}")
    return reasons


def price(event):
    """The price as a slide shows it: `Free`, `€12`, or `from €9` when the door costs more."""
    if event.get("free"):
        return "Free"
    known = sorted({p for p in (event.get("pricePresale"), event.get("priceBoxOffice")) if p})
    if not known:
        return ""
    return ("from " if len(known) > 1 else "") + picks.money(known[0])


def districts():
    source = (FRONTEND / "src/lib/districts.ts").read_text(encoding="utf-8")
    return dict(re.findall(r"slug: '([^']+)', label: '([^']+)'", source))


def row(entry, event, show_day, labels):
    venue = event["venue"]
    district = labels.get(venue.get("district"), "")
    facts = [f"{day_of(event):%a}" if show_day else "", entry.get("time") or picks.clock(event)]
    facts = " · ".join(x for x in (*facts, entry.get("price") or price(event)) if x)
    note = entry.get("note") or ", ".join((event.get("genreTags") or [])[:2])
    if entry.get("line"):
        note = entry.get("note") or ""
    place = " · ".join(x for x in (venue["name"], "" if district.lower() in venue["name"].lower() else district) if x)
    e = html.escape
    return (
        f"<li><h3>{e(entry.get('title') or event['title'])}</h3>"
        + (f'<p class="line">{e(entry["line"])}</p>' if entry.get("line") else "")
        + f"<p><b>{e(facts)}</b>{e(' · ' + note) if note else ''}</p>"
        + f'<p class="venue">{e(place)}</p></li>'
    )


def page(look, kind, body):
    css = STYLES.read_text(encoding="utf-8").replace("FONTS", FONTS.as_uri())
    return f'<!doctype html><meta charset="utf-8"><style>:root{{{LOOKS[look]}}}{css}</style><body class="{kind}">{body}'


def headline(part, kind, largest, corner, fill):
    stamp = re.search(r"<svg.*</svg>", STAMP.read_text(encoding="utf-8"), re.DOTALL).group(0)
    return page(
        part["look"],
        kind,
        f'<div class="mid"><div class="big" data-max="{largest}">{html.escape(fill(part["title"]))}</div>'
        f'<p class="sub">{html.escape(fill(part["text"]))}</p></div>'
        f'<footer><div class="stamp">{stamp}</div><span>{corner}</span></footer>',
    )


def handle(url):
    """The account an Instagram link names, or none for a link to a post or to anything else."""
    match = re.fullmatch(r"https?://(?:www\.)?instagram\.com/([A-Za-z0-9._]{1,30})/?(?:[?#].*)?", url or "")
    return match.group(1) if match and match.group(1) not in {"p", "reel", "explore", "stories"} else None


def venue_handles(post, found, read):
    """The account of each venue on the slides by the venue's slug, and the names of the venues without one."""
    venues = {found[x["slug"]]["venue"]["slug"]: found[x["slug"]]["venue"]["name"] for x in entries(post)}
    known = {slug: handle(read(slug).get("instagramUrl")) for slug in venues}
    return {s: h for s, h in known.items() if h}, [venues[s] for s, h in known.items() if not h]


def artist_handles(post, found, read_event, read_artist):
    """The accounts of the acts of each event on the slides, as (handle, act) pairs by the event's slug.
    ACTS_MENTIONED says how many acts of an event count, in billing order. An act without an account takes no
    other act's place. The line-up carries no Instagram link, so each act's own page is read."""
    acts = {}
    for entry in entries(post):
        event = found[entry["slug"]]
        lineup = sorted(read_event(entry["slug"]).get("lineup") or [], key=lambda x: x.get("billingOrder") or 0)
        pairs = {}
        for act in lineup[: ACTS_MENTIONED.get(event.get("eventType"), 1)]:
            artist = read_artist(act["artist"]["slug"])
            if name := handle(artist.get("instagramUrl")):
                pairs.setdefault(name, artist.get("name") or name)
        acts[entry["slug"]] = list(pairs.items())
    return acts


def read_artist(slug):
    return picks.http_request(f"{picks.SITE}/api/artists/{slug}", headers={"User-Agent": picks.USER_AGENT})


def read_event(slug):
    return picks.http_request(f"{picks.SITE}/api/events/{slug}", headers={"User-Agent": picks.USER_AGENT})


def read_venue(slug):
    return picks.http_request(f"{picks.SITE}/api/venues/{slug}", headers={"User-Agent": picks.USER_AGENT})


def mentions(caption):
    return len(re.findall(r"(?<!\w)@\w", caption))


def filler(post, found, total, handles=None, acts=None):
    """Replaces {total}, {picks}, {list}, {venues} and {artists} in a text. Any other brace stays as written.
    [handles] is each venue's account by its slug, [acts] each event's (account, act) pairs by its slug. A caption
    with {list} mentions the accounts in each event's line, so {venues} and {artists} hold only what no line does."""
    handles, acts = handles or {}, acts or {}
    listed, inline = [], "{list}" in post.get("caption", "")
    for entry in entries(post):
        event = found[entry["slug"]]
        venue = event["venue"]
        place = handles.get(venue.get("slug"))
        tags = [h for h, _ in acts.get(entry["slug"], ()) if h != place]
        title, name = entry.get("title") or event["title"], venue["name"]
        if inline:
            title += " (" + " ".join(f"@{h}" for h in tags) + ")" if tags else ""
            name += f" (@{place})" if place else ""
        listed.append(f"{day_of(event):%a}: {title} at {name}")
    # `more than` has to stay true when the count is a round number.
    rounded = max(total - 1, 0) // 10 * 10
    values = {"{total}": str(rounded), "{picks}": str(len(listed)), "{list}": "\n\n".join(listed)}
    places = [] if inline else list(dict.fromkeys(handles.values()))
    shown = [] if inline else [h for h in dict.fromkeys(h for x in acts.values() for h, _ in x) if h not in places]
    values["{venues}"] = "Venues: " + " ".join(f"@{h}" for h in places) if places else ""
    values["{artists}"] = "Artists: " + " ".join(f"@{h}" for h in shown) if shown else ""
    return lambda text: re.sub(r"\{(total|picks|list|venues|artists)\}", lambda m: values[m.group(0)], text)


def slides(post, found, fill, labels):
    """The HTML of every slide, the cover and the closing question included."""
    count = len(post["slides"]) + 2
    lines = post["cover"]["title"].count("\n") + 1
    inner = []
    for number, slide in enumerate(post["slides"], 2):
        rows = "".join(row(x, found[x["slug"]], slide.get("showDay"), labels) for x in slide["events"])
        inner.append(
            page(
                slide["look"],
                "few" if len(slide["events"]) <= PER_SLIDE else "list",
                f'<div class="box">{html.escape(slide["title"])}</div><ul>{rows}</ul>'
                f"<footer><span>event-junkie.de</span><span>{number}/{count}</span></footer>",
            )
        )
    return [
        headline(post["cover"], "cover", COVER_SIZES.get(lines, 270), "Swipe →", fill),
        *inner,
        headline(post["end"], "end", 150, "event-junkie.de", fill),
    ]


def render(pages_html, folder):
    """Writes slide-N.jpg into [folder] and returns what does not fit, one line per finding."""
    with tempfile.TemporaryDirectory() as work:
        jobs = []
        for number, content in enumerate(pages_html, 1):
            source = pathlib.Path(work) / f"{number}.html"
            source.write_text(content, encoding="utf-8")
            jobs.append({"html": str(source), "jpg": str(folder / f"slide-{number}.jpg")})
        listing = pathlib.Path(work) / "jobs.json"
        listing.write_text(json.dumps(jobs), encoding="utf-8")
        done = subprocess.run(
            ["node", str(ROOT / "scripts/post-slides.mjs"), str(listing), str(FRONTEND)],
            capture_output=True,
            text=True,
        )
    if done.returncode:
        raise SystemExit(f"the slides did not render:\n{done.stderr.strip()}")
    return [f"{pathlib.Path(r['jpg']).name}: {p}" for r in json.loads(done.stdout) for p in r["problems"]]


def run_draft(args):
    args.per_day = args.per_day or PER_DAY[args.kind]
    picked, days = picks.suggestions(args, picks.SITE)
    if not any(days.values()):
        raise SystemExit("nothing to suggest for these days")
    folder = OUT / f"{min(days)}-{args.kind}"
    target = folder / "post.json"
    if target.exists():
        raise SystemExit(f"{target} exists. Build it, or delete it for a new draft.")
    post = draft(args.kind, days)
    folder.mkdir(parents=True, exist_ok=True)
    write_post(target, post)
    picks.print_days(days, picked, picks.SITE)
    long = [x["title"] for x in entries(post) if len(x["title"]) > LONG_TITLE]
    if long:
        print("\nShorten these titles:\n  " + "\n  ".join(long))
    print(f"\nEdit {target}\nThen: python3 scripts/post-slides.py build {folder.relative_to(ROOT)}")
    return 0


def read_post(path):
    """The post file at [path], a folder or the file itself, and its content."""
    source = path / "post.json" if path.is_dir() else path
    try:
        return source, json.loads(source.read_text(encoding="utf-8"))
    except (OSError, ValueError) as error:
        raise SystemExit(f"cannot read {source}: {error}") from error


def write_post(target, post):
    target.write_text(json.dumps(post, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def read_calendar():
    with CALENDAR.open(encoding="utf-8", newline="") as file:
        return list(csv.DictReader(file, delimiter="\t"))


def due(today, root, calendar):
    """What to do today for the posts under [root], one line per post. Empty on a day without one."""
    day = today.isoformat()
    lines = []
    for entry in calendar:
        if entry["action"] == "post" and entry["due"] <= day <= entry["to"]:
            lines += next_step(root / f"{entry['from']}-{entry['name']}", entry["name"])
    kind = RHYTHM.get(today.weekday())
    skipped = any(e["action"] == "skip" and e["due"] == day and e["name"] == kind for e in calendar)
    if lines or not kind or skipped:
        return lines
    return next_step(root / f"{picks.window(kind, today)[0]}-{kind}", kind)


def next_step(folder, name):
    """The line for one post, or none when it is posted."""
    if not (folder / "post.json").exists():
        return [f"{name}: no draft yet. Run /instagram-post {name}"]
    if read_post(folder)[1].get("posted"):
        return []
    state = "slides ready, to check and publish" if (folder / "slide-1.jpg").exists() else "drafted, no slides yet"
    return [f"{folder.name}: {state}. Run /instagram-post {name}"]


def coming_up(today, calendar):
    """The next big date, so a calendar that ran out shows before a date is missed."""
    later = sorted((e["due"], e["name"]) for e in calendar if e["action"] == "post" and e["due"] > today.isoformat())
    if not later:
        return f"No later big date in {CALENDAR.relative_to(ROOT)}: add the next year's"
    return f"Next big date: {later[0][1]}, due {later[0][0]}"


def berlin_today():
    return datetime.datetime.now(zoneinfo.ZoneInfo("Europe/Berlin")).date()


def run_due(args):
    today, calendar = args.date or berlin_today(), read_calendar()
    print("\n".join(due(today, OUT, calendar)) or "No Instagram post is due today")
    print(coming_up(today, calendar))
    return 0


def run_posted(args):
    source, post = read_post(args.post)
    write_post(source, post | {"posted": berlin_today().isoformat()})
    print(f"{source.parent.name} is marked as posted")
    return 0


def run_build(args):
    source, post = read_post(args.post)
    if not FONTS.is_dir():
        raise SystemExit(
            f"{FONTS} is missing. Run npm ci in events-frontend, or symlink the main checkout's node_modules"
        )
    try:
        listed = picks.fetch_events(picks.SITE, post["from"], post["to"])
    except (urllib.error.URLError, OSError) as error:
        raise SystemExit(f"cannot read {picks.SITE}: {error}") from error
    found = {e["slug"]: e for e in listed}
    if reasons := refusals(post, found):
        raise SystemExit("No slides written. Fix these in the post file:\n  " + "\n  ".join(reasons))

    handles, without = {}, []
    if "{venues}" in post["caption"] or "{list}" in post["caption"]:
        try:
            handles, without = venue_handles(post, found, read_venue)
        except (urllib.error.URLError, OSError) as error:
            raise SystemExit(f"cannot read a venue on {picks.SITE}: {error}") from error
    acts = {}
    if "{artists}" in post["caption"] or "{list}" in post["caption"]:
        try:
            acts = artist_handles(post, found, read_event, read_artist)
        except (urllib.error.URLError, OSError) as error:
            raise SystemExit(f"cannot read an event on {picks.SITE}: {error}") from error
    total = sum(e.get("status") == "SCHEDULED" and not e.get("soldOut") for e in listed)
    fill = filler(post, found, total, handles, acts)
    # A post whose venues have no account leaves no gap where their line was.
    caption = re.sub(r"\n{3,}", "\n\n", fill(post["caption"])).strip() + "\n"
    if mentions(caption) > MAX_MENTIONS:
        raise SystemExit(f"No slides written. {mentions(caption)} mentions, and Instagram takes {MAX_MENTIONS}")
    folder = source.resolve().parent
    # A shorter post leaves no slide of the longer one behind.
    for old in folder.glob("slide-*.jpg"):
        old.unlink()
    problems = render(slides(post, found, fill, districts()), folder)
    (folder / "caption.txt").write_text(caption, encoding="utf-8")
    if len(caption) > MAX_CAPTION:
        problems.append(f"caption.txt: {len(caption)} characters, and Instagram takes {MAX_CAPTION}")
    for entry in entries(post):
        if found[entry["slug"]].get("assumedStartTime"):
            print(f"Check the time, the venue states none: {entry['slug']}")
    if without:
        print(f"Not mentioned, no Instagram account on the site: {', '.join(without)}")
    for name, act in dict(pair for pairs in acts.values() for pair in pairs).items():
        print(f"Mentioned as an act, check it is theirs: @{name} for {act}")
    print(f"{len(post['slides']) + 2} slides and caption.txt in {folder}")
    if problems:
        print("Does not fit:\n  " + "\n  ".join(problems), file=sys.stderr)
        return 1
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    picks.add_arguments(commands.add_parser("draft", help="write a post file from your picks and the suggestions"))
    build = commands.add_parser("build", help="check the events and render the slides and the caption")
    build.add_argument("post", type=pathlib.Path, help="the folder of the post, or its post.json")
    posted = commands.add_parser("posted", help="mark a post as uploaded")
    posted.add_argument("post", type=pathlib.Path, help="the folder of the post, or its post.json")
    today = commands.add_parser("due", help="print which post today is for; read-only")
    today.add_argument("--date", type=datetime.date.fromisoformat, help="another day than today")
    args = parser.parse_args()
    return {"draft": run_draft, "build": run_build, "posted": run_posted, "due": run_due}[args.command](args)


if __name__ == "__main__":
    raise SystemExit(main())

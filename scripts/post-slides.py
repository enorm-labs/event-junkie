#!/usr/bin/env python3
"""Builds an Instagram post, the slides and the caption, in Event Junkie's design. It publishes nothing.

    python3 scripts/post-slides.py draft weekend                    # 1. your picks and suggestions, to a post file
    python3 scripts/post-slides.py build temp/instagram/<post>      # 2. slide-N.jpg and caption.txt beside it
    python3 scripts/post-slides.py rotate temp/instagram/<post>     # a post written by hand: the grounds of the turn
    python3 scripts/post-slides.py posted temp/instagram/<post>     # 3. after the upload, so `due` stops naming it
    python3 scripts/post-slides.py due                              # which post today is for, and what it still needs

`draft` takes the same arguments as `post-picks.py` and writes `temp/instagram/<first day>-<kind>/post.json`. Edit that
file: swap an event by its slug, shorten a title, change the headline or the caption. It never overwrites one.

`build` reads every event again from the public site and stops when one is cancelled, sold out, untimed, gone or on a
day outside the post, so run it again right before the upload. Texts can hold {total} (events in those days, rounded
down to tens), {picks} (events on the slides), {list} (one line per event), {venues} (the Instagram accounts of the
venues, from their pages on the site) and {artists} (the accounts of the acts: up to three per concert or comedy night,
the first-billed act of anything else). With {list} in the caption, each line mentions its own venue and acts, and
{venues} and {artists} hold none. {photo} credits the cover photo, which the slide does not.

"cover" can take a "photo": "image" (an https URL, or a file in the post folder), "place", "author", "licence" (an
SPDX id: CC0-1.0, PD or CC-BY-*), "source" (the file page) and "layout" (band or full). `draft` proposes a venue's
photo from the site. `build` writes the cover in that layout as slide-1.jpg, and in the other as cover-alt.jpg.

An event needs only its "slug". "title" replaces the event's own, "note" the genres, "line" adds a sentence under the
title, and "time" and "price" replace what the event says: `build` does not check those two. "look" is ink, paper or uv.

A `fresh` post covers the events added to the site in the last 7 days, on any later date, so its slides and its list
show each event's date. Its draft needs the forward that `scripts/ej.sh up production` opens.

`due` reads the whole schedule from `docs/instagram/calendar.tsv`. A `weekly` row names a weekday and the post kind
due on it. A `post` row is a big date, due from its day until it is posted, over, or a week old, in place of the
weekly post. A `skip` row leaves out the weekly post of its day. The folder of a big date is `<from>-<name>`.

`rotate` gives a post the grounds of the turn: the cover the one after the last published post's, the end slide the
next, and the list slides the third. `draft` does it by itself. Run it on a post written by hand, such as a big date,
before its build. `build` names a post that breaks the turn.

`build` requires Node and the frontend's node_modules with Playwright's Chromium (`npx playwright install chromium`).
"""

import argparse
import csv
import datetime
import functools
import html
import importlib.util
import json
import pathlib
import re
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
import zoneinfo

ROOT = pathlib.Path(__file__).resolve().parent.parent
FRONTEND = ROOT / "events-frontend"
FONTS = FRONTEND / "node_modules/@fontsource-variable/geist/files"
STAMP = ROOT / "docs/branding/lockup-club-stamp-tagline-en.svg"
STYLES = ROOT / "scripts/post-slides.css"
OUT = ROOT / "temp/instagram"
CALENDAR = ROOT / "docs/instagram/calendar.tsv"
PER_DAY = {"week": 1, "weekend": 5, "gems": 1, "fresh": 9}
WEEKDAYS = ("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
# A big date stops being due a week after its day, so a post nobody made does not hold back the weekly ones.
DUE_DAYS = 7
LONG_TITLE = 32
PER_SLIDE = 4
# A fresh event carries a line under its title, so four do not fit. Nine fresh events fill three slides.
PER_FRESH_SLIDE = 3
COVER_SIZES = {1: 400, 2: 400}
MAX_SLIDES = 10
MAX_CAPTION = 2200
MAX_MENTIONS = 20
LOOKS = {
    "ink": "--bg:#0b0b0c;--fg:#fff;--dim:#b9b9c0;--hit:#b388ff;--line:#ffffff30;--tint:#7a2be0",
    "paper": "--bg:#fff;--fg:#0b0b0c;--dim:#55555c;--hit:#7a2be0;--line:#0b0b0c30;--tint:#7a2be0",
    # A violet photo would melt into the violet ground, so this one stays grey.
    "uv": "--bg:#7a2be0;--fg:#fff;--dim:#fff;--hit:#fff;--line:#ffffff55;--tint:transparent",
}
# The covers take turns, so two posts in a row never show the same ground on the profile grid.
ROTATION = ("ink", "paper", "uv")
SITE = "event-junkie.de"
CLOSING = "Times and prices can change, so check with the venue.\n\n{venues}\n{artists}\n{photo}"
# A credit is all these ask for. Share-alike would put the whole slide under the photo's licence.
FREE_LICENCE = re.compile(r"CC0-1\.0|PD|CC-BY-\d\.\d(-[A-Z]{2})?")
LAYOUTS = ("band", "full")
PHOTO_FIELDS = ("image", "place", "author", "licence", "source")
# A concert or a comedy night bills few acts. A party can bill a dozen DJs, so it mentions only the first.
ACTS_MENTIONED = {"CONCERT": 3, "COMEDY": 3}
DRAFTS = {
    "week": {
        "look": "ink",
        "inner": ["paper"],
        "text": "One pick a day in Berlin.",
        "end": ("What's\nyour\npick?", "More than {total} events this week at event-junkie.de"),
        "caption": "This week in Berlin, one pick a day:\n\n{list}\n\n--\nWhat would you pick?\n\n"
        f"More than {{total}} events this week: link in bio.\n{CLOSING}\n\n#berlin #berlinevents #berlinthisweek",
    },
    "weekend": {
        "look": "ink",
        "inner": ["paper", "uv"],
        "text": "{picks} picks for the weekend in Berlin.",
        "end": ("Where\nare you\ngoing?", "More than {total} events this weekend at event-junkie.de"),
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
    "fresh": {
        "look": "uv",
        "inner": ["ink", "paper"],
        "title": "New on\nEvent Junkie",
        "text": "{picks} Berlin dates added this week.",
        "end": ("Which\none is\nyours?", "New events every day at event-junkie.de"),
        "caption": "New on Event Junkie this week, {picks} Berlin dates:\n\n{list}\n\n--\n"
        f"Which one are you going to?\n\nEvery event: link in bio.\n{CLOSING}\n\n"
        "#berlin #berlinevents #berlinconcerts #newinberlin",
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
    if kind == "fresh":
        chunks = [events[i : i + PER_FRESH_SLIDE] for i in range(0, len(events), PER_FRESH_SLIDE)]
        groups = [(months(day_of(c[0]), day_of(c[-1])), c) for c in chunks]
    elif kind == "weekend":
        groups = [(f"{day:%A} {day.day}", listed) for day, listed in days.items() if listed]
    else:
        chunks = [events[i : i + PER_SLIDE] for i in range(0, len(events), PER_SLIDE)]
        groups = [(heading(day_of(c[0]), day_of(c[-1])), c) for c in chunks]
    inner = text["inner"]
    last = max(day_of(e) for e in events) if kind == "fresh" else max(days)
    return {
        **({"kind": kind} if kind == "fresh" else {}),
        "from": min(days).isoformat(),
        "to": last.isoformat(),
        "cover": {"look": text["look"], "title": text.get("title") or span(min(days), max(days)), "text": text["text"]},
        "slides": [
            {
                "look": inner[i % len(inner)],
                "title": title,
                "showDay": "date" if kind == "fresh" else kind != "weekend",
                "events": [{"slug": e["slug"], "title": e["title"]} for e in listed],
            }
            for i, (title, listed) in enumerate(groups)
        ],
        "end": {"look": text["look"], "title": text["end"][0], "text": text["end"][1]},
        "caption": text["caption"],
    }


def heading(first, last):
    return f"{first:%A}" if first == last else f"{first:%a} to {last:%a}"


def months(first, last):
    """The months a slide of a `fresh` post spans: `January`, or `Jan to Mar`."""
    return f"{first:%B}" if (first.year, first.month) == (last.year, last.month) else f"{first:%b} to {last:%b}"


def when(event, long):
    """The day of an event: `Fri`, or `Fri 16 Jan` when the post spans more than a week."""
    day = day_of(event)
    return f"{day:%a} {day.day} {day:%b}" if long else f"{day:%a}"


def spans_weeks(post):
    first, last = (datetime.date.fromisoformat(post[k]) for k in ("from", "to"))
    return (last - first).days > picks.SUNDAY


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


@functools.cache
def type_labels():
    """The event types as the site names them in English. `Other` says nothing, so a row leaves it out."""
    labels = json.loads((FRONTEND / "src/i18n/messages/en/eventType.json").read_text(encoding="utf-8"))
    return {k: v for k, v in labels.items() if k != "OTHER"}


def note_of(entry, event):
    """What a row says after the time: the type and a genre, the type alone under a line, or the hand-written note."""
    kind = type_labels().get(event.get("eventType"), "")
    genres = (event.get("genreTags") or [])[: 1 if kind else 2]
    default = kind if entry.get("line") else " · ".join(x for x in (kind, ", ".join(genres)) if x)
    return entry.get("note") or default


def districts():
    source = (FRONTEND / "src/lib/districts.ts").read_text(encoding="utf-8")
    return dict(re.findall(r"slug: '([^']+)', label: '([^']+)'", source))


def row(entry, event, show_day, labels):
    venue = event["venue"]
    district = labels.get(venue.get("district"), "")
    facts = [when(event, show_day == "date") if show_day else "", entry.get("time") or picks.clock(event)]
    facts = " · ".join(x for x in (*facts, entry.get("price") or price(event)) if x)
    note = note_of(entry, event)
    place = " · ".join(x for x in (venue["name"], "" if district.lower() in venue["name"].lower() else district) if x)
    e = html.escape
    return (
        f"<li><h3>{e(entry.get('title') or event['title'])}</h3>"
        + (f'<p class="line">{e(entry["line"])}</p>' if entry.get("line") else "")
        + f"<p><b>{e(facts)}</b>{e(' · ' + note) if note else ''}</p>"
        + f'<p class="venue">{e(place)}</p></li>'
    )


def page(look, kind, body, style=""):
    css = STYLES.read_text(encoding="utf-8").replace("FONTS", FONTS.as_uri())
    style = f' style="{html.escape(style)}"' if style else ""
    head = f'<!doctype html><meta charset="utf-8"><style>:root{{{LOOKS[look]}}}{css}</style>'
    return f'{head}<body class="{kind}"{style}>{body}'


def headline(part, kind, largest, corner, fill, photo=None, layout=None):
    """A cover or an end slide. [photo] is the cover photo's local file, shown in [layout]; the caption credits it."""
    stamp = re.search(r"<svg.*</svg>", STAMP.read_text(encoding="utf-8"), re.DOTALL).group(0)
    style = ""
    if photo:
        kind, style = f"{kind} {layout}", f"--photo:url('{photo.as_uri()}')"
    return page(
        part["look"],
        kind,
        f'<div class="mid"><div class="big" data-max="{largest}">{html.escape(fill(part["title"]))}</div>'
        f'<p class="sub">{whole_address(html.escape(fill(part["text"])))}</p></div>'
        f'<footer><div class="stamp">{stamp}</div><span>{corner}</span></footer>',
        style,
    )


def whole_address(text):
    """[text] with the site's address kept on one line, so it never breaks at its hyphen."""
    return text.replace(SITE, f'<span class="whole">{SITE}</span>')


def licence_name(spdx):
    """The licence as a credit names it: CC BY 2.0, CC0, public domain."""
    return {"CC0-1.0": "CC0", "PD": "public domain"}.get(spdx) or spdx.replace("-", " ")


def caption_credit(photo):
    licence = licence_name(photo["licence"])
    return f"📷 {photo['place']} by {photo['author']}, {licence}, cropped: {photo['source']}"


def photo_problems(post):
    """Why the cover photo cannot go out, one line per reason. A post without one has none."""
    photo = post["cover"].get("photo")
    if not photo:
        return []
    reasons = [f"cover.photo: no {f}" for f in PHOTO_FIELDS if not photo.get(f)]
    if photo.get("licence") and not FREE_LICENCE.fullmatch(photo["licence"]):
        reasons.append(f"cover.photo: {photo['licence']} is not CC0, public domain or CC BY")
    if photo.get("layout", "band") not in LAYOUTS:
        reasons.append(f"cover.photo: layout is band or full, not {photo['layout']}")
    image = photo.get("image") or ""
    if not image.startswith("https://") and ("/" in image or "\\" in image):
        reasons.append("cover.photo: image is an https URL or a file name in the post folder")
    if "{photo}" not in post["caption"]:
        reasons.append("cover.photo: the caption has no {photo}, so the photo would go uncredited")
    return reasons


def photo_file(photo, folder):
    """The cover photo as a local file: a URL is fetched into the post folder on every build."""
    if not photo["image"].startswith("https://"):
        return folder / photo["image"]
    request = urllib.request.Request(photo["image"], headers={"User-Agent": picks.USER_AGENT})
    target = folder / "cover-photo.jpg"
    with urllib.request.urlopen(request, timeout=30) as answer:
        target.write_bytes(answer.read())
    return target


def venue_photos(post, found, read):
    """The cover photos the post's venues offer on the site, in the order of their first event."""
    slugs = dict.fromkeys(found[x["slug"]]["venue"]["slug"] for x in entries(post))
    return [photo for photo in (venue_photo(read(slug)) for slug in slugs) if photo]


def venue_photo(venue):
    """The cover photo a venue's page on the site offers, or none when it has none under a free licence."""
    if not (venue.get("imageUrl") and FREE_LICENCE.fullmatch(venue.get("imageLicenceId") or "")):
        return None
    return {
        "image": picks.SITE + venue["imageUrl"].replace("/768.jpg", "/1536.jpg"),
        "place": venue["name"],
        "author": venue.get("imageAttribution") or "",
        "licence": venue["imageLicenceId"],
        "source": venue.get("imageSourceUrl") or "",
        "layout": "band",
    }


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
    """Replaces {total}, {picks}, {list}, {venues}, {artists} and {photo} in a text. Any other brace stays as written.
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
        line = f"\n{entry['line']}" if entry.get("line") else ""
        listed.append(f"{when(event, spans_weeks(post))}: {title} at {name}{line}")
    # `more than` has to stay true when the count is a round number.
    rounded = max(total - 1, 0) // 10 * 10
    values = {"{total}": str(rounded), "{picks}": str(len(listed)), "{list}": "\n\n".join(listed)}
    places = [] if inline else list(dict.fromkeys(handles.values()))
    shown = [] if inline else [h for h in dict.fromkeys(h for x in acts.values() for h, _ in x) if h not in places]
    values["{venues}"] = "Venues: " + " ".join(f"@{h}" for h in places) if places else ""
    values["{artists}"] = "Artists: " + " ".join(f"@{h}" for h in shown) if shown else ""
    photo = post["cover"].get("photo")
    values["{photo}"] = caption_credit(photo) if photo else ""
    return lambda text: re.sub(r"\{(total|picks|list|venues|artists|photo)\}", lambda m: values[m.group(0)], text)


def slides(post, found, fill, labels, photo=None):
    """The HTML of every slide, the cover and the closing question included. [photo] is the cover photo's file."""
    count = len(post["slides"]) + 2
    inner = []
    for number, slide in enumerate(post["slides"], 2):
        rows = "".join(row(x, found[x["slug"]], slide.get("showDay"), labels) for x in slide["events"])
        inner.append(
            page(
                slide["look"],
                "few" if len(slide["events"]) <= PER_SLIDE else "list",
                f'<div class="box">{html.escape(slide["title"])}</div><ul>{rows}</ul>'
                f"<footer><span>{SITE}</span><span>{number}/{count}</span></footer>",
            )
        )
    return [
        cover(post, fill, photo, post["cover"].get("photo", {}).get("layout", "band")),
        *inner,
        # A reshare does not carry our bio, so the end slide names the address once: in its text, or under the stamp.
        headline(post["end"], "end", 150, "" if SITE in post["end"]["text"] else SITE, fill),
    ]


def cover(post, fill, photo, layout):
    lines = post["cover"]["title"].count("\n") + 1
    return headline(post["cover"], "cover", COVER_SIZES.get(lines, 270), "Swipe →", fill, photo, layout)


def render(pages_html, folder, extra=None):
    """Writes slide-N.jpg into [folder], and [extra] as cover-alt.jpg. Returns what does not fit, one line each."""
    named = [(f"slide-{n}.jpg", content) for n, content in enumerate(pages_html, 1)]
    named += [("cover-alt.jpg", extra)] if extra else []
    with tempfile.TemporaryDirectory() as work:
        jobs = []
        for number, (name, content) in enumerate(named, 1):
            source = pathlib.Path(work) / f"{number}.html"
            source.write_text(content, encoding="utf-8")
            jobs.append({"html": str(source), "jpg": str(folder / name)})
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


def last_posted(root, besides=None):
    """The folder and cover look of the post published last under [root], leaving out [besides]. None without one."""
    posted = []
    for source in root.glob("*/post.json"):
        if source.parent != besides and (post := json.loads(source.read_text(encoding="utf-8"))).get("posted"):
            posted.append((post["posted"], source.parent.name, post["cover"]["look"]))
    return max(posted)[1:] if posted else None


def next_look(last):
    """The cover look after [last] in [ROTATION]."""
    return ROTATION[(ROTATION.index(last) + 1) % len(ROTATION)] if last in ROTATION else ROTATION[0]


def rotate(post, look):
    """[post] with one ground per role: [look] on the cover, the next one on the end, the third on the inner slides."""
    end = next_look(look)
    inner = next_look(end)
    slides = [s | {"look": inner} for s in post["slides"]]
    return post | {"cover": post["cover"] | {"look": look}, "end": post["end"] | {"look": end}, "slides": slides}


def role_faults(post):
    """What breaks the rule of one ground per role: the cover, the end slide and the list slides each in its own."""
    cover, end = post["cover"]["look"], post["end"]["look"]
    inner = {s["look"] for s in post["slides"]}
    faults = []
    if end == cover:
        faults.append(f"the end slide has the cover's ground, {cover}")
    if len(inner) > 1:
        faults.append(f"the list slides take {len(inner)} grounds: {', '.join(sorted(inner))}")
    if inner & {cover, end}:
        faults.append(f"a list slide repeats the cover or the end slide: {', '.join(sorted(inner & {cover, end}))}")
    return faults


def run_draft(args):
    args.per_day = args.per_day or PER_DAY[args.kind]
    picked, days = picks.suggestions(args, picks.SITE)
    if not any(days.values()):
        raise SystemExit("nothing to suggest for these days")
    folder = OUT / f"{min(days)}-{args.kind}"
    target = folder / "post.json"
    if target.exists():
        raise SystemExit(f"{target} exists. Build it, or delete it for a new draft.")
    last = last_posted(OUT)
    post = rotate(draft(args.kind, days), next_look(last and last[1]))
    try:
        offered = venue_photos(post, {e["slug"]: e for day in days.values() for e in day}, read_venue)
    except (urllib.error.URLError, OSError) as error:
        raise SystemExit(f"cannot read a venue on {picks.SITE}: {error}") from error
    if offered:
        post["cover"]["photo"] = offered[0]
    folder.mkdir(parents=True, exist_ok=True)
    write_post(target, post)
    picks.print_days(days, picked, picks.SITE)
    if offered:
        others = ", ".join(x["place"] for x in offered[1:]) or "none"
        print(f"\nCover photo: {offered[0]['place']}. Other venues with a free photo: {others}")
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


def weekly(calendar):
    """The kind of post due on each weekday, by its number (Monday is 0), from the calendar's `weekly` rows."""
    return {WEEKDAYS.index(e["due"]): e["name"] for e in calendar if e["action"] == "weekly"}


def due(today, root, calendar):
    """What to do today for the posts under [root], one line per post. Empty on a day without one."""
    day = today.isoformat()
    lines = []
    for entry in calendar:
        if entry["action"] != "post":
            continue
        week_on = (datetime.date.fromisoformat(entry["due"]) + datetime.timedelta(DUE_DAYS)).isoformat()
        if entry["due"] <= day <= min(entry["to"], week_on):
            lines += next_step(root / f"{entry['from']}-{entry['name']}", entry["name"], entry["note"])
    rows = {WEEKDAYS.index(e["due"]): e for e in calendar if e["action"] == "weekly"}
    kind = rows[today.weekday()]["name"] if today.weekday() in rows else None
    skipped = any(e["action"] == "skip" and e["due"] == day and e["name"] == kind for e in calendar)
    if lines or not kind or skipped:
        return lines
    return next_step(root / f"{picks.window(kind, today)[0]}-{kind}", kind, rows[today.weekday()]["note"])


def next_step(folder, name, note=""):
    """The line for one post, or none when it is posted. A post without a draft carries its calendar row's [note]."""
    if not (folder / "post.json").exists():
        return [f"{name}: no draft yet. Run /instagram-post {name}" + (f". {note}" if note else "")]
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


def run_rotate(args):
    source, post = read_post(args.post)
    if post.get("posted"):
        raise SystemExit(f"{source.parent.name} is posted already")
    last = last_posted(OUT, source.resolve().parent)
    turned = rotate(post, next_look(last and last[1]))
    write_post(source, turned)
    inner = turned["slides"][0]["look"] if turned["slides"] else "none"
    print(f"{source.parent.name}: cover {turned['cover']['look']}, list slides {inner}, end {turned['end']['look']}")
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
        if post.get("kind") == "fresh":
            public = lambda u: picks.http_request(u, headers={"User-Agent": picks.USER_AGENT})  # noqa: E731
            wanted = {x["slug"] for x in entries(post)}
            listed = picks.newest_listed(public, f"{picks.SITE}/api/events?from={post['from']}", wanted)
        else:
            listed = picks.fetch_events(picks.SITE, post["from"], post["to"])
    except (urllib.error.URLError, OSError) as error:
        raise SystemExit(f"cannot read {picks.SITE}: {error}") from error
    found = {e["slug"]: e for e in listed}
    if reasons := refusals(post, found) + photo_problems(post):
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
    photo, extra = None, None
    if chosen := post["cover"].get("photo"):
        try:
            photo = photo_file(chosen, folder)
        except (urllib.error.URLError, OSError) as error:
            raise SystemExit(f"No slides written. Cannot read the cover photo {chosen['image']}: {error}") from error
        if not photo.is_file():
            raise SystemExit(f"No slides written. The cover photo {photo} is missing")
        other = next(x for x in LAYOUTS if x != chosen.get("layout", "band"))
        extra = cover(post, fill, photo, other)
    # A shorter post, or one without a photo, leaves no slide of the one before behind.
    for old in [*folder.glob("slide-*.jpg"), folder / "cover-alt.jpg"]:
        old.unlink(missing_ok=True)
    problems = render(slides(post, found, fill, districts(), photo), folder, extra)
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
    if chosen:
        print(f"Photo by {chosen['author']}. Check it shows {chosen['place']} and no one up close")
        print(f"slide-1.jpg is the {chosen.get('layout', 'band')} layout, cover-alt.jpg the {other}")
    if (last := last_posted(OUT, folder)) and last[1] == post["cover"]["look"]:
        print(
            f"The last post, {last[0]}, has a {last[1]} cover too. Run: python3 scripts/post-slides.py rotate {folder}"
        )
    if faults := role_faults(post):
        print(f"One ground per role: {'; '.join(faults)}. Run: python3 scripts/post-slides.py rotate {folder}")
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
    turn = commands.add_parser("rotate", help="give a post the grounds of the turn, one per role")
    turn.add_argument("post", type=pathlib.Path, help="the folder of the post, or its post.json")
    posted = commands.add_parser("posted", help="mark a post as uploaded")
    posted.add_argument("post", type=pathlib.Path, help="the folder of the post, or its post.json")
    today = commands.add_parser("due", help="print which post today is for; read-only")
    today.add_argument("--date", type=datetime.date.fromisoformat, help="another day than today")
    args = parser.parse_args()
    run = {"draft": run_draft, "build": run_build, "rotate": run_rotate, "posted": run_posted, "due": run_due}
    return run[args.command](args)


if __name__ == "__main__":
    raise SystemExit(main())

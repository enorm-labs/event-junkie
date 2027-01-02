#!/usr/bin/env python3
"""Builds an Instagram post, the slides and the caption, in Event Junkie's design. It publishes nothing.

    python3 scripts/post-slides.py draft weekend                    # 1. your picks and suggestions, to a post file
    python3 scripts/post-slides.py build $IG/<post>                 # 2. slide-N.jpg and caption.txt beside it
    python3 scripts/post-slides.py rotate $IG/<post>                # a post written by hand: the grounds of the turn
    python3 scripts/post-slides.py posted $IG/<post>                # 3. after the upload, so `due` stops naming it
    python3 scripts/post-slides.py due                              # which post today is for, and what it still needs

$IG is `~/.local/state/event-junkie/instagram`, outside the checkout (see OUT below). `draft` takes the same arguments
as `post-picks.py` and writes `$IG/<first day>-<kind>/post.json`. Edit that file: swap an event by its slug, shorten
a title, change the headline or the caption. It never overwrites one.
Each slide carries the same number of events, give or take one. A `gems` draft takes 8 events over its days, each
venue once, on two slides of four. `draft` leaves out what a post of the last 7 days or the last post showed.

`build` reads every event again from the public site and stops when one is cancelled, sold out, untimed, gone or on a
day outside the post, so run it again right before the upload. Texts can hold {total} (events in those days, rounded
down to tens), {picks} (events on the slides), {list} (the events under a heading per day), {dates} (the post's days,
such as "1 to 4 January"), {venues} (the Instagram accounts of the venues, from their pages on the site) and {artists}
(the accounts of the acts: up to three per concert or comedy night, the first-billed act of anything else, then the
promoters that host it). With {list} in the caption, each line mentions
its own venue, acts and promoters, and {venues} and {artists} hold none. {photo} credits the cover photo, which the
slide does not.

"cover" can take a "photo": "image" (an https URL, or a file in the post folder), "place", "author", "licence" (an
SPDX id: CC0-1.0, PD or CC-BY-*), "source" (the file page) and "layout" (band or full). `draft` proposes a venue's
photo from the site. `build` writes the cover in that layout as slide-1.jpg, and in the other as cover-alt.jpg.

"cover" can take a "motif" for a big date, one of MOTIFS, drawn in the look's colours; a spotlight's draft sets its
subject's. It takes a
strip above the headline. A cover photo leaves it out: on a photo the motif is lost, and the photo shows the date.
"cover" can take a "backdrop", one of BACKDROPS, drawn across the whole cover behind the text, over a photo too. A
`gems` draft sets "radar".

An event needs only its "slug". "title" replaces the event's own, "note" the genres, "line" adds a sentence under the
title in the caption, and on the slides of a `fresh` post only. "time" and "price" replace what the event says: `build`
does not check those two. "look" is ink, paper or uv.
"hosts": true tags the event's promoters in the caption. Without it, `build` names the promoter accounts it leaves out.

A `fresh` post covers the events added to the site in the last 7 days, on any later date, so its slides and its list
show each event's date. Its draft needs the forward that `scripts/ej.sh up production` opens.

A `spotlight` post shows the free events, the open stages, one event type, a genre family or a genre over four weeks,
two events a week: `draft spotlight free`, `draft spotlight open-stages`, `draft spotlight comedy`, `draft spotlight
rock` (Rock & Indie, every genre of the family) or `draft spotlight jazz`. Its folder is
`<first day>-spotlight-<subject>`, and `build` refuses an event that is not its subject. Its {total} counts its
subject only.

A `month` post shows the next month's highlights, a slide a week with three events, each with its date: `draft
month`, or `draft month --from <a day of the month>`. Its cover names the month, and its {total} counts the month.

A `tonight` story is one image of 1080 × 1920 with four of today's events from 17:00 on: `draft tonight`, or
`draft tonight --from <day>`. Its file holds "look", "title", "events" and "caption", one short line that answers the
title. The draft leaves it empty, and `build` says so. `build` writes slide-1.jpg and caption.txt, and prints the
caption with the address and the text of the link sticker. The operator uploads the story in the app with both, because
Instagram adds no sticker to a live story, and then runs `posted`. A story is not on the profile grid, so it takes no
turn of the grounds and has no end slide.

A `numbers` post counts the week's events from the public site: the total, the free ones, the busiest day, the three
biggest types and genre families, and the events for children. Its texts hold the numbers in braces, such as {count} or
{busiest_day}, and `build` counts them again, so no number is typed. A slide whose number the week lacks is left out
of the draft, and `build` refuses it. A fact goes last only when the operator adds it as {"stat": "district"}:
`draft` prints this week's. The facts are the busiest district, the span of ticket prices, the open stages, day
against night, and a party of three days or more.

`due` reads the whole schedule from `docs/instagram/calendar.tsv`. A `weekly` row names a weekday and the post kind
due on it. A `story` row names a weekday whose `tonight` story is due, beside its post. A `post` row is a big date,
due from its day until it is posted, over, or a week old, in place of the weekly post. A `skip` row leaves out the
weekly post of its day. The folder of a big date is `<from>-<name>`.

`rotate` gives a post the grounds of the turn: the cover the one after the last published post's, the end slide the
next, and the list slides the third. `draft` does it by itself. Run it on a post written by hand, such as a big date,
before its build. `build` names a post that breaks the turn.

`build` requires Node and the frontend's node_modules with Playwright's Chromium (`npx playwright install chromium`).
"""

import argparse
import collections
import csv
import datetime
import functools
import html
import importlib.util
import json
import math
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
# The posts with their posted dates, the follow queue and the link answers outlive a checkout, so they are kept outside
# it: every worktree sees one copy, and `git clean` cannot reach them. They never go into git (an act's handle is
# personal data); the machine's backup keeps them. The slides are kept only PRUNE_DAYS after the post went out.
OUT = pathlib.Path.home() / ".local/state/event-junkie/instagram"
PRUNE_DAYS = 14
CALENDAR = ROOT / "docs/instagram/calendar.tsv"
PER_DAY = {"week": 1, "weekend": 5, "fresh": 9, "spotlight": 2, "tonight": 4, "month": 3}
# A kind drafted as a count for the whole post, spread over its days: two slides of four.
PICKS = {"gems": 8}
WEEKDAYS = ("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
# A big date stops being due a week after its day, so a post nobody made does not hold back the weekly ones.
DUE_DAYS = 7
LONG_TITLE = 32
PER_SLIDE = 4
# A fresh event carries a line under its title, so four do not fit. Nine fresh events fill three slides.
PER_FRESH_SLIDE = 3
COVER_SIZES = {1: 400, 2: 400}
MAX_SLIDES = 10
# A story is 9:16 (post-slides.mjs names the source). The list ends above Instagram's reply bar, beside the sticker.
STORY = {"height": 1920, "limit": 1540}
# The text the link sticker shows in place of the bare address.
STICKER_TEXT = "ALL OF TONIGHT"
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
# The motifs are drawn here, so they carry no licence. Each is a different shape, so none depends on its colour.
MOTIF_BOX = (912, 260)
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
        "title": "Under\nthe radar",
        "backdrop": "radar",
        # The post runs on a Wednesday and its days can reach into the next week, so it names them.
        "text": "{picks} events from {dates} you might not know about.",
        "end": ("Found\nsomething\nnew?", "Every event is on event-junkie.de"),
        "caption": "{picks} Berlin events worth a look, {dates}:\n\n{list}\n\n--\n"
        f"Which one would you add?\n\nMore like these: link in bio.\n{CLOSING}\n\n"
        "#berlin #berlintips #berlinkultur",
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
    "month": {
        "look": "ink",
        "inner": ["paper"],
        "text": "{picks} picks for the month.",
        "end": ("What goes\nin your\ncalendar?", "More than {total} events in {month} at event-junkie.de"),
        "caption": "{month} in Berlin, {picks} picks for the month:\n\n{list}\n\n--\nWhat goes in your calendar?\n\n"
        f"More than {{total}} events in {{month}}: link in bio.\n{CLOSING}\n\n#berlin #berlinevents #berlintips",
    },
    "spotlight": {
        "look": "ink",
        "inner": ["paper"],
        "text": "{picks} picks in Berlin, {span}.",
        "end": ("Who are\nyou going\nto see?", "More than {total} {noun} to {last} at event-junkie.de"),
        "caption": "{label} in Berlin, the next four weeks:\n\n{list}\n\n--\nWho are you going to see?\n\n"
        f"More than {{total}} {{noun}} to {{last}}: link in bio.\n{CLOSING}\n\n#berlin #berlinevents {{tags}}",
    },
}
# A feature's spotlight, the same three. Its events are of every type, so each row keeps its own note.
FEATURE_SPOTLIGHTS = {"open-stage": ("Open\nstages", "open stages", "#openmicberlin #berlinjamsession #openstage")}
# A type's spotlight: the cover title, what its count is called, and its hashtags. A genre's is built from its name.
SPOTLIGHTS = {
    "COMEDY": ("Comedy", "comedy nights", "#berlincomedy #comedyberlin"),
    "CONCERT": ("Concerts", "concerts", "#berlinconcerts #livemusicberlin"),
    "PARTY": ("Parties", "parties", "#berlinnightlife #berlinparty"),
    "SHOW": ("Theatre &\nshows", "shows", "#berlintheater #berlinstage"),
    "READING": ("Talks &\nreadings", "talks and readings", "#berlinreadings #berlinbooks"),
    "QUIZ": ("Quiz\nnights", "quiz nights", "#berlinquiz #pubquizberlin"),
    "SCREENING": ("Screenings", "screenings", "#berlincinema #berlinfilm"),
}


def spotlight_words(subject):
    """The cover title, the plural noun and the hashtags of a spotlight on [subject], a (field, value) pair."""
    field, value = subject
    if field == "eventType":
        return SPOTLIGHTS[value]
    if field == "free":
        return "Free", "free events", "#berlinforfree #freeberlin #berlintips"
    if field == "feature":
        return FEATURE_SPOTLIGHTS[value]
    if field == "family":
        # The family's first word names the hashtag: Rock & Indie is #berlinrock.
        label = value[0]
        tag = re.sub(r"[^a-z0-9]", "", label.split(" ")[0].lower())
        return label.replace(" & ", " &\n"), f"{label} nights", f"#berlin{tag} #{tag}berlin"
    tag = re.sub(r"[^a-z0-9]", "", value.lower())
    return value, f"{value} nights", f"#berlin{tag} #{tag}berlin"


# The numbers post. A type's count reads as a plural, so the labels on the site do not fit.
COUNTED = {
    "PARTY": "parties",
    "CONCERT": "concerts",
    "SHOW": "shows",
    "COMEDY": "comedy nights",
    "READING": "talks and readings",
    "QUIZ": "quizzes",
    "FESTIVAL": "festival days",
    "SCREENING": "screenings",
    "EXHIBITION": "exhibitions",
}
STATS = {
    "count": ("{count}", "events in Berlin this week. The ones I found, anyway."),
    "free": ("1 in {one_in}", "is free: {free} events this week."),
    "busiest": ("{busiest}", "events on {busiest_day}. {quietest_day} has {quietest}."),
    "types": ("{first_n} · {second_n}", "{first_type} and {second_type}. Then {third_n} {third_type}."),
    "children": ("{children}", "events for children this week: concerts, puppet theatre and shows."),
    "genres": (
        "{first_genre_n} · {second_genre_n}",
        "{first_genre} and {second_genre}, of the nights with a genre. Then {third_genre_n} {third_genre}.",
    ),
}
# A fact goes last, and only when the operator adds it: a week does not always have one worth a slide.
FACTS = {
    "district": ("{district_n}", "events in {district}. {next_district} follows with {next_district_n}."),
    "prices": ("{cheapest} to {dearest}", "the cheapest ticket this week, and the dearest."),
    "open_stage": ("{open_stage}", "open stages this week. Anyone can get up there."),
    "longest": ("{longest_hours} hours", "{longest_title} at {longest_venue}, from {longest_from} to {longest_to}."),
    "daynight": ("{day} · {night}", "events by day and by night. A day event starts before 18:00."),
}
NUMBER_KEYS = {"count", "first_day", "last_day", "busiest", "busiest_day", "quietest", "quietest_day", "free", "one_in"}
NUMBER_KEYS |= {f"{x}_{y}" for x in ("first", "second", "third") for y in ("n", "type", "genre", "genre_n")}
NUMBER_KEYS |= {"district", "district_n", "next_district", "next_district_n", "cheapest", "dearest"}
NUMBER_KEYS |= {"children", "open_stage", "day", "night", "longest_hours", "longest_title", "longest_venue"}
NUMBER_KEYS |= {"longest_from", "longest_to"}
# A party is a fact only when it runs for days. A long club night is no news in Berlin, and most clubs state no end.
LONGEST_HOURS = 72
# The features a `numbers` post counts, by the name of their number. The site filters by them, and its list omits them.
COUNTED_FEATURES = {"children": "for-children", "open_stage": "open-stage"}
NUMBERS = {
    "look": "uv",
    "title": "This week\nin numbers",
    "text": "{first_day} to {last_day}, as far as I know.",
    "end": ("Which\nnumber\nsurprises\nyou?", "New events every day at event-junkie.de"),
    "caption": "This week in Berlin, in numbers: {count} events from {first_day} to {last_day}.\n\n"
    "{free} are free, 1 in {one_in}.\n{busiest} on {busiest_day}, {quietest} on {quietest_day}.\n"
    "{first_n} {first_type}, {second_n} {second_type}, {third_n} {third_type}.\n"
    "{children} for children.\n"
    "{first_genre_n} {first_genre}, {second_genre_n} {second_genre}, {third_genre_n} {third_genre}.\n"
    "\nI count what the venues publish, so the real numbers are higher.\n\n--\nWhich number surprises you?\n\n"
    f"Every event: link in bio.\n{CLOSING}\n\n#berlin #berlinevents #berlinnightlife",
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


def even_slides(events, size):
    """[events] on as few slides of [size] or fewer as hold them. The counts differ by one at most, and the earlier
    slides take the extra: five events of four a slide are three and two."""
    count = -(-len(events) // size)
    slides, at = [], 0
    for i in range(count):
        taken = len(events) // count + (i < len(events) % count)
        slides.append(events[at : at + taken])
        at += taken
    return slides


def draft(kind, days, subject=None):
    """The post file for the suggested [days]: a slide per day at the weekend, else up to four events a slide, spread
    evenly. A spotlight's [days] are its weeks, and [subject] is (its name, (field, value)) as `post-picks.py` reads
    it."""
    if kind == "tonight":
        return tonight(*next(iter(days.items())))
    text = DRAFTS[kind]
    events = [e for day in days.values() for e in day]
    if kind == "spotlight":
        return spotlight(text, days, events, *subject)
    if kind == "month":
        return month(text, days)
    if kind == "fresh":
        chunks = even_slides(events, PER_FRESH_SLIDE)
        groups = [(months(day_of(c[0]), day_of(c[-1])), c) for c in chunks]
    elif kind == "weekend":
        groups = [(f"{day:%A} {day.day}", listed) for day, listed in days.items() if listed]
    else:
        chunks = even_slides(events, PER_SLIDE)
        groups = [(heading(day_of(c[0]), day_of(c[-1])), c) for c in chunks]
    inner = text["inner"]
    last = max(day_of(e) for e in events) if kind == "fresh" else max(days)
    return {
        **({"kind": kind} if kind == "fresh" else {}),
        "from": min(days).isoformat(),
        "to": last.isoformat(),
        "cover": {
            "look": text["look"],
            "title": text.get("title") or span(min(days), max(days)),
            "text": text["text"],
            **({"backdrop": text["backdrop"]} if "backdrop" in text else {}),
        },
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


def tonight(day, events):
    """The file of a `tonight` story: one image, so the events sit at the top level. The operator picks the caption."""
    return {
        "kind": "tonight",
        "from": day.isoformat(),
        "to": day.isoformat(),
        "look": "ink",
        "title": "Tonight",
        "events": [{"slug": e["slug"], "title": e["title"]} for e in events],
        "caption": "",
    }


def story(post, found, labels):
    """The HTML of a `tonight` story: the title in its box, the day large, the events, and the stamp."""
    day = datetime.date.fromisoformat(post["from"])
    stamp = re.search(r"<svg.*</svg>", STAMP.read_text(encoding="utf-8"), re.DOTALL).group(0)
    rows = "".join(row(x, found[x["slug"]], False, labels) for x in post["events"])
    return page(
        post["look"],
        "story few",
        f'<div class="head"><div class="box">{html.escape(post["title"])}</div>'
        f'<div class="big date">{day:%a} {day.day} {day:%b}</div></div>'
        f'<ul>{rows}</ul><footer><div class="stamp">{stamp}</div></footer>',
    )


def sticker(post):
    """What to put in the story's link sticker: the day's events on the site, and the text to show."""
    return f"{picks.SITE}/en/events?from={post['from']}&to={post['to']}, text {STICKER_TEXT}"


def month(text, weeks):
    """The post file of a `month` post: a slide for each week of [weeks] that has events, titled by its days."""
    first, last = picks.month_of(min(weeks))

    def fill(value):
        return value.replace("{month}", f"{first:%B}")

    return {
        "kind": "month",
        "from": first.isoformat(),
        "to": last.isoformat(),
        "cover": {"look": text["look"], "title": f"{first:%B}\nin Berlin", "text": text["text"]},
        "slides": [
            {
                "look": text["inner"][0],
                "title": f"{start.day}–{end.day} {start:%b}",
                "showDay": "date",
                "events": [{"slug": e["slug"], "title": e["title"]} for e in weeks[start]],
            }
            for start, end in picks.month_weeks(first, last)
            if weeks.get(start)
        ],
        "end": {"look": text["look"], "title": text["end"][0], "text": fill(text["end"][1])},
        "caption": fill(text["caption"]),
    }


def spotlight_note(event, subject):
    """A row's note in a spotlight: the genre the post is about, not the event's first one. A type's spotlight names
    the genres and leaves out the type every row shares. {} keeps the row's own note."""
    field, value = subject
    tags = event.get("genreTags") or []
    if field in ("free", "feature"):
        return {}
    if field == "eventType":
        return {"note": ", ".join(tags[:2])} if tags else {}
    shown = next((t for t in tags if t in value[1]), None) if field == "family" else value
    kind = type_labels().get(event.get("eventType"), "")
    return {"note": " · ".join(x for x in (kind, shown) if x)}


def spotlight(text, weeks, events, name, subject):
    """The post file of a spotlight on [subject] over [weeks]: up to four events a slide, each with its date."""
    first, last = min(weeks), max(weeks) + datetime.timedelta(days=6)
    title, noun, tags = spotlight_words(subject)
    words = {
        "{label}": title.replace("\n", " "),
        "{noun}": noun,
        "{tags}": tags,
        "{span}": f"{first.day} {first:%b} to {last.day} {last:%b}",
        "{last}": f"{last.day} {last:%b}",
    }

    def fill(value):
        return re.sub(r"\{(label|noun|tags|span|last)\}", lambda m: words[m.group(0)], value)

    chunks = even_slides(events, PER_SLIDE)
    return {
        "kind": "spotlight",
        "subject": name,
        "from": first.isoformat(),
        "to": last.isoformat(),
        "cover": {"look": text["look"], "title": title, "text": fill(text["text"])}
        | ({"motif": SPOTLIGHT_MOTIFS[name]} if name in SPOTLIGHT_MOTIFS else {}),
        "slides": [
            {
                "look": text["inner"][0],
                "title": months(day_of(c[0]), day_of(c[-1])),
                "showDay": "date",
                "events": [{"slug": e["slug"], "title": e["title"]} | spotlight_note(e, subject) for e in c],
            }
            for c in chunks
        ],
        "end": {"look": text["look"], "title": text["end"][0], "text": fill(text["end"][1])},
        "caption": fill(text["caption"]),
    }


@functools.cache
def family_labels():
    return picks.family_labels()


def genre_families(site):
    """The family of each genre tag the site knows, by the tag's name. A tag without a family is left out."""
    listed = picks.http_request(f"{site}/api/genres", headers={"User-Agent": picks.USER_AGENT})
    return {tag["name"]: tag["family"] for tag in listed if tag.get("family")}


def feature_counts(site, first, last):
    """How many events that still happen from [first] to [last] carry each of [COUNTED_FEATURES], by name."""
    counts = {}
    for name, feature in COUNTED_FEATURES.items():
        listed = picks.pages(
            lambda url: picks.http_request(url, headers={"User-Agent": picks.USER_AGENT}),
            f"{site}/api/events?from={first}&to={last}&feature={feature}",
            pause=picks.PAUSE,
        )
        counts[name] = sum(e.get("status") == "SCHEDULED" for e in listed)
    return counts


def longest_party(events):
    """The numbers of the longest party among [events] that runs [LONGEST_HOURS] or more by its stated end, or {}."""
    found = []
    for event in events:
        if event.get("eventType") != "PARTY" or not (event.get("endDate") and event.get("endTime")):
            continue
        if not event.get("startTime") or event.get("assumedStartTime"):
            continue
        start = datetime.datetime.fromisoformat(f"{event['eventDate']}T{event['startTime']}")
        end = datetime.datetime.fromisoformat(f"{event['endDate']}T{event['endTime']}")
        found.append(((end - start).total_seconds() // 3600, start, end, event))
    if not found:
        return {}
    hours, start, end, event = max(found, key=lambda x: x[0])
    if hours < LONGEST_HOURS:
        return {}
    return {
        "longest_hours": int(hours),
        "longest_title": event["title"],
        "longest_venue": event["venue"]["name"],
        "longest_from": f"{start:%A} {start:%H:%M}",
        "longest_to": f"{end:%A} {end:%H:%M}",
    }


def tally(events, first, last, families=None, features=None):
    """The numbers of a week's events from [first] to [last], as the texts of a `numbers` post use them.
    [families] maps a genre tag to its family; an event counts once in each family its tags name. [features] holds
    the counts of [feature_counts]; a count of nought has no number.
    A number the week does not have, such as a night with a stated end, is missing from the result."""
    live = [e for e in events if e.get("status") == "SCHEDULED" and first <= day_of(e) <= last]
    if not live:
        return {}
    days = {first + datetime.timedelta(n): 0 for n in range((last - first).days + 1)}
    for event in live:
        days[day_of(event)] += 1
    busiest, quietest = max(days, key=days.get), min(days, key=days.get)
    values = {
        "count": len(live),
        "first_day": f"{first.day} {first:%B}",
        "last_day": f"{last.day} {last:%B}",
        "busiest": days[busiest],
        "busiest_day": f"{busiest:%A}",
        "quietest": days[quietest],
        "quietest_day": f"{quietest:%A}",
    }
    if free := sum(bool(e.get("free")) for e in live):
        values |= {"free": free, "one_in": round(len(live) / free)}
    kinds = collections.Counter(e["eventType"] for e in live if e.get("eventType") in COUNTED).most_common(3)
    if len(kinds) == 3:
        for place, (kind, number) in zip(("first", "second", "third"), kinds, strict=True):
            values |= {f"{place}_n": number, f"{place}_type": COUNTED[kind]}
    values |= {name: number for name, number in (features or {}).items() if number}
    # By the start the venue states. An assumed start tells nothing about the time of day.
    timed = [e["startTime"] for e in live if e.get("startTime") and not e.get("assumedStartTime")]
    if day := sum("06:00" <= start < "18:00" for start in timed):
        values |= {"day": day, "night": len(timed) - day}
    if longest := longest_party(live):
        values |= longest
    labels = family_labels()
    genres = collections.Counter(
        family
        for e in live
        for family in {(families or {}).get(t) for t in e.get("genreTags") or []}
        if family in labels
    ).most_common(3)
    if len(genres) == 3:
        for place, (family, number) in zip(("first", "second", "third"), genres, strict=True):
            values |= {f"{place}_genre_n": number, f"{place}_genre": labels[family]}
    names = districts()
    places = collections.Counter(e["venue"].get("district") for e in live if e["venue"].get("district") in names)
    if len(places) >= 2:
        (top, top_n), (after, after_n) = places.most_common(2)
        values |= {
            "district": names[top],
            "district_n": top_n,
            "next_district": names[after],
            "next_district_n": after_n,
        }
    prices = [e["pricePresale"] for e in live if not e.get("free") and (e.get("pricePresale") or 0) > 0]
    if len(prices) >= 2:
        values |= {"cheapest": picks.money(min(prices)), "dearest": picks.money(max(prices))}
    return {key: str(value) for key, value in values.items()}


def stat_gaps(post, values):
    """The texts of a `numbers` post whose numbers the week does not have, one line each."""
    parts = [(f"the {x['stat']} slide", x["title"] + x["text"]) for x in post["slides"] if "stat" in x]
    parts += [("the cover", post["cover"]["text"]), ("the caption", post["caption"])]
    gaps = []
    for name, text in parts:
        if missing := sorted(braces(text) & NUMBER_KEYS - values.keys()):
            gaps.append(f"{name}: this week has no {', '.join(missing)}")
    return gaps


def facts(values):
    """This week's facts that may go last in a `numbers` post, by name, as the slide would say them."""
    said = {}
    for name, (title, text) in FACTS.items():
        if braces(title + text) <= values.keys():
            said[name] = numbered(
                {"cover": {}, "slides": [{"title": title, "text": text}], "end": {}, "caption": ""}, values
            )
    return {name: f"{x['slides'][0]['title']}: {x['slides'][0]['text']}" for name, x in said.items()}


def stat_slides(post):
    """[post] with each stat slide whole. A slide that names only its stat takes its texts and the inner ground."""
    known = STATS | FACTS
    ground = next((x["look"] for x in post["slides"] if "look" in x), "ink")
    slides = []
    for slide in post["slides"]:
        if "stat" in slide:
            title, text = known[slide["stat"]]
            slide = {"look": ground, "title": title, "text": text} | slide
        slides.append(slide)
    return post | {"slides": slides}


def numbered(post, values):
    """[post] with each number of [values] in its braces, in every text. Any other brace stays as written."""

    def fill(text):
        return re.sub(r"\{(\w+)\}", lambda m: values.get(m.group(1), m.group(0)), text)

    def texts(part):
        return part | {key: fill(part[key]) for key in ("title", "text") if key in part}

    return post | {
        "cover": texts(post["cover"]),
        "slides": [texts(x) for x in post["slides"]],
        "end": texts(post["end"]),
        "caption": fill(post["caption"]),
    }


def braces(text):
    return set(re.findall(r"\{(\w+)\}", text))


def draft_numbers(values, first, last):
    """The post file of a `numbers` post: a slide for each number the week has. A fact is the operator's to add."""
    stats = [key for key, (title, text) in STATS.items() if braces(title + text) <= values.keys()]
    lines = [line for line in NUMBERS["caption"].split("\n") if braces(line) <= values.keys() | {"total"}]
    return {
        "kind": "numbers",
        "from": first.isoformat(),
        "to": last.isoformat(),
        "cover": {"look": NUMBERS["look"], "title": NUMBERS["title"], "text": NUMBERS["text"]},
        "slides": [{"look": "ink", "stat": key, "title": STATS[key][0], "text": STATS[key][1]} for key in stats],
        "end": {"look": NUMBERS["look"], "title": NUMBERS["end"][0], "text": NUMBERS["end"][1]},
        "caption": "\n".join(lines),
    }


def heading(first, last):
    return f"{first:%A}" if first == last else f"{first:%a} to {last:%a}"


def months(first, last):
    """The months a slide of a `fresh` post spans: `January`, or `Jan to Mar`."""
    return f"{first:%B}" if (first.year, first.month) == (last.year, last.month) else f"{first:%b} to {last:%b}"


def when(event, long):
    """The day of an event: `Fri`, or `Fri 16 Jan` when the post spans more than a week."""
    return dated(day_of(event)) if long else f"{day_of(event):%a}"


def dated(day):
    return f"{day:%a} {day.day} {day:%b}"


def dates(post):
    """The days of [post] in words: `1 January`, `1 to 4 January`, or `29 December to 3 January`."""
    first, last = (datetime.date.fromisoformat(post[k]) for k in ("from", "to"))
    if first == last:
        return f"{first.day} {first:%B}"
    start = f"{first.day}" if (first.year, first.month) == (last.year, last.month) else f"{first.day} {first:%B}"
    return f"{start} to {last.day} {last:%B}"


def spoken(names):
    """[names] as a sentence lists them: `a`, `a and b`, `a, b and c`."""
    return names[0] if len(names) == 1 else ", ".join(names[:-1]) + " and " + names[-1]


def spans_weeks(post):
    first, last = (datetime.date.fromisoformat(post[k]) for k in ("from", "to"))
    return (last - first).days > picks.SUNDAY


def entries(post):
    """Every event of [post]: a story holds them at the top level, a post on its slides."""
    return [*post.get("events", []), *(entry for slide in post.get("slides", []) for entry in slide.get("events", []))]


def refusals(post, found, counted=None):
    """Why the post must not go out as it is, one line per reason. [counted] are the events a spotlight is about."""
    reasons = []
    about = None if counted is None else {e["slug"] for e in counted}
    for entry in entries(post):
        event = found.get(entry["slug"])
        if event is None or not post["from"] <= event["eventDate"] <= post["to"]:
            reasons.append(f"{entry['slug']}: not listed from {post['from']} to {post['to']}")
        elif about is not None and post.get("kind") == "spotlight" and entry["slug"] not in about:
            reasons.append(f"{entry['slug']}: not {post['subject']}, so not in its spotlight")
        elif reason := picks.problem(event):
            # A hand-written time stands in for a missing one, and for nothing else.
            if not (reason == "no start time" and entry.get("time")):
                reasons.append(f"{entry['slug']}: {reason}")
    if len(post.get("slides", [])) + 2 > MAX_SLIDES:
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


def note_of(entry, event, lined=True):
    """What a row says after the time: the type and a genre, the type alone under a line, or the hand-written note."""
    kind = type_labels().get(event.get("eventType"), "")
    genres = (event.get("genreTags") or [])[: 1 if kind else 2]
    default = kind if lined and entry.get("line") else " · ".join(x for x in (kind, ", ".join(genres)) if x)
    return entry.get("note") or default


def districts():
    source = (FRONTEND / "src/lib/districts.ts").read_text(encoding="utf-8")
    return dict(re.findall(r"slug: '([^']+)', label: '([^']+)'", source))


def row(entry, event, show_day, labels, lined=False):
    """One event on a slide. [lined] shows its `line`: a third line under four events crowds a slide, so only fresh."""
    venue = event["venue"]
    district = labels.get(venue.get("district"), "")
    facts = [when(event, show_day == "date") if show_day else "", entry.get("time") or picks.clock(event)]
    facts = " · ".join(x for x in (*facts, entry.get("price") or price(event)) if x)
    note = note_of(entry, event, lined)
    place = " · ".join(x for x in (venue["name"], "" if district.lower() in venue["name"].lower() else district) if x)
    e = html.escape
    return (
        f"<li><h3>{e(entry.get('title') or event['title'])}</h3>"
        + (f'<p class="line">{e(entry["line"])}</p>' if lined and entry.get("line") else "")
        + f"<p><b>{e(facts)}</b>{e(' · ' + note) if note else ''}</p>"
        + f'<p class="venue">{e(place)}</p></li>'
    )


def page(look, kind, body, style=""):
    css = STYLES.read_text(encoding="utf-8").replace("FONTS", FONTS.as_uri())
    style = f' style="{html.escape(style)}"' if style else ""
    head = f'<!doctype html><meta charset="utf-8"><style>:root{{{LOOKS[look]}}}{css}</style>'
    return f'{head}<body class="{kind}"{style}>{body}'


def headline(part, kind, largest, corner, fill, photo=None, layout=None, motif=None):
    """A cover or an end slide. [photo] is the cover photo's local file, shown in [layout]; the caption credits it.
    [motif] names a drawn motif for the cover."""
    stamp = re.search(r"<svg.*</svg>", STAMP.read_text(encoding="utf-8"), re.DOTALL).group(0)
    style = ""
    if photo:
        kind, style = f"{kind} {layout}", f"--photo:url('{photo.as_uri()}')"
    if motif:
        kind = f"{kind} with-motif"
    return page(
        part["look"],
        kind,
        (BACKDROPS[part["backdrop"]]() if part.get("backdrop") else "")
        + (motif_svg(motif) if motif else "")
        + f'<div class="mid"><div class="big" data-max="{largest}">{html.escape(fill(part["title"]))}</div>'
        f'<p class="sub">{whole_address(html.escape(fill(part["text"])))}</p></div>'
        f'<footer><div class="stamp">{stamp}</div><span>{corner}</span></footer>',
        style,
    )


def star(cx, cy, outer, points=5, inner=0.45):
    """The corners of a star around (cx, cy), as an SVG points list."""
    corners = []
    for n in range(points * 2):
        radius = outer if n % 2 == 0 else outer * inner
        angle = math.pi * n / points - math.pi / 2
        corners.append(f"{cx + radius * math.cos(angle):.1f},{cy + radius * math.sin(angle):.1f}")
    return " ".join(corners)


def burst(cx, cy, r, shade, rays=12):
    """A firework: rays from near the centre out to [r], a dot beyond the end of every other ray."""
    parts = []
    for n in range(rays):
        angle = 2 * math.pi * n / rays
        dx, dy = math.cos(angle), math.sin(angle)
        parts.append(
            f'<line class="{shade} ray" x1="{cx + dx * r * 0.32:.1f}" y1="{cy + dy * r * 0.32:.1f}" '
            f'x2="{cx + dx * r:.1f}" y2="{cy + dy * r:.1f}"/>'
        )
        if n % 2:
            parts.append(f'<circle class="{shade}" cx="{cx + dx * r * 1.18:.1f}" cy="{cy + dy * r * 1.18:.1f}" r="7"/>')
    return "".join(parts)


def fireworks():
    return (
        burst(120, 130, 100, "a")
        + burst(470, 96, 62, "b", rays=10)
        + burst(790, 140, 92, "a")
        + "".join(
            f'<polygon class="b" points="{star(x, y, 14, 4, 0.3)}"/>' for x, y in ((300, 200), (620, 210), (600, 40))
        )
    )


EGG = "M0,-62C34,-62 48,-12 48,16C48,46 26,64 0,64C-26,64 -48,46 -48,16C-48,-12 -34,-62 0,-62Z"


def eggs():
    parts = []
    for n, x in enumerate((96, 276, 456, 636, 816)):
        tilt = (-12, 8, -4, 12, -8)[n]
        decor = (
            '<polyline class="cut" points="-48,4 -32,-12 -16,4 0,-12 16,4 32,-12 48,4"/>'
            if n % 2 == 0
            else "".join(
                f'<circle class="dot" cx="{dx}" cy="{dy}" r="8"/>'
                for dx, dy in ((-20, -18), (16, -26), (-4, 12), (24, 22), (-26, 30))
            )
        )
        parts.append(
            f'<g transform="translate({x},140) rotate({tilt}) scale(1.35)"><path class="a" d="{EGG}"/>{decor}</g>'
        )
    return "".join(parts)


HEART = "M0,36C-62,0 -46,-52 0,-22C46,-52 62,0 0,36Z"


def hearts():
    placed = (
        (110, 140, 1.7, -10, "a"),
        (300, 80, 0.9, 12, "line"),
        (470, 160, 1.3, 4, "a"),
        (640, 70, 0.8, -14, "line"),
        (810, 140, 1.6, 10, "a"),
        (600, 220, 0.5, 0, "b"),
    )
    return "".join(
        f'<path class="{shade}" transform="translate({x},{y}) rotate({tilt}) scale({size})" d="{HEART}"/>'
        for x, y, size, tilt, shade in placed
    )


def stars():
    placed = ((110, 130, 95, "a"), (330, 70, 40, "b"), (470, 170, 70, "a"), (640, 60, 34, "b"), (800, 140, 90, "a"))
    parts = [f'<polygon class="{shade}" points="{star(x, y, r)}"/>' for x, y, r, shade in placed]
    parts += [f'<polygon class="b" points="{star(x, y, 16, 4, 0.3)}"/>' for x, y in ((230, 210), (580, 230), (900, 40))]
    return "".join(parts)


def at(x, y, tilt=0, size=1):
    """An SVG transform that places a shape drawn around the origin."""
    return f'transform="translate({x},{y}) rotate({tilt}) scale({size})"'


PUMPKIN = (
    '<ellipse class="a" cx="-30" cy="0" rx="40" ry="50"/><ellipse class="a" cx="30" cy="0" rx="40" ry="50"/>'
    '<ellipse class="a" cx="0" cy="0" rx="42" ry="54"/><rect class="b" x="-6" y="-72" width="12" height="24" rx="4"/>'
    '<polygon class="dot" points="-34,-12 -14,-12 -24,-30"/><polygon class="dot" points="14,-12 34,-12 24,-30"/>'
    '<polygon class="dot" points="-36,14 -20,24 -8,16 0,26 8,16 20,24 36,14 24,36 -24,36"/>'
)
BAT = (
    "M0,0C-10,-14 -26,-14 -40,-6C-32,-4 -30,4 -34,10C-24,4 -14,6 -10,12"
    "C-6,4 6,4 10,12C14,6 24,4 34,10C30,4 32,-4 40,-6C26,-14 10,-14 0,0Z"
)


def pumpkins():
    parts = [
        f"<g {at(x, y, tilt, size)}>{PUMPKIN}</g>"
        for x, y, tilt, size in ((120, 160, -6, 1.5), (450, 170, 4, 1.2), (780, 160, 8, 1.5))
    ]
    parts += [
        f'<path class="b" {at(x, y, tilt, size)} d="{BAT}"/>'
        for x, y, tilt, size in ((300, 60, -10, 1.3), (620, 50, 12, 1.1))
    ]
    return "".join(parts)


def note(shade, flag=True):
    """An eighth note around its head, the stem rising on the right."""
    tail = f'<path class="{shade}" d="M18,-110C26,-80 60,-76 48,-34C46,-60 34,-70 18,-74Z"/>' if flag else ""
    return (
        f'<ellipse class="{shade}" cx="0" cy="0" rx="24" ry="17" transform="rotate(-20)"/>'
        f'<rect class="{shade}" x="14" y="-110" width="8" height="106"/>{tail}'
    )


def notes():
    pair = (
        '<ellipse class="a" cx="0" cy="0" rx="24" ry="17" transform="rotate(-20)"/>'
        '<ellipse class="a" cx="90" cy="-20" rx="24" ry="17" transform="rotate(-20 90 -20)"/>'
        '<rect class="a" x="14" y="-114" width="8" height="110"/>'
        '<rect class="a" x="104" y="-134" width="8" height="110"/>'
        '<polygon class="a" points="14,-114 112,-134 112,-110 14,-90"/>'
    )
    return (
        f"<g {at(90, 200, -8, 1.3)}>{note('a')}</g>"
        f"<g {at(300, 190, 6)}>{pair}</g>"
        f"<g {at(560, 160, 10, 0.9)}>{note('b')}</g>"
        f"<g {at(760, 210, -4, 1.4)}>{note('a')}</g>"
        + "".join(
            f'<polygon class="b" points="{star(x, y, 14, 4, 0.3)}"/>' for x, y in ((210, 60), (660, 50), (880, 90))
        )
    )


def radar():
    """Rings, a fading sweep and the blip it finds, across the whole cover behind the text. Thin enough for a photo."""
    cx, cy, reach = 820, 330, 1100

    def point(angle, r):
        return cx + r * math.cos(math.radians(angle)), cy + r * math.sin(math.radians(angle))

    rings = "".join(f'<circle class="ring" cx="{cx}" cy="{cy}" r="{r}"/>' for r in (130, 290, 470, 670, 890))
    cross = f'<path class="ring" d="M0,{cy}H1080M{cx},0V1350"/>'
    # The trail fades away from the leading edge, as on a radar screen, so it stays light behind the headline.
    trail = ""
    for i, shade in enumerate((0.03, 0.06, 0.1, 0.14, 0.19)):
        (x1, y1), (x2, y2) = point(150 + 11 * i, reach), point(161 + 11 * i, reach)
        arc = f"M{cx},{cy}L{x1:.0f},{y1:.0f}A{reach},{reach} 0 0 1 {x2:.0f},{y2:.0f}Z"
        trail += f'<path class="sweep" fill-opacity="{shade}" d="{arc}"/>'
    edge_x, edge_y = point(205, reach)
    edge = f'<path class="edge" d="M{cx},{cy}L{edge_x:.0f},{edge_y:.0f}"/>'
    blip_x, blip_y = point(198, 560)
    found = f'<circle class="blip" cx="{blip_x:.0f}" cy="{blip_y:.0f}" r="18"/>'
    found += f'<circle class="ping" cx="{blip_x:.0f}" cy="{blip_y:.0f}" r="40"/>'
    faint = "".join(f'<circle class="faint" cx="{x}" cy="{y}" r="9"/>' for x, y in RADAR_DOTS)
    return (
        '<div class="backdrop"><svg viewBox="0 0 1080 1350" aria-hidden="true">'
        f"{rings}{cross}{trail}{edge}{faint}{found}</svg></div>"
    )


# The dots the sweep has not reached, placed clear of the headline and the subline.
RADAR_DOTS = ((990, 70), (1000, 1000), (370, 1110), (700, 1180))
BACKDROPS = {"radar": radar}


def backdrop_problems(post):
    """Why the cover backdrop cannot be drawn. A post without one has none."""
    backdrop = post["cover"].get("backdrop")
    if backdrop is None or backdrop in BACKDROPS:
        return []
    return [f"cover.backdrop: {backdrop} is not one of {', '.join(BACKDROPS)}"]


def scatter(count, seed):
    """Fixed positions spread over the motif box, the same on every build."""
    state, places = seed, []
    for _ in range(count):
        state = (state * 1103515245 + 12345) % 2**31
        x = 20 + state % (MOTIF_BOX[0] - 40)
        state = (state * 1103515245 + 12345) % 2**31
        y = 20 + state % (MOTIF_BOX[1] - 40)
        places.append((x, y, state % 180))
    return places


def confetti():
    parts = [
        '<path class="wave a" d="M0,60C120,0 200,140 320,70S520,20 600,90"/>',
        '<path class="wave b" d="M380,220C480,160 560,250 680,190S860,150 912,200"/>',
    ]
    for n, (x, y, tilt) in enumerate(scatter(34, 7)):
        shade = "a" if n % 3 else "b"
        if n % 2:
            parts.append(f'<rect class="{shade}" x="-14" y="-6" width="28" height="12" {at(x, y, tilt)}/>')
        else:
            parts.append(f'<circle class="{shade}" cx="{x}" cy="{y}" r="8"/>')
    return "".join(parts)


def waves():
    return "".join(
        f'<path class="wave {"a" if n % 2 == 0 else "b"}" d="M-20,{50 + n * 50}'
        f"C150,{n * 50} 300,{100 + n * 50} 456,{50 + n * 50}"
        f'S760,{n * 50} 932,{50 + n * 50}"/>'
        for n in range(4)
    )


def flower(shade, petals=5):
    leaves = "".join(
        f'<ellipse class="{shade}" cx="0" cy="-30" rx="18" ry="30" transform="rotate({360 * n / petals})"/>'
        for n in range(petals)
    )
    return leaves + '<circle class="dot" cx="0" cy="0" r="14"/>'


def flowers():
    placed = (
        (110, 140, 1.7, 0, "a"),
        (300, 80, 0.9, 20, "b"),
        (460, 160, 1.4, 10, "a"),
        (640, 80, 0.8, 30, "b"),
        (810, 140, 1.6, 15, "a"),
    )
    parts = [f"<g {at(x, y, tilt, size)}>{flower(shade)}</g>" for x, y, size, tilt, shade in placed]
    parts += [
        f'<ellipse class="b" cx="0" cy="0" rx="10" ry="24" {at(x, y, tilt)}/>'
        for x, y, tilt in ((220, 200, 50), (560, 220, -40))
    ]
    return "".join(parts)


def waveform():
    bars = []
    for n in range(38):
        height = 30 + 200 * abs(math.sin(n * 0.55) * math.cos(n * 0.17))
        shade = "b" if n % 7 == 3 else "a"
        bars.append(
            f'<rect class="{shade}" x="{n * 24}" y="{130 - height / 2:.1f}" width="14" height="{height:.1f}" rx="7"/>'
        )
    return "".join(bars)


def microphone():
    mic = (
        '<rect class="a" x="-42" y="-110" width="84" height="130" rx="42"/>'
        + "".join(f'<line class="cut" x1="-34" y1="{y}" x2="34" y2="{y}"/>' for y in (-70, -45, -20))
        + '<path class="line" d="M-62,-10C-62,60 62,60 62,-10"/><rect class="b" x="-5" y="40" width="10" height="50"/>'
        '<rect class="b" x="-40" y="88" width="80" height="10" rx="5"/>'
    )
    arcs = ""
    for n in range(3):
        near, far, reach = n * 40, 40 + n * 50, 60 + n * 20
        arcs += f'<path class="line" d="M{near},{-reach}C{far},{-reach // 2} {far},{reach // 2} {near},{reach}"/>'
    # The second microphone faces the first, so its sound arcs open to the left.
    return (
        f"<g {at(160, 140, -8, 1.05)}>{mic}</g><g {at(260, 130)}>{arcs}</g>"
        f"<g {at(760, 140, 8, 1.05)}>{mic}</g>"
        f'<g transform="translate(660,130) scale(-1,1)">{arcs}</g>'
    )


def book():
    pages = (
        '<path class="a" d="M0,-60C-60,-90 -150,-80 -190,-60L-190,80C-150,60 -60,50 0,80Z"/>'
        '<path class="a" d="M0,-60C60,-90 150,-80 190,-60L190,80C150,60 60,50 0,80Z"/>'
        + "".join(
            f'<path class="cut" d="M{side * 30},{y}C{side * 80},{y - 20} {side * 130},{y - 18} {side * 165},{y - 8}"/>'
            for side in (-1, 1)
            for y in (-30, 0, 30)
        )
    )
    sparkle = "".join(
        f'<polygon class="b" points="{star(x, y, r, 4, 0.3)}"/>'
        for x, y, r in ((150, 70, 26), (760, 60, 30), (820, 190, 16), (90, 200, 16))
    )
    return f"<g {at(456, 150, -4, 1.1)}>{pages}</g>{sparkle}"


def spotlights():
    parts = []
    for x, tilt in ((150, 18), (456, 0), (760, -18)):
        parts.append(
            f'<g {at(x, 10, tilt)}><polygon class="a beam" points="-22,30 22,30 110,250 -110,250"/>'
            f'<rect class="b" x="-30" y="-6" width="60" height="40" rx="10"/></g>'
        )
    return "".join(parts)


BOLT = "M14,-90L-40,10L-6,10L-20,90L40,-16L4,-16Z"


def bolts():
    placed = (
        (110, 130, -12, 1.4, "a"),
        (300, 120, 10, 0.9, "b"),
        (470, 140, -4, 1.5, "a"),
        (650, 110, 14, 0.9, "b"),
        (810, 140, -10, 1.4, "a"),
    )
    return "".join(f'<path class="{shade}" {at(x, y, tilt, size)} d="{BOLT}"/>' for x, y, tilt, size, shade in placed)


def record(x, y, r):
    grooves = "".join(f'<circle class="groove" cx="{x}" cy="{y}" r="{r * f:.1f}"/>' for f in (0.9, 0.78, 0.66, 0.54))
    return (
        f'<circle class="a" cx="{x}" cy="{y}" r="{r}"/>{grooves}'
        f'<circle class="dot" cx="{x}" cy="{y}" r="{r * 0.34:.1f}"/>'
        f'<circle class="a" cx="{x}" cy="{y}" r="{r * 0.06:.1f}"/>'
    )


def records():
    return record(150, 130, 120) + record(456, 140, 100) + record(760, 130, 120)


TICKET = "M-110,-50H110V-14A14,14 0 0 0 110,14V50H-110V14A14,14 0 0 0 -110,-14Z"


def tickets():
    parts = []
    for x, y, tilt, shade in ((150, 130, -10, "a"), (456, 140, 6, "b"), (760, 130, -4, "a")):
        parts.append(
            f'<g {at(x, y, tilt, 1.15)}><path class="{shade}" d="{TICKET}"/>'
            f'<line class="perforation" x1="50" y1="-44" x2="50" y2="44"/>'
            f'<polygon class="dot" points="{star(-20, 0, 26)}"/></g>'
        )
    return "".join(parts)


MOTIFS = {
    "fireworks": fireworks,
    "eggs": eggs,
    "hearts": hearts,
    "stars": stars,
    "pumpkins": pumpkins,
    "notes": notes,
    "confetti": confetti,
    "waves": waves,
    "flowers": flowers,
    "waveform": waveform,
    "microphone": microphone,
    "book": book,
    "spotlights": spotlights,
    "bolts": bolts,
    "records": records,
    "tickets": tickets,
}
# A spotlight's draft sets its subject's motif. A subject not named here gets none.
SPOTLIGHT_MOTIFS = {
    "jazz": "notes",
    "techno": "waveform",
    "comedy": "microphone",
    "reading": "book",
    "open-stages": "spotlights",
    "rock": "bolts",
    "punk": "bolts",
    "hip-hop": "records",
    "free": "tickets",
}


def motif_svg(name):
    """The motif as an inline SVG, its shades set by the slide's CSS so every look colours it."""
    width, height = MOTIF_BOX
    return (
        f'<div class="motif {name}"><svg viewBox="0 0 {width} {height}" aria-hidden="true">{MOTIFS[name]()}</svg></div>'
    )


def motif_problems(post):
    """Why the cover motif cannot be drawn. A post without one has none."""
    motif = post["cover"].get("motif")
    if motif is None or motif in MOTIFS:
        return []
    return [f"cover.motif: {motif} is not one of {', '.join(MOTIFS)}"]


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


def promoter_handles(post, found, read_event, read_promoter):
    """The accounts of the promoters of each event on the slides, as (handle, promoter) pairs by the event's slug.
    The event's promoter summary carries no Instagram link, so each promoter's own page is read once."""
    pages, hosts = {}, {}
    for entry in entries(post):
        pairs = {}
        for promoter in read_event(entry["slug"]).get("promoters") or []:
            if promoter["slug"] not in pages:
                pages[promoter["slug"]] = read_promoter(promoter["slug"])
            page = pages[promoter["slug"]]
            if name := handle(page.get("instagramUrl")):
                pairs.setdefault(name, page.get("name") or name)
        hosts[entry["slug"]] = list(pairs.items())
    return hosts


def chosen_hosts(post, hosts):
    """[hosts] split into the events whose entry says "hosts": true and the others that have a promoter account."""
    wanted = {x["slug"] for x in entries(post) if x.get("hosts") is True}
    chosen = {slug: pairs for slug, pairs in hosts.items() if slug in wanted}
    return chosen, {slug: pairs for slug, pairs in hosts.items() if slug not in wanted and pairs}


def only_hosts(caption, hosts, others):
    """The promoters' (handle, promoter) pairs the caption mentions, less the accounts it mentions as a venue or act."""
    pairs = dict(pair for x in hosts.values() for pair in x)
    return [
        (h, p) for h, p in pairs.items() if h not in others and re.search(rf"(?<!\w)@{re.escape(h)}(?![\w.])", caption)
    ]


def too_many(caption, hosts):
    """Why Instagram refuses the caption's mentions, or none. [hosts] are the promoter handles, the first to drop."""
    if (count := mentions(caption)) <= MAX_MENTIONS:
        return None
    drop = f". Drop the promoters first: {' '.join(f'@{h}' for h in hosts)}" if hosts else ""
    return f"No slides written. {count} mentions, and Instagram takes {MAX_MENTIONS}{drop}"


def read_artist(slug):
    return picks.http_request(f"{picks.SITE}/api/artists/{slug}", headers={"User-Agent": picks.USER_AGENT})


def read_event(slug):
    return picks.http_request(f"{picks.SITE}/api/events/{slug}", headers={"User-Agent": picks.USER_AGENT})


def read_promoter(slug):
    return picks.http_request(f"{picks.SITE}/api/promoters/{slug}", headers={"User-Agent": picks.USER_AGENT})


def read_venue(slug):
    return picks.http_request(f"{picks.SITE}/api/venues/{slug}", headers={"User-Agent": picks.USER_AGENT})


def mentions(caption):
    return len(re.findall(r"(?<!\w)@\w", caption))


def filler(post, found, total, handles=None, acts=None, hosts=None):
    """Replaces {total}, {picks}, {list}, {dates}, {venues}, {artists} and {photo} in a text. Any other brace stays.
    [handles] is each venue's account by its slug, [acts] and [hosts] each event's (account, name) pairs by its slug.
    A caption with {list} mentions the accounts in each event's line, so {venues} and {artists} hold only what no
    line does. The promoters follow the acts, and an account already mentioned for the event is not repeated."""
    handles, acts, hosts = handles or {}, acts or {}, hosts or {}
    tagged = {s: [h for h, _ in [*acts.get(s, ()), *hosts.get(s, ())]] for s in {*acts, *hosts}}
    days, inline = {}, "{list}" in post.get("caption", "")
    for entry in entries(post):
        event = found[entry["slug"]]
        venue = event["venue"]
        place = handles.get(venue.get("slug"))
        tags = [h for h in dict.fromkeys(tagged.get(entry["slug"], ())) if h != place]
        title, name = entry.get("title") or event["title"], venue["name"]
        if inline:
            title += f" with {spoken([f'@{h}' for h in tags])}" if tags else ""
            name += f" (@{place})" if place else ""
        line = f"\n{entry['line']}" if entry.get("line") else ""
        days.setdefault(day_of(event), []).append(f"{title} at {name}{line}")
    listed = [x for day in sorted(days) for x in days[day]]
    # `more than` has to stay true when the count is a round number.
    rounded = max(total - 1, 0) // 10 * 10
    grouped = "\n\n".join(f"{dated(day)}\n" + "\n\n".join(days[day]) for day in sorted(days))
    values = {"{total}": str(rounded), "{picks}": str(len(listed)), "{list}": grouped, "{dates}": dates(post)}
    places = [] if inline else list(dict.fromkeys(handles.values()))
    shown = [] if inline else [h for h in dict.fromkeys(h for x in tagged.values() for h in x) if h not in places]
    values["{venues}"] = "Venues: " + " ".join(f"@{h}" for h in places) if places else ""
    values["{artists}"] = "Artists: " + " ".join(f"@{h}" for h in shown) if shown else ""
    photo = post["cover"].get("photo")
    values["{photo}"] = caption_credit(photo) if photo else ""
    return lambda text: re.sub(r"\{(total|picks|list|dates|venues|artists|photo)\}", lambda m: values[m.group(0)], text)


def slides(post, found, fill, labels, photo=None):
    """The HTML of every slide, the cover and the closing question included. [photo] is the cover photo's file."""
    count = len(post["slides"]) + 2
    inner = []
    for number, slide in enumerate(post["slides"], 2):
        if "stat" in slide:
            inner.append(headline(slide, "stat", 300, f"{number}/{count}", fill))
            continue
        lined = post.get("kind") == "fresh"
        rows = "".join(row(x, found[x["slug"]], slide.get("showDay"), labels, lined) for x in slide["events"])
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
    # On a photo the motif is lost in the picture, and a photo of the occasion says what the motif would.
    motif = None if photo else post["cover"].get("motif")
    return headline(post["cover"], "cover", COVER_SIZES.get(lines, 270), "Swipe →", fill, photo, layout, motif)


def render(pages_html, folder, extra=None, size=None):
    """Writes slide-N.jpg into [folder], and [extra] as cover-alt.jpg. Returns what does not fit, one line each.
    [size] is the height and the lowest line of a story, as [STORY] holds them; a post's are the renderer's own."""
    named = [(f"slide-{n}.jpg", content) for n, content in enumerate(pages_html, 1)]
    named += [("cover-alt.jpg", extra)] if extra else []
    with tempfile.TemporaryDirectory() as work:
        jobs = []
        for number, (name, content) in enumerate(named, 1):
            source = pathlib.Path(work) / f"{number}.html"
            source.write_text(content, encoding="utf-8")
            jobs.append({"html": str(source), "jpg": str(folder / name)} | (size or {}))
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
        post = json.loads(source.read_text(encoding="utf-8"))
        # A story is not on the profile grid, so it takes no turn of the grounds.
        if source.parent != besides and post.get("posted") and post.get("kind") != "tonight":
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


def run_draft_numbers(args):
    first, last = picks.window("week", berlin_today())
    first, last = args.start or first, args.end or last
    folder = OUT / f"{first}-numbers"
    target = folder / "post.json"
    if target.exists():
        raise SystemExit(f"{target} exists. Build it, or delete it for a new draft.")
    try:
        listed = picks.fetch_events(picks.SITE, first, last)
        values = tally(listed, first, last, genre_families(picks.SITE), feature_counts(picks.SITE, first, last))
    except (urllib.error.URLError, OSError) as error:
        raise SystemExit(f"cannot read {picks.SITE}: {error}") from error
    if not values:
        raise SystemExit(f"no events from {first} to {last}")
    last_one = last_posted(OUT)
    post = rotate(draft_numbers(values, first, last), next_look(last_one and last_one[1]))
    folder.mkdir(parents=True, exist_ok=True)
    write_post(target, post)
    for slide in numbered(post, values)["slides"]:
        print(f"{slide['title']}: {slide['text']}")
    if found := facts(values):
        print('\nA fact may go last, only if one stands out. Add it to the slides as {"stat": "<name>"}:')
        for name, said in found.items():
            print(f"  {name}: {said}")
    print(f"\nEdit {target}\nThen: python3 scripts/post-slides.py build {shown(folder)}")
    return 0


def run_draft(args):
    if args.kind == "numbers":
        return run_draft_numbers(args)
    if not args.per_day:
        args.picks = args.picks or PICKS.get(args.kind)
    args.per_day = args.per_day or (None if args.picks else PER_DAY[args.kind])
    picked, days = picks.suggestions(args, picks.SITE)
    if not any(days.values()):
        raise SystemExit("nothing to suggest for these days")
    subject = (args.subject, picks.fetch_subject(picks.SITE, args.subject)) if args.kind == "spotlight" else None
    folder = OUT / "-".join(x for x in (str(min(days)), args.kind, subject and subject[0]) if x)
    prune(OUT, berlin_today())
    target = folder / "post.json"
    if target.exists():
        raise SystemExit(f"{target} exists. Build it, or delete it for a new draft.")
    if args.kind == "tonight":
        return run_draft_tonight(target, days, picked)
    last = last_posted(OUT)
    post = rotate(draft(args.kind, days, subject), next_look(last and last[1]))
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
    print(f"\nEdit {target}\nThen: python3 scripts/post-slides.py build {shown(folder)}")
    return 0


def run_draft_tonight(target, days, picked):
    target.parent.mkdir(parents=True, exist_ok=True)
    write_post(target, draft("tonight", days))
    picks.print_days(days, picked, picks.SITE)
    long = [x["title"] for x in entries(read_post(target)[1]) if len(x["title"]) > LONG_TITLE]
    if long:
        print("\nShorten these titles:\n  " + "\n  ".join(long))
    folder = shown(target.parent)
    print(f"\nEdit {target}\nThen: python3 scripts/post-slides.py build {folder}")
    return 0


def run_build_tonight(source, post, found):
    """Writes slide-1.jpg and caption.txt. The operator adds the caption and the link sticker in the app."""
    if reasons := refusals(post, found):
        raise SystemExit("No story written. Fix these in the post file:\n  " + "\n  ".join(reasons))
    if not post["events"]:
        raise SystemExit("No story written. The post file has no events")
    folder = source.resolve().parent
    for old in [*folder.glob("slide-*.jpg"), folder / "caption.txt"]:
        old.unlink(missing_ok=True)
    problems = render([story(post, found, districts())], folder, size=STORY)
    for entry in entries(post):
        if found[entry["slug"]].get("assumedStartTime"):
            print(f"Check the time, the venue states none: {entry['slug']}")
    print(f"A story in {folder / 'slide-1.jpg'}. Upload it in the app with a link sticker right of the stamp:")
    print(f"  {sticker(post)}")
    if caption := post.get("caption", "").strip():
        (folder / "caption.txt").write_text(caption + "\n", encoding="utf-8")
        print(f"Caption: {caption}")
    else:
        print('No caption yet: write one short line as "caption" in the post file, and build again')
    print("Add music with the Music sticker: its clip length sets how long the image shows, not the default 5 seconds")
    print(f"Then: python3 scripts/post-slides.py posted {folder}")
    if problems:
        print("Does not fit:\n  " + "\n  ".join(problems), file=sys.stderr)
        return 1
    return 0


def shown(path):
    """[path] as a person types it: under ~ when it is in the home directory."""
    try:
        return f"~/{path.relative_to(pathlib.Path.home())}"
    except ValueError:
        return str(path)


def prune(root, today):
    """Deletes the images of the posts posted more than PRUNE_DAYS before [today]; post.json and caption.txt stay."""
    for source in root.glob("*/post.json"):
        try:
            posted = datetime.date.fromisoformat(json.loads(source.read_text(encoding="utf-8")).get("posted", ""))
        except (OSError, ValueError):
            continue
        if (today - posted).days > PRUNE_DAYS:
            for image in source.parent.glob("*.jpg"):
                image.unlink()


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
    # A story is not a post, so it comes on top of the day's post and never in its place.
    stories = [e for e in calendar if e["action"] == "story" and e["due"] == WEEKDAYS[today.weekday()]]
    told = [line for e in stories for line in next_step(root / f"{day}-{e['name']}", e["name"], e["note"])]
    rows = {WEEKDAYS.index(e["due"]): e for e in calendar if e["action"] == "weekly"}
    kind = rows[today.weekday()]["name"] if today.weekday() in rows else None
    skipped = any(e["action"] == "skip" and e["due"] == day and e["name"] == kind for e in calendar)
    if lines or not kind or skipped:
        return lines + told
    return next_step(root / f"{picks.window(kind, today)[0]}-{kind}", kind, rows[today.weekday()]["note"]) + told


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
    if post.get("kind") == "tonight":
        raise SystemExit(f"{source.parent.name} is a story, and a story takes no turn of the grounds")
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
    if post.get("kind") == "tonight":
        return run_build_tonight(source, post, found)
    if post.get("kind") == "numbers":
        # Every number is counted again from what the site lists now, never typed.
        first, last = (datetime.date.fromisoformat(post[k]) for k in ("from", "to"))
        try:
            families = genre_families(picks.SITE)
            features = feature_counts(picks.SITE, first, last)
        except (urllib.error.URLError, OSError) as error:
            raise SystemExit(f"cannot read {picks.SITE}: {error}") from error
        values = tally(listed, first, last, families, features)
        if unknown := [x["stat"] for x in post["slides"] if "stat" in x and x["stat"] not in STATS | FACTS]:
            raise SystemExit(f"No slides written. No such number: {', '.join(unknown)}")
        post = stat_slides(post)
        if gaps := stat_gaps(post, values):
            raise SystemExit("No slides written. Take these slides out of the post file:\n  " + "\n  ".join(gaps))
        post = numbered(post, values)
    counted = listed
    if post.get("kind") == "spotlight":
        subject = picks.fetch_subject(picks.SITE, post["subject"])
        if subject[0] == "feature":
            try:
                listed = picks.mark_feature(picks.SITE, listed, subject[1], post["from"], post["to"])
            except (urllib.error.URLError, OSError) as error:
                raise SystemExit(f"cannot read {picks.SITE}: {error}") from error
        counted = [e for e in listed if picks.matches(e, subject)]
    if (
        reasons := refusals(post, found, counted)
        + photo_problems(post)
        + motif_problems(post)
        + backdrop_problems(post)
    ):
        raise SystemExit("No slides written. Fix these in the post file:\n  " + "\n  ".join(reasons))

    handles, without = {}, []
    if "{venues}" in post["caption"] or "{list}" in post["caption"]:
        try:
            handles, without = venue_handles(post, found, read_venue)
        except (urllib.error.URLError, OSError) as error:
            raise SystemExit(f"cannot read a venue on {picks.SITE}: {error}") from error
    acts, hosts, offered = {}, {}, {}
    if "{artists}" in post["caption"] or "{list}" in post["caption"]:
        # The acts and the promoters come from one read of each event.
        detail = functools.cache(read_event)
        try:
            acts = artist_handles(post, found, detail, read_artist)
            hosts, offered = chosen_hosts(post, promoter_handles(post, found, detail, read_promoter))
        except (urllib.error.URLError, OSError) as error:
            raise SystemExit(f"cannot read an event on {picks.SITE}: {error}") from error
    total = sum(e.get("status") == "SCHEDULED" and not e.get("soldOut") for e in counted)
    fill = filler(post, found, total, handles, acts, hosts)
    # A post whose venues have no account leaves no gap where their line was.
    caption = re.sub(r"\n{3,}", "\n\n", fill(post["caption"])).strip() + "\n"
    others = {*handles.values(), *(h for pairs in acts.values() for h, _ in pairs)}
    hosted = only_hosts(caption, hosts, others)
    if refused := too_many(caption, [h for h, _ in hosted]):
        raise SystemExit(refused)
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
    for name, host in hosted:
        print(f"Mentioned as a host, check it is theirs: @{name} for {host}")
    for slug, pairs in offered.items():
        named = ", ".join(f"@{h} for {p}" for h, p in pairs)
        print(f'Not mentioned, a host has an account: {named}. Set "hosts": true on {slug} to tag it')
    if chosen:
        print(f"Photo by {chosen['author']}. Check it shows {chosen['place']} and no one up close")
        print(f"slide-1.jpg is the {chosen.get('layout', 'band')} layout, cover-alt.jpg the {other}")
        if post["cover"].get("motif"):
            print(f"The {post['cover']['motif']} motif is left out: the cover has a photo")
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
    picks.add_arguments(
        commands.add_parser("draft", help="write a post file from your picks and the suggestions"), extra=("numbers",)
    )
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

#!/usr/bin/env python3
"""Instagram posts of our venues and promoters that hold a line-up, set times or accounts our event lacks.

    python3 scripts/instagram-lineups.py refresh               # over `scripts/ej.sh up production`
    python3 scripts/instagram-lineups.py refresh --limit 35    # read 35 accounts at most
    python3 scripts/instagram-lineups.py next                  # the next 5 posts, the soonest event first
    python3 scripts/instagram-lineups.py done <permalink>…     # entered: never shown again
    python3 scripts/instagram-lineups.py skip <permalink>…     # nothing to enter: never shown again

`refresh` reads the posts of the venues and promoters with an event in the next 14 days, through Business Discovery
(ADR-048), and compares each post with our event on the date it names. A programme post with a heading per day is
compared day by day. It keeps a post for one of these:

    acts     the caption bills acts our line-up does not hold
    times    the caption prints set times, and our line-up has none
    links    the caption tags the account of a billed act whose row has no `instagramUrl`
    flyer    a party of ours has no line-up, and the caption bills nobody: the image may
    unlisted the venue's own post bills acts for a day on which we hold no event of the venue

It proposes and writes nothing: `/set-times <permalink> <event>` reads the post and lists the writes. Business
Discovery mostly drops the `@` of a tag, so an account is recognised by its shape (`ell.i.on`, `_markussommer`) or by
the act's name inside it (`itstheklix`). A miss is possible both ways, and the post decides.

At its end `refresh` prints the accounts that two or more of the read ones tag and that no venue or promoter of ours
holds. One of them can be a promoter we do not know. They are printed and not stored, because an account can be a
person's.

The rate limit is the one `instagram-comments.py` uses, and the run stops at the same 60 %. After a run of that script
about 35 accounts are left, so a daily run comes round to every account in about a week. The accounts read longest ago
and those with an event in the next 3 days come first. Captions are read in memory and never stored. The queue keeps
the link, the account, the event and the counts, in ~/.local/state/event-junkie/instagram/lineups/, and a handled link
is deleted after 30 days.

Exit code: 0 after a full run, 2 when `refresh` stopped early.
"""

import argparse
import collections
import datetime
import functools
import importlib.util
import pathlib
import re
import sys
import unicodedata

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from admin_api import add_env_argument, http_get, importer_for, pages  # noqa: E402

STATE = pathlib.Path.home() / ".local/state/event-junkie/instagram/lineups"
ACCOUNTS_PER_RUN = 100
# A line-up is often posted weeks before the night, unlike a post worth a comment.
POST_DAYS = 21
PER_RUN = 5
FIELDS = ("permalink", "kind", "account", "posted", "event", "date", "starts", "gains")
GAINS = ("acts", "times", "links", "flyer", "unlisted")

CLOCK = r"(?:[01]?\d|2[0-4])(?:[:.h][0-5]\d)?(?:\s*(?:uhr|h))?"
UNTIL = rf"(?:\s*(?:-|–|—|bis|to)\s*(?:{CLOCK}|end\w*|late|close|closing|open end))?"
LEADING = re.compile(rf"^({CLOCK}{UNTIL})\s*(?:[|:–—-]\s*)?(?=\D)", re.IGNORECASE)
TRAILING = re.compile(rf"\s*[|:(–—-]?\s*((?:[01]?\d|2[0-4])[:.h][0-5]\d(?:\s*uhr)?{UNTIL})\)?$", re.IGNORECASE)
BULLET = re.compile(r"^[^\w@(\"'“„]+")
JOIN = re.compile(r"\s+(?:b2b|b3b|b4b|vs\.?|&|\+|x)\s+|\s*[,/|•·]\s*", re.IGNORECASE)
ROLE = re.compile(r"\s*[(\[][^()\[\]]*[)\]]\s*$|\s+(?:live|dj[ -]?set|live[ -]?set|hybrid)$", re.IGNORECASE)
HEADING = re.compile(r"\b(line[ -]?up|running order|timetable|set ?times|with|mit|djs?|acts?)\b\W*$", re.IGNORECASE)
HANDLE = re.compile(r"(?<![\w.@/#-])@?([a-z0-9_][a-z0-9._]{1,28}[a-z0-9_])(?![\w/@-])")
SITE = re.compile(
    r"(?:https?:|www\.)|\.(?:de|com|net|org|eu|fm|co|io|uk|me|app|info|club|events?|tickets?|shop)(?:/|$)"
)
# A line that holds one of these is prose, a door price or a notice, not a name.
PROSE = {
    "a", "ab", "abendkasse", "alle", "and", "are", "at", "auf", "aus", "beginn", "bei", "bio", "bis", "by", "das",
    "dem", "den", "der", "die", "doors", "dresscode", "ein", "eine", "einlass", "eintritt", "entry", "euch", "eur",
    "euro", "for", "free", "from", "für", "guest", "guests", "guestlist", "heute", "hosted", "ihr", "im", "in", "ins",
    "is", "ist", "jahr", "join", "link", "location", "min", "more", "mit", "morgen", "neue", "neues", "nur", "of",
    "omu", "on", "our", "partybeginn", "photos", "presale", "presents", "see", "sold", "start", "tba", "tbc", "the",
    "ticket", "tickets", "to", "today", "tomorrow", "tonight", "uhr", "und", "uns", "until", "venue", "videos", "von",
    "vvk", "we", "wir", "with", "you", "your", "zu", "zum", "zur",
}  # fmt: skip
# Two-word headings and single words that stand alone on a line of a post without being an act.
NOT_AN_ACT = {
    "berlin", "club", "de", "en", "eng", "essen", "feiern", "info", "infos", "line up", "line-up", "lineup", "live",
    "music", "party", "room 1", "room 2", "timetable", "trinken", "xx", "xo", "xoxo",
    # What a floor plays. A list of genres looks the same as a list of acts.
    "80er", "80s", "90er", "90s", "2000er", "afrobeats", "charts", "classics", "dance", "disco", "dnb", "drum & bass",
    "electro", "funk", "hip hop", "hip-hop", "hiphop", "hits", "house", "indie", "metal", "ndw", "partyhits", "pop",
    "psytrance", "punk", "r&b", "rap", "reggaeton", "rnb", "rock", "schlager", "soul", "techno", "trance",
}  # fmt: skip
NO_ACT = re.compile(r"^(?:programm)?kino|^filmkunst$|^kultur|film$", re.IGNORECASE)
ADDRESS = re.compile(
    r"\b\d{5}\b|(?:str\.|stra(?:ß|ss)e|platz|allee|damm|ufer|weg)\s*\d|^berlin\b|^s\+u\b|^[su]-(?:bhf|bahn|\w{5})",
    re.IGNORECASE,
)
# A date or a clock that is left in a name: `DO 31. DEZ`, `31 December 2026`.
DATED = re.compile(
    r"\d[./:]\d|\b\d{1,2}\.?\s*(?:jan|jän|feb|mär|mar|apr|mai|may|jun|jul|aug|sep|okt|oct|nov|dez|dec)|\b20\d\d\b",
    re.IGNORECASE,
)
ARTICLE = re.compile(r"^(?:the|die|das|der)\s+(?=\S{4})", re.IGNORECASE)
INSTRUMENT = r"(?:bass|cello|clarinet|drums|flute|guitar|gitarre|keys|percussion|piano|sax(?:ophone)?|trumpet|vocals)"
PLAYS = re.compile(rf"(?:^|\s+[–—-]\s+){INSTRUMENT}$", re.IGNORECASE)
# A floor's name on a line of its own stands between two lists of acts and ends neither.
FLOOR_LINE = re.compile(r"(?:[\w -]{0,20}floor|keller|garten|saal|klub)\W*", re.IGNORECASE)
# `OHM: Jay Duncan`: the floor before an act.
FLOOR = re.compile(r"^[^:]{2,20}:\s+(?=\S)")
# A play's caption credits its stage design and its cast, which are not the acts of our line-up.
BILLED_TYPES = {"PARTY", "CONCERT", "FESTIVAL", "COMEDY"}
MAX_WORDS = 4
MAX_LENGTH = 34


@functools.cache
def comments_module():
    # The hyphen in the file name rules out a plain import. instagram-comments.py owns the Graph read and the dates.
    spec = importlib.util.spec_from_file_location(
        "instagram_comments", pathlib.Path(__file__).parent / "instagram-comments.py"
    )
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def squash(name):
    """[name] as letters and digits only: `Ell.i.on` and `ELLI.ON` are both `ellion`."""
    plain = unicodedata.normalize("NFKD", name.casefold())
    return "".join(c for c in plain if c.isalnum())


def same_act(a, b):
    """Whether two spellings are one act: equal once squashed, or the longer holds the shorter (`itstheklix`)."""
    a, b = sorted((squash(a), squash(b)), key=len)
    return bool(a) and (a == b or (len(a) >= 4 and a in b))


def handle_shaped(word):
    """Whether [word] reads as an account without its `@`: lower case with an inner `_`, `.` or digit, and no site."""
    return bool(
        HANDLE.fullmatch(word)
        and len(word) >= 4
        and re.search(r"[a-z]", word)
        and not SITE.search(word)
        and re.search(r"_|\.(?=\w)|\d", word.lstrip("@"))
        and not re.fullmatch(rf"@?(?:{CLOCK}|b\db|\d+\w{{1,3}})", word)
    )


def billed(text):
    """The names one line of a caption bills, or none when the line is prose."""
    if (
        "#" in text
        or SITE.search(text.casefold())
        or re.search(r"[!?…€%]|\.$|:$", text.strip())
        or ADDRESS.search(text)
    ):
        return []
    if DATED.search(text):
        return []
    text = FLOOR.sub("", text)
    names = []
    for part in JOIN.split(text):
        name = ROLE.sub("", part.strip()).strip(" -–—*_\"“”„'") if not handle_shaped(part.strip()) else part.strip()
        name = PLAYS.sub("", name)
        words = name.casefold().split()
        if not name:
            continue
        if (
            len(words) > MAX_WORDS
            or len(name) > MAX_LENGTH
            or PROSE & set(words)
            or name.casefold() in NOT_AN_ACT
            or NO_ACT.search(name)
            or not re.search(r"[^\W\d_]{2}|\d[^\W\d_]|[^\W\d_]\d", name)
        ):
            return []
        names.append(name)
    return names


def slots(lines):
    """The acts of [lines], each with whether a set time stands beside it.

    An act counts only in company: three in a row, a comma list of three, two with a set time anywhere in the section,
    or any under a heading such as `LINE UP`. A single short line is a greeting more often than a name.
    """
    found, alone, run, headed = [], [], [], False

    def close():
        if len(run) >= 3 or (headed and run):
            found.extend(run)
        else:
            alone.extend(s for s in run if s[1])
        run.clear()

    for raw in lines:
        line = BULLET.sub("", raw.strip()).strip()
        if not line or FLOOR_LINE.fullmatch(line):
            continue
        if len(line) <= MAX_LENGTH and HEADING.search(line):
            close()
            headed = True
            continue
        head, tail = LEADING.search(line), TRAILING.search(line)
        text = line[head.end() :] if head else line[: tail.start()] if tail else line
        names = billed(text)
        if names:
            run.extend((n, bool(head or tail)) for n in names)
        else:
            close()
            headed = False
    close()
    if len(alone) + sum(timed for _, timed in found) >= 2:
        found.extend(alone)
    return list(dict(sorted(found, key=lambda s: s[1])).items())


def plain(caption):
    """[caption] without styled letters (`𝑲𝑰𝑬𝒁`) and invisible characters, which no comparison would match."""
    text = unicodedata.normalize("NFKC", caption)
    return "".join(c for c in text if c == "\n" or unicodedata.category(c) != "Cf")


def sections(caption, posted):
    """The caption cut into days: (date, heading, lines). One date takes the whole caption; no date takes none.

    Two headings on one date are two nights, such as a club's own and the after-hours next door.
    """
    c = comments_module()
    lines = caption.splitlines()
    heads = [(i, min(days)) for i, line in enumerate(lines) if (days := c.named_dates(line, posted))]
    if len({day for _, day in heads}) > 1:
        ends = [i for i, _ in heads[1:]] + [len(lines)]
        return [(day, lines[i], lines[i + 1 : end]) for (i, day), end in zip(heads, ends, strict=True)]
    days = {day for _, day in heads} or c.caption_dates(caption, posted)
    return [(min(days), "", lines)] if days else []


def accounts_of(caption):
    """The words of [caption] that read as an account."""
    words = (w.strip(",;:()[]!?“”\"'").rstrip(".") for w in caption.split())
    return {w.lstrip("@") for w in words if handle_shaped(w) or re.fullmatch(r"@[a-z0-9._]{3,30}", w)}


def gains(acts, media_type, event, detail, known=()):
    """What a section holds that our event lacks, as {gain: count}. [known] are the names that are no act."""
    acts = [(n, timed) for n, timed in acts if not any(same_act(n, k) for k in known)]
    if event is None:
        return {"unlisted": len(acts)} if len(acts) >= 3 else {}
    if event.get("eventType") not in BILLED_TYPES:
        return {}
    lineup = detail.get("lineup") or []
    ours = [x["artist"]["name"] for x in lineup]
    stages = {x["stage"] for x in lineup if x.get("stage")}
    own = {squash(o) for o in (event["venue"]["name"], *(p["name"] for p in detail.get("promoters") or []), *stages)}
    # A post names the night in part: `SLOWESTER` for `SLOWESTER /// Barfuß ins neue Jahr`.
    title = squash(event["title"])
    acts = [(n, timed) for n, timed in acts if squash(n) not in own and squash(n) not in title]
    found = {}
    new = [n for n, _ in acts if not any(same_act(n, o) for o in ours)]
    # One stray line beside a complete line-up is a greeting or a floor, not an act we miss.
    if len(new) >= 2 or (new and not ours):
        found["acts"] = len(new)
    timed = sum(t for _, t in acts)
    if timed >= 2 and not any(x.get("setStart") for x in lineup):
        found["times"] = timed
    if not ours and not acts and event.get("eventType") == "PARTY" and media_type != "VIDEO":
        found["flyer"] = 1
    return found


def is_night(event, detail, heading, acts):
    """Whether one of several nights on a date is [event]: its title is in the heading, or it bills one of [acts]."""
    ours = [x["artist"]["name"] for x in detail.get("lineup") or []]
    return squash(event["title"]) in squash(heading) or any(same_act(n, o) for n, _ in acts for o in ours)


def is_account_of(tag, name):
    """Whether [tag] is an account of [name]. A plain word is one only when it holds the whole name
    and is not the name itself: `maraklick` is an account of Mara Klick, `mara` is not.

    `techno, acid and dark sounds` tags neither Acid nor Omi on Acid.
    """
    whole = squash(name) in squash(tag) and tag != name.casefold()
    return same_act(tag, name) and (handle_shaped(tag) or whole)


def tagged_acts(caption, detail):
    """The billed acts whose account the caption tags, as {artist slug: account}."""
    words = {w.strip(",;:()[]!?“”\"'").lstrip("@") for w in caption.split()}
    tags = [w for w in words if re.fullmatch(r"[a-z0-9._]{4,30}", w) and not SITE.search(w)]
    found = {}
    for x in detail.get("lineup") or []:
        # An account often drops or respells the article: `thee_sires` is The Sires.
        name = ARTICLE.sub("", x["artist"]["name"])
        held = [t for t in tags if is_account_of(t, name)]
        if held:
            found[x["artist"]["slug"]] = min(held, key=len)
    return found


def rows_of(account, media, now, detail_of, artist_of):
    """The queue rows of one account: one per post and event that adds something."""
    c = comments_module()
    rows = []
    today = now.astimezone(c.BERLIN).date()
    for m in media:
        caption, stamp = plain(m.get("caption") or ""), datetime.datetime.fromisoformat(m["timestamp"])
        if not caption or stamp < now - datetime.timedelta(days=POST_DAYS):
            continue
        parts = sections(caption, c.posted_day(m["timestamp"]))
        shared = {day for day, n in collections.Counter(day for day, _, _ in parts).items() if n > 1}
        for day, heading, lines in parts:
            if not today <= day <= today + datetime.timedelta(days=c.DAYS_AHEAD):
                continue
            held = [e for e in account["events"] if c.bookable(e) and c.date_of(e) == day]
            if len(held) > 1:
                text = squash(" ".join(lines))
                held = [e for e in held if squash(e["title"]) in text] or held
            acts = slots(lines)
            if not held:
                # A promoter plays many houses and a venue's running show started earlier: only a venue's night is ours.
                running = any(c.on(e, {day}) for e in account["events"])
                found = gains(acts, m["media_type"], None, {}) if account["kind"] == "venue" and not running else {}
                event = None
            elif len(held) == 1:
                event, detail = held[0], detail_of(held[0]["slug"])
                if day in shared and not is_night(event, detail, heading, acts):
                    continue
                found = gains(acts, m["media_type"], event, detail, [account["handle"]])
                # A programme can write the night and its acts on one line, the date's.
                text = "\n".join([heading, *lines])
                missing = [s for s in tagged_acts(text, detail) if not artist_of(s).get("instagramUrl")]
                if missing:
                    found["links"] = len(missing)
            else:
                continue
            if found:
                rows.append(
                    {
                        "permalink": c.bare(m["permalink"]),
                        "kind": account["kind"],
                        "account": f"@{account['handle']}",
                        "posted": m["timestamp"],
                        "event": event["slug"] if event else "",
                        "date": str(day),
                        "starts": f"{day}T{(c.clock(event) if event else '') or '23:59'}",
                        "gains": " ".join(f"{g}:{found[g]}" for g in GAINS if g in found),
                    }
                )
    return rows


def weight(row):
    """How much a row holds: the acts, times and links it counts, a flyer last."""
    held = dict(g.split(":") for g in row["gains"].split())
    return sum(int(n) for g, n in held.items() if g != "flyer")


def merged(old, new, handled, now):
    """The queue after a refresh: per account and night the post that holds most, the newest of equals."""
    local = now.astimezone(comments_module().BERLIN).strftime("%Y-%m-%dT%H:%M")
    reread = {(r["permalink"], r["date"]) for r in new}
    rows = {}
    for r in sorted([*(o for o in old if (o["permalink"], o["date"]) not in reread), *new], key=lambda r: r["posted"]):
        key = (r["account"], r["event"] or r["date"])
        if (r["permalink"], r["date"]) in handled or r["starts"] <= local:
            continue
        if key not in rows or weight(r) >= weight(rows[key]):
            rows[key] = r
    return list(rows.values())


def due(queue, handled, now, n=PER_RUN):
    """The next rows, the soonest night first. A post with nothing but a flyer to read comes after all others."""
    local = now.astimezone(comments_module().BERLIN).strftime("%Y-%m-%dT%H:%M")
    rows = [r for r in queue if (r["permalink"], r["date"]) not in handled and r["starts"] > local]
    return sorted(rows, key=lambda r: (not weight(r), r["date"], -weight(r), r["permalink"]))[:n]


def unknown_accounts(captions, held):
    """The accounts that two or more of our accounts tag and [held] lacks. [captions] is keyed by our account."""
    tagged = {a: {h for caption in texts for h in accounts_of(caption)} - held for a, texts in captions.items()}
    counts = collections.Counter(h for tags in tagged.values() for h in tags)
    return [(h, n) for h, n in counts.most_common() if n >= 2]


def handled_nights(state):
    """The handled (permalink, night) pairs. A programme post is handled one night at a time."""
    return {(r["permalink"], r["event"]) for r in comments_module().handled_rows(state)}


def our_accounts(importer):
    handle = comments_module().links_module().follow.handle
    rows = [x for kind in ("venues", "promoters") for x in pages(http_get, f"{importer}/api/admin/{kind}", pause=0.2)]
    return {name.lower() for x in rows if (name := handle(x.get("instagramUrl")))}


def refresh(env, state, limit, now):
    c = comments_module()
    links = c.links_module()
    importer, token = importer_for(env), links.read_token()
    today = now.astimezone(c.BERLIN).date()
    end = today + datetime.timedelta(days=c.DAYS_AHEAD)
    accounts = c.accounts_ahead(importer, c.public(f"events?from={today}&to={end}"), today, end)
    held = our_accounts(importer)

    @functools.cache
    def public(path):
        return http_get(f"{c.SITE}/api/{path}")

    read_log = {r["handle"]: r for r in c.read_rows(state / "read.tsv", c.READ_FIELDS)}
    new, captions, highest, stopped, read = [], {}, 0, None, 0
    try:
        for account in c.picked(accounts, {h: r["date"] for h, r in read_log.items()}, today, limit):
            media_fields = "media.limit(12){caption,permalink,timestamp,media_type}"
            fields = "business_discovery.username(%s){%s}" % (account["handle"], media_fields)
            body, used = c.graph(links.GRAPH.rsplit("/", 1)[1], {"fields": fields}, token)
            highest, read = max(highest, used), read + 1
            media = ((body or {}).get("business_discovery") or {}).get("media", {}).get("data", [])
            read_log[account["handle"]] = {
                "handle": account["handle"],
                "date": str(today),
                "state": "alive" if body else "unreadable",
            }
            captions[account["handle"]] = [plain(m["caption"]) for m in media if m.get("caption")]
            new += rows_of(account, media, now, lambda s: public(f"events/{s}"), lambda s: public(f"artists/{s}"))
            if highest >= c.MAX_USAGE:
                stopped = f"Meta reports {highest} % of the rate limit used"
                break
    except c.Stopped as e:
        stopped = str(e)
    c.write_rows(state / "read.tsv", c.READ_FIELDS, list(read_log.values()))
    c.forget_old(state, today)
    queue = merged(c.read_rows(state / "queue.tsv", FIELDS), new, handled_nights(state), now)
    c.write_rows(state / "queue.tsv", FIELDS, queue)
    print(f"{read} of {len(accounts)} accounts read, {len(new)} posts add something, usage {highest} %")
    print(f"The queue holds {len(queue)}")
    if tags := unknown_accounts(captions, held):
        print("Tagged by two or more of these accounts, and no venue or promoter of ours. An act or a promoter:")
        print("   " + ", ".join(f"@{h} ({n})" for h, n in tags[:15]))
    if stopped:
        print(f"Stopped early: {stopped}. Run it again later.", file=sys.stderr)
        return 2
    return 0


def show_next(n, state):
    c = comments_module()
    if not (state / "queue.tsv").exists():
        print("No queue yet. Run: scripts/ej.sh up production, then instagram-lineups.py refresh")
        return
    now = datetime.datetime.now(datetime.UTC)
    rows = due(c.read_rows(state / "queue.tsv", FIELDS), handled_nights(state), now, n)
    if not rows:
        print("Nothing to enter. Run refresh for new posts.")
        return
    for i, r in enumerate(rows, 1):
        print(f"{i}. {r['date']} · {r['gains']} · [{r['kind']}] {r['account']} · posted {r['posted'][:10]}")
        print(f"   {r['permalink']}")
        print(f"   ours: {c.SITE}/en/events/{r['event']}\n" if r["event"] else "   ours: no event on that day\n")
    print("Then: /set-times <permalink> <event>, and instagram-lineups.py done <permalink>… or skip <permalink>…")


def mark(links, outcome, nights, state, today):
    """Marks every queued night of [links], or only [nights], as handled."""
    c = comments_module()
    c.forget_old(state, today)
    wanted = {c.bare(link) for link in links}
    queued = c.read_rows(state / "queue.tsv", FIELDS)
    rows, before = c.handled_rows(state), handled_nights(state)
    new = {
        (r["permalink"], r["date"]): r
        for r in queued
        if r["permalink"] in wanted and (not nights or r["date"] in nights)
    }
    for (link, night), r in new.items():
        if (link, night) not in before:
            rows.append(
                {
                    "date": str(today),
                    "permalink": link,
                    "outcome": outcome,
                    "account": r["account"],
                    "event": night,
                }
            )
    c.write_rows(state / "handled.tsv", c.HANDLED_FIELDS, rows)
    print(f"{len(rows) - len(before)} marked as {outcome}")
    for link in sorted(wanted - {link for link, _ in new}):
        print(f"not in the queue: {link}", file=sys.stderr)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    refresh_parser = commands.add_parser("refresh", help="read the accounts and compare their posts with our events")
    add_env_argument(refresh_parser, default="production")
    refresh_parser.add_argument("--limit", type=int, default=ACCOUNTS_PER_RUN, help="read this many accounts at most")
    commands.add_parser("next", help="print the next posts").add_argument("n", nargs="?", type=int, default=PER_RUN)
    for outcome in ("done", "skip"):
        command = commands.add_parser(outcome, help=f"mark posts as {outcome}")
        command.add_argument("links", nargs="+")
        command.add_argument("--night", action="append", help="only this day of a programme post, YYYY-MM-DD")
    args = parser.parse_args(argv)
    if args.command == "refresh":
        return refresh(args.env, STATE, args.limit, datetime.datetime.now(datetime.UTC))
    if args.command == "next":
        show_next(args.n, STATE)
    else:
        mark(args.links, args.command, args.night, STATE, datetime.date.today())
    return 0


if __name__ == "__main__":
    sys.exit(main())

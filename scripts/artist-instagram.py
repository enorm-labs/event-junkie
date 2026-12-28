#!/usr/bin/env python3
"""Checks candidate Instagram handles for one act against the nights we hold for it (#7554).

    python3 scripts/artist-instagram.py 11355 wilderich_ --env production
    python3 scripts/artist-instagram.py 13617 eza.record ezamusic --env production

Read-only. It reads the artist from the admin API and its events from the public API, past ones included: the venue
names, the event titles and the co-billed acts. A venue's own Instagram handle counts as its name. Then it asks
Business Discovery (ADR-048) for each handle's profile name and recent captions, with the token and the rate-limit stop
of `instagram-links.py`. Letter case and accents are folded: `UniKhätu` is `UniKhatu`, `GIØ` is `GIO`.

One block per handle, with one verdict:

    CONFIRMED   the profile name or the handle holds the act's name, and a caption names a venue, title or co-billed act
    LIKELY      only one of the two: the operator compares the photos
    NO MATCH    neither
    UNREADABLE  Business Discovery cannot read it: a personal account or a dead handle, the API does not tell which

It writes nothing. A CONFIRMED handle is written with `PATCH /api/admin/artists/<id>`, `instagramUrl` and `expect`.

Exit code: 0 when a handle is CONFIRMED, 1 when none is, 2 on an error or at the rate-limit stop.
"""

import argparse
import importlib.util
import json
import pathlib
import re
import sys
import unicodedata
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from admin_api import add_env_argument, http_get, importer_for, pages  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parent.parent
BFF_PORTS = {"local": 8080, "staging": 18080, "production": 28080}
POSTS = 100
EVER = "2000-01-01"
# A compact name this short also sits inside unrelated words, so it must match as whole words.
MIN_INSIDE = 5
MIN_TERM = 3
# Letters NFKD does not split into a base letter and a mark.
LETTERS = str.maketrans({"ø": "o", "đ": "d", "ł": "l", "æ": "ae", "œ": "oe", "þ": "th", "ı": "i"})
# German spells an umlaut out when the keyboard lacks it: `MUENZE` is `Münze`.
UMLAUTS = str.maketrans({"ä": "ae", "ö": "oe", "ü": "ue"})
TITLE_SPLIT = re.compile(
    r"\s+(?:x|w/|with|b2b|feat\.?|ft\.?|pres\.?|presents|and|&|\+|vs\.?)\s+|[,|:/•·–—]|\s-\s", re.I
)
FILLER = {"many more", "more", "and more", "friends", "special guest", "special guests", "tba", "tbc", "guests"}
CONFIRMED, LIKELY, NO_MATCH, UNREADABLE = "CONFIRMED", "LIKELY", "NO MATCH", "UNREADABLE"


def load_links():
    # The hyphen in the file name rules out a plain import. instagram-links.py owns the token, the error and the stop.
    spec = importlib.util.spec_from_file_location("instagram_links", ROOT / "scripts/instagram-links.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


links = load_links()


def fold(text, umlauts=False):
    """Lower case, no accents, every run of other characters one space: `@GIØ_berlin!` is `gio berlin`.

    With [umlauts], `ü` is `ue` first, as German writes it without the letter.
    """
    text = (text or "").casefold()
    if umlauts:
        text = unicodedata.normalize("NFC", text).translate(UMLAUTS)
    text = unicodedata.normalize("NFKD", text.translate(LETTERS))
    text = "".join(c for c in text if not unicodedata.combining(c))
    return " ".join(re.findall(r"[a-z0-9]+", text))


def holds(text, term):
    """Whether [text] holds [term] as whole words, or, for a long term, run together: `djachimfeuervogel`.

    Each side is folded with and without the umlauts spelt out: `Münze` holds `MUENZE`, `UniKhätu` holds `UniKhatu`.
    """
    if len(fold(term).replace(" ", "")) < MIN_TERM:
        return False
    for t in {fold(text), fold(text, umlauts=True)}:
        for w in {fold(term), fold(term, umlauts=True)}:
            compact = w.replace(" ", "")
            if f" {w} " in f" {t} " or (len(compact) >= MIN_INSIDE and compact in t.replace(" ", "")):
                return True
    return False


def title_parts(title, artist):
    """A title and the names it joins: `BCCO x 240KMH` gives `BCCO x 240KMH`, `BCCO` and `240KMH`. Not the act's own."""
    parts = [title, *(p.strip() for p in TITLE_SPLIT.split(title or ""))]
    return [p for p in parts if p and fold(p) not in FILLER and fold(p) != fold(artist)]


def context(artist, events, venue_handles):
    """The (kind, term) pairs a caption may name: each venue by name and handle, each title, each co-billed act."""
    terms = []
    for event in events:
        venue = event.get("venue") or {}
        terms.append(("venue", venue.get("name")))
        terms.append(("venue", venue_handles.get(venue.get("slug"))))
        terms += [("title", part) for part in title_parts(event.get("title"), artist)]
        terms += [("act", name) for name in event.get("artistNames") or [] if fold(name) != fold(artist)]
    seen, unique = set(), []
    for kind, term in terms:
        if term and len(fold(term).replace(" ", "")) >= MIN_TERM and (kind, fold(term)) not in seen:
            seen.add((kind, fold(term)))
            unique.append((kind, term))
    return unique


def judge(artist, terms, handle, answer):
    """The verdict on one handle, from Business Discovery's answer: `unreadable`, or the `business_discovery` object."""
    if answer == "unreadable":
        return {"handle": handle, "verdict": UNREADABLE, "name": None, "named": [], "matches": []}
    name = answer.get("name") or ""
    named = [where for where, text in (("name", name), ("handle", handle)) if holds(text, artist)]
    matches = []
    for post in (answer.get("media") or {}).get("data") or []:
        caption = post.get("caption") or ""
        hits = [(kind, term) for kind, term in terms if holds(caption, term)]
        if hits:
            matches.append(((post.get("timestamp") or "")[:10], post.get("permalink") or "", hits))
    if named and matches:
        verdict = CONFIRMED
    elif named or matches:
        verdict = LIKELY
    else:
        verdict = NO_MATCH
    return {"handle": handle, "verdict": verdict, "name": name, "named": named, "matches": matches}


def ask(handle, token, posts=POSTS):
    """Business Discovery's `business_discovery` object for [handle], or `unreadable`, and the usage Meta reports.

    Any other answer raises `Stopped`, as in instagram-links.py: an expired token must not read as a dead handle.
    """
    media = f"media.limit({posts}){{caption,timestamp,permalink}}"
    fields = f"business_discovery.username({handle}){{username,name,{media}}}"
    query = urllib.parse.urlencode({"fields": fields})
    request = urllib.request.Request(f"{links.GRAPH}?{query}", headers={"Authorization": f"Bearer {token}"})
    try:
        with urllib.request.urlopen(request, timeout=30) as answer:
            body = json.loads(answer.read())
            state = links.verdict(answer.status, body)
            headers = answer.headers
    except urllib.error.HTTPError as e:
        try:
            body = json.loads(e.read())
        except ValueError:
            raise links.Stopped(f"HTTP {e.code} without a JSON answer") from e
        state, headers = links.verdict(e.code, body), e.headers
    except (urllib.error.URLError, TimeoutError) as e:
        raise links.Stopped(f"no answer: {e}") from e
    return (body["business_discovery"] if state == "alive" else state), links.usage(headers)


def check(artist, terms, handles, ask_for):
    """The verdicts, one handle at a time, and why the run stopped early, or None."""
    results = []
    for i, handle in enumerate(handles):
        try:
            answer, used = ask_for(handle)
        except links.Stopped as e:
            return results, f"{handle}: {e}"
        results.append(judge(artist, terms, handle, answer))
        if used >= links.MAX_USAGE and i + 1 < len(handles):
            return results, f"Meta reports {used} % of the rate limit used"
    return results, None


def block(result):
    """The lines printed for one handle."""
    lines = [f"@{result['handle']}  {result['verdict']}"]
    if result["verdict"] == UNREADABLE:
        return [*lines, "  Business Discovery cannot read it: a personal account or a dead handle."]
    lines.append(f"  profile name: {result['name'] or '-'}")
    lines.append(f"  act's name in: {', '.join(result['named']) or 'neither the name nor the handle'}")
    for date, permalink, hits in result["matches"]:
        lines.append(f"  {date}  {'; '.join(f'{kind} {term}' for kind, term in hits)}  {permalink}")
    if not result["matches"]:
        lines.append("  no caption names a venue, title or co-billed act")
    return lines


def exit_code(results, stopped):
    if stopped:
        return 2
    return 0 if any(r["verdict"] == CONFIRMED for r in results) else 1


def read_billing(env, artist_id):
    """The artist, its events (every page, past ones included) and the Instagram handle of each of their venues."""
    importer, bff = importer_for(env), f"http://localhost:{BFF_PORTS[env]}"
    artist = http_get(f"{importer}/api/admin/artists/{artist_id}")
    slug = urllib.parse.quote(artist["slug"])
    events = pages(http_get, f"{bff}/api/events?artist={slug}&from={EVER}")
    venue_handles = {}
    for venue_slug in {(e.get("venue") or {}).get("slug") for e in events} - {None}:
        venue = http_get(f"{bff}/api/venues/{urllib.parse.quote(venue_slug)}")
        if venue.get("instagramUrl"):
            venue_handles[venue_slug] = links.follow.handle(venue["instagramUrl"])
    return artist, events, venue_handles


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("artist_id", type=int, help="the artist's id in the admin API")
    parser.add_argument("handles", nargs="+", metavar="handle", help="a candidate handle, with or without the @")
    parser.add_argument("--posts", type=int, default=POSTS, help=f"how many recent captions to read (default {POSTS})")
    add_env_argument(parser)
    args = parser.parse_args(argv)

    handles = [links.follow.bare(h) for h in args.handles]
    try:
        artist, events, venue_handles = read_billing(args.env, args.artist_id)
    except (urllib.error.URLError, TimeoutError) as e:
        print(f"Cannot read artist {args.artist_id}: {e}", file=sys.stderr)
        return 2
    terms = context(artist["name"], events, venue_handles)
    stored = artist.get("instagramUrl") or "none"
    print(f"{artist['name']} (artist {artist['id']}), {len(events)} events, {len(terms)} terms. Stored: {stored}")
    token = links.read_token()
    results, stopped = check(artist["name"], terms, handles, lambda h: ask(h, token, args.posts))
    for result in results:
        print("\n".join(block(result)))
    if stopped:
        print(f"Stopped early: {stopped}. Run it again later.", file=sys.stderr)
    return exit_code(results, stopped)


if __name__ == "__main__":
    sys.exit(main())

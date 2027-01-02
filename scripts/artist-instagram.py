#!/usr/bin/env python3
"""Checks candidate Instagram handles for one act, venue or promoter against the events we hold for it (#7554).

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

A CONFIRMED handle gets one line on the artist's `instagramUrl`: `LINK` when it is empty, `KEPT` when it holds a
value, which is never overwritten.

The same request reads the profile's `website`, never its `biography`, which often holds a booking address (#7716).
For a CONFIRMED handle the website maps by host to one artist link field, and one line says what becomes of it:

    LINK     <artist id> <field> <url>   the field is empty: `--apply` writes it
    KEPT     <artist id> <field> <url>   the field already holds a value, which stays
    MANUAL   <artist id> <url>           a link-in-bio page, or a site whose host does not name the act
    IGNORED  <reason>                    a track, a video, a ticket shop, a mail or phone link, or no website

A MANUAL link is the operator's to read. A mail or phone link is never printed.

A link-in-bio page (`linktr.ee` first) is never fetched: its robots.txt disallows every agent.

Read-only unless given `--apply`. With it, and exactly one CONFIRMED handle, its LINK lines go in one
`PATCH /api/admin/artists/<id>`: the handle as `instagramUrl`, the website's field, and `expect: {<field>: null}` for
each. A value stored since the read is a 409, and nothing is written. LIKELY, NO MATCH and UNREADABLE write nothing:
the operator compares a LIKELY profile's photos, then writes it with `scripts/admin-write.py artist <id> --set`.

`--kind venue` and `--kind promoter` check a venue's or a promoter's handle, named by its slug:

    python3 scripts/artist-instagram.py --kind venue lokschuppen-berlin lokschuppen.berlin --env production
    python3 scripts/artist-instagram.py --kind promoter 36concerts 36concerts --env production

The terms are the titles and the acts of its events. A promoter's also hold the venues it played. A venue's own name is
no term, because its own account always names itself. A venue is also CONFIRMED when the profile's website is on the
host of the stored `websiteUrl`. Nothing is written for these kinds, and `--apply` is refused. A CONFIRMED handle
prints the line its write path takes, only into an empty field:

    MIGRATION  <slug> instagram <handle>   a row for the venue migration the operator confirms first
    MIGRATION  <slug> website <url>
    REVIEWED   <slug> instagram <url>      the column of the promoter's docs/promoters/REVIEWED.tsv row
    REVIEWED   <slug> website <url>

Exit code: 0 when a handle is CONFIRMED, 1 when none is, 2 on an error, a refused write or at the rate-limit stop.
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
from admin_api import add_env_argument, http_get, http_request, importer_for, pages  # noqa: E402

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
LINK, KEPT, MANUAL, IGNORED = "LINK", "KEPT", "MANUAL", "IGNORED"
KINDS = ("artist", "venue", "promoter")
# Where a CONFIRMED venue or promoter handle goes: the operator writes it, never this script.
WRITE_PATH = {"venue": "MIGRATION", "promoter": "REVIEWED"}
# Never `biography`: it often holds a booking address or a phone number.
PROFILE_FIELDS = "username,name,website"
MEDIA_FIELDS = "caption,timestamp,permalink"
LINK_IN_BIO = {"linktr.ee", "lnk.bio", "beacons.ai", "bio.link", "solo.to", "hoo.be", "linkin.bio", "campsite.bio"}
# Not the act's own site: a ticket shop, a release's smart link, a messenger.
NOT_OWN = {
    "eventbrite.com", "eventbrite.de", "eventim.de", "ticketmaster.de", "dice.fm", "shotgun.live", "tixforgigs.com",
    "pretix.eu", "lnk.to", "ffm.to", "fanlink.tv", "wa.me", "t.me", "instagram.com", "tiktok.com",
}  # fmt: skip
# On YouTube only a channel is the act's page: a `watch` or a `youtu.be` link is one video.
YOUTUBE_PROFILE = re.compile(r"^/(@[^/]+|channel/[^/]+|c/[^/]+|user/[^/]+)/?$")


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


def context(artist, events, venue_handles, venues=True):
    """The (kind, term) pairs a caption may name: each venue by name and handle, each title, each co-billed act.

    Without [venues] the venue terms are left out, as a venue's own account names itself in every caption.
    """
    terms = []
    for event in events:
        venue = event.get("venue") or {}
        if venues:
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


def host_of(url):
    """The host of [url] without `www.` or `m.`, with or without a scheme, or None."""
    url = (url or "").strip()
    if not url or re.match(r"(?i)^(mailto|tel|sms):", url):
        return None
    if not re.match(r"(?i)^https?://", url):
        url = f"https://{url}"
    host = urllib.parse.urlsplit(url).hostname
    return site(host) if host else None


def judge(artist, terms, handle, answer, own_host=None):
    """The verdict on one handle, from Business Discovery's answer: `unreadable`, or the `business_discovery` object.

    A profile website on [own_host], the host of a venue's stored site, confirms on its own.
    """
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
    on_own_host = bool(own_host) and host_of(answer.get("website")) == own_host
    if (named and matches) or on_own_host:
        verdict = CONFIRMED
    elif named or matches:
        verdict = LIKELY
    else:
        verdict = NO_MATCH
    return {
        "handle": handle,
        "verdict": verdict,
        "name": name,
        "named": named,
        "matches": matches,
        "website": answer.get("website"),
        "own_host": on_own_host,
    }


def site(host):
    """[host] without `www.` or `m.`: `www.soundcloud.com` is `soundcloud.com`."""
    return re.sub(r"^(?:www|m)\.", "", host.lower())


def within(host, domains):
    return any(host == d or host.endswith(f".{d}") for d in domains)


def link_for(artist_name, website):
    """What becomes of a profile's [website]: (`LINK`, field, url), (`MANUAL`, None, url) or (`IGNORED`, None, reason).

    A social host keeps only scheme, host and path, as its query is a share tracker. `LINK` here only names the field;
    `outcome` turns it into `KEPT` when the artist already holds one.
    """
    website = (website or "").strip()
    if not website:
        return IGNORED, None, "the profile has no website"
    if re.match(r"(?i)^(mailto|tel|sms):", website):
        return IGNORED, None, "a mail or phone link, not printed"
    if not re.match(r"(?i)^https?://", website):
        website = f"https://{website}"
    url = urllib.parse.urlsplit(website)
    host, path = site(url.hostname or ""), url.path.rstrip("/")
    bare = f"https://{url.hostname.lower()}{path}" if url.hostname else website
    if not host:
        return IGNORED, None, f"not a link: {website}"
    if within(host, LINK_IN_BIO):
        return MANUAL, None, website
    if within(host, NOT_OWN):
        return IGNORED, None, f"not the act's own page: {bare}"
    segments = [s for s in path.split("/") if s]
    if within(host, {"soundcloud.com"}):
        profile = host == "soundcloud.com" and len(segments) == 1
        return (LINK, "soundcloudUrl", bare) if profile else (IGNORED, None, f"not a profile: {bare}")
    if host.endswith(".bandcamp.com"):
        if segments in ([], ["music"]):
            return LINK, "bandcampUrl", f"https://{host}"
        return IGNORED, None, f"one release, not the profile: {bare}"
    if within(host, {"spotify.com"}):
        return (LINK, "spotifyUrl", bare) if segments[:1] == ["artist"] else (IGNORED, None, f"not an artist: {bare}")
    if within(host, {"youtube.com", "youtu.be"}):
        return (LINK, "youtubeUrl", bare) if YOUTUBE_PROFILE.match(path) else (IGNORED, None, f"a video: {bare}")
    if host == "ra.co":
        return (LINK, "residentAdvisorUrl", bare) if segments[:1] == ["dj"] else (IGNORED, None, f"not a DJ: {bare}")
    if within(host, {"facebook.com", "fb.com"}):
        return (LINK, "facebookUrl", bare) if segments[:1] != ["events"] else (IGNORED, None, f"an event: {bare}")
    if not holds(host.replace(".", " "), artist_name):
        return MANUAL, None, f"{website} (the host does not name the act)"
    return LINK, "websiteUrl", website


def profile_url(handle):
    return f"https://www.instagram.com/{handle}/"


def field_line(artist, field, value, other):
    """The `KEPT` line when [artist] holds [field], else the `LINK` line and the field to write."""
    if artist.get(field):
        differs = "" if artist[field].rstrip("/") == value.rstrip("/") else f" ({other} {value})"
        return f"{KEPT}  {artist['id']} {field} {artist[field]}{differs}", None
    return f"{LINK}  {artist['id']} {field} {value}", (field, value)


def outcome(artist, handle, website):
    """The lines for a CONFIRMED [handle], on itself and on its [website], and the PATCH body to send, or None."""
    lines, writes = [], []
    line, write = field_line(artist, "instagramUrl", profile_url(handle), "the handle is")
    lines.append(line)
    writes += [write] if write else []
    kind, field, value = link_for(artist["name"], website)
    if kind == IGNORED:
        lines.append(f"{IGNORED}  {value}")
    elif kind == MANUAL:
        lines.append(f"{MANUAL}  {artist['id']} {value}")
    else:
        line, write = field_line(artist, field, value, "the profile names")
        lines.append(line)
        writes += [write] if write else []
    if not writes:
        return lines, None
    return lines, {**dict(writes), "expect": {f: None for f, _ in writes}}


def listing(kind, subject, handle, website):
    """The lines for a CONFIRMED venue or promoter [handle], on itself and on its [website]. Nothing is written."""
    tag, slug = WRITE_PATH[kind], subject["slug"]
    lines = []
    stored = subject.get("instagramUrl")
    if stored:
        differs = "" if stored.rstrip("/") == profile_url(handle).rstrip("/") else f" (the handle is {handle})"
        lines.append(f"{KEPT}  {slug} instagramUrl {stored}{differs}")
    else:
        lines.append(f"{tag}  {slug} instagram {handle if kind == 'venue' else profile_url(handle)}")
    link, field, value = link_for(subject["name"], website)
    if link == IGNORED:
        lines.append(f"{IGNORED}  {value}")
    elif link == MANUAL:
        lines.append(f"{MANUAL}  {slug} {value}")
    elif field != "websiteUrl":
        lines.append(f"{IGNORED}  not a website: {value}")
    elif subject.get("websiteUrl"):
        lines.append(f"{KEPT}  {slug} websiteUrl {subject['websiteUrl']}")
    else:
        lines.append(f"{tag}  {slug} website {value}")
    return lines


def ask(handle, token, posts=POSTS, media_fields=MEDIA_FIELDS):
    """Business Discovery's `business_discovery` object for [handle], or `unreadable`, and the usage Meta reports.

    Any other answer raises `Stopped`, as in instagram-links.py: an expired token must not read as a dead handle.
    """
    media = f"media.limit({posts}){{{media_fields}}}"
    fields = f"business_discovery.username({handle}){{{PROFILE_FIELDS},{media}}}"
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


def check(artist, terms, handles, ask_for, own_host=None):
    """The verdicts, one handle at a time, and why the run stopped early, or None."""
    results = []
    for i, handle in enumerate(handles):
        try:
            answer, used = ask_for(handle)
        except links.Stopped as e:
            return results, f"{handle}: {e}"
        results.append(judge(artist, terms, handle, answer, own_host))
        if used >= links.MAX_USAGE and i + 1 < len(handles):
            return results, f"Meta reports {used} % of the rate limit used"
    return results, None


def block(result, link_lines=()):
    """The lines printed for one handle, and for a CONFIRMED one the lines on its handle and its website."""
    lines = [f"@{result['handle']}  {result['verdict']}"]
    if result["verdict"] == UNREADABLE:
        return [*lines, "  Business Discovery cannot read it: a personal account or a dead handle."]
    lines.append(f"  profile name: {result['name'] or '-'}")
    lines.append(f"  name in: {', '.join(result['named']) or 'neither the name nor the handle'}")
    if result.get("own_host"):
        lines.append(f"  website on the venue's own host: {result['website']}")
    for date, permalink, hits in result["matches"]:
        lines.append(f"  {date}  {'; '.join(f'{kind} {term}' for kind, term in hits)}  {permalink}")
    if not result["matches"]:
        lines.append("  no caption names a venue, a title or a billed act")
    lines += [f"  {line}" for line in link_lines]
    return lines


def write_links(artist, confirmed, patch):
    """Sends the one CONFIRMED handle's write with [patch]: the exit code, 2 on a refused write."""
    if len(confirmed) != 1:
        if confirmed:
            print(f"{len(confirmed)} handles are CONFIRMED: no link written. Choose one and write it by hand.")
        return 0
    body = confirmed[0][1]
    if body is None:
        return 0
    try:
        patch(artist["id"], body)
    except urllib.error.HTTPError as e:
        print(f"The write of {', '.join(k for k in body if k != 'expect')} was refused: HTTP {e.code}", file=sys.stderr)
        return 2
    print(f"Written: {', '.join(k for k in body if k != 'expect')} on artist {artist['id']}")
    return 0


def exit_code(results, stopped):
    if stopped:
        return 2
    return 0 if any(r["verdict"] == CONFIRMED for r in results) else 1


def read_billing(env, importer, kind, key):
    """The subject, its events (every page, past ones included) and the Instagram handle of each of their venues.

    An artist is read from the admin API by id, a venue or a promoter from the public API by slug.
    """
    bff = f"http://localhost:{BFF_PORTS[env]}"
    if kind == "artist":
        subject = http_get(f"{importer}/api/admin/artists/{key}")
    else:
        subject = http_get(f"{bff}/api/{kind}s/{urllib.parse.quote(key)}")
    slug = urllib.parse.quote(subject["slug"])
    events = pages(http_get, f"{bff}/api/events?{kind}={slug}&from={EVER}")
    venue_handles = {}
    for venue_slug in {(e.get("venue") or {}).get("slug") for e in events} - {None}:
        venue = http_get(f"{bff}/api/venues/{urllib.parse.quote(venue_slug)}")
        if venue.get("instagramUrl"):
            venue_handles[venue_slug] = links.follow.handle(venue["instagramUrl"])
    return subject, events, venue_handles


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("subject", help="the artist's id in the admin API, or the venue's or promoter's slug")
    parser.add_argument("handles", nargs="+", metavar="handle", help="a candidate handle, with or without the @")
    parser.add_argument("--posts", type=int, default=POSTS, help=f"how many recent captions to read (default {POSTS})")
    parser.add_argument("--kind", choices=KINDS, default="artist", help="what the subject is (default artist)")
    parser.add_argument("--apply", action="store_true", help="write the LINK lines of the one CONFIRMED handle")
    add_env_argument(parser)
    args = parser.parse_args(argv)
    if args.kind == "artist" and not args.subject.isdigit():
        parser.error("an artist is named by its id")
    if args.apply and args.kind != "artist":
        parser.error(f"--apply writes only an artist: a {args.kind}'s line goes to its {WRITE_PATH[args.kind]} path")

    handles = [links.follow.bare(h) for h in args.handles]
    importer = importer_for(args.env)
    try:
        artist, events, venue_handles = read_billing(args.env, importer, args.kind, args.subject)
    except (urllib.error.URLError, TimeoutError) as e:
        print(f"Cannot read {args.kind} {args.subject}: {e}", file=sys.stderr)
        return 2
    terms = context(artist["name"], events, venue_handles, venues=args.kind != "venue")
    own_host = host_of(artist.get("websiteUrl")) if args.kind == "venue" else None
    stored = artist.get("instagramUrl") or "none"
    label = artist["id"] if args.kind == "artist" else artist["slug"]
    print(f"{artist['name']} ({args.kind} {label}), {len(events)} events, {len(terms)} terms. Stored: {stored}")
    token = links.read_token()
    results, stopped = check(artist["name"], terms, handles, lambda h: ask(h, token, args.posts), own_host)
    confirmed = []
    for result in results:
        lines = []
        if result["verdict"] == CONFIRMED and args.kind != "artist":
            lines = listing(args.kind, artist, result["handle"], result["website"])
        elif result["verdict"] == CONFIRMED:
            lines, body = outcome(artist, result["handle"], result["website"])
            confirmed.append((result["handle"], body))
        print("\n".join(block(result, lines)))
    if stopped:
        print(f"Stopped early: {stopped}. Run it again later.", file=sys.stderr)
    written = 0
    if args.apply and not stopped:
        url = f"{importer}/api/admin/artists"
        written = write_links(artist, confirmed, lambda i, body: http_request(f"{url}/{i}", "PATCH", body))
    return written or exit_code(results, stopped)


if __name__ == "__main__":
    sys.exit(main())

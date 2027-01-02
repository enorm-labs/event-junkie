#!/usr/bin/env python3
"""Finds the account that posted an Instagram link about one of our events, and prints the post for `/lineup`.

    python3 scripts/lineup-post.py https://www.instagram.com/p/DhsP1zxjbMm/ 17248          # an event id
    python3 scripts/lineup-post.py https://www.instagram.com/reel/DhSbfkTgIWY/ https://event-junkie.de/en/events/<slug>
    python3 scripts/lineup-post.py <post> <event> --account some.promoter --account another
    python3 scripts/lineup-post.py <post> <event> --save <dir>     # download the images and the video too

Read-only. A post's URL does not name its account. The script asks Business Discovery (ADR-048) for the posts of the
event's venue, its promoters and its acts, in that order, then of each `--account`, and stops at the first account
that holds the post. It prints the account, the date, the caption, and the type and link of each image or video. The
links expire, so `--save` downloads them now. A reel whose video Meta withholds gives only its cover.

With no account that holds the post, it lists the accounts it tried, and their posts whose caption names the event's
date or title. Meta leaves a collab or a promoted post out of the answer, so another post can hold the same text.

It never requests an instagram.com page and never asks for a `biography`. The token, the error on an expired one and
the stop near the rate limit are those of `instagram-links.py`.

Exit code: 0 the post was found, 1 no account holds it, 2 bad arguments, no event or a stop before the end.
"""

import argparse
import importlib.util
import pathlib
import re
import sys
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from admin_api import add_env_argument, http_get, importer_for  # noqa: E402

POSTS = 50
MEDIA_FIELDS = (
    "caption,timestamp,permalink,media_type,media_url,thumbnail_url,children{media_type,media_url,thumbnail_url}"
)
SHORTCODE = re.compile(r"instagram\.com/(?:[\w.]+/)?(?:p|reels?|tv)/([\w-]+)")
MONTHS = (
    "jan", "feb", "m(?:ar|är|rz)", "apr", "ma[iy]", "jun", "jul", "aug", "sep", "o[ck]t", "nov", "de[cz]",
)  # fmt: skip


def load_sibling():
    # The hyphen in the file name rules out a plain import. artist-instagram.py owns the request and its errors.
    path = pathlib.Path(__file__).resolve().parent / "artist-instagram.py"
    spec = importlib.util.spec_from_file_location("artist_instagram", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


instagram = load_sibling()
links = instagram.links


def shortcode(url):
    found = SHORTCODE.search(url or "")
    return found.group(1) if found else None


def event_id(subject, bff):
    """The id an argument names: a number as it is, a public URL or a slug through the public API."""
    if subject.isdigit():
        return int(subject)
    slug = urllib.parse.urlsplit(subject).path.rstrip("/").rsplit("/", 1)[-1]
    return http_get(f"{bff}/api/events/{urllib.parse.quote(slug)}")["id"]


def accounts_of(event, api, extra=()):
    """(handle, whose) for the venue, the promoters and the acts that hold an account, then [extra], each once."""
    rows = [("venue", f"venues/{event['venueId']}")]
    rows += [("promoter", f"promoters/{i}") for i in event.get("promoterIds") or []]
    rows += [("act", f"artists/{a['artistId']}") for a in event.get("artists") or []]
    found = {}
    for kind, path in rows:
        row = http_get(f"{api}/{path}")
        handle = links.follow.handle(row.get("instagramUrl") or "")
        if handle:
            found.setdefault(handle.lower(), f"{kind} {row['name']}")
    for handle in extra:
        found.setdefault(links.follow.bare(handle).lower(), "--account")
    return list(found.items())


def search(accounts, code, ask_for):
    """(handle, profile, post) of the first account with the post, the profiles read, and why it stopped early."""
    read = []
    for position, (handle, whose) in enumerate(accounts):
        try:
            answer, used = ask_for(handle)
        except links.Stopped as e:
            return None, read, f"@{handle}: {e}"
        read.append((handle, whose, answer))
        if answer != "unreadable":
            for post in posts_of(answer):
                if shortcode(post.get("permalink")) == code:
                    return (handle, whose, post), read, None
        if used >= links.MAX_USAGE and position + 1 < len(accounts):
            return None, read, f"Meta reports {used} % of the rate limit used"
    return None, read, None


def posts_of(answer):
    return (answer.get("media") or {}).get("data") or []


def names_event(caption, event):
    """Whether [caption] names the event's date, as `22.01.`, `22 Jan` or `January 22nd`, or its whole title."""
    _, month, day = (int(part) for part in event["eventDate"].split("-"))
    word = MONTHS[month - 1]
    dates = (
        rf"(?<![\d.])0?{day}\s?[./]\s?0?{month}(?!\d)",
        rf"(?<!\d)0?{day}(?:st|nd|rd|th)?\.?\s+{word}",
        rf"\b{word}[a-zä]*\.?\s+0?{day}(?!\d)",
    )
    text = caption.casefold()
    return event["title"].casefold() in text or any(re.search(d, text) for d in dates)


def media_of(post):
    """(type, link) for each image or video. A video whose link Meta withholds gives its cover."""
    items = (post.get("children") or {}).get("data") or [post]
    found = []
    for item in items:
        if item.get("media_url"):
            found.append((item.get("media_type") or "IMAGE", item["media_url"]))
        elif item.get("thumbnail_url"):
            found.append(("COVER ONLY", item["thumbnail_url"]))
    return found


def save(media, folder):
    """Downloads each link into [folder] as `01.jpg`, `02.mp4` and so on, and returns the paths."""
    folder.mkdir(parents=True, exist_ok=True)
    paths = []
    for number, (kind, url) in enumerate(media, 1):
        path = folder / f"{number:02d}.{'mp4' if kind == 'VIDEO' else 'jpg'}"
        with urllib.request.urlopen(url, timeout=120) as answer:
            path.write_bytes(answer.read())
        paths.append(path)
    return paths


def report_miss(read, event):
    print("No account holds the post. Tried:")
    for handle, whose, answer in read:
        note = "unreadable: a personal account or a dead handle" if answer == "unreadable" else whose
        print(f"  @{handle}  {note}")
    near = [
        (handle, post)
        for handle, _, answer in read
        if answer != "unreadable"
        for post in posts_of(answer)
        if names_event(post.get("caption") or "", event)
    ]
    if near:
        print("Their posts that name the event's date or title:")
    for handle, post in near:
        print(f"  {post['timestamp'][:10]}  @{handle}  {post['permalink']}")
        print("    " + " / ".join(line for line in post["caption"].splitlines() if line.strip()))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("post", help="the post's URL: /p/, /reel/ or /reels/")
    parser.add_argument("event", help="the event's id, its public URL or its slug")
    parser.add_argument(
        "--account", action="append", default=[], metavar="HANDLE", help="one more account to try; repeatable"
    )
    parser.add_argument("--save", type=pathlib.Path, metavar="DIR", help="download the images and the video into DIR")
    parser.add_argument("--posts", type=int, default=POSTS, help=f"posts to read per account (default {POSTS})")
    add_env_argument(parser, default="production")
    args = parser.parse_args(argv)
    code = shortcode(args.post)
    if not code:
        parser.error(f"{args.post!r} is no post URL. A story has none, so it needs a screenshot")

    importer = importer_for(args.env)
    try:
        number = event_id(args.event, f"http://localhost:{instagram.BFF_PORTS[args.env]}")
        event = http_get(f"{importer}/api/admin/events/{number}")
        accounts = accounts_of(event, f"{importer}/api/admin", args.account)
    except (urllib.error.URLError, TimeoutError) as e:
        print(f"Cannot read event {args.event}: {e}", file=sys.stderr)
        return 2
    print(f"event {number}  {event['title']}  {event['eventDate']}")
    token = links.read_token()
    found, read, stopped = search(accounts, code, lambda h: instagram.ask(h, token, args.posts, MEDIA_FIELDS))
    if not found:
        report_miss(read, event)
        if stopped:
            print(f"Stopped early: {stopped}. Run it again later.", file=sys.stderr)
            return 2
        return 1
    handle, whose, post = found
    print(f"account @{handle}  ({whose})")
    print(f"posted {post['timestamp'][:10]}  {post['permalink']}\n")
    print(post.get("caption") or "(no caption)")
    media = media_of(post)
    print()
    for kind, url in media:
        print(f"{kind}  {url}")
    if args.save:
        try:
            print("\n".join(f"saved {path}" for path in save(media, args.save)))
        except (urllib.error.URLError, TimeoutError) as e:
            print(f"A download failed: {e}", file=sys.stderr)
            return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""The Hetzner Cloud changelog entries that can break what infra/ runs (#7213).

    scripts/hetzner-changelog.py                      # the last 30 days of the live feed
    scripts/hetzner-changelog.py --days 400           # a longer window
    scripts/hetzner-changelog.py --since 2026-10-01   # from a day
    scripts/hetzner-changelog.py --feed saved.rss     # a saved feed; no network
    scripts/hetzner-changelog.py --json               # for hetzner-changelog-reminder.yml

Hetzner announces a removal in this changelog months ahead, and nowhere else we read. The feed tags an entry
with the products it touches, not with the kind of change, so the text decides whether it can break.

Exit status: 0 the check was made, with or without entries; 2 the check could not be made.
"""

import argparse
import datetime
import html
import json
import pathlib
import re
import sys
import xml.etree.ElementTree as ET
from email.utils import parsedate_to_datetime

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from admin_api import http_text  # noqa: E402

FEED_URL = "https://docs.hetzner.cloud/changelog/feed.rss"
USER_AGENT = "event-junkie-hetzner-changelog ( https://github.com/enorm-labs/event-junkie )"
CONTENT = "{http://purl.org/rss/1.0/modules/content/}encoded"

# The feed's product categories for what infra/ creates or calls. `API` covers changes to every resource,
# `Data Centers` the endpoint check-capacity.sh read until it answered 410 (#4159).
USED = {
    "API",
    "Data Centers",
    "DNS",
    "Firewalls",
    "Images",
    "Networks",
    "Object Storage",
    "Primary IPs",
    "Servers",
    "SSH Keys",
    "Volumes",
}

# An image entry is about one distribution, and the servers run Ubuntu (`var.image` in infra/modules/environment).
OUR_IMAGE = re.compile(r"\bubuntu\b", re.IGNORECASE)

# Wording of a change that can break a caller: an announcement and its removal both match.
BREAKING = re.compile(r"deprecat|remov|no longer|unavailable|required|breaking|discontinu|\b410\b", re.IGNORECASE)

# The feed holds every entry since 2022. Fewer than this is a feed this script no longer understands.
MINIMUM_ITEMS = 50


class CheckError(Exception):
    """The check could not be made, which must never read as nothing new."""


def plain(markup):
    return " ".join(html.unescape(re.sub(r"<[^>]+>", " ", markup)).split())


def parse_feed(text):
    try:
        root = ET.fromstring(text)
    except ET.ParseError as error:
        raise CheckError(f"not XML: {error}") from error
    items = root.findall("./channel/item")
    if len(items) < MINIMUM_ITEMS:
        raise CheckError(f"only {len(items)} items in the feed, expected at least {MINIMUM_ITEMS}")
    entries = []
    for item in items:
        title, guid, stamp = (item.findtext(tag) for tag in ("title", "guid", "pubDate"))
        if not (title and guid and stamp):
            raise CheckError(f"an item without a title, guid or pubDate: {title or guid!r}")
        try:
            day = parsedate_to_datetime(stamp).date()
        except (TypeError, ValueError) as error:
            raise CheckError(f"unreadable pubDate {stamp!r} on {title!r}") from error
        entries.append(
            {
                "guid": guid.strip(),
                "date": day.isoformat(),
                "title": title.strip(),
                "link": (item.findtext("link") or guid).strip(),
                "categories": sorted(c.text.strip() for c in item.findall("category") if c.text),
                "text": plain(item.findtext(CONTENT) or ""),
            }
        )
    return entries


def relevant(entry):
    products = USED.intersection(entry["categories"])
    words = f"{entry['title']} {entry['text']}"
    # An image entry is also tagged `Servers`, so another distribution's image must not count through either.
    if "Images" in entry["categories"] and not OUR_IMAGE.search(words):
        products -= {"Images", "Servers"}
    return bool(products) and bool(BREAKING.search(words))


def select(entries, since):
    return [entry for entry in entries if entry["date"] >= since.isoformat() and relevant(entry)]


def fetch(url):
    return http_text(url, headers={"User-Agent": USER_AGENT})


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    window = parser.add_mutually_exclusive_group()
    window.add_argument("--days", type=int, default=30, help="entries of the last N days (default 30)")
    window.add_argument("--since", type=datetime.date.fromisoformat, help="entries from this day, YYYY-MM-DD")
    parser.add_argument("--feed", type=pathlib.Path, help="read the feed from this file")
    parser.add_argument("--json", action="store_true", help="print one line of JSON")
    args = parser.parse_args(argv)
    since = args.since or datetime.date.today() - datetime.timedelta(days=args.days)

    try:
        text = args.feed.read_text(encoding="utf-8") if args.feed else fetch(FEED_URL)
        found = select(parse_feed(text), since)
    except (CheckError, OSError, UnicodeDecodeError) as error:
        print(f"hetzner-changelog: {error}", file=sys.stderr)
        return 2

    if args.json:
        print(json.dumps({"since": since.isoformat(), "entries": found}))
    elif found:
        print(f"{len(found)} entries since {since} can affect infra/:")
        for entry in found:
            print(f"  {entry['date']}  {entry['title']}  [{', '.join(entry['categories'])}]\n    {entry['link']}")
    else:
        print(f"No entry since {since} can affect infra/.")
    return 0


if __name__ == "__main__":
    sys.exit(main())

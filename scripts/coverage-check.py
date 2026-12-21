#!/usr/bin/env python3
"""Compares what Berlin's listing sites recommend with the events on our site.

    python3 scripts/coverage-check.py due                  # is a run due? the last report is three days old or more
    python3 scripts/coverage-check.py read                 # the curated pages as text, into temp/coverage-check/<date>/
    python3 scripts/coverage-check.py match picks.tsv      # each pick against our upcoming events

Read-only, and it posts nothing. `/coverage-check` runs it: a person or an agent reads the texts and writes the picks,
because the pages are prose and no parser holds across the sites.

`read` obeys each site's robots.txt, reads a handful of pages a site, and names the pages that only a browser may open.
The texts are the magazines' own. They stay in temp/, and only a date, a title and a venue leave them.

A picks file has four tab-separated columns, and `#` starts a comment:

    date (YYYY-MM-DD, or - when unknown)    title    venue (or -)    sites, separated by commas

`match` gives each pick one verdict:

    HELD         we list it on that date, at that venue
    CHECK        a title like it on that date: the same words at another venue, or part of them at this one
    OTHER DATE   we list the title, not on that date
    NOT LISTED   we know the venue and hold upcoming events there, not this one
    NO EVENTS    we know the venue and hold nothing upcoming there
    NO VENUE     we do not know the venue; the section of docs/EVENT_DATA_SOURCES.md that records it, if one does
"""

import argparse
import concurrent.futures
import datetime
import html.parser
import pathlib
import re
import sys
import time
import unicodedata
import urllib.error
import urllib.parse
import urllib.request
import urllib.robotparser
import zoneinfo

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from admin_api import http_request, http_text, pages  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parent.parent
SOURCES = ROOT / "docs" / "EVENT_DATA_SOURCES.md"
USER_AGENT = "event-junkie-spike/0.1 ( https://github.com/enorm-labs/event-junkie )"
AGENT_NAME = USER_AGENT.split("/")[0]
SITE = "https://event-junkie.de"
PAUSE = 1.5
API_PAUSE = 0.1
DUE_AFTER_DAYS = 3
HELD = 0.6
MAYBE = 0.4

# Each site: the pages to read, the links to follow from the first one, and how many. A magazine's monthly guide has
# a new address each month, so the pattern finds it on the landing page.
READ = {
    "berlin.de": (
        [
            "https://www.berlin.de/events/",
            "https://www.berlin.de/tickets/heute/",
            "https://www.berlin.de/wochenend-tipps/",
            "https://www.berlin.de/tickets/konzert-highlights/",
        ],
        r"/events/jahresuebersicht/\w+/$|/tickets/silvester/$",
        3,
    ),
    "visitberlin": (
        [
            "https://www.visitberlin.de/de/tagestipps-veranstaltungen-berlin",
            "https://www.visitberlin.de/de/top-veranstaltungen-berlin",
        ],
        None,
        0,
    ),
    "mitvergnuegen": (
        ["https://mitvergnuegen.com/"],
        r"/20\d\d/[\w-]*(highlights|silvester|tipps-(samstag|sonntag|wochenende)|zwischen-den-jahren)[\w-]*/$",
        5,
    ),
    "theberliner": (
        ["https://www.the-berliner.com/events/"],
        r"what-to-do-this-weekend|whats-on-this-week|berlin-club-nights|what-do-this-",
        4,
    ),
    "gratis": (["https://www.gratis-in-berlin.de/", "https://www.gratis-in-berlin.de/heute"], None, 0),
    "eventsweekly": (["https://www.berlineventsweekly.com/archive"], r"/p/berlin-events-guide-[\w-]+$", 1),
    "berlinmagazine": (["https://berlinmagazine.de/", "https://berlinmagazine.de/konzertkalender-berlin"], None, 0),
    "berlin-buehnen": (["https://www.berlin-buehnen.de/de/spielplan/"], None, 0),
    "siegessaeule": (["https://www.siegessaeule.de/termine/"], None, 0),
}

BROWSER = {
    "rausgegangen": ("https://rausgegangen.de/en/berlin/", "robots.txt admits named agents only"),
    "tip": ("https://www.tip-berlin.de/tageshighlights/", "a bot check answers 403"),
    "eventim": ("https://www.eventim.de/city/berlin-1/", "the site refuses scripts"),
    "eventbrite": ("https://www.eventbrite.de/d/germany--berlin/events--today/", "its terms forbid scripts (#356)"),
}

SKIPPED_TAGS = {"script", "style", "svg", "noscript", "nav", "footer", "template"}
BLOCK_TAGS = {"p", "div", "li", "h1", "h2", "h3", "h4", "h5", "article", "section", "br", "tr", "dt", "dd"}
FILLER = set(
    "a an and at by das dem den der des die ein eine feat ft im in mit of on the und vom von with zu zum".split()
)
VENUE_FILLER = FILLER | {"berlin", "club", "am", "e", "v"}


class TextParser(html.parser.HTMLParser):
    """The visible text of a page, one line per block, and its links."""

    def __init__(self):
        super().__init__()
        self.parts, self.links, self.hidden = [], [], 0

    def handle_starttag(self, tag, attrs):
        if tag in SKIPPED_TAGS:
            self.hidden += 1
        elif tag in BLOCK_TAGS:
            self.parts.append("\n")
        href = dict(attrs).get("href") if tag == "a" else None
        if href:
            self.links.append(href)

    def handle_endtag(self, tag):
        if tag in SKIPPED_TAGS:
            self.hidden = max(0, self.hidden - 1)

    def handle_data(self, data):
        if not self.hidden:
            self.parts.append(re.sub(r"\s+", " ", data))

    def text(self):
        lines = (" ".join(line.split()) for line in "".join(self.parts).split("\n"))
        return "\n".join(line for line in lines if line)


def parse_page(markup):
    parser = TextParser()
    parser.feed(markup)
    return parser.text(), parser.links


def fetch(url):
    return http_text(url, headers={"User-Agent": USER_AGENT, "Accept-Language": "de,en"})


def robots(url, get=fetch):
    """The host's rules, or None when they cannot be read. A missing file allows everything (RFC 9309)."""
    rules = urllib.robotparser.RobotFileParser()
    try:
        rules.parse(get(urllib.parse.urljoin(url, "/robots.txt")).splitlines())
    except urllib.error.HTTPError as error:
        if not 400 <= error.code < 500 or error.code == 429:
            return None
        rules.parse([])
    except (urllib.error.URLError, OSError):
        return None
    return rules


def followed(base, links, pattern, limit, seen):
    """The first few links on the same host that match [pattern], without the pages already read."""
    host, found = urllib.parse.urlsplit(base).netloc, []
    for link in links:
        url = urllib.parse.urljoin(base, link).split("#")[0].split("?")[0]
        if urllib.parse.urlsplit(url).netloc == host and re.search(pattern, url) and url not in seen + found:
            found.append(url)
    return found[:limit]


def read_site(name, get=fetch, pause=PAUSE):
    """The site's pages as `(url, text or None, problem or None)`, one after the other."""
    urls, pattern, limit = READ[name]
    queue, rules, results = list(urls), robots(urls[0], get), []
    if rules is None:
        return [(urls[0], None, "robots.txt cannot be read")]
    for url in queue:
        if not rules.can_fetch(AGENT_NAME, url):
            results.append((url, None, "robots.txt forbids it"))
            continue
        time.sleep(pause)
        try:
            text, links = parse_page(get(url))
        except (urllib.error.URLError, OSError) as error:
            results.append((url, None, str(error)))
            continue
        results.append((url, text, None))
        if pattern and url == urls[0]:
            queue += followed(url, links, pattern, limit, queue)
    return results


def read(out):
    out.mkdir(parents=True, exist_ok=True)
    failed = 0
    with concurrent.futures.ThreadPoolExecutor(len(READ)) as pool:
        for name, results in zip(READ, pool.map(read_site, READ), strict=True):
            body = "\n\n".join(f"##### {url}\n{text}" for url, text, _ in results if text)
            (out / f"{name}.txt").write_text(body + "\n", encoding="utf-8")
            print(f"{name}: {sum(1 for r in results if r[1])} pages, {len(body)} characters")
            for url, _, problem in results:
                if problem:
                    failed += 1
                    print(f"  NOT READ {url}: {problem}")
    print(f"\nTexts: {out}\nOnly in a browser, one page view each, on the operator's yes:")
    for name, (url, why) in BROWSER.items():
        print(f"  {name}: {url} ({why})")
    return 1 if failed else 0


def words(text, filler=frozenset()):
    """The words of [text] in lower case without accents, so `Schaubühne` and `SCHAUBUHNE` are equal."""
    plain = unicodedata.normalize("NFKD", text.replace("ß", "ss")).encode("ascii", "ignore").decode().lower()
    plain = re.sub(r"['’`]", "", plain)
    found = set(re.findall(r"[a-z0-9]+", plain))
    return (found - filler) or found


def same_venue(a, b):
    left, right = words(a, VENUE_FILLER), words(b, VENUE_FILLER)
    return bool(left and right) and (left.issubset(right) or right.issubset(left))


def event_words(event):
    festival = event.get("festival")
    parts = [event["title"], event.get("subtitle") or "", *(event.get("artistNames") or [])]
    if isinstance(festival, dict):
        parts.append(festival.get("name") or "")
    return words(" ".join(parts))


def on_date(event, date):
    return event["eventDate"] <= date <= (event.get("endDate") or event["eventDate"])


def recorded_in(venue, document):
    """The section of EVENT_DATA_SOURCES.md whose table names [venue], or None."""
    section = None
    for line in document.splitlines():
        if line.startswith("## "):
            section = line[3:].strip()
        elif section and line.startswith("| ") and same_venue(venue, line.split("|")[1]):
            return section
    return None


class Matcher:
    """Our upcoming events and venues, indexed once for every pick."""

    def __init__(self, events, venues, document=""):
        self.events = [(event_words(e), e) for e in events]
        self.venues, self.document = venues, document

    def verdict(self, date, title, venue):
        """`(verdict, detail)` for one pick."""
        found = sorted(self.alike(words(title, FILLER), venue), key=lambda f: (not f[1], -f[0]))
        today = [f for f in found if date == "-" or on_date(f[2], date)]
        if today:
            score, here, event = today[0]
            return "HELD" if here and score >= HELD else "CHECK", describe(event)
        for score, here, event in found:
            if here and score >= HELD:
                return "OTHER DATE", describe(event)
        return self.missing(venue)

    def alike(self, title, venue):
        """`(share of the title's words, whether the venue fits, event)` for each event that can be the pick."""
        wanted = {w for w in title if not w.isdigit()} or title
        for have, event in self.events:
            hits = wanted & have
            score, here = len(hits) / len(wanted), venue == "-" or same_venue(venue, event["venue"]["name"])
            # One shared word such as `Disco` says nothing at another venue, unless it is the whole title.
            telling = len(hits) > 1 or wanted == words(event["title"], FILLER)
            if (here and score >= MAYBE) or (score >= HELD and telling):
                yield score, here, event

    def missing(self, venue):
        if venue == "-":
            return "NO VENUE", "the pick names no venue"
        known = [v for v in self.venues if same_venue(venue, v["name"])]
        if not known:
            section = recorded_in(venue, self.document)
            return "NO VENUE", f"recorded under: {section}" if section else "no row in EVENT_DATA_SOURCES.md"
        best = max(known, key=lambda v: v.get("upcomingEventCount") or 0)
        count = best.get("upcomingEventCount") or 0
        return ("NOT LISTED" if count else "NO EVENTS"), f"{best['name']}: {count} upcoming"


def describe(event):
    return f"{event['eventDate']} {event['title']} @ {event['venue']['name']}"


def parse_picks(text):
    """The rows of a picks file. A row that is not four columns stops the run: a dropped pick reads as covered."""
    picks = []
    for number, line in enumerate(text.splitlines(), 1):
        if not line.strip() or line.startswith("#"):
            continue
        cells = [c.strip() for c in line.split("\t")]
        if len(cells) != 4 or not cells[1] or not re.fullmatch(r"\d{4}-\d\d-\d\d|-", cells[0]):
            raise SystemExit(f"line {number}: want date, title, venue and sites, separated by tabs: {line!r}")
        picks.append((cells[0], cells[1], cells[2] or "-", cells[3]))
    return picks


def match(picks, site):
    def get(url):
        return http_request(url, headers={"User-Agent": USER_AGENT}, timeout=60)

    try:
        # Without a date range the list keeps a run that began earlier, such as a circus season.
        events = pages(get, f"{site}/api/events", pause=API_PAUSE)
        venues = pages(get, f"{site}/api/venues", pause=API_PAUSE)
    except (urllib.error.URLError, OSError) as error:
        raise SystemExit(f"cannot read {site}: {error}") from error
    matcher, counts = Matcher(events, venues, SOURCES.read_text(encoding="utf-8")), {}
    print("verdict\tdate\ttitle\tvenue\tsites\tdetail")
    for date, title, venue, sites in picks:
        verdict, detail = matcher.verdict(date, title, venue)
        counts[verdict] = counts.get(verdict, 0) + 1
        print("\t".join((verdict, date, title, venue, sites, detail)))
    print(", ".join(f"{n} {v}" for v, n in sorted(counts.items(), key=lambda c: -c[1])), file=sys.stderr)
    return 0


def due(reports, today):
    """The line `/daily-check` prints, from the names of the reports in temp/."""
    dates = [datetime.date.fromisoformat(m[1]) for r in reports if (m := re.search(r"(\d{4}-\d\d-\d\d)\.md$", r))]
    if not dates:
        return "DUE: no coverage report yet"
    age = (today - max(dates)).days
    state = "DUE" if age >= DUE_AFTER_DAYS else "not due"
    return f"{state}: the last coverage report is {age} days old ({max(dates)})"


def berlin_today():
    return datetime.datetime.now(zoneinfo.ZoneInfo("Europe/Berlin")).date()


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("due", help="say whether a run is due")
    reading = commands.add_parser("read", help="save the curated pages as text")
    reading.add_argument("--out", type=pathlib.Path, help="folder (default temp/coverage-check/<today>)")
    matching = commands.add_parser("match", help="compare a picks file with our events")
    matching.add_argument("picks", type=pathlib.Path)
    matching.add_argument("--site", default=SITE, help=f"public read API (default {SITE})")
    args = parser.parse_args()

    if args.command == "due":
        print(due([p.name for p in (ROOT / "temp").glob("coverage-check-*.md")], berlin_today()))
        return 0
    if args.command == "read":
        return read(args.out or ROOT / "temp" / "coverage-check" / berlin_today().isoformat())
    return match(parse_picks(args.picks.read_text(encoding="utf-8")), args.site)


if __name__ == "__main__":
    raise SystemExit(main())

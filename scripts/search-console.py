#!/usr/bin/env python3
"""What Google Search shows of event-junkie.de, from the Search Console API, as JSON. Read-only.

Usage:
    python3 scripts/search-console.py summary [--days 28]       # clicks, impressions, top queries and pages, sitemaps
    python3 scripts/search-console.py inspect [--per-kind 5]    # the index state of a sample of detail pages

`summary` reads the Search Analytics report per week and the sitemap status. Google's data runs about three days
behind, so the window ends on the newest day that has data. `inspect` asks the URL Inspection API about a sample from
the sitemaps: events that start in the next 14 days, and venues, artists and promoters at random. The sample is the
same all day and changes every day. ADR-014's trigger for server rendering is detail pages indexed late or not at all,
and this is what measures it. The API allows 2,000 inspections a day per property.

Needs `gcloud`, signed in as an owner of the property, and the quota project `event-junkie-seo`:
    gcloud auth application-default login \
      --scopes=https://www.googleapis.com/auth/webmasters.readonly,https://www.googleapis.com/auth/cloud-platform
A service account does not work: Search Console refuses a new one as "not found". Exit 2 means the token is missing
or refused, and the login above fixes it. Exit 1 from `inspect` with "no address to sample" names each kind that the
sitemap gives nothing for; no page is inspected then.
"""

import argparse
import datetime
import json
import random
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request

PROPERTY = "sc-domain:event-junkie.de"
SITE = "https://event-junkie.de"
QUOTA_PROJECT = "event-junkie-seo"
API = "https://searchconsole.googleapis.com"
SITEMAP_KINDS = ("events", "venues", "artists", "promoters")
EVENT_DAYS_AHEAD = 14
LOGIN = (
    "gcloud auth application-default login --scopes="
    "https://www.googleapis.com/auth/webmasters.readonly,https://www.googleapis.com/auth/cloud-platform"
)
EVENT_DATE = re.compile(r"/events/(\d{4}-\d{2}-\d{2})-")
LOC = re.compile(r"<loc>([^<]+)</loc>")


class NoToken(Exception):
    pass


class NoSample(Exception):
    pass


def access_token():
    try:
        done = subprocess.run(
            ["gcloud", "auth", "application-default", "print-access-token"], capture_output=True, text=True
        )
    except FileNotFoundError as e:
        raise NoToken("gcloud is not installed: brew install --cask gcloud-cli") from e
    if done.returncode != 0 or not done.stdout.strip():
        raise NoToken(f"no gcloud token; run: {LOGIN}")
    return done.stdout.strip()


def call(token, path, body=None):
    request = urllib.request.Request(
        API + path,
        data=None if body is None else json.dumps(body).encode(),
        headers={
            "Authorization": f"Bearer {token}",
            "x-goog-user-project": QUOTA_PROJECT,
            "Content-Type": "application/json",
        },
        method="GET" if body is None else "POST",
    )
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            return json.load(response)
    except urllib.error.HTTPError as e:
        if e.code in (401, 403):
            raise NoToken(f"Search Console refused the token ({e.code}); run: {LOGIN}") from e
        raise


def site_path():
    return "/webmasters/v3/sites/" + urllib.parse.quote(PROPERTY, safe="")


def analytics(token, start, end, dimensions, limit):
    body = {"startDate": start, "endDate": end, "dimensions": dimensions, "rowLimit": limit}
    return call(token, site_path() + "/searchAnalytics/query", body).get("rows", [])


def by_week(day_rows):
    """Sum daily rows into ISO weeks. CTR comes from the sums; position is the impression-weighted mean."""
    weeks = {}
    for row in day_rows:
        year, week, _ = datetime.date.fromisoformat(row["keys"][0]).isocalendar()
        w = weeks.setdefault(f"{year}-W{week:02d}", {"days": 0, "clicks": 0, "impressions": 0, "weighted": 0.0})
        w["days"] += 1
        w["clicks"] += row["clicks"]
        w["impressions"] += row["impressions"]
        w["weighted"] += row["position"] * row["impressions"]
    out = []
    for key in sorted(weeks):
        w = weeks[key]
        shown = w["impressions"]
        out.append(
            {
                "week": key,
                "days": w["days"],
                "clicks": w["clicks"],
                "impressions": shown,
                "ctr": round(w["clicks"] / shown, 4) if shown else 0,
                "position": round(w["weighted"] / shown, 1) if shown else None,
            }
        )
    return out


def compact(rows):
    return [
        {
            "key": r["keys"][0],
            "clicks": r["clicks"],
            "impressions": r["impressions"],
            "position": round(r["position"], 1),
        }
        for r in rows
    ]


def summary(token, days):
    today = datetime.date.today()
    start = (today - datetime.timedelta(days=days)).isoformat()
    day_rows = analytics(token, start, today.isoformat(), ["date"], days + 1)
    end = max((r["keys"][0] for r in day_rows), default=None)
    out = {"property": PROPERTY, "start": start, "end": end, "weeks": by_week(day_rows)}
    if end:
        out["top_queries"] = compact(analytics(token, start, end, ["query"], 10))
        out["top_pages"] = compact(analytics(token, start, end, ["page"], 10))
    sitemaps = call(token, site_path() + "/sitemaps").get("sitemap", [])
    out["sitemaps"] = [
        {
            "path": s["path"],
            "last_downloaded": s.get("lastDownloaded"),
            "errors": int(s.get("errors", 0)),
            "warnings": int(s.get("warnings", 0)),
            "submitted": sum(int(c.get("submitted", 0)) for c in s.get("contents", [])),
        }
        for s in sitemaps
    ]
    return out


def sitemap_locs(url):
    request = urllib.request.Request(url, headers={"User-Agent": "event-junkie-seo-check"})
    with urllib.request.urlopen(request, timeout=60) as response:
        return LOC.findall(response.read().decode())


def sitemap_parts(index, kind):
    """The sitemaps of one kind: `/sitemap-<kind>.xml`, or its parts `/sitemap-<kind>-….xml` when it is split."""
    paths = ((url, urllib.parse.urlsplit(url).path) for url in index)
    return [u for u, path in paths if path == f"/sitemap-{kind}.xml" or path.startswith(f"/sitemap-{kind}-")]


def pick(urls, kind, per_kind, today):
    """The day's sample of one kind: the same all day, another tomorrow. Events only from those that start soon."""
    if kind == "events":
        last = (today + datetime.timedelta(days=EVENT_DAYS_AHEAD)).isoformat()
        urls = [u for u in urls if (m := EVENT_DATE.search(u)) and today.isoformat() <= m.group(1) <= last]
    rng = random.Random(f"{today.isoformat()}:{kind}")
    return rng.sample(sorted(urls), min(per_kind, len(urls)))


def sample(per_kind, today, locs):
    """The day's sample of every kind. A kind without an address raises, so a report never lacks one silently."""
    index = locs(f"{SITE}/sitemap.xml")
    picked = {}
    for kind in SITEMAP_KINDS:
        urls = [url for part in sitemap_parts(index, kind) for url in locs(part)]
        picked[kind] = pick(urls, kind, per_kind, today)
    if empty := [kind for kind, urls in picked.items() if not urls]:
        raise NoSample(f"no address to sample in {SITE}/sitemap.xml for: {', '.join(empty)}")
    return picked


def inspect(token, per_kind):
    today = datetime.date.today()
    rows = []
    for kind, urls in sample(per_kind, today, sitemap_locs).items():
        for url in urls:
            result = call(token, "/v1/urlInspection/index:inspect", {"inspectionUrl": url, "siteUrl": PROPERTY})
            status = result.get("inspectionResult", {}).get("indexStatusResult", {})
            rows.append(
                {
                    "kind": kind,
                    "url": url,
                    "verdict": status.get("verdict"),
                    "coverage": status.get("coverageState"),
                    "last_crawl": status.get("lastCrawlTime"),
                    "google_canonical": status.get("googleCanonical"),
                }
            )
    counts = {}
    for row in rows:
        kind = counts.setdefault(row["kind"], {})
        kind[row["coverage"]] = kind.get(row["coverage"], 0) + 1
    indexed = sum(1 for r in rows if r["verdict"] == "PASS")
    return {
        "property": PROPERTY,
        "day": today.isoformat(),
        "sample": len(rows),
        "indexed": indexed,
        "by_kind": counts,
        "rows": rows,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    commands = parser.add_subparsers(dest="command", required=True)
    s = commands.add_parser("summary", help="clicks, impressions, top queries and pages, sitemaps")
    s.add_argument("--days", type=int, default=28)
    i = commands.add_parser("inspect", help="the index state of a sample of detail pages")
    i.add_argument("--per-kind", type=int, default=5)
    args = parser.parse_args()
    try:
        token = access_token()
        out = summary(token, args.days) if args.command == "summary" else inspect(token, args.per_kind)
    except NoToken as e:
        print(f"search-console: {e}", file=sys.stderr)
        return 2
    except (NoSample, urllib.error.URLError) as e:
        print(f"search-console: {e}", file=sys.stderr)
        return 1
    json.dump(out, sys.stdout, indent=2, ensure_ascii=False)
    print()
    return 0


if __name__ == "__main__":
    sys.exit(main())

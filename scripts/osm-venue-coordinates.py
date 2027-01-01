#!/usr/bin/env python3
"""Coordinates for the venues we do not import, from OpenStreetMap (#2766).

    python3 scripts/osm-venue-coordinates.py                 # report: OSM against the stored point
    python3 scripts/osm-venue-coordinates.py --apply         # write the OSM points that agree
    python3 scripts/osm-venue-coordinates.py --venue Baiz    # one venue
    python3 scripts/osm-venue-coordinates.py --report temp/osm.md

**OpenStreetMap is the source, Google only the detector.** Every stored coordinate is
OpenStreetMap's, ODbL, which permits keeping it and asks for credit where it is shown. Google's
terms do not permit keeping one past 30 days on a map that is not Google's (`http/osm/nominatim.http`,
LEGAL.md § 9.3). So this script asks Nominatim for each venue's street address and writes the point
it returns. `geocode-venues.py` stays the Google detector, and `--by-name` there checks the address.

A point is written only when OpenStreetMap matched the house number and the result lies within
`--threshold` metres of the stored point, or when a search by the venue's name finds an object that
carries the venue's own website. The second is identity rather than proximity, the way `Mikropol` was
settled: it places a venue on a large site (RAW, Funkhaus) where the address point is the gate.

An address can hold several objects, and Nominatim returns any one of them. So every venue is also
searched by name. An entry with the venue's name, the same street and the same house number wins over
the address point, with the verdict `ok-own-entry` (#7807). Case and accents do not count in the name.
The website host does not decide here, because two venues can share one.

Anything else is reported for a person to settle: an address OpenStreetMap does not know, a match on
the street only, or two sources far apart.

Nominatim is a volunteer service with a usage policy: at most one request a second and a
User-Agent naming the caller. Both are enforced here. Responses cache in
`temp/osm-geocode-cache.json`, so a re-run asks again only for what changed.

Only the venue files with an empty `sources` list are read (`http/importer/seed/venues/`, #2824), so
`--venue` reports 0 venues for an imported venue. For one, ask Nominatim once by hand, with `AGENT` below
as the User-Agent.
`--apply` writes the two numbers into each file, adding them to a file that has none, and then
regenerates `dev-seed.http`.
"""

import argparse
import json
import math
import pathlib
import re
import sys
import time
import unicodedata
import urllib.error
import urllib.parse

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import seed_venues  # noqa: E402  (the shared reader, beside this script)
from admin_api import http_request  # noqa: E402

REPO = pathlib.Path(__file__).resolve().parent.parent
SEED_DIR = seed_venues.SEED_DIR
CACHE_FILE = REPO / "temp" / "osm-geocode-cache.json"
ENDPOINT = "https://nominatim.openstreetmap.org/search"
AGENT = "event-junkie-venue-audit/1.0 (https://github.com/enorm-labs/event-junkie)"
DELAY_SECONDS = 1.1


def not_imported_venues(entries):
    """Yield (name, body, path) for each venue file without an event source."""
    for entry in entries:
        if not entry["sources"]:
            yield entry["venue"]["name"], entry["venue"], entry["path"]


def street_query(address):
    """The street and first house number, for Nominatim's structured `street` field.

    `Budapester Straße 38-40` asks for 38. `Eiswerderstraße 18, Gebäude 129` asks for 18. An
    address with no number (`Große Querallee`) asks for the street, and its result will not match.
    """
    first = address.split(",")[0].strip()
    m = re.match(r"^(.*?\D)\s*(\d+)\s*([a-zA-Z]?)\b", first)
    if not m:
        return first
    return f"{m.group(2)}{m.group(3).lower()} {m.group(1).strip()}"


def metres(lat1, lon1, lat2, lon2):
    r = 6371000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp, dl = p2 - p1, math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(a))


def nominatim(query):
    """One search, after the pause Nominatim's usage policy asks for."""
    time.sleep(DELAY_SECONDS)
    return http_request(f"{ENDPOINT}?{query}", headers={"User-Agent": AGENT, "Accept-Language": "de"})


def place(venue):
    """The city a lookup names: the venue's own, or Berlin for a file that carries none."""
    return venue.get("city") or "Berlin"


def lookup(street, postal, city, cache, offline=False):
    key = f"{street}|{postal}|{city}"
    if key in cache:
        return cache[key]
    if offline:
        return None
    query = urllib.parse.urlencode(
        {
            "street": street,
            "postalcode": postal,
            "city": city,
            "countrycodes": "de",
            "format": "jsonv2",
            "addressdetails": 1,
            "limit": 1,
        }
    )
    cache[key] = nominatim(query)
    return cache[key]


def host(url):
    try:
        return urllib.parse.urlparse(url if "//" in url else f"//{url}").hostname.removeprefix("www.").lower()
    except (AttributeError, ValueError):
        return None


def lookup_name(name, city, cache, offline=False):
    key = f"name+address|{name}|{city}"
    if key in cache:
        return cache[key]
    if offline:
        return None
    query = urllib.parse.urlencode(
        {
            "q": f"{name}, {city}",
            "countrycodes": "de",
            "format": "jsonv2",
            "addressdetails": 1,
            "extratags": 1,
            "limit": 5,
        }
    )
    cache[key] = nominatim(query)
    return cache[key]


def by_identity(venue, results):
    """The point of a name hit whose OpenStreetMap object names the venue's own website, or None."""
    own = host(venue.get("websiteUrl") or "")
    if not own:
        return None
    for hit in results or []:
        tags = hit.get("extratags") or {}
        sites = [tags.get(k) for k in ("website", "contact:website", "url")]
        if any(s and host(s) == own for s in sites):
            return round(float(hit["lat"]), 6), round(float(hit["lon"]), 6)
    return None


def fold(text):
    """Lower case, without accents, and with `ß` as `ss`."""
    return "".join(c for c in unicodedata.normalize("NFKD", text.casefold()) if not unicodedata.combining(c))


def house(address):
    """(street, first house number) in a form two spellings share, or None for an address without a number."""
    first = re.split(r"[,;]", fold(address))[0].strip()
    m = re.match(r"^(.*?)\s*(\d+)\s*([a-z]?)(?:\s*[-–/+]\s*\d+\s*[a-z]?)*$", first)
    if not m:
        return None
    street = re.sub(r"str\.?$", "strasse", m.group(1))
    return re.sub(r"[\W_]", "", street), m.group(2) + m.group(3)


def own_entry(venue, results):
    """The name hit that carries the venue's name at the venue's street and house number, or None."""
    wanted = house(venue.get("address") or "")
    for hit in results or []:
        parts = hit.get("address") or {}
        there = house(f"{parts.get('road', '')} {parts.get('house_number', '')}")
        if wanted and there == wanted and fold(hit.get("name") or "") == fold(venue["name"]):
            return hit
    return None


def judge(venue, result, threshold):
    """(verdict, osm point or None, distance or None, note) for one venue."""
    if not result:
        return "missing", None, None, "OpenStreetMap does not know this address"
    hit = result[0]
    lat, lon = round(float(hit["lat"]), 6), round(float(hit["lon"]), 6)
    has_number = "house_number" in (hit.get("address") or {})
    stored = venue.get("latitude"), venue.get("longitude")
    distance = None
    if stored[0] is not None and stored[1] is not None:
        distance = metres(float(stored[0]), float(stored[1]), lat, lon)
    if not has_number:
        return "street-only", (lat, lon), distance, "matched the street, not the house number"
    if distance is not None and distance > threshold:
        return "far", (lat, lon), distance, f"{distance:.0f} m from the stored point"
    return "ok", (lat, lon), distance, ""


def settle(venue, cache, threshold, offline=False):
    """`judge()` on the address, then the search by name: the venue's own entry, or its website's."""
    street = street_query(venue.get("address", ""))
    result = lookup(street, venue.get("postalCode", ""), place(venue), cache, offline)
    verdict, point, distance, note = judge(venue, result, threshold)
    named = lookup_name(venue["name"], place(venue), cache, offline)
    if verdict == "ok":
        entry = own_entry(venue, named)
        own = entry and (round(float(entry["lat"]), 6), round(float(entry["lon"]), 6))
        if not own or own == point:
            return verdict, point, distance, note
        taken = f"{entry.get('osm_type')} {entry.get('osm_id')}"
        verdict, note = "ok-own-entry", f"{taken} has the name, {metres(*point, *own):.0f} m from the address point"
    else:
        own = by_identity(venue, named)
        if not own:
            return verdict, point, distance, note
        verdict, note = "ok-by-name", f"name match carries {host(venue['websiteUrl'])}"
    stored = venue.get("latitude"), venue.get("longitude")
    distance = metres(float(stored[0]), float(stored[1]), *own) if stored[0] else None
    return verdict, own, distance, note


def apply_point(text, body_start, body_end, lat, lon):
    """Rewrite the latitude and longitude inside one body, leaving every other byte as it was.

    The venue comes first in its file and a source carries no coordinates, so a whole file is one body.
    A body without coordinates gets both keys after `district`, or after `postalCode` when it has none.
    """
    body = text[body_start:body_end]
    if '"latitude"' in body:
        body = re.sub(r'"latitude": -?[\d.]+', f'"latitude": {lat:.6f}', body, count=1)
        body = re.sub(r'"longitude": -?[\d.]+', f'"longitude": {lon:.6f}', body, count=1)
    else:
        anchor = re.search(r'^( *)"district": .*$', body, re.M) or re.search(r'^( *)"postalCode": .*$', body, re.M)
        if anchor:
            line, pad = anchor.group(0), anchor.group(1)
            # The anchor may be the last key, without a comma; the inserted pair then ends the object.
            last = not line.endswith(",")
            points = f'{pad}"latitude": {lat:.6f},\n{pad}"longitude": {lon:.6f}' + ("" if last else ",")
            body = body[: anchor.start()] + line + ("," if last else "") + "\n" + points + body[anchor.end() :]
    return text[:body_start] + body + text[body_end:]


def load_cache():
    try:
        return json.loads(CACHE_FILE.read_text(encoding="utf-8"))
    except (FileNotFoundError, json.JSONDecodeError):
        return {}


def save_cache(cache):
    CACHE_FILE.parent.mkdir(exist_ok=True)
    CACHE_FILE.write_text(json.dumps(cache, ensure_ascii=False, indent=1), encoding="utf-8")


def main():
    p = argparse.ArgumentParser(description="Coordinates for the venues we do not import, from OpenStreetMap.")
    p.add_argument("--apply", action="store_true", help="write the OSM points that agree into the venue files")
    p.add_argument("--venue", action="append", help="only this venue, by name; repeatable")
    p.add_argument("--threshold", type=float, default=100.0, help="metres OSM may differ from the stored point (100)")
    p.add_argument("--report", metavar="PATH", help="also write the table to a Markdown file")
    p.add_argument("--offline", action="store_true", help="use the cache only, ask Nominatim nothing")
    args = p.parse_args()

    venues = [v for v in not_imported_venues(seed_venues.load()) if not args.venue or v[0] in args.venue]
    cache = load_cache()
    print(f"{len(venues)} venues without a source in {SEED_DIR.relative_to(REPO)}, at most one request a second")
    rows, edits = [], []
    try:
        for name, body, path in venues:
            try:
                verdict, point, distance, note = settle(body, cache, args.threshold, args.offline)
            except (urllib.error.URLError, OSError) as e:
                rows.append((name, body.get("address", ""), "error", None, None, str(e)))
                continue
            rows.append((name, body.get("address", ""), verdict, point, distance, note))
            if verdict in ("ok", "ok-by-name", "ok-own-entry"):
                edits.append((path, point))
    finally:
        save_cache(cache)

    written = 0
    if args.apply:
        for path, (lat, lon) in edits:
            text = path.read_text(encoding="utf-8")
            edited = apply_point(text, 0, len(text), lat, lon)
            if edited != text:
                path.write_text(edited, encoding="utf-8")
                written += 1
        if written:
            seed_venues.parity(check=False)

    lines = ["| Venue | Address | Verdict | OSM point | Distance to stored | Note |", "|---|---|---|---|---|---|"]
    order = {"far": 0, "missing": 1, "street-only": 2, "error": 3, "ok-by-name": 4, "ok-own-entry": 5, "ok": 6}
    for name, address, verdict, point, distance, note in sorted(rows, key=lambda r: (order[r[2]], r[0].casefold())):
        where = f"{point[0]:.6f}, {point[1]:.6f}" if point else "—"
        dist = f"{distance:.0f} m" if distance is not None else "—"
        lines.append(f"| {name} | {address} | {verdict} | {where} | {dist} | {note} |")
    table = "\n".join(lines) + "\n"
    print(table)
    counts = {k: sum(1 for r in rows if r[2] == k) for k in order}
    print(" · ".join(f"{k} {v}" for k, v in counts.items() if v))
    print(f"Wrote {written} OSM points." if args.apply else f"Would write {len(edits)} OSM points.")
    if args.report:
        pathlib.Path(args.report).write_text(table, encoding="utf-8")
    sys.exit(0)


if __name__ == "__main__":
    main()

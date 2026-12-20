#!/usr/bin/env python3
"""Asserts what post-slides.py drafts, which events it refuses, and what a slide and a caption say about an event.

Usage:
    python3 scripts/test_post_slides.py

A plain script, not pytest: it counts its checks and exits non-zero on the first failed run.
validate-python.yml runs it. Reaches no network, starts no browser and writes only a temporary directory.
"""

import argparse
import datetime
import importlib.util
import pathlib
import sys
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
LABELS = {"kreuzberg": "Kreuzberg"}


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("post_slides", HERE / "post-slides.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def event(slug, date="2026-12-25", **fields):
    base = {
        "slug": slug,
        "title": slug.title(),
        "eventDate": date,
        "status": "SCHEDULED",
        "startTime": "22:00:00",
        "genreTags": ["House", "Techno", "Trance"],
        "venue": {"name": "Club", "district": "kreuzberg"},
    }
    return base | fields


def post(*events, slides=1):
    part = {"look": "ink", "title": "Title", "text": "Text"}
    inner = {"look": "paper", "title": "Friday", "events": list(events)}
    return {
        "from": "2026-12-25",
        "to": "2026-12-27",
        "cover": part,
        "slides": [inner] * slides,
        "end": part,
        "caption": "",
    }


def reminders(m):
    """What `due` says over the week of 21 December, as the posts are drafted, built and posted."""
    with tempfile.TemporaryDirectory() as work:
        root = pathlib.Path(work)

        def due(day):
            return m.due(datetime.date(2026, 12, day), root)

        def store(name, **fields):
            (root / name).mkdir(exist_ok=True)
            m.write_post(root / name / "post.json", post() | fields)

        said = {"monday": due(21), "tuesday": due(22), "wednesday": due(23), "thursday": due(24)}
        store("2026-12-21-week")
        said["drafted"] = due(21)
        (root / "2026-12-21-week/slide-1.jpg").touch()
        said["built"] = due(21)
        store("2026-12-21-week", posted="2026-12-21")
        said["posted"] = due(21)
        store("2026-12-24-christmas", postOn="2026-12-22", to="2026-12-26")
        said |= {"before": due(21), "big": due(22), "instead": due(23), "over": due(27)}
        store("2026-12-24-christmas", postOn="2026-12-22", to="2026-12-26", posted="2026-12-22")
        said["after"] = due(23)
        return said


def main():
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    m = load()
    date = datetime.date
    fri, sat = date(2026, 12, 25), date(2026, 12, 26)

    def refused(entry=None, **fields):
        entry = {"slug": "a"} | (entry or {})
        return m.refusals(post(entry), {"a": event("a", **fields)})

    def shown(entry=None, show_day=False, **fields):
        return m.row({"slug": "a"} | (entry or {}), event("a", **fields), show_day, LABELS)

    def filled(text, total):
        listing = post({"slug": "a", "title": "Short"}, {"slug": "b"})
        return m.filler(listing, {"a": event("a"), "b": event("b", "2026-12-26")}, total)(text)

    weekend = m.draft("weekend", {fri: [event("a")], sat: []})
    week = m.draft("week", {fri: [event(f"e{i}") for i in range(4)], sat: [event("last", "2026-12-26")]})

    said = reminders(m)

    checks = [
        ("Monday is for the week", "instagram-post week" in said["monday"][0]),
        ("Wednesday is for the gems", "instagram-post gems" in said["wednesday"][0]),
        ("Thursday is for the weekend", "instagram-post weekend" in said["thursday"][0]),
        ("Tuesday has no post", said["tuesday"] == []),
        ("a draft is to be built", "Build it" in said["drafted"][0] and "upload" not in said["drafted"][0]),
        ("a built post is to be uploaded", "upload" in said["built"][0]),
        ("a posted one is not named again", said["posted"] == []),
        ("a big date waits for its day", said["before"] == []),
        ("a big date is due on a day without a weekly post", said["big"][0].startswith("2026-12-24-christmas")),
        ("a big date takes the weekly post's place", len(said["instead"]) == 1 and "christmas" in said["instead"][0]),
        ("a big date that is over is not named", said["over"] == []),
        ("a posted big date gives the day back", "instagram-post gems" in said["after"][0]),
        ("a day with no event gets no slide", [s["title"] for s in weekend["slides"]] == ["Friday 25"]),
        ("a week fills a slide before it starts the next", [len(s["events"]) for s in week["slides"]] == [4, 1]),
        ("a week's rows name their day", week["slides"][0]["showDay"] and not weekend["slides"][0]["showDay"]),
        ("the cover names the days", weekend["cover"]["title"] == "25–26\nDEC"),
        ("gems have a headline of their own", m.draft("gems", {fri: [event("a")]})["cover"]["title"] == "Hidden\ngems"),
        ("a week over two months names both", m.span(date(2026, 12, 28), date(2027, 1, 3)) == "28 DEC–\n3 JAN"),
        ("a listed event passes", refused() == []),
        ("a cancelled event stops the post", refused(status="CANCELLED") == ["a: cancelled"]),
        ("a sold-out event stops the post", refused(soldOut=True) == ["a: sold out"]),
        ("a hand-written time hides no cancellation", refused({"time": "20:00"}, status="CANCELLED") != []),
        ("an untimed event stops the post", refused(startTime=None) == ["a: no start time"]),
        ("a hand-written time stands in for a missing one", refused({"time": "20:00"}, startTime=None) == []),
        ("an event moved to another day stops the post", len(refused(eventDate="2026-12-30")) == 1),
        ("an event that is gone stops the post", len(m.refusals(post({"slug": "x"}), {})) == 1),
        ("nine inner slides are too many", len(m.refusals(post({"slug": "a"}, slides=9), {"a": event("a")})) == 1),
        ("a row has the time, two genres and the place", "22:00</b> · House, Techno</p>" in shown()),
        ("the venue line names the district", "Club · Kreuzberg" in shown()),
        (
            "a district in the venue's name is not repeated",
            "Festsaal Kreuzberg</p>" in shown(venue={"name": "Festsaal Kreuzberg", "district": "kreuzberg"}),
        ),
        ("a week's row starts with the day", "<b>Fri · 22:00</b>" in shown(show_day=True)),
        ("a note replaces the genres", "</b> · Over-40s party</p>" in shown({"note": "Over-40s party"})),
        ("a venue's text cannot add markup", "<script>" not in shown(title="<script>x</script>")),
        ("a cheaper presale reads as from", m.price(event("p", pricePresale=9.0, priceBoxOffice=12.0)) == "from €9"),
        ("one price stands alone", m.price(event("p", pricePresale=30.0, priceBoxOffice=30.0)) == "€30"),
        ("a free event says so", m.price(event("p", free=True)) == "Free"),
        ("more than 184 is 180", filled("{total}", 184) == "180"),
        ("more than 180 is 170", filled("{total}", 180) == "170"),
        ("the list names day, title and venue", filled("{list}", 0) == "Fri: Short, Club\nSat: B, Club"),
        ("an unknown brace stays", filled("{picks} {x}", 0) == "2 {x}"),
        ("the district names come from the frontend", m.districts().get("prenzlauer-berg") == "Prenzlauer Berg"),
    ]
    failed = [name for name, held in checks if not held]
    for name in failed:
        print(f"FAIL {name}")
    print(f"{len(checks) - len(failed)} of {len(checks)} checks passed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

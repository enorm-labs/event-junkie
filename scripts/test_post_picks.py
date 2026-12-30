#!/usr/bin/env python3
"""Asserts what post-picks.py suggests: the days it covers, what it leaves out, the picks first, and the variety.

Usage:
    python3 scripts/test_post_picks.py

A plain script, not pytest: it counts its checks and exits non-zero on the first failed run.
validate-python.yml runs it. Reaches no network, and writes only to a temporary directory.
"""

import argparse
import datetime
import importlib.util
import json
import pathlib
import sys
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
DAY = datetime.date(2026, 12, 25)
CUTOFF = datetime.datetime(2026, 12, 15, tzinfo=datetime.UTC)


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("post_picks", HERE / "post-picks.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def event(slug, at="club", date="2026-12-25", **fields):
    base = {
        "slug": slug,
        "title": slug.title(),
        "eventDate": date,
        "eventType": "PARTY",
        "status": "SCHEDULED",
        "startTime": "22:00:00",
        "genreTags": [],
        "venue": {"slug": at, "name": at.title(), "district": at},
    }
    return base | fields


def posted(root, name, slugs, **fields):
    """A post folder under [root] whose post file shows [slugs] on one slide."""
    (root / name).mkdir()
    post = {"slides": [{"events": [{"slug": s} for s in slugs]}]} | fields
    (root / name / "post.json").write_text(json.dumps(post), encoding="utf-8")


def shown_before(m):
    """What [posted_events] holds back on 2026-12-23, from a folder of posts."""
    with tempfile.TemporaryDirectory() as work:
        root = pathlib.Path(work)
        posted(root, "2026-12-01-week", ["old"], posted="2026-12-01")
        posted(root, "2026-12-16-gems", ["seven-days"], posted="2026-12-16")
        posted(root, "2026-12-17-weekend", ["six-days", "again"], posted="2026-12-17")
        posted(root, "2026-12-22-fresh", ["again", "last"], kind="fresh", posted="2026-12-22")
        posted(root, "2026-12-23-tonight", ["story"], kind="tonight", posted="2026-12-23")
        posted(root, "2026-12-24-christmas", ["draft"])
        return m.posted_events(root, datetime.date(2026, 12, 23))


def only_last(m):
    """What [posted_events] holds back when every post is older than a week: the last one's events."""
    with tempfile.TemporaryDirectory() as work:
        root = pathlib.Path(work)
        posted(root, "2026-11-01-week", ["first"], posted="2026-11-01")
        posted(root, "2026-11-05-gems", ["second"], posted="2026-11-05")
        return m.posted_events(root, datetime.date(2026, 12, 23))


def tagged_by(m):
    """The posts each event's venue was tagged in on 2026-12-30, from a folder with a story, a post and an old post."""
    with tempfile.TemporaryDirectory() as work:
        root = pathlib.Path(work)
        posted(root, "2026-12-20-week", ["2026-12-20-speiches-old"], posted="2026-12-20")
        posted(root, "2026-12-24-christmas", ["2026-12-24-speiches-xmas"], posted="2026-12-24")
        (root / "2026-12-26-tonight").mkdir()
        story = {"kind": "tonight", "posted": "2026-12-26", "events": [{"slug": "2026-12-26-speiches-blues"}]}
        (root / "2026-12-26-tonight" / "post.json").write_text(json.dumps(story), encoding="utf-8")
        posted(root, "2026-12-31-new-years-eve", ["2026-12-31-speiches-party"])
        days = {DAY: [event("2027-01-02-speiches-jam", "speiches"), event("2027-01-02-baiz-read", "baiz")]}
        m.mark_tagged(days, m.recent_posts(root, datetime.date(2026, 12, 30)))
        return {e["slug"]: e.get("taggedIn") for e in days[DAY]}


def main():
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    m = load()
    date = datetime.date

    def slugs(events, kind="week", picked=frozenset(), per_day=None, skip=frozenset()):
        return [e["slug"] for e in m.suggest(events, kind, DAY, DAY, picked, per_day, skip=skip)[DAY]]

    left_out = [
        event("sold", "a", soldOut=True),
        event("off", "b", status="CANCELLED"),
        event("untimed", "c", startTime=None),
        event("brunch", "d", startTime="10:00:00"),
        event("show", "e", eventType="EXHIBITION"),
        event("good", "f"),
    ]
    weekly = [event(f"weekly-{i}", "a", f"2026-12-{25 + i}", title="Weekly") for i in range(4)]
    techno = [event(f"techno-{i}", f"t{i}", genreTags=["Techno"]) for i in range(4)]
    jazz = event("jazz", "j", eventType="CONCERT", genreTags=["Jazz"])
    busy = [event(f"busy-{i}", "busy", f"2026-12-{10 + i}") for i in range(20)]
    two_days = m.suggest(
        [event("one", "a"), event("two", "a", "2026-12-26"), event("other", "b", "2026-12-26")],
        "week",
        DAY,
        date(2026, 12, 26),
        per_day=1,
    )

    stored = [{"slug": "n1", "createdAt": "2026-12-21T09:00:00Z"}, {"slug": "n2", "createdAt": "2026-12-16T00:00:00Z"}]
    stored.append({"slug": "old", "createdAt": "2026-12-01T00:00:00Z"})

    def admin(url):
        return {"content": stored if "page=0" in url else []}

    asked = []
    listing = [[event("a", "x"), event("b", "y")], [event("c", "z")], [event("d", "w")]]

    def public(url):
        asked.append(url)
        return {"content": listing[len(asked) - 1]}

    fresh = [
        event("late", "a", "2027-03-01"),
        event("early", "b", "2027-01-10"),
        event("mid", "c", "2027-02-01"),
        event("twice", "a", "2027-01-05", status="CANCELLED"),
    ]

    genres = [
        {"slug": "jazz", "name": "Jazz", "family": "jazz-blues"},
        {"slug": "rock", "name": "Rock", "family": "rock"},
        {"slug": "indie", "name": "Indie", "family": "rock"},
    ]
    known = m.subjects(genres, {"rock": "Rock & Indie", "jazz-blues": "Jazz & Blues"})
    spot = [
        event("j1", "a", "2027-01-12", genreTags=["Jazz"]),
        event("j2", "b", "2027-01-13", genreTags=["Jazz", "Soul"]),
        event("j3", "a", "2027-01-14", genreTags=["Jazz"]),
        event("rock", "c", "2027-01-15", genreTags=["Rock"]),
    ]
    weeks = m.suggest_spotlight(spot, ("genreTags", "Jazz"), date(2027, 1, 11), date(2027, 1, 24))
    evening = [event("early", "a", startTime="16:30:00"), event("late", "b", startTime="20:00:00")]
    january = [event(f"jan-{d}", f"v{d}", f"2027-01-{d:02}") for d in (1, 2, 3, 5, 6, 7, 8, 9, 12, 13, 26, 31)]
    by_week = m.suggest_month(january, date(2027, 1, 1), date(2027, 1, 31))
    shown = shown_before(m)
    spread = [event(f"{v}{d}", v, f"2026-12-{d}") for d in range(23, 28) for v in "abcdefgh"]
    eight = m.suggest(spread, "gems", date(2026, 12, 23), date(2026, 12, 27), total=8)
    repeated = [event("again", "a"), event("new", "b"), event("last", "c")]
    notes = m.repeat_notes(repeated, shown, {"last"})
    tagged = tagged_by(m)
    big = {"slug": "philharmonie-berlin", "name": "Philharmonie", "capacity": 2410, "sizeClass": "large"}
    first_days = [
        event("2027-01-02-philharmonie-berlin-gala", "philharmonie-berlin", "2027-01-02") | {"venue": big},
        event("2027-01-02-baiz-read", "baiz", "2027-01-02"),
        event("2027-01-03-z-bar-comedy", "z-bar", "2027-01-03"),
    ]

    def gems(picked=frozenset()):
        found = m.suggest(first_days, "gems", date(2027, 1, 1), date(2027, 1, 4), picked, total=8)
        return [e["slug"] for x in found.values() for e in x]

    checks = [
        (
            "a venue in a post or a story of the last week is named with them",
            tagged
            == {
                "2027-01-02-speiches-jam": ["2026-12-24-christmas", "2026-12-26-tonight"],
                "2027-01-02-baiz-read": None,
            },
        ),
        (
            "a tagged venue is a warning on its row, not a drop",
            "2026-12-24-christmas"
            in m.row(event("x", "speiches") | {"taggedIn": ["2026-12-24-christmas"]}, set(), "")["warning"]
            and m.row(event("x"), set(), "")["warning"] is None,
        ),
        (
            "gems leave out a large venue on 1 to 4 January",
            gems() == ["2027-01-02-baiz-read", "2027-01-03-z-bar-comedy"],
        ),
        (
            "a large venue picked by hand stays",
            "2027-01-02-philharmonie-berlin-gala" in gems({"2027-01-02-philharmonie-berlin-gala"}),
        ),
        (
            "a large venue still comes up in another kind",
            "2027-01-02-philharmonie-berlin-gala" in slugs([first_days[0] | {"eventDate": DAY.isoformat()}]),
        ),
        (
            "a Sunday looks at the next week",
            m.window("week", date(2026, 12, 20)) == (date(2026, 12, 21), date(2026, 12, 27)),
        ),
        ("a Wednesday starts today", m.window("gems", date(2026, 12, 23)) == (date(2026, 12, 23), date(2026, 12, 27))),
        ("a Thursday's weekend is Friday on", m.window("weekend", date(2026, 12, 24)) == (DAY, date(2026, 12, 27))),
        ("a Saturday's weekend is what is left", m.window("weekend", date(2026, 12, 26))[0] == date(2026, 12, 26)),
        ("only an event that can be posted is suggested", slugs(left_out) == ["good"]),
        ("a one-off beats a weekly night", slugs([*weekly, event("once", "b")], per_day=1) == ["once"]),
        ("a venue comes once a day", len(slugs([event("early", "a"), event("late", "a")])) == 1),
        ("four techno nights do not push the concert out", "jazz" in slugs([*techno, jazz], per_day=2)),
        ("a venue with few events is the gem", slugs([*busy, event("small", "small")], "gems", per_day=1) == ["small"]),
        ("a pick comes first, even a sold-out one", slugs(left_out, picked={"sold"}, per_day=2) == ["sold", "good"]),
        (
            "every pick is listed, past the count",
            len(slugs(techno, picked={e["slug"] for e in techno}, per_day=1)) == 4,
        ),
        ("a sold-out pick carries a warning", m.row(left_out[0], {"sold"}, "x")["warning"] == "sold out"),
        (
            "the best-known act reads with its listener count",
            m.known({"topAct": {"artistName": "Efdemin", "listeners": 17797}})
            == "Efdemin: 17,797 ListenBrainz listeners",
        ),
        ("an event without a hint has none", m.known({}) is None and m.row(left_out[0], set(), "x")["known"] is None),
        (
            "a hint lands on its event by slug",
            m.mark_popularity({DAY: [event("good", "a")]}, {"good": {"artistName": "A"}})[DAY][0]["topAct"]
            == {"artistName": "A"},
        ),
        ("the next day prefers another venue", [e["slug"] for e in two_days[date(2026, 12, 26)]] == ["other"]),
        ("two prices read as a range", m.price(event("p", pricePresale=15.0, priceBoxOffice=20.5)) == "€15–€20.50"),
        ("a free event says so", m.price(event("p", free=True, pricePresale=5.0)) == "free"),
        (
            "a spotlight on a Sunday covers the four weeks from Monday",
            m.window("spotlight", date(2027, 1, 10)) == (date(2027, 1, 11), date(2027, 2, 7)),
        ),
        (
            "a spotlight takes a type in lower case or a genre's slug",
            known["comedy"] == ("eventType", "COMEDY") and known["jazz"] == ("genreTags", "Jazz"),
        ),
        (
            "a family takes the place of a genre of its slug, with every genre of the family",
            known["rock"] == ("family", ("Rock & Indie", ("Indie", "Rock"))),
        ),
        (
            "an open-stages spotlight keeps the events that carry the feature",
            known["open-stages"] == ("feature", "open-stage")
            and m.matches(event("o", features=["open-stage"]), known["open-stages"])
            and not m.matches(event("p"), known["open-stages"]),
        ),
        (
            "a free spotlight keeps the free events of every type",
            m.matches(event("f", free=True), known["free"]) and not m.matches(event("p"), known["free"]),
        ),
        (
            "a family spotlight keeps an event tagged with any of its genres",
            m.matches(event("i", genreTags=["Indie"]), known["rock"])
            and not m.matches(event("j", genreTags=["Jazz"]), known["rock"]),
        ),
        (
            "a genre spotlight keeps the events tagged with it",
            [e["slug"] for e in spot if m.matches(e, ("genreTags", "Jazz"))] == ["j1", "j2", "j3"],
        ),
        (
            "a spotlight suggests two a week, each venue once",
            [len(x) for x in weeks.values()] == [2, 0]
            and sorted(e["venue"]["slug"] for e in weeks[date(2027, 1, 11)]) == ["a", "b"],
        ),
        (
            "a month on the 27th is the next month, also across the year",
            m.window("month", date(2027, 1, 27)) == (date(2027, 2, 1), date(2027, 2, 28))
            and m.window("month", date(2026, 12, 28)) == (date(2027, 1, 1), date(2027, 1, 31)),
        ),
        (
            "a stub of three days or fewer joins the week beside it",
            m.month_weeks(date(2027, 1, 1), date(2027, 1, 31))
            == [
                (date(2027, 1, 1), date(2027, 1, 10)),
                (date(2027, 1, 11), date(2027, 1, 17)),
                (date(2027, 1, 18), date(2027, 1, 24)),
                (date(2027, 1, 25), date(2027, 1, 31)),
            ]
            and m.month_weeks(date(2027, 2, 1), date(2027, 2, 28))[-1] == (date(2027, 2, 22), date(2027, 2, 28)),
        ),
        (
            "a four-day stub keeps its own week",
            m.month_weeks(date(2027, 4, 1), date(2027, 4, 30))[0] == (date(2027, 4, 1), date(2027, 4, 4)),
        ),
        (
            "a month suggests three a week, in date order",
            [len(x) for x in by_week.values()] == [3, 2, 0, 2]
            and [e["slug"] for e in by_week[date(2027, 1, 1)]] == sorted(e["slug"] for e in by_week[date(2027, 1, 1)]),
        ),
        ("tonight is today", m.window("tonight", date(2026, 12, 22)) == (date(2026, 12, 22), date(2026, 12, 22))),
        (
            "tonight leaves out what starts before 17:00, unless it is a pick",
            slugs(evening, "tonight") == ["late"] and slugs(evening, "tonight", picked={"early"}) == ["early", "late"],
        ),
        (
            "fresh is a list for today",
            m.window("fresh", date(2026, 12, 22)) == (date(2026, 12, 22), date(2026, 12, 22)),
        ),
        (
            "fresh reads the stored rows down to the cutoff",
            [r["slug"] for r in m.added_since(admin, "u?x", CUTOFF)] == ["n1", "n2"],
        ),
        (
            "a venue whose first event is new is left out",
            m.new_venues({1, 2}, {1: "2026-12-20T10:00:00Z", 2: "2026-08-30T10:00:00Z"}.get, CUTOFF) == {1},
        ),
        (
            "the public list is read until every wanted slug is found",
            [e["slug"] for e in m.newest_listed(public, "u?x", {"b", "c"})] == ["b", "c"] and len(asked) == 2,
        ),
        (
            "a post of the last 7 days and the last post hold their events back, with the folder that showed them",
            shown == {"six-days": "2026-12-17-weekend", "again": "2026-12-22-fresh", "last": "2026-12-22-fresh"},
        ),
        (
            "a story, a draft and a post a week old hold nothing back",
            not {"story", "draft", "seven-days"} & shown.keys(),
        ),
        ("the last post holds its events back at any age", only_last(m) == {"second": "2026-11-05-gems"}),
        (
            "an event posted before is not suggested, but a pick still is",
            slugs(repeated, per_day=3, skip=shown.keys()) == ["new"]
            and slugs(repeated, picked={"last"}, per_day=3, skip=shown.keys()) == ["last", "new"],
        ),
        (
            "the repeats are counted with their post, and a repeated pick is named",
            notes
            == [
                "1 event left out, posted in the last 7 days or in the last post: 2026-12-22-fresh",
                "WARNING: your pick last was in 2026-12-22-fresh",
            ],
        ),
        (
            "a total spreads over the days, the earlier ones taking the extra",
            [len(x) for x in eight.values()] == [2, 2, 2, 1, 1],
        ),
        (
            "a total takes each venue once",
            len({e["venue"]["slug"] for x in eight.values() for e in x}) == 8,
        ),
        (
            "a day short of events leaves its share to the days after it",
            [len(x) for x in m.suggest(spread[8:], "gems", date(2026, 12, 23), date(2026, 12, 27), total=8).values()]
            == [0, 2, 2, 2, 2],
        ),
        (
            "fresh comes in date order, one per venue",
            [e["slug"] for e in m.suggest_fresh(fresh, count=3)] == ["early", "mid", "late"],
        ),
    ]
    failed = [name for name, held in checks if not held]
    for name in failed:
        print(f"FAIL {name}")
    print(f"{len(checks) - len(failed)} of {len(checks)} checks passed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

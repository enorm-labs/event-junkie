#!/usr/bin/env python3
"""Asserts what instagram-comments.py matches, the fact it offers, the accounts it reads first, and what it forgets.

Usage:
    python3 scripts/test_instagram_comments.py

A plain script, not pytest: it counts its checks and exits non-zero on a failed one.
validate-python.yml runs it. Reaches no network and writes only to a temporary directory.
"""

import argparse
import datetime
import importlib.util
import pathlib
import sys
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
# A Wednesday.
DAY = datetime.date(2026, 12, 23)
NOW = datetime.datetime(2026, 12, 23, 18, 0, tzinfo=datetime.UTC)


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("instagram_comments", HERE / "instagram-comments.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def event(slug, days, venue, acts=(), **extra):
    return {
        "slug": slug,
        "eventDate": str(DAY + datetime.timedelta(days=days)),
        "startTime": "23:00:00",
        "status": "SCHEDULED",
        "venue": {"name": venue, "slug": venue.lower()},
        "artistNames": list(acts),
        "pricePresale": 15.0,
        **extra,
    }


def media(caption, hours_ago=2, link="https://www.instagram.com/p/ABC/?igsh=x"):
    timestamp = (NOW - datetime.timedelta(hours=hours_ago)).strftime("%Y-%m-%dT%H:%M:%S+0000")
    return {"caption": caption, "permalink": link, "timestamp": timestamp}


def main():
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    m = load()
    klock = event(
        "klock", 3, "Berghain", ["Ben Klock", "Marcel Dettmann"], endDate=str(DAY + datetime.timedelta(days=4))
    )
    spy = event("spy", 1, "Schokoladen", ["Spy"])
    solo = event("solo", 2, "Lido", ["Solo Act"], soldOut=True)
    cancelled = event("gone", 2, "Lido", ["Gone Act"], status="CANCELLED")
    events = [klock, spy, solo, cancelled]
    acts, venues = m.index(events)

    def dates(text):
        return m.caption_dates(text, DAY)

    def tagged(text):
        found = m.tagged_post(text, DAY, acts, venues)
        return found and found["slug"]

    rows = m.account_rows(
        "venue",
        "berghain",
        [
            media("Klubnacht 26.12. with Ben Klock"),
            media("Klubnacht 26.12.", hours_ago=25),
            media("Merry Christmas"),
        ],
        [klock],
        NOW,
    )
    accounts = [
        {"handle": "far", "dates": [str(DAY + datetime.timedelta(days=10))]},
        {"handle": "soon", "dates": [str(DAY + datetime.timedelta(days=1))]},
        {"handle": "read-before", "dates": [str(DAY)]},
        {"handle": "read-today", "dates": [str(DAY)]},
    ]
    order = [a["handle"] for a in m.picked(accounts, {"read-before": "2026-12-20", "read-today": str(DAY)}, DAY)]
    with tempfile.TemporaryDirectory() as folder:
        state = pathlib.Path(folder)
        m.write_rows(state / "queue.tsv", m.FIELDS, rows)
        queue = m.read_rows(state / "queue.tsv", m.FIELDS)
        m.mark(["https://www.instagram.com/p/ABC/", "https://www.instagram.com/p/ABC"], "done", state, DAY)
        handled = m.handled_links(state)
        old_day = str(DAY - datetime.timedelta(days=m.HANDLED_DAYS + 1))
        rows_now = m.handled_rows(state) + [{"date": old_day, "permalink": "https://x/old/", "outcome": "done"}]
        m.write_rows(state / "handled.tsv", m.HANDLED_FIELDS, rows_now)
        m.mark(["https://x/new/"], "skip", state, DAY)
        after_forget = m.handled_links(state)
        left = m.due(queue, handled, NOW)
        day_old = media("x", hours_ago=25)["timestamp"]
        stale = m.due([dict(rows[0], permalink="https://x/stale/", posted=day_old)], set(), NOW)
        by_count = m.due(
            [
                dict(rows[0], permalink="https://x/none/", comments="0"),
                dict(rows[0], permalink="https://x/two/", comments="2"),
                {k: v for k, v in rows[0].items() if k != "comments"} | {"permalink": "https://x/old-queue/"},
            ],
            set(),
            NOW,
        )
        shown = {r["permalink"] for r in by_count}
        aged = m.merged([dict(rows[0], posted=day_old)], [], set(), NOW)
        pairs = m.handled_pairs(state)
        past = m.merged(queue, [], set(), NOW + datetime.timedelta(days=5))
        again = m.merged([], [dict(rows[0], permalink="https://www.instagram.com/p/NEW/")], set(), NOW, pairs)
        twice = m.merged(
            [],
            [
                dict(rows[0], permalink="https://x/1/"),
                dict(rows[0], permalink="https://x/2/", posted=media("x", hours_ago=1)["timestamp"]),
            ],
            set(),
            NOW,
        )
        started = m.merged([], [dict(rows[0], starts="2026-12-23T18:00")], set(), NOW)
    checks = [
        ("dd.mm. is this year", dates("Sa 26.12.") == {datetime.date(2026, 12, 26)}),
        ("a date a month back is next year", dates("am 2.1.") == {datetime.date(2027, 1, 2)}),
        ("a written month in English", dates("Dec 26th") == {datetime.date(2026, 12, 26)}),
        ("a written month in German", dates("26. Dezember") == {datetime.date(2026, 12, 26)}),
        ("a weekday is the next one", dates("this Saturday") == {datetime.date(2026, 12, 26)}),
        ("tonight is the post's day", dates("Tonight!") == {DAY}),
        ("guten Morgen is no date", dates("Guten Morgen Berlin") == set()),
        ("a time is no date", dates("Doors 23.00, ends 06:00") == set()),
        ("a venue's post on the date matches its event", m.own_post("Sat 26.12.!", DAY, [klock]) == klock),
        ("a Klubnacht post on the Sunday matches", m.own_post("Sunday", DAY, [klock]) == klock),
        ("a post without a date matches nothing", m.own_post("Merry Christmas", DAY, [klock]) is None),
        ("a cancelled event is never matched", m.own_post("25.12.", DAY, [cancelled]) is None),
        ("a hashtag post naming an act on its date", tagged("Ben Klock this Saturday") == "klock"),
        ("a hashtag post naming the act without a date", tagged("Ben Klock is the best") is None),
        ("a short act name needs its venue", tagged("I spy tomorrow") is None),
        ("a short act name with its venue", tagged("Spy at Schokoladen tomorrow") == "spy"),
        ("a venue and a date", tagged("Lido on Friday") == "solo"),
        (
            "the missing acts come first",
            m.missing_fact(klock, "Ben Klock 26.12.")[0] == "Also on the line-up: Marcel Dettmann",
        ),
        ("then the start time", m.missing_fact(solo, "Solo Act")[0] == "Starts at 23:00"),
        ("a start written as 23 Uhr counts", m.missing_fact(solo, "Solo Act 23 Uhr")[0] == "Presale €15"),
        ("then sold out", m.missing_fact(solo, "Solo Act 23:00 15€")[0] == "Sold out"),
        ("nothing missing, no row", m.missing_fact(spy, "Spy 23:00 15 €") is None),
        (
            "a draft names the first act, the venue and the night's emoji",
            m.draft(solo, "hello") == "Solo Act at Lido ✨",
        ),
        ("a party gets the party emoji", m.draft({**solo, "eventType": "PARTY"}, "hello").endswith("🔥")),
        (
            "New Year's Eve gets a glass",
            m.draft({**solo, "eventDate": "2026-12-31", "eventType": "PARTY"}, "hello").endswith("🥂"),
        ),
        ("a German caption gets im", m.draft(solo, "Heute mit euch und der Band ab 20 Uhr") == "Solo Act im Lido ✨"),
        (
            "no act: the title",
            m.draft({**spy, "artistNames": [], "title": "Open Decks"}, "x").startswith("Open Decks at"),
        ),
        ("a draft names no site", "event-junkie" not in m.draft(solo, "hello")),
        ("a venue's post older than a day is left out", len(rows) == 1),
        ("next hides a queued post older than a day", stale == []),
        ("next hides a post nobody has commented on", "https://x/none/" not in shown),
        ("next lists a post with comments", "https://x/two/" in shown),
        ("next lists a queued post from before the count", "https://x/old-queue/" in shown),
        ("a row keeps the comment count", "comments" in rows[0]),
        ("a refresh drops a queued post older than a day", aged == []),
        ("a row keeps no caption", "caption" not in m.FIELDS and "Klubnacht" not in "".join(rows[0].values())),
        ("the permalink loses its query", rows[0]["permalink"] == "https://www.instagram.com/p/ABC/"),
        ("an account read today is not read again", "read-today" not in order),
        ("never read first, then soon, then far, then read before", order == ["soon", "far", "read-before"]),
        ("a link marks the post once, with or without a slash", handled == {"https://www.instagram.com/p/ABC/"}),
        ("a handled post never comes again", left == []),
        (
            "a link handled over 30 days ago is deleted",
            after_forget == {"https://www.instagram.com/p/ABC/", "https://x/new/"},
        ),
        ("a past event's row drops out", past == []),
        ("an event started an hour ago drops out", started == []),
        ("one post per account and event, the newest", [r["permalink"] for r in twice] == ["https://x/2/"]),
        ("an event handled through one post is not offered again", again == []),
        ("the state is outside the checkout", not m.STATE.is_relative_to(HERE.parent)),
    ]
    failed = [name for name, held in checks if not held]
    for name in failed:
        print(f"FAIL {name}")
    print(f"{len(checks) - len(failed)} of {len(checks)} checks passed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

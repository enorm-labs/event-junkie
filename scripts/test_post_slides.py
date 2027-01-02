#!/usr/bin/env python3
"""Asserts what post-slides.py drafts, which events it refuses, and what a slide and a caption say about an event.

Usage:
    python3 scripts/test_post_slides.py

A plain script, not pytest: it counts its checks and exits non-zero on the first failed run.
validate-python.yml runs it. Reaches no network, starts no browser and writes only a temporary directory.
"""

import argparse
import contextlib
import datetime
import importlib.util
import io
import json
import pathlib
import re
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


def built_story(m, story, found):
    """What `build` prints for [story], and the caption.txt it leaves, or None. No browser: the renderer is left out."""
    render, m.render = m.render, lambda *_, **__: []
    try:
        with tempfile.TemporaryDirectory() as work, contextlib.redirect_stdout(io.StringIO()) as out:
            source = pathlib.Path(work) / "post.json"
            caption = source.with_name("caption.txt")
            caption.write_text("an older one\n", encoding="utf-8")
            m.run_build_tonight(source, story, found)
            return out.getvalue(), caption.read_text(encoding="utf-8") if caption.exists() else None
    finally:
        m.render = render


def event(slug, date="2026-12-25", **fields):
    base = {
        "slug": slug,
        "title": slug.title(),
        "eventDate": date,
        "status": "SCHEDULED",
        "startTime": "22:00:00",
        "genreTags": ["House", "Techno", "Trance"],
        "venue": {"slug": "club", "name": "Club", "district": "kreuzberg"},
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


def entry(due, action, name, start="", end=""):
    return {"due": due, "action": action, "name": name, "from": start, "to": end, "note": ""}


CHRISTMAS = entry("2026-12-22", "post", "christmas", "2026-12-24", "2026-12-26")
YEAR = entry("2026-12-22", "post", "year-ahead", "2026-12-25", "2027-12-31")
STORY = entry("Friday", "story", "tonight")
WEEKLY = [
    entry(day, "weekly", kind) | ({"note": "Needs the forward"} if kind == "fresh" else {})
    for day, kind in zip(
        ("Monday", "Tuesday", "Wednesday", "Thursday"), ("week", "fresh", "gems", "weekend"), strict=True
    )
]


def reminders(m):
    """What `due` says over the week of 21 December, as the posts are drafted, built and posted."""
    with tempfile.TemporaryDirectory() as work:
        root = pathlib.Path(work)

        def due(day, *calendar):
            return m.due(datetime.date(2026, 12, day), root, [*WEEKLY, *calendar])

        def store(name, **fields):
            (root / name).mkdir(exist_ok=True)
            m.write_post(root / name / "post.json", post() | fields)

        said = {"monday": due(21), "tuesday": due(22), "wednesday": due(23), "thursday": due(24)}
        said["skipped"] = due(24, entry("2026-12-24", "skip", "weekend"))
        said["other skipped"] = due(23, entry("2026-12-24", "skip", "weekend"))
        store("2026-12-21-week")
        said["drafted"] = due(21)
        (root / "2026-12-21-week/slide-1.jpg").touch()
        said["built"] = due(21)
        store("2026-12-21-week", posted="2026-12-21")
        said["posted"] = due(21)
        said |= {"before": due(21, CHRISTMAS), "big": due(22, CHRISTMAS), "over": due(27, CHRISTMAS)}
        said |= {"long": due(28, YEAR), "a week on": due(30, YEAR)}
        store("2026-12-24-christmas")
        said["instead"] = due(23, CHRISTMAS)
        store("2026-12-24-christmas", posted="2026-12-22")
        said["after"] = due(23, CHRISTMAS)
        said["story"] = due(25, STORY)
        said["story beside"] = due(24, entry("Thursday", "story", "tonight"))
        store("2026-12-25-tonight", kind="tonight", posted="2026-12-25")
        said["story posted"] = due(25, STORY)
        return said


def calendar_faults(m):
    """What is wrong with a row of the committed calendar."""
    faults, days = [], set()
    for row in m.read_calendar():
        if row["action"] == "weekly":
            if row["due"] not in m.WEEKDAYS or row["name"] not in m.PER_DAY | m.PICKS:
                faults.append(f"{row['due']}: {row['name']} is no weekly post")
            continue
        if row["action"] == "story":
            if row["due"] not in m.WEEKDAYS or row["name"] != "tonight":
                faults.append(f"{row['due']}: {row['name']} is no story")
            continue
        due = datetime.date.fromisoformat(row["due"])
        if row["action"] == "skip":
            if m.weekly(m.read_calendar()).get(due.weekday()) != row["name"]:
                faults.append(f"{row['due']}: no {row['name']} post is due that day")
            continue
        start, end = (datetime.date.fromisoformat(row[x]) for x in ("from", "to"))
        # A holiday goes out three to five days before, a festival up to ten, the numbers the day before.
        if row["action"] != "post" or not 1 <= (start - due).days <= 10 or end < start or due in days:
            faults.append(f"{row['due']}: {row['name']}")
        days.add(due)
    return faults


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

    def pruned():
        """The files left after a prune on 2026-12-31 of an old, a recent, an unconfirmed and an unposted post."""
        with tempfile.TemporaryDirectory() as work:
            root = pathlib.Path(work)
            cases = (("old", "2026-12-01"), ("recent", "2026-12-20"), ("unsure", "unconfirmed"), ("draft", None))
            for name, posted in cases:
                (root / name).mkdir()
                (root / name / "post.json").write_text(json.dumps({"posted": posted} if posted else {}))
                (root / name / "slide-1.jpg").write_bytes(b"jpg")
                (root / name / "caption.txt").write_text("caption")
            m.prune(root, date(2026, 12, 31))
            return sorted(str(path.relative_to(root)) for path in root.glob("*/*"))

    week = m.draft("week", {fri: [event(f"e{i}") for i in range(4)], sat: [event("last", "2026-12-26")]})
    later = [event(f"n{i}", f"2027-01-{10 + i}") for i in range(4)] + [event("far", "2027-03-05")]
    fresh = m.draft("fresh", {date(2026, 12, 22): later})
    jan = [event(f"c{i}", f"2027-01-{12 + i}", eventType="COMEDY") for i in range(5)]
    spot = m.draft("spotlight", {date(2027, 1, 11): jan, date(2027, 2, 1): []}, ("comedy", ("eventType", "COMEDY")))
    unlisted = m.draft("spotlight", {date(2027, 1, 11): jan}, ("ambient", ("genre", "ambient")))
    far = post({"slug": "a"}) | {"to": "2027-03-05", "caption": "{list}"}
    month = m.draft(
        "month",
        {
            date(2027, 1, 1): [event("m1", "2027-01-02"), event("m2", "2027-01-08")],
            date(2027, 1, 11): [],
            date(2027, 1, 18): [event("m3", "2027-01-20")],
            date(2027, 1, 25): [event("m4", "2027-01-30")],
        },
    )
    with tempfile.TemporaryDirectory() as work:
        month_due = m.due(date(2027, 1, 27), pathlib.Path(work), m.read_calendar())

    def accounts(**links):
        """The handles and the venues without one, for a post with one event at each venue."""
        found = {v: event(v, venue={"slug": v, "name": v.title()}) for v in links}
        return m.venue_handles(post(*({"slug": v} for v in links)), found, lambda v: {"instagramUrl": links[v]})

    def acts(kind, *lineup):
        """The act accounts of one event of [kind]. Its acts have these handles in billing order, None for none."""
        billed = [{"billingOrder": n, "artist": {"slug": str(n)}} for n in range(len(lineup))]
        pages = {str(n): {"name": f"Act {n}", "instagramUrl": h and f"{insta}{h}/"} for n, h in enumerate(lineup)}
        found = {"a": event("a", eventType=kind)}
        return m.artist_handles(post({"slug": "a"}), found, lambda _: {"lineup": billed[::-1]}, pages.get)["a"]

    def hosted(*slugs):
        """The promoter accounts of a post whose events bill [slugs], and how often each promoter page was read."""
        reads = []
        pages = {"p": {"name": "P", "instagramUrl": f"{insta}p.host/"}, "q": {"name": "Q", "instagramUrl": None}}
        bills = {s: {"promoters": [{"slug": x} for x in ("p", "q")]} for s in slugs}
        read = lambda x: reads.append(x) or pages[x]  # noqa: E731
        return m.promoter_handles(post(*({"slug": s} for s in slugs)), {}, bills.get, read), reads

    listed = post({"slug": "a"}, {"slug": "b"}) | {"caption": "{list}"}
    two = {"a": event("a"), "b": event("b", "2026-12-26")}
    photo = {"image": "https://x.de/1.jpg", "place": "Lido", "author": "A B", "licence": "CC-BY-2.0"}
    photo["source"] = "https://c.org/f"

    def photo_says(caption="{photo}", **changed):
        """Why a post with this cover photo cannot go out."""
        shown = post({"slug": "a"}) | {"caption": caption}
        shown["cover"] = shown["cover"] | {"photo": photo | changed}
        return m.photo_problems(shown)

    with_photo = post({"slug": "a"})
    with_photo["cover"] = with_photo["cover"] | {"photo": photo}
    full = m.cover(with_photo, str, pathlib.Path("/tmp/p.jpg"), "full")
    plain = m.cover(post({"slug": "a"}), str, None, "band")
    ending = post({"slug": "a"})
    end_plain = m.slides(ending, {"a": event("a")}, str, LABELS)[-1]
    ending["end"] = ending["end"] | {"text": "More at event-junkie.de"}
    end_named = m.slides(ending, {"a": event("a")}, str, LABELS)[-1]

    def with_motif(name, photo_file=None):
        """The cover of a post that asks for the [name] motif, with or without a photo."""
        shown = post({"slug": "a"})
        shown["cover"] = shown["cover"] | {"motif": name}
        return m.cover(shown, str, photo_file, "band"), shown

    def motif_says(name):
        """Why a post with the [name] motif cannot go out. `build` asks before it draws a cover."""
        shown = post({"slug": "a"})
        shown["cover"] = shown["cover"] | {"motif": name}
        return m.motif_problems(shown)

    def site_photo(licence):
        return m.venue_photo({"name": "Lido", "imageUrl": "/api/images/h/768.jpg", "imageLicenceId": licence})

    def offered(*venues):
        """The places of the photos a post offers, for one event at each of [venues]: (slug, licence or None)."""
        found = {v: event(v, venue={"slug": v, "name": v.title()}) for v, _ in venues}
        pages = {
            v: {"name": v.title(), "imageUrl": licence and "/i/768.jpg", "imageLicenceId": licence}
            for v, licence in venues
        }
        listing = post(*({"slug": v} for v, _ in venues))
        return [x["place"] for x in m.venue_photos(listing, found, pages.get)]

    said = reminders(m)
    with tempfile.TemporaryDirectory() as work:
        root = pathlib.Path(work)
        for name, look, when in [("a", "uv", "2026-12-20"), ("b", "ink", "2026-12-21"), ("c", "paper", None)]:
            (root / name).mkdir()
            m.write_post(
                root / name / "post.json", post() | {"cover": {"look": look}} | ({"posted": when} if when else {})
            )
        (root / "d").mkdir()
        m.write_post(root / "d/post.json", {"kind": "tonight", "events": [], "posted": "2026-12-22"})
        latest, besides_b = m.last_posted(root), m.last_posted(root, root / "b")
    turned = m.rotate(fresh, "ink")
    tonight = m.draft("tonight", {fri: [event("a", title="Late Show"), event("b")]})
    story = m.story(tonight, {"a": event("a"), "b": event("b")}, LABELS)
    both = {"a": event("a"), "b": event("b")}
    captioned = built_story(m, tonight | {"caption": " Sleep is for Sunday. 🕺 "}, both)
    uncaptioned = built_story(m, tonight, both)
    insta = "https://www.instagram.com/"

    mon, sun = date(2026, 12, 21), date(2026, 12, 27)
    week_events = [
        event("p1", "2026-12-26", eventType="PARTY", free=True),
        event("p2", "2026-12-26", eventType="PARTY"),
        event("p3", "2026-12-26", eventType="PARTY", pricePresale=4.5),
        event("c1", "2026-12-22", eventType="CONCERT"),
        event(
            "c2",
            "2026-12-25",
            eventType="CONCERT",
            pricePresale=70,
            venue={"slug": "rso", "name": "RSO", "district": "friedrichshain"},
        ),
        event("s1", "2026-12-23", eventType="SHOW"),
        event("x", "2026-12-23", eventType="SHOW", status="CANCELLED"),
        event("later", "2026-12-28", eventType="SHOW"),
    ]
    families = {"House": "electronic", "Techno": "electronic", "Jazz": "jazz-blues", "Rock": "rock"}
    tagged = [
        event("g1", "2026-12-22", genreTags=["House", "Techno"]),
        event("g2", "2026-12-22", genreTags=["Techno"]),
        event("g3", "2026-12-23", genreTags=["Jazz", "House"]),
        event("g4", "2026-12-23", genreTags=["Jazz"]),
        event("g5", "2026-12-24", genreTags=["Rock", "1930s"]),
    ]
    by_genre = m.tally(tagged, mon, sun, families)
    counted = m.tally(week_events, mon, sun)
    featured = m.tally(week_events, mon, sun, features={"children": 5, "open_stage": 0})
    with_children = m.draft_numbers(featured, mon, sun)
    sparse = m.tally([event("a", "2026-12-22", eventType="COMEDY")], mon, sun)
    numbers = m.draft_numbers(counted, mon, sun)
    thin = m.draft_numbers(sparse, mon, sun)
    filled_numbers = m.numbered(numbers, counted)
    numbers_html = m.slides(filled_numbers, {}, str, LABELS)
    with_fact = m.stat_slides(numbers | {"slides": [*numbers["slides"], {"stat": "district"}]})
    found_facts = m.facts(counted)

    checks = [
        ("a numbers post counts only what still happens that week", counted["count"] == "6"),
        (
            "the busiest and the quietest day",
            (counted["busiest_day"], counted["busiest"], counted["quietest"]) == ("Saturday", "3", "0"),
        ),
        ("1 in N is free", (counted["free"], counted["one_in"]) == ("1", "6")),
        (
            "the three biggest types, as plurals",
            (counted["first_type"], counted["second_type"], counted["third_type"]) == ("parties", "concerts", "shows"),
        ),
        (
            "the busiest district and the next one",
            (counted["district"], counted["district_n"], counted["next_district"])
            == ("Kreuzberg", "5", "Friedrichshain"),
        ),
        (
            "an event counts once in each family its tags name",
            [(by_genre[f"{x}_genre"], by_genre[f"{x}_genre_n"]) for x in ("first", "second", "third")]
            == [("Electronic", "3"), ("Jazz & Blues", "2"), ("Rock & Indie", "1")],
        ),
        ("a week without three families has no genre slide", "first_genre" not in counted),
        ("the events for children are counted", featured["children"] == "5" and "open_stage" not in featured),
        (
            "the children get a slide and a caption line",
            "children" in [x["stat"] for x in with_children["slides"]]
            and "{children} for children." in with_children["caption"]
            and "for children" not in numbers["caption"],
        ),
        (
            "day against night, by the stated start only",
            m.tally(
                [
                    event("d", "2026-12-22", startTime="14:00:00"),
                    event("n", "2026-12-22", startTime="21:00:00"),
                    event("guess", "2026-12-22", startTime="12:00:00", assumedStartTime=True),
                ],
                mon,
                sun,
            )["day"]
            == "1",
        ),
        (
            "a party of three days is a fact",
            m.longest_party(
                [
                    event("long", "2026-12-23", eventType="PARTY", endDate="2026-12-27", endTime="10:00:00"),
                    event("night", "2026-12-26", eventType="PARTY", endDate="2026-12-27", endTime="08:00:00"),
                ]
            )
            == {
                "longest_hours": 84,
                "longest_title": "Long",
                "longest_venue": "Club",
                "longest_from": "Wednesday 22:00",
                "longest_to": "Sunday 10:00",
            },
        ),
        (
            "a long club night is no fact",
            m.longest_party([event("night", "2026-12-26", eventType="PARTY", endDate="2026-12-28", endTime="08:00:00")])
            == {},
        ),
        ("the span of ticket prices", (counted["cheapest"], counted["dearest"]) == ("€4.50", "€70")),
        (
            "a numbers draft has a slide for each number the week has, and no fact",
            [x["stat"] for x in numbers["slides"]] == ["count", "free", "busiest", "types"],
        ),
        (
            "the draft offers the week's facts",
            found_facts["prices"] == "€4.50 to €70: the cheapest ticket this week, and the dearest.",
        ),
        ("a week with no facts offers none", m.facts(sparse) == {}),
        (
            "a fact added by its name takes its texts and the inner ground",
            with_fact["slides"][-1]
            == {"look": "ink", "title": "{district_n}", "text": m.FACTS["district"][1], "stat": "district"},
        ),
        ("a thin week leaves out the numbers it lacks", [x["stat"] for x in thin["slides"]] == ["count", "busiest"]),
        ("a thin week's caption has no empty braces", "{" not in m.numbered(thin, sparse)["caption"]),
        ("a slide whose number is gone is named", m.stat_gaps(numbers, sparse)[0].startswith("the free slide")),
        ("a filled numbers post has no braces left", not re.search(r"\{\w+\}", json.dumps(filled_numbers))),
        ("a stat slide shows its number large", ">6</div>" in numbers_html[1] and 'class="stat"' in numbers_html[1]),
        ("Monday is for the week", "instagram-post week" in said["monday"][0]),
        ("Wednesday is for the gems", "instagram-post gems" in said["wednesday"][0]),
        ("Thursday is for the weekend", "instagram-post weekend" in said["thursday"][0]),
        ("Tuesday is for the events added this week", "instagram-post fresh" in said["tuesday"][0]),
        ("a post without a draft carries its row's note", said["tuesday"][0].endswith("fresh. Needs the forward")),
        ("a draft has no slides yet", "no slides yet" in said["drafted"][0]),
        ("a built post is to be published", "publish" in said["built"][0]),
        ("a posted one is not named again", said["posted"] == []),
        ("a big date waits for its day", said["before"] == []),
        ("a big date is due on a day without a weekly post", "instagram-post christmas" in said["big"][0]),
        ("a big date takes the weekly post's place", len(said["instead"]) == 1 and "christmas" in said["instead"][0]),
        ("a big date that is over is not named", said["over"] == []),
        ("a long big date is due for a week", "year-ahead" in said["long"][0]),
        ("a big date a week old is not named", not any("year-ahead" in x for x in said["a week on"])),
        (
            "the weekly days come from the calendar",
            m.weekly(WEEKLY) == {0: "week", 1: "fresh", 2: "gems", 3: "weekend"},
        ),
        ("a turned post keeps one ground per role", m.role_faults(turned) == []),
        (
            "a hand-written post that breaks the roles is named",
            len(
                m.role_faults(
                    post()
                    | {"cover": {"look": "uv"}, "end": {"look": "uv"}, "slides": [{"look": "ink"}, {"look": "paper"}]}
                )
            )
            == 2,
        ),
        ("a skipped weekly post is not named", said["skipped"] == []),
        ("a skip is for its own day only", len(said["other skipped"]) == 1),
        ("every row of the calendar holds", calendar_faults(m) == []),
        ("the next big date is named", "christmas, due 2026-12-22" in m.coming_up(date(2026, 12, 21), [CHRISTMAS])),
        ("a calendar that ran out says so", "add the next year" in m.coming_up(date(2026, 12, 22), [CHRISTMAS])),
        ("a posted big date gives the day back", "instagram-post gems" in said["after"][0]),
        ("a day with no event gets no slide", [s["title"] for s in weekend["slides"]] == ["Friday 25"]),
        ("a week spreads its events evenly over the slides", [len(s["events"]) for s in week["slides"]] == [3, 2]),
        (
            "the slides differ by one event at most, the earlier ones taking the extra",
            [[len(c) for c in m.even_slides(list(range(n)), 4)] for n in (5, 7, 8, 9)]
            == [[3, 2], [4, 3], [4, 4], [3, 3, 3]]
            and [len(c) for c in m.even_slides(list(range(7)), 3)] == [3, 2, 2]
            and m.even_slides([], 4) == [],
        ),
        ("gems are drafted as eight events in all", m.PICKS["gems"] == 8 and "gems" not in m.PER_DAY),
        (
            "eight gems fill two slides of four",
            [len(s["events"]) for s in m.draft("gems", {fri: [event(f"g{i}") for i in range(8)]})["slides"]] == [4, 4],
        ),
        ("a week's rows name their day", week["slides"][0]["showDay"] and not weekend["slides"][0]["showDay"]),
        ("the cover names the days", weekend["cover"]["title"] == "25–26\nDEC"),
        (
            "gems have a headline of their own",
            m.draft("gems", {fri: [event("a")]})["cover"]["title"] == "Under\nthe radar",
        ),
        (
            "a gems draft puts the radar behind its cover, and another draft has no backdrop",
            m.draft("gems", {fri: [event("a")]})["cover"].get("backdrop") == "radar"
            and "backdrop" not in week["cover"],
        ),
        (
            "the radar fills the cover behind the text, with a photo too",
            '<div class="backdrop">'
            in m.cover(
                post() | {"cover": {"look": "ink", "title": "T", "text": "", "backdrop": "radar"}}, str, None, "band"
            )
            and '<div class="backdrop">'
            in m.headline(
                {"look": "ink", "title": "T", "text": "", "backdrop": "radar"},
                "cover",
                400,
                "",
                str,
                pathlib.Path("/p.jpg"),
                "full",
            ),
        ),
        (
            "an unknown backdrop stops the post, and none passes",
            m.backdrop_problems({"cover": {"backdrop": "sonar"}}) == ["cover.backdrop: sonar is not one of radar"]
            and m.backdrop_problems(post()) == [],
        ),
        (
            "gems name their dates and say events, not nights",
            not re.search(r"this week|night|What did I miss", json.dumps(m.DRAFTS["gems"]), re.IGNORECASE)
            and "{dates}" in m.DRAFTS["gems"]["text"] + m.DRAFTS["gems"]["caption"],
        ),
        (
            "no end slide puts a period after the address",
            not any(d["end"][1].endswith(m.SITE + ".") for d in m.DRAFTS.values()),
        ),
        ("dates within a month name it once", m.dates({"from": "2027-01-01", "to": "2027-01-04"}) == "1 to 4 January"),
        (
            "dates over a month end name both months",
            m.dates({"from": "2026-12-29", "to": "2027-01-03"}) == "29 December to 3 January",
        ),
        ("one day is one date", m.dates({"from": "2027-01-01", "to": "2027-01-01"}) == "1 January"),
        ("the caption fills the dates", filled("{dates}", 0) == "25 to 27 December"),
        ("a week over two months names both", m.span(date(2026, 12, 28), date(2027, 1, 3)) == "28 DEC–\n3 JAN"),
        ("a listed event passes", refused() == []),
        ("a cancelled event stops the post", refused(status="CANCELLED") == ["a: cancelled"]),
        ("a sold-out event stops the post", refused(soldOut=True) == ["a: sold out"]),
        ("a hand-written time hides no cancellation", refused({"time": "20:00"}, status="CANCELLED") != []),
        ("an untimed event stops the post", refused(startTime=None) == ["a: no start time"]),
        ("a hand-written time stands in for a missing one", refused({"time": "20:00"}, startTime=None) == []),
        ("an event moved to another day stops the post", len(refused(eventDate="2026-12-30")) == 1),
        ("an event that is gone stops the post", len(m.refusals(post({"slug": "x"}), {})) == 1),
        (
            "a tonight story is one day, its events at the top level, and an empty caption to fill",
            (tonight["kind"], tonight["from"], tonight["to"], tonight["title"])
            == ("tonight", "2026-12-25", "2026-12-25", "Tonight")
            and [x["slug"] for x in m.entries(tonight)] == ["a", "b"]
            and tonight["caption"] == ""
            and "slides" not in tonight,
        ),
        ("a story shows its day and the titles", "Fri 25 Dec" in story and "Late Show" in story and "B<" in story),
        ("a story's rows leave out the day", ">22:00<" in story),
        (
            "a story's sticker opens its day and says so",
            m.sticker(tonight) == f"{m.picks.SITE}/en/events?from=2026-12-25&to=2026-12-25, text ALL OF TONIGHT",
        ),
        (
            "a story refuses a cancelled event",
            m.refusals(tonight, {"a": event("a", status="CANCELLED"), "b": event("b")}) == ["a: cancelled"],
        ),
        (
            "a story's caption is printed and written beside the image",
            "Caption: Sleep is for Sunday. 🕺\n" in captioned[0] and captioned[1] == "Sleep is for Sunday. 🕺\n",
        ),
        (
            "a story without a caption says so and keeps no old one",
            "No caption yet" in uncaptioned[0] and uncaptioned[1] is None,
        ),
        ("a story is due on its weekday", "instagram-post tonight" in said["story"][0]),
        ("a story comes beside the day's post", len(said["story beside"]) == 2),
        ("a posted story is not named again", said["story posted"] == []),
        (
            "a month post names its month and covers all of it",
            (month["kind"], month["cover"]["title"], month["from"], month["to"])
            == ("month", "January\nin Berlin", "2027-01-01", "2027-01-31")
            and "January" in month["end"]["text"]
            and month["caption"].startswith("January in Berlin"),
        ),
        (
            "a month post has a slide a week with events, titled by its days, each row with its date",
            [(s["title"], len(s["events"])) for s in month["slides"]]
            == [("1–10 Jan", 2), ("18–24 Jan", 1), ("25–31 Jan", 1)]
            and {s["showDay"] for s in month["slides"]} == {"date"},
        ),
        (
            "a month post's texts keep only the braces build fills",
            set(re.findall(r"\{\w+\}", json.dumps(month)))
            <= {"{picks}", "{total}", "{list}", "{dates}", "{venues}", "{artists}", "{photo}"},
        ),
        ("the calendar names the month post on the 27th", any("instagram-post month" in x for x in month_due)),
        (
            "a spotlight names its type and its four weeks",
            (spot["kind"], spot["subject"], spot["cover"]["title"], spot["from"], spot["to"])
            == ("spotlight", "comedy", "Comedy", "2027-01-11", "2027-02-07")
            and spot["cover"]["text"] == "{picks} picks in Berlin, 11 Jan to 7 Feb.",
        ),
        (
            "a spotlight lists up to four events a slide, each with its date",
            [len(s["events"]) for s in spot["slides"]] == [3, 2] and {s["showDay"] for s in spot["slides"]} == {"date"},
        ),
        (
            "a spotlight's texts keep only the braces build fills",
            set(re.findall(r"\{\w+\}", json.dumps(spot)))
            <= {"{picks}", "{total}", "{list}", "{dates}", "{venues}", "{artists}", "{photo}"},
        ),
        (
            "a genre spotlight takes its hashtags from the name",
            m.spotlight_words(("genreTags", "Hip-Hop")) == ("Hip-Hop", "Hip-Hop nights", "#berlinhiphop #hiphopberlin"),
        ),
        (
            "a family spotlight's row names the family's genre, not the first tag",
            m.spotlight_note(
                event("a", eventType="CONCERT", genreTags=["Blues", "Garage-Rock"]),
                ("family", ("Rock & Indie", ("Garage-Rock", "Rock"))),
            )
            == {"note": "Concert · Garage-Rock"},
        ),
        (
            "an open-stages spotlight keeps each row's own type and genre",
            m.spotlight_note(event("a", eventType="COMEDY"), ("feature", "open-stage")) == {}
            and m.spotlight_words(("feature", "open-stage"))[:2] == ("Open\nstages", "open stages"),
        ),
        (
            "a free spotlight keeps each row's own type and genre",
            m.spotlight_note(event("a", free=True), ("free", True)) == {}
            and m.spotlight_words(("free", True))[:2] == ("Free", "free events"),
        ),
        (
            "a type spotlight's row leaves out the type",
            m.spotlight_note(event("a", eventType="COMEDY", genreTags=["Improv"]), ("eventType", "COMEDY"))
            == {"note": "Improv"}
            and m.spotlight_note(event("b", eventType="COMEDY", genreTags=[]), ("eventType", "COMEDY")) == {},
        ),
        (
            "a family spotlight names the family on two lines",
            m.spotlight_words(("family", ("Rock & Indie", ("Indie", "Rock"))))
            == ("Rock &\nIndie", "Rock & Indie nights", "#berlinrock #rockberlin"),
        ),
        (
            "a spotlight refuses an event of another type",
            m.refusals(post({"slug": "a"}) | {"kind": "spotlight", "subject": "comedy"}, {"a": event("a")}, [])
            == ["a: not comedy, so not in its spotlight"],
        ),
        ("nine inner slides are too many", len(m.refusals(post({"slug": "a"}, slides=9), {"a": event("a")})) == 1),
        ("a row has the time, two genres and the place", "22:00</b> · House, Techno</p>" in shown()),
        ("the venue line names the district", "Club · Kreuzberg" in shown()),
        (
            "a district in the venue's name is not repeated",
            "Festsaal Kreuzberg</p>" in shown(venue={"name": "Festsaal Kreuzberg", "district": "kreuzberg"}),
        ),
        ("a week's row starts with the day", "<b>Fri · 22:00</b>" in shown(show_day=True)),
        ("a row names the type and one genre", "22:00</b> · Concert · House</p>" in shown(eventType="CONCERT")),
        ("a type the site calls other is left out", "22:00</b> · House, Techno</p>" in shown(eventType="OTHER")),
        (
            "under a line a fresh row keeps the type alone",
            "22:00</b> · Party</p>"
            in m.row({"slug": "a", "line": "L"}, event("a", eventType="PARTY"), False, LABELS, True),
        ),
        (
            "a row of another post leaves the line out and keeps its genre",
            "L<" not in shown({"line": "L"}, eventType="PARTY")
            and "22:00</b> · Party · House</p>" in shown({"line": "L"}, eventType="PARTY"),
        ),
        (
            "a hand-written note replaces the type",
            "22:00</b> · Over-40s</p>" in shown({"note": "Over-40s"}, eventType="PARTY"),
        ),
        (
            "the list carries an event's line under it",
            m.filler(post({"slug": "a", "line": "Free entry."}) | {"caption": "{list}"}, {"a": event("a")}, 0)("{list}")
            == "Fri 25 Dec\nA at Club\nFree entry.",
        ),
        ("a fresh row starts with the date", "<b>Fri 25 Dec · 22:00</b>" in shown(show_day="date")),
        (
            "a fresh draft runs from today to its last event",
            (fresh["kind"], fresh["from"], fresh["to"]) == ("fresh", "2026-12-22", "2027-03-05"),
        ),
        (
            "a fresh slide is titled by its months and shows the date",
            [s["title"] for s in fresh["slides"]] == ["January", "Jan to Mar"]
            and fresh["slides"][0]["showDay"] == "date",
        ),
        ("a weekly draft carries no kind", "kind" not in week),
        ("an end slide names the address under the stamp", "<span>event-junkie.de</span>" in end_plain),
        ("an end text with the address leaves the line out", "<span>event-junkie.de</span>" not in end_named),
        ("the last post is the one posted last, a draft aside", latest == ("b", "ink")),
        ("the post itself is left out of the comparison", besides_b == ("a", "uv")),
        (
            "the covers take turns",
            [m.next_look(x) for x in ("ink", "paper", "uv", None)] == ["paper", "uv", "ink", "ink"],
        ),
        (
            "a turned post gives each ground one role",
            (turned["cover"]["look"], turned["end"]["look"]) == ("ink", "paper")
            and {s["look"] for s in turned["slides"]} == {"uv"},
        ),
        (
            "a list over weeks heads its day with the date",
            m.filler(far, {"a": event("a")}, 0)("{list}") == "Fri 25 Dec\nA at Club",
        ),
        (
            "a list within a week heads its day with the date too",
            filled("{list}", 0).startswith("Fri 25 Dec\nShort at Club"),
        ),
        (
            "two events of one day go under one heading",
            m.filler(listed, {"a": event("a"), "b": event("b")}, 0)("{list}") == "Fri 25 Dec\nA at Club\n\nB at Club",
        ),
        ("a note replaces the genres", "</b> · Over-40s party</p>" in shown({"note": "Over-40s party"})),
        ("a venue's text cannot add markup", "<script>" not in shown(title="<script>x</script>")),
        ("a cheaper presale reads as from", m.price(event("p", pricePresale=9.0, priceBoxOffice=12.0)) == "from €9"),
        ("one price stands alone", m.price(event("p", pricePresale=30.0, priceBoxOffice=30.0)) == "€30"),
        ("a free event says so", m.price(event("p", free=True)) == "Free"),
        ("more than 184 is 180", filled("{total}", 184) == "180"),
        ("more than 180 is 170", filled("{total}", 180) == "170"),
        (
            "the list puts a blank line between days",
            filled("{list}", 0) == "Fri 25 Dec\nShort at Club\n\nSat 26 Dec\nB at Club",
        ),
        ("a link gives its account", m.handle(f"{insta}about.blank.berlin/?hl=de") == "about.blank.berlin"),
        (
            "a link to a post or another site gives none",
            not any(map(m.handle, (f"{insta}p/abc/", f"{insta}p", "https://x.de/a", None))),
        ),
        ("each venue keeps its account", accounts(a=f"{insta}x/", b=f"{insta}x") == ({"a": "x", "b": "x"}, [])),
        ("a venue without an account is named", accounts(a=f"{insta}x/", b=None) == ({"a": "x"}, ["B"])),
        (
            "the venue line mentions each account once",
            m.filler(post(), {}, 0, {"a": "a.b", "b": "c", "d": "c"})("{venues}") == "Venues: @a.b @c",
        ),
        ("no account leaves no line", filled("{venues}", 0) == ""),
        (
            "every draft mentions the venues and the acts, and credits a photo",
            all("\n\n{venues}\n{artists}\n{photo}\n\n" in d["caption"] for d in m.DRAFTS.values()),
        ),
        (
            "a concert mentions its first three acts",
            [h for h, _ in acts("CONCERT", "a", "b", "c", "d")] == ["a", "b", "c"],
        ),
        ("an act without an account takes no place", [h for h, _ in acts("COMEDY", None, "b", "c")] == ["b", "c"]),
        ("a party mentions its first act only", [h for h, _ in acts("PARTY", "a", "b", "c")] == ["a"]),
        ("a party whose first act has no account mentions none", acts("PARTY", None, "b") == []),
        ("an act keeps its name for the check", acts("CONCERT", "a") == [("a", "Act 0")]),
        (
            "the artist line mentions each act once, and no venue again",
            m.filler(post(), {}, 0, {"club": "club"}, {"a": [("club", ""), ("a", "")], "b": [("a", ""), ("b", "")]})(
                "{venues}\n{artists}"
            )
            == "Venues: @club\nArtists: @a @b",
        ),
        ("no act leaves no line", filled("{artists}", 0) == ""),
        (
            "a draft with a list sets the question off with a divider",
            all("{list}\n\n--\n" in d["caption"] for d in m.DRAFTS.values() if "{list}" in d["caption"]),
        ),
        (
            "a listed event mentions its acts and venue in its line, and nowhere else",
            m.filler(listed, two, 0, {"club": "club"}, {"a": [("x", ""), ("club", ""), ("y", "")]})(
                "{list}\n{venues}{artists}"
            )
            == "Fri 25 Dec\nA with @x and @y at Club (@club)\n\nSat 26 Dec\nB at Club (@club)\n",
        ),
        (
            "a listed event mentions its promoters after its acts",
            m.filler(listed, two, 0, {"club": "club"}, {"a": [("x", "")]}, {"a": [("host", ""), ("x", "")]})("{list}")
            == "Fri 25 Dec\nA with @x and @host at Club (@club)\n\nSat 26 Dec\nB at Club (@club)",
        ),
        (
            "a promoter whose account is the venue's is mentioned once",
            m.filler(listed, two, 0, {"club": "club"}, {}, {"b": [("club", "")]})("{list}")
            == "Fri 25 Dec\nA at Club (@club)\n\nSat 26 Dec\nB at Club (@club)",
        ),
        (
            "a gems list names three acts as a sentence, the venue in brackets and the line under its event",
            m.filler(
                post({"slug": "a", "line": "In German."}, {"slug": "b"}) | {"caption": "{list}"},
                {"a": event("a"), "b": event("b")},
                0,
                {"club": "club"},
                {"a": [("x", ""), ("y", ""), ("z", "")]},
            )("{list}")
            == "Fri 25 Dec\nA with @x, @y and @z at Club (@club)\nIn German.\n\nB at Club (@club)",
        ),
        (
            "without a list the promoters follow the acts on the artist line",
            m.filler(post(), {}, 0, {"club": "club"}, {"a": [("a", "")]}, {"a": [("club", ""), ("h", "")]})(
                "{venues}\n{artists}"
            )
            == "Venues: @club\nArtists: @a @h",
        ),
        (
            "each promoter page is read once, and one without an account mentions none",
            hosted("a", "b") == ({"a": [("p.host", "P")], "b": [("p.host", "P")]}, ["p", "q"]),
        ),
        (
            "past the mention limit the promoters are named to drop first",
            m.too_many(" ".join(f"@a{i}" for i in range(21)), ["a3"])
            == "No slides written. 21 mentions, and Instagram takes 20. Drop the promoters first: @a3",
        ),
        (
            "a host is one the caption mentions as a host only, and a longer handle is not it",
            m.only_hosts("A (@hostel @v) at V (@v)", {"a": [("host", "H"), ("v", "V")], "b": [("hostel", "L")]}, {"v"})
            == [("hostel", "L")],
        ),
        ("twenty mentions pass", m.too_many(" ".join(f"@a{i}" for i in range(20)), {}) is None),
        (
            "only an event that asks for its hosts tags them, and the others are offered",
            m.chosen_hosts(
                post({"slug": "a", "hosts": True}, {"slug": "b"}, {"slug": "c"}),
                {"a": [("x", "X")], "b": [("y", "Y")], "c": []},
            )
            == ({"a": [("x", "X")]}, {"b": [("y", "Y")]}),
        ),
        ("a credited photo under CC BY passes", photo_says() == []),
        ("a file in the post folder passes", photo_says(image="lido.jpg") == []),
        ("a post without a photo has nothing to fix", m.photo_problems(post({"slug": "a"})) == []),
        ("share-alike is refused", len(photo_says(licence="CC-BY-SA-4.0")) == 1),
        ("the Free Art License is refused", len(photo_says(licence="LAL-1.3")) == 1),
        (
            "CC0, public domain and a ported CC BY pass",
            not any(photo_says(licence=x) for x in ("CC0-1.0", "PD", "CC-BY-3.0-DE")),
        ),
        ("a photo without its author is refused", photo_says(author="") == ["cover.photo: no author"]),
        ("a photo the caption does not credit is refused", len(photo_says(caption="{list}")) == 1),
        ("an unknown layout is refused", len(photo_says(layout="left")) == 1),
        ("a file outside the post folder is refused", len(photo_says(image="../x.jpg")) == 1),
        (
            "the caption credits author, licence, the crop and the source",
            m.filler(with_photo, {"a": event("a")}, 0)("{photo}")
            == "📷 Lido by A B, CC BY 2.0, cropped: https://c.org/f",
        ),
        ("no photo leaves no credit", filled("{photo}", 0) == ""),
        (
            "a licence is named the way a credit says it",
            [m.licence_name(x) for x in ("CC0-1.0", "PD", "CC-BY-3.0-DE")] == ["CC0", "public domain", "CC BY 3.0 DE"],
        ),
        ("the cover takes the layout and the photo", 'class="cover full"' in full and "file:///tmp/p.jpg" in full),
        ("the cover leaves the credit to the caption", "A B" not in full and 'class="credit"' not in full),
        ("a cover without a photo stays as it was", 'class="cover">' in plain and 'class="credit"' not in plain),
        ("every motif is accepted", not any(motif_says(x) for x in m.MOTIFS)),
        ("a post without a motif has nothing to fix", m.motif_problems(post({"slug": "a"})) == []),
        ("an unknown motif is refused", len(motif_says("snow")) == 1),
        (
            "each motif draws its own shapes on the cover",
            all(f'class="motif {x}"' in with_motif(x)[0] and "<svg" in with_motif(x)[0] for x in m.MOTIFS),
        ),
        (
            "the motifs differ from each other",
            len({m.MOTIFS[x]() for x in m.MOTIFS}) == len(m.MOTIFS),
        ),
        (
            "the motif comes before the headline",
            with_motif("eggs")[0].index("motif") < with_motif("eggs")[0].index('"mid"'),
        ),
        (
            "a cover photo leaves the motif out",
            'class="motif' not in with_motif("stars", pathlib.Path("/tmp/p.jpg"))[0],
        ),
        (
            "the motif stays on the cover",
            not any('class="motif' in x for x in m.slides(with_motif("hearts")[1], {"a": event("a")}, str, LABELS)[1:]),
        ),
        ("a cover without a motif draws none", 'class="motif' not in plain),
        ("every spotlight motif is one the script draws", set(m.SPOTLIGHT_MOTIFS.values()) <= set(m.MOTIFS)),
        ("a comedy spotlight draft carries its motif", spot["cover"].get("motif") == "microphone"),
        ("a spotlight on a subject without a motif carries none", "motif" not in unlisted["cover"]),
        ("a venue photo under share-alike is not offered", site_photo("CC-BY-SA-4.0") is None),
        (
            "a venue photo is offered at 1536 px, as a band",
            site_photo("CC0-1.0")["image"].endswith("/1536.jpg") and site_photo("CC0-1.0")["layout"] == "band",
        ),
        ("a venue without a photo offers none", m.venue_photo({"name": "X"}) is None),
        (
            "photos come in the order of the events, free ones only",
            offered(("b", "PD"), ("a", "CC-BY-SA-4.0"), ("c", "CC0-1.0")) == ["B", "C"],
        ),
        ("an address is not a mention", m.mentions("@a.b, @c and d@example.de") == 2),
        ("an unknown brace stays", filled("{picks} {x}", 0) == "2 {x}"),
        ("the district names come from the frontend", m.districts().get("prenzlauer-berg") == "Prenzlauer Berg"),
        (
            "a prune drops the slides of a post out for more than two weeks and keeps its record",
            "old/slide-1.jpg" not in pruned() and {"old/post.json", "old/caption.txt"} <= set(pruned()),
        ),
        (
            "a prune keeps a recent, an unconfirmed and an unposted post whole",
            {"recent/slide-1.jpg", "unsure/slide-1.jpg", "draft/slide-1.jpg"} <= set(pruned()),
        ),
        ("a path under the home directory is shown with ~", m.shown(pathlib.Path.home() / "a/b") == "~/a/b"),
    ]
    failed = [name for name, held in checks if not held]
    for name in failed:
        print(f"FAIL {name}")
    print(f"{len(checks) - len(failed)} of {len(checks)} checks passed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

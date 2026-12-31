#!/usr/bin/env python3
"""Asserts what instagram-lineups.py reads as a line-up, what it reports as missing, and what it never offers again.

Usage:
    python3 scripts/test_instagram_lineups.py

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
# A Wednesday, 19:00 in Berlin.
NOW = datetime.datetime(2026, 12, 23, 18, 0, tzinfo=datetime.UTC)
DAY = NOW.date()


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("instagram_lineups", HERE / "instagram-lineups.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def event(slug, date, title="Night", kind="PARTY", **extra):
    venue = {"name": "Halle Neun", "slug": "halle-neun"}
    return {
        "slug": slug,
        "eventDate": date,
        "startTime": "23:00:00",
        "title": title,
        "eventType": kind,
        "venue": venue,
    } | extra


def lineup(*names, times=False):
    start = "2026-12-26T23:00:00+01:00" if times else None
    return {"lineup": [{"artist": {"name": n, "slug": n.lower().replace(" ", "-")}, "setStart": start} for n in names]}


def media(caption, link="ABC", kind="IMAGE", days_ago=1):
    stamp = (NOW - datetime.timedelta(days=days_ago)).strftime("%Y-%m-%dT%H:%M:%S+0000")
    url = f"https://www.instagram.com/p/{link}/?igsh=x"
    return {"caption": caption, "permalink": url, "timestamp": stamp, "media_type": kind}


def main():
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    m = load()
    failures, checks = [], 0

    def expect(what, got, want):
        nonlocal checks
        checks += 1
        if got != want:
            failures.append(f"{what}: got {got!r}, want {want!r}")

    def names(text):
        return [n for n, _ in m.slots(text.splitlines())]

    # What a line bills.
    expect("a comma list", m.billed("Mara Sommer, Eli.on, Klick"), ["Mara Sommer", "Eli.on", "Klick"])
    expect("a b2b and a role", m.billed("Nova b2b Klick (live)"), ["Nova", "Klick"])
    expect("a floor before the act", m.billed("OHM: Jay Dunkel"), ["Jay Dunkel"])
    expect("an account keeps its underscores", m.billed("_marasommer"), ["_marasommer"])
    for prose in (
        "See you on the dancefloor",
        "Tickets via RA",
        "Kanalstr. 40",
        "10999 Berlin",
        "www.halle.de",
        "#techno",
        "Sa 02.01",
        "DO 31. DEZ",
        "31 December 2026",
        "AM – 12:00 noon",
        "Charts, Dance, Hits, Classics, 90er",
        "3 Floors. Pop, Hip-Hop, Indie & Rock",
        "no photos/videos",
        "S-Ostkreuz",
        "S+U Frankfurter Allee",
        "Neues Jahr, langsames Tempo",
        "Spielfilm",
    ):
        expect(f"no act in {prose!r}", m.billed(prose), [])

    expect("a player's instruments", m.billed("Mara Sommer – Saxophone, Clarinet, Flute"), ["Mara Sommer"])
    expect(
        "a genre inside a name",
        m.billed("Mara Techno, Dance Klick, Pop Nova"),
        ["Mara Techno", "Dance Klick", "Pop Nova"],
    )

    # What a caption's lines hold.
    expect("three lines in a row", names("nova.on\n_marasommer\nitsklick"), ["nova.on", "_marasommer", "itsklick"])
    expect("a floor does not end the list", names("BARFLOOR\nNova\nKlick\nHOLZFLOOR\nMara"), ["Nova", "Klick", "Mara"])
    expect("two short lines are a greeting", names("xoxo Halle\nBig love"), [])
    expect("a heading is enough for one", names("LINE UP\nNova"), ["Nova"])
    expect("prose ends the heading", names("LINE UP\nNova\nWe can not wait to see you\nBig love"), ["Nova"])
    timed = "Dinner at eight, house until six.\n22:00 | Nova\nShe opens the night with a long set.\n01:00-03:00 Klick"
    expect("set times apart from each other", m.slots(timed.splitlines()), [("Nova", True), ("Klick", True)])
    expect("a time after the name", m.slots(["Nova 23:00", "Klick 01:30 - 03:00"]), [("Nova", True), ("Klick", True)])
    expect("one time alone is a door time", names("22:00 | Nova"), [])

    # Accounts without their `@`.
    for word, want in (("nova.on", True), ("_marasommer", True), ("dj_klick", True), ("@itsklick99", True)):
        expect(f"{word} is an account", m.handle_shaped(word), want)
    for word in ("halle-neun.de", "techno", "23:00", "b2b", "u.a", "Nova.on"):
        expect(f"{word} is no account", m.handle_shaped(word), False)
    expect("one act, two spellings", m.same_act("ELI.ON", "el.i.on"), True)
    expect("the account holds the name", m.same_act("Klick", "itsklick"), True)
    expect("a short name needs the whole", m.same_act("Eva", "evaluna"), False)

    # Which day a line belongs to.
    programme = "Programm\nFreitag 25/12\nAcid Tanten\nSamstag 26/12\nHalle Rotation\nMara Sommer, Eli.on, Klick"
    parts = m.sections(programme, DAY)
    expect("a programme post is cut by day", [str(d) for d, _, _ in parts], ["2026-12-25", "2026-12-26"])
    expect("each day keeps its lines", parts[1][2], ["Halle Rotation", "Mara Sommer, Eli.on, Klick"])
    expect("no date, no section", m.sections("New merch", DAY), [])
    expect("styled letters are read", m.plain("𝟐𝟔.𝟏𝟐 𝑵𝒐𝒗𝒂\u2060"), "26.12 Nova")

    # What our event lacks.
    night = event("night", "2026-12-26", "Halle Rotation")
    acts = [("Mara Sommer", False), ("Eli.on", False), ("itsklick", False)]
    full = lineup("Mara Sommer", "ELI.ON", "Klick")
    expect("an empty line-up", m.gains(acts, "IMAGE", night, lineup()), {"acts": 3})
    expect("a complete line-up", m.gains(acts, "IMAGE", night, full), {})
    expect("one stray line is no act", m.gains([*acts, ("Big love", False)], "IMAGE", night, full), {})
    expect(
        "the title and the venue are no acts",
        m.gains([("HALLE ROTATION", False), ("Halle Neun", False)], "VIDEO", night, lineup()),
        {},
    )
    part = event("night", "2026-12-26", "SLOWNIGHT /// Barfuß ins neue Jahr")
    expect("a part of the title is no act", m.gains([("SLOWNIGHT", False)], "VIDEO", part, lineup()), {})
    floors = lineup("Mara Sommer", "Eli.on", "Klick")
    floors["lineup"][0]["stage"] = "Kesselhaus"
    expect(
        "a floor we hold is no act",
        m.gains([*acts, ("Kesselhaus", False), ("Nova", False)], "IMAGE", night, floors),
        {},
    )
    expect(
        "the own account is no act", m.gains([("Party halleneun", False)], "VIDEO", night, lineup(), ["halleneun"]), {}
    )
    with_times = [(n, True) for n, _ in acts]
    expect("set times we lack", m.gains(with_times, "IMAGE", night, full), {"times": 3})
    expect(
        "set times we hold",
        m.gains(with_times, "IMAGE", night, lineup("Mara Sommer", "Eli.on", "Klick", times=True)),
        {},
    )
    expect("nothing billed: the flyer may", m.gains([], "IMAGE", night, lineup()), {"flyer": 1})
    expect("a reel has no flyer to read", m.gains([], "VIDEO", night, lineup()), {})
    expect("a play's credits are no acts", m.gains(acts, "IMAGE", event("p", "2026-12-26", kind="SHOW"), lineup()), {})
    expect("a night we do not hold", m.gains(acts, "IMAGE", None, {}), {"unlisted": 3})

    # Accounts of billed acts.
    tags = m.tagged_acts("with el.i.on and _marasommer, klick", full)
    expect("the accounts of billed acts", tags, {"mara-sommer": "_marasommer", "eli.on": "el.i.on"})

    prose = "hypnotic techno, acid and dark sounds. The nova ensemble plays"
    expect("a word of a name is no account", m.tagged_acts(prose, lineup("Mara on Acid", "nova ensemble Berlin")), {})
    beside = m.tagged_acts(f"{prose}\nMara on Acid – mara.on.acid", lineup("Mara on Acid"))
    expect("the account beside the prose", beside, {"mara-on-acid": "mara.on.acid"})
    expect(
        "a name in lower case is no account",
        m.tagged_acts("with itsklick and klick", lineup("Klick")),
        {"klick": "itsklick"},
    )
    expect("a name without its space", m.tagged_acts("maraklick", lineup("Mara Klick")), {"mara-klick": "maraklick"})
    expect("a respelled article", m.tagged_acts("thee_novas (uk)", lineup("The Novas")), {"the-novas": "thee_novas"})

    # Rows, end to end.
    account = {
        "kind": "venue",
        "handle": "halleneun",
        "events": [night, event("run", "2026-12-20", endDate="2027-01-03")],
    }
    artists = {"mara-sommer": {"instagramUrl": "https://www.instagram.com/x/"}}

    def rows(caption, held=full, **extra):
        found = m.rows_of(account, [media(caption, **extra)], NOW, lambda s: held, lambda s: artists.get(s, {}))
        return [(r["event"], r["date"], r["gains"]) for r in found]

    expect("the accounts we lack", rows("26.12.\nel.i.on\n_marasommer\nitsklick"), [("night", "2026-12-26", "links:2")])
    expect("the programme's own day", rows(programme, lineup())[-1], ("night", "2026-12-26", "acts:3"))
    twice = "Fr 25.12 Acid\nSa 26.12 • Keller Late\nNova, Klick, Tina\nSa 26.12 • Halle Rotation\nMara, Rosa, Lena"
    expect("another night on our date is not ours", rows(twice, lineup()), [("night", "2026-12-26", "acts:3")])
    after = twice.replace("Halle Rotation", "Late").replace("Rosa", "Eli.on")
    expect("a billed act names the night", rows(after, lineup("Eli.on")), [("night", "2026-12-26", "acts:2")])
    drinks = "Party am 26.12.\n1st: Charts, Dance, Hits, Classics, 90er\n2nd: Schlager, Partyhits, NDW"
    expect("a party that lists its music", rows(drinks, lineup(), kind="VIDEO"), [])
    genres = "3 Floors. Pop, Hip-Hop, Indie & Rock\nNYE PARTY halleneun\n26.12.2026 | 22 Uhr"
    expect("a party that names its genres", rows(genres, lineup(), kind="VIDEO"), [])
    rules = "26.12. | Rotation\nMara Sommer\nEli.on\nKlick\n• no dresscode\n• no photos/videos\nS-Ostkreuz"
    expect("house rules below a complete line-up", rows(rules), [])
    austrian = "SA 26. DEZ\nMara, Nova, Tina\nSO 03. JÄN\nRosa, Lena, Kira"
    expect("January as `JÄN`", rows(austrian, lineup())[0], ("night", "2026-12-26", "acts:3"))
    one_line = "fr 25.12. club: acidtanten\nsa 26.12. club: thee_novas (uk) + klickband (glam, bln)"
    held = lineup("The Novas", "Klick")
    expect("accounts on the date's own line", rows(one_line, held)[-1:], [("night", "2026-12-26", "links:2")])
    expect("a day we do not hold", rows("28.12.\nNova, Klick, Mara"), [("", "2026-12-28", "unlisted:3")])
    expect("a post from before", rows("26.12.\nNova, Klick, Mara", lineup(), days_ago=30), [])
    expect("a night too far ahead", rows("26.02.\nNova, Klick, Mara"), [])
    account["kind"] = "promoter"
    expect("a promoter's other houses are not ours", rows("28.12.\nNova, Klick, Mara"), [])

    # The queue.
    def queued(link, slug, date, held, posted="2026-12-22T18:00:00+0000"):
        bare = f"https://www.instagram.com/p/{link}/"
        starts = f"{date}T23:00"
        return dict(zip(m.FIELDS, (bare, "venue", "@halleneun", posted, slug, date, starts, held), strict=True))

    small, big = queued("A", "night", "2026-12-26", "links:1"), queued("B", "night", "2026-12-26", "acts:3 times:2")
    later = queued("C", "night", "2026-12-26", "flyer:1", "2026-12-23T10:00:00+0000")
    past = queued("D", "gone", "2026-12-22", "acts:4")
    expect("one post per night, the fullest", m.merged([small, later], [big, past], set(), NOW), [big])
    expect("a handled night stays away", m.merged([], [big], {(big["permalink"], "2026-12-26")}, NOW), [])
    expect(
        "a post read again replaces its row",
        m.merged([big], [big | {"gains": "acts:1"}], set(), NOW)[0]["gains"],
        "acts:1",
    )
    soon, flyer = queued("E", "soon", "2026-12-24", "acts:1"), queued("F", "today", "2026-12-23", "flyer:1")
    expect("the soonest first, a flyer last", m.due([big, flyer, soon], set(), NOW), [soon, big, flyer])

    # Accounts nobody of ours holds.
    captions = {"halleneun": ["with crew_eight", "again crew_eight solo_dj"], "mara": ["by crew_eight + halle_neun"]}
    expect("two accounts tag it", m.unknown_accounts(captions, {"halle_neun"}), [("crew_eight", 2)])

    # Done and skip, one night at a time.
    with tempfile.TemporaryDirectory() as tmp:
        state = pathlib.Path(tmp)
        other = queued("B", "next", "2026-12-27", "acts:2")
        m.comments_module().write_rows(state / "queue.tsv", m.FIELDS, [big, other])
        m.mark(["https://www.instagram.com/p/B/?igsh=y"], "done", ["2026-12-26"], state, DAY)
        expect("only the named night", m.handled_nights(state), {(big["permalink"], "2026-12-26")})
        m.mark([big["permalink"]], "skip", None, state, DAY)
        expect("then every night of the post", len(m.handled_nights(state)), 2)
        m.mark([big["permalink"]], "done", None, state, DAY + datetime.timedelta(days=40))
        kept = {r["date"] for r in m.comments_module().handled_rows(state)}
        expect("an old link is forgotten", str(DAY) in kept, False)

    for failure in failures:
        print(f"FAIL {failure}", file=sys.stderr)
    print(f"{checks - len(failures)} of {checks} checks passed")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())

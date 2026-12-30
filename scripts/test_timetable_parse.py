#!/usr/bin/env python3
"""Asserts that timetable-parse.py reads the running order of the first OCR run into the right slots, and warns about
the slot OCR misread instead of fixing it (#6293).

Usage:
    python3 scripts/test_timetable_parse.py

A plain script, not pytest: it counts its checks and exits non-zero when one fails. validate-python.yml runs it.
Reaches no network and writes nothing.
"""

import argparse
import importlib.util
import pathlib
import sys

HERE = pathlib.Path(__file__).resolve().parent

# The lines of the Still Sparkling Vol. III flyer (event 15001) as Vision read them: B2B as B28 and 828, ATTA in
# Cyrillic capitals, and Memo.'s 07:00 as 01:00.
VISION = """sektundbrezeln
STILL SPARKLING
12.12.26
TIMETABLE
OBERDECK:
23:00 - 01:30 UNDS B28 FAST
01:30 - 04:00 ANNINA 828 SCOOPSI
04:00 - 06:30 АТТА
06:30 - 09:00 LEON LICHT
09:00 - 11:30 ELLI ALTENBERGER
UNTERDECK:
01:00 - 03:00 KONFUSIA
03:00 - 05:00 YOBOVSKI
05:00 - 07:00 ELE LUZ
01:00 - 09:00 MEMO.
START 23:00 UHR
"""

# The other forms /set-times Step 1 lists: a name before a bare-hour range, an open end, ALL NIGHT, and & as a join.
FORMS = """Upper Deck:
RAFON 23 - 02
LAURINE & CECILIO 07 - END
Lower Deck:
ETHEREAL LOGIC ALL NIGHT
23.30 - 01h00 SOMEONE vs SOMEBODY
"""

# The ://about blank New Year's caption (event 16171), with names for its handles: ENDE, floors without a colon, and
# a lyric in dashes that is no floor (#7806).
CAPTION = """://BLANK AFTER TIMETABLE UNTIL STAUB
donnerstagnacht 31.12.2026 bis sonntagmorgen 03.01.2027

alles explodiert, kein wille triumphiert
- tocotronic, explosionen -

ZELT
23:00 - 02:00  epidemi.c
02:00 - 03:30  kalipo -live-
20:30 - ENDE  trancesetters of westphalia -live-
.....
10:00 - ENDE  staub
\x20
MDF
12:00 - 16:00  daniel ö & nohar
04:00 - ENDE  a:tok b2b stasic
\x20
NEUJAHRSHÜTTE
15:00 - 16.30  nie tak
19:00 - OPEN ENDE  pcl
"""

# The same post's slides, as Vision reads them: no blank lines, floors in dashes, days, fri as tri, and an end with a
# plus.
SLIDES = """- ZELT -
thu 31.12.
06-09 LENA BRUMBY
tri 01.01.
09-12 ALEX.DO
sat 02.01.
10 -22 STAUB TAKEOVER
- LOBBY -
CHILLOUT
fri 01.01.
04 - 07 JANA FALCON
07 - 10+ JESSAMINE
://about blank
"""

# A 07:00 read as 01:00 right under a new day.
MISREAD_AFTER_DAY = """BAR:
fr 01.01.
04 - 07 SOMEONE
sa 02.01.
01 - 09 SOMEBODY
"""


def load():
    spec = importlib.util.spec_from_file_location("timetable_parse", HERE / "timetable-parse.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def main():
    argparse.ArgumentParser(description="Test timetable-parse.py.").parse_args()
    parse = load().parse
    failures = []
    checks = 0

    def check(name, actual, expected):
        nonlocal checks
        checks += 1
        if actual != expected:
            failures.append("%s: expected %r, got %r" % (name, expected, actual))

    result = parse(VISION.splitlines())
    floors = {f["name"]: [(s["acts"], s["start"], s["end"]) for s in f["slots"]] for f in result["floors"]}
    check("floor names", list(floors), ["OBERDECK", "UNTERDECK"])
    check(
        "upper floor",
        floors["OBERDECK"],
        [
            (["UNDS", "FAST"], "23:00", "01:30"),
            (["ANNINA", "SCOOPSI"], "01:30", "04:00"),
            (["ATTA"], "04:00", "06:30"),
            (["LEON LICHT"], "06:30", "09:00"),
            (["ELLI ALTENBERGER"], "09:00", "11:30"),
        ],
    )
    check("Memo. stays as read", floors["UNTERDECK"][-1], (["MEMO."], "01:00", "09:00"))
    check("only Memo. is warned about", all("MEMO." in w for w in result["warnings"]), True)
    check("the warning names the 7", all("start 07:00" in w for w in result["warnings"]), True)
    check("two warnings, gap and length", len(result["warnings"]), 2)
    check(
        "other lines kept",
        result["unparsed"],
        ["sektundbrezeln", "STILL SPARKLING", "12.12.26", "TIMETABLE", "START 23:00 UHR"],
    )

    result = parse(FORMS.splitlines())
    slots = [(s["acts"], s["start"], s["end"], s["allNight"]) for f in result["floors"] for s in f["slots"]]
    check(
        "other forms",
        slots,
        [
            (["RAFON"], "23:00", "02:00", False),
            (["LAURINE", "CECILIO"], "07:00", None, False),
            (["ETHEREAL LOGIC"], None, None, True),
            (["SOMEONE", "SOMEBODY"], "23:30", "01:00", False),
        ],
    )

    result = parse(CAPTION.splitlines())
    floors = {f["name"]: [(s["acts"], s["start"], s["end"]) for s in f["slots"]] for f in result["floors"]}
    check(
        "caption floors and slots",
        floors,
        {
            "ZELT": [
                (["epidemi.c"], "23:00", "02:00"),
                (["kalipo -live-"], "02:00", "03:30"),
                (["trancesetters of westphalia -live-"], "20:30", None),
                (["staub"], "10:00", None),
            ],
            "MDF": [(["daniel ö", "nohar"], "12:00", "16:00"), (["a:tok", "stasic"], "04:00", None)],
            "NEUJAHRSHÜTTE": [(["nie tak"], "15:00", "16:30"), (["pcl"], "19:00", None)],
        },
    )
    check("caption has no days", {s["day"] for f in result["floors"] for s in f["slots"]}, {None})
    check(
        "caption prose kept, in order",
        result["unparsed"],
        [
            "://BLANK AFTER TIMETABLE UNTIL STAUB",
            "donnerstagnacht 31.12.2026 bis sonntagmorgen 03.01.2027",
            "alles explodiert, kein wille triumphiert",
            "- tocotronic, explosionen -",
            ".....",
        ],
    )

    result = parse(SLIDES.splitlines())
    floors = {f["name"]: [(s["acts"], s["day"], s["start"], s["end"]) for s in f["slots"]] for f in result["floors"]}
    check(
        "slide floors, days and slots",
        floors,
        {
            "ZELT": [
                (["LENA BRUMBY"], "thu 31.12.", "06:00", "09:00"),
                (["ALEX.DO"], "tri 01.01.", "09:00", "12:00"),
                (["STAUB TAKEOVER"], "sat 02.01.", "10:00", "22:00"),
            ],
            "LOBBY": [
                (["JANA FALCON"], "fri 01.01.", "04:00", "07:00"),
                (["JESSAMINE"], "fri 01.01.", "07:00", None),
            ],
        },
    )
    check("CHILLOUT is no floor", result["unparsed"], ["CHILLOUT", "://about blank"])
    check("no gap warning across days", [w for w in result["warnings"] if "starts at" in w], [])

    warnings = parse(MISREAD_AFTER_DAY.splitlines())["warnings"]
    check("a 7 read as a 1 is warned about across days", ["start 07:00" in w for w in warnings], [True])

    for failure in failures:
        print("FAIL " + failure)
    print("%d of %d checks passed" % (checks - len(failures), checks))
    sys.exit(1 if failures else 0)


if __name__ == "__main__":
    main()

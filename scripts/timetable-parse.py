#!/usr/bin/env python3
"""Turn the lines of a running order into slots per floor, as JSON, with warnings for times that do not fit.

Usage:
    scripts/timetable-ocr.sh <image> | scripts/timetable-parse.py
    scripts/timetable-parse.py < temp/<event>.txt
    scripts/timetable-parse.py --help

/set-times Step 1 reads its output (#6293). A floor heading holds no digit and ends in ':', stands in dashes, or stands
between a blank line and a slot line. A weekday with a date is a day heading, and each slot below it carries it as
"day". A slot line is a time range and a name, in either order, or ALL NIGHT and a name. An end such as 10+ is open.
Names stay as printed: the skill picks the spelling. The parser fixes nothing it is unsure of. OCR reads a flyer's 7 as
a 1, so a slot that does not follow the previous one on its floor, or runs far longer than the others there, gets a
warning, with the reading that would fit. Every other line goes to "unparsed". Reads stdin, writes stdout, reaches no
network.
"""

import argparse
import json
import re
import statistics
import sys

# Cyrillic capitals and small letters that OCR returns for their Latin look-alikes.
CYRILLIC = str.maketrans("АВЕКМНОРСТХУаеорсху", "ABEKMHOPCTXYaeopcxy")

TIME = r"\d{1,2}(?:[:.h]\d{2})?"
OPEN_END = rf"(?:OPEN )?ENDE?|CLOSING|TIL LATE|{TIME}\+"
RANGE = rf"(?P<start>{TIME})\s*[-–—]\s*(?P<end>{OPEN_END}|{TIME})"
ALL_NIGHT = r"ALL NIGHT(?: LONG)?|ANL"
SLOT_FORMS = [
    re.compile(rf"^{RANGE}\s+(?P<name>.+)$", re.IGNORECASE),
    re.compile(rf"^(?P<name>.+?)\s+{RANGE}$", re.IGNORECASE),
    re.compile(rf"^(?P<allnight>{ALL_NIGHT})\s+(?P<name>.+)$", re.IGNORECASE),
    re.compile(rf"^(?P<name>.+?)\s+(?P<allnight>{ALL_NIGHT})$", re.IGNORECASE),
]
# B28 and 828 are how OCR reads B2B.
JOIN = re.compile(r"\s+(?:B2B|B28|828|&|x|vs\.?|\+)\s+", re.IGNORECASE)
HEADINGS = [
    re.compile(r"^(?P<name>[^\d]+?)\s*:$"),
    re.compile(r"^[-–—]+\s*(?P<name>[^\W\d][^\d]*?)\s*[-–—]+$"),
]
PLAIN_HEADING = re.compile(r"^(?P<name>[^\W\d][^\d]*)$")
# "tri" is how OCR reads "fri".
WEEKDAY = (
    r"mon|tue|wed|thu|fri|tri|sat|sun|tues|thur|thurs|(?:mon|tues|wednes|thurs|fri|satur|sun)day"
    r"|mo|di|mi|do|fr|sa|so|(?:mon|diens|donners|frei|sams|sonn)tag|mittwoch|sonnabend"
)
DAY = re.compile(rf"^(?:{WEEKDAY})[.,]?\s+\d{{1,2}}[./]\d{{1,2}}(?:[./](?:\d{{2}}|\d{{4}})?)?$", re.IGNORECASE)


def clock(text):
    """'23' → '23:00', '23.30' or '23h30' → '23:30'. An open end is None."""
    if re.fullmatch(OPEN_END, text, re.IGNORECASE):
        return None
    hour, *minute = re.split(r"[:.h]", text, maxsplit=1)
    return "%02d:%s" % (int(hour), minute[0] if minute else "00")


def minutes(hhmm):
    hour, minute = hhmm.split(":")
    return int(hour) * 60 + int(minute)


def length(start, end):
    """Minutes from start to end; an end at or before the start is on the next day."""
    if start is None or end is None:
        return None
    return (minutes(end) - minutes(start)) % (24 * 60) or 24 * 60


def sevens(hhmm):
    """Every reading of hhmm with one 1 read as a 7, which is the misread OCR makes on flyer fonts."""
    readings = []
    for i, ch in enumerate(hhmm):
        if ch == "1":
            reading = hhmm[:i] + "7" + hhmm[i + 1 :]
            if int(reading[:2]) < 24 and int(reading[3:]) < 60:
                readings.append(reading)
    return readings


def match_any(forms, line):
    return next((match for match in (form.match(line) for form in forms) if match), None)


def floor_heading(lines, i):
    """The floor that line i names, or None. A plain line counts only between a blank line and a slot line."""
    heading = match_any(HEADINGS, lines[i])
    if not heading and (i == 0 or not lines[i - 1]) and i + 1 < len(lines) and match_any(SLOT_FORMS, lines[i + 1]):
        heading = PLAIN_HEADING.match(lines[i])
    return heading and heading["name"]


def parse(lines):
    lines = [" ".join(raw.translate(CYRILLIC).split()) for raw in lines]
    floors = [{"name": None, "slots": []}]
    headings = {}
    unparsed = {}
    day = None
    for i, line in enumerate(lines):
        if not line:
            continue
        match = match_any(SLOT_FORMS, line)
        if not match:
            name = floor_heading(lines, i)
            if name:
                floors.append({"name": name, "slots": []})
                headings[len(floors) - 1] = i
                day = None
            elif DAY.match(line):
                day = line
            else:
                unparsed[i] = line
            continue
        slot = {"acts": JOIN.split(match["name"].strip()), "line": line, "day": day}
        if "allnight" in match.groupdict() and match["allnight"]:
            slot.update(start=None, end=None, allNight=True)
        else:
            slot.update(start=clock(match["start"]), end=clock(match["end"]), allNight=False)
        floors[-1]["slots"].append(slot)
    # A heading with no slot below it is a line of prose, such as "- a lyric -".
    unparsed.update({i: lines[i] for n, i in headings.items() if not floors[n]["slots"]})
    floors = [f for f in floors if f["slots"]]
    return {"floors": floors, "warnings": check(floors), "unparsed": [unparsed[i] for i in sorted(unparsed)]}


def check(floors):
    warnings = []
    for floor in floors:
        slots = [s for s in floor["slots"] if not s["allNight"]]
        lengths = [n for n in (length(s["start"], s["end"]) for s in slots) if n is not None]
        median = statistics.median(lengths) if lengths else None
        for previous, slot in zip([None] + slots, slots, strict=False):
            if previous and previous["end"] and slot["start"] and previous["end"] != slot["start"]:
                fits = [r for r in sevens(slot["start"]) if r == previous["end"]]
                # A floor may close between two days.
                if fits or slot["day"] == previous["day"]:
                    warnings.append(
                        warning(
                            floor,
                            slot,
                            "starts at %s, and the slot before it ends at %s" % (slot["start"], previous["end"]),
                            ["start %s" % r for r in fits],
                        )
                    )
            span = length(slot["start"], slot["end"])
            if median and span and len(lengths) > 2 and span > 2 * median:
                fits = ["start %s" % r for r in sevens(slot["start"]) if length(r, slot["end"]) <= median]
                fits += ["end %s" % r for r in sevens(slot["end"]) if length(slot["start"], r) <= median]
                warnings.append(
                    warning(
                        floor,
                        slot,
                        "runs %d minutes, and the floor's median slot runs %d" % (span, median),
                        fits,
                    )
                )
    return warnings


def warning(floor, slot, problem, readings):
    text = "%s: %r %s" % (floor["name"] or "(no floor)", slot["line"], problem)
    if readings:
        text += "; a 1 read as a 7 would give " + " or ".join(readings)
    return text


def main():
    argparse.ArgumentParser(
        description="Turn the lines of a running order (stdin) into slots per floor (JSON on stdout).",
        usage="scripts/timetable-ocr.sh <image> | scripts/timetable-parse.py",
    ).parse_args()
    json.dump(parse(sys.stdin.read().splitlines()), sys.stdout, ensure_ascii=False, indent=2)
    print()


if __name__ == "__main__":
    main()

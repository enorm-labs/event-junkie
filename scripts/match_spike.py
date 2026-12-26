#!/usr/bin/env python3
"""What `musicbrainz-match.py` and `discogs-match.py` share: control names, head split, artist list, TSV run.

Usage:
    import match_spike    # from a sibling script, after sys.path.insert(0, <scripts/>)

Imported, not run: run alone it prints this help. Standard library only. Each script keeps its own search and rule,
because the two indexes differ there. They share `fold`, as the importer's two matchers share `MusicBrainzMatcher.fold`.
"""

import argparse
import csv
import os
import pathlib
import re
import sys
import unicodedata

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from admin_api import pages  # noqa: E402

# Names the closed defects already settled as not artists. Every one must come back `none`; one that
# does not is a false positive of the rule, and the count of those is the second number #1549 wants.
CONTROL = [
    "Kein Bock auf Nazis",  # 1110
    "DLTLLY",  # 1135
    "Vinyl Reduction",  # 1134
    "Sadtember",  # 1132
    "Sonic Morgue",  # 302
    "Current 93 – Sonic Morgue",  # 302, the head pass should find Current 93
    "Drone Art Show: Harry Potter",  # 306
    "Taschenlampenweihnachtskonzert",  # 306
    "Corrupted Blood Club Show",  # 350
]

HEAD_SEPARATOR = re.compile(r"\s+[-–—]\s+|:\s+")
# MusicBrainz writes typographic dashes and apostrophes, which NFKD leaves alone; a venue writes `-` and `'` (#7419).
# Raise with every change to fold(): the local mirror stores folded names and rebuilds them when this moves.
FOLD_VERSION = 2
PLAIN_PUNCTUATION = str.maketrans(
    dict.fromkeys("\u2010\u2011\u2012\u2013\u2014\u2212", "-") | dict.fromkeys("\u2018\u2019\u02bc", "'")
)


def fold(s):
    """Casefold, strip accents, plain dashes and apostrophes, collapse whitespace, `&` and `and` as one word."""
    n = unicodedata.normalize("NFKD", s.translate(PLAIN_PUNCTUATION))
    n = "".join(c for c in n if not unicodedata.combining(c)).casefold()
    n = re.sub(r"\s+", " ", n).strip(" ")
    # Runs on collapsed, trimmed text, so a name's last word is never a conjunction however it is padded.
    # The lookahead leaves the space after a conjunction for the next one: "a und and b" is "a & & b".
    n = re.sub(r" (?:and|und|&)(?= )", " &", n)
    return n.strip(" .,!")


def head_of(name):
    """The part before the first spaced dash or colon, or empty when the name has no such split."""
    parts = HEAD_SEPARATOR.split(name, maxsplit=1)
    if len(parts) == 2 and parts[0].strip() and parts[1].strip():
        return parts[0].strip()
    return ""


def fetch_artist_names(get, host):
    """Every artist name on the importer at `host`, by name. `get` is the calling script's GET."""
    return [a["name"] for a in pages(get, f"{host}/api/admin/artists?sort=name,asc")]


def done_names(path):
    """The names an earlier run already wrote to `path`, for `--resume`."""
    if not os.path.exists(path):
        return set()
    with open(path, encoding="utf-8", newline="") as handle:
        return {row["name"] for row in csv.DictReader(handle, delimiter="\t")}


def write_rows(path, fields, todo, match, append):
    """Match each name and write its row, flushed one by one, so a killed run loses at most one row."""
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    with open(path, "a" if append else "w", encoding="utf-8", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=fields, delimiter="\t")
        if not append:
            writer.writeheader()
        for index, name in enumerate(todo, 1):
            row = match(name)
            writer.writerow(row)
            handle.flush()
            verdict = row["state"] + (f" (head {row['head_state']})" if row["head"] else "")
            print(f"{index}/{len(todo)}  {name!r} -> {verdict}", file=sys.stderr)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.parse_args()
    parser.print_help()

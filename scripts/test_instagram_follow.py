#!/usr/bin/env python3
"""Asserts what instagram-follow.py queues: the order, the links it leaves out, and what a followed account changes.

Usage:
    python3 scripts/test_instagram_follow.py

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
DAY = datetime.date(2026, 12, 21)


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("instagram_follow", HERE / "instagram-follow.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def link(name):
    return f"https://www.instagram.com/{name}/"


def main():
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    m = load()
    queue = m.ranked(
        [("clubcommission", "the clubs' association")],
        [("venue", "SO36", "so36", link("SO36_Club")), ("venue", "Lido", "lido", None)],
        [("promoter", "Promoter", "promoter", link("p/C0de"))],
        [("artist", "Act", "act", link("so36_club")), ("artist", "Other", "other", link("other.act"))],
    )
    handles = [row["handle"] for row in queue]
    with tempfile.TemporaryDirectory() as folder:
        state = pathlib.Path(folder)
        m.write_tsv(state / "queue.tsv", m.FIELDS, queue)
        m.show_next(2, state, DAY)
        m.mark([], True, state, DAY)
        after_today = [row["handle"] for row in m.due(queue, m.followed_handles(state))]
        m.mark(["@Other.Act", "https://www.instagram.com/other.act/"], False, state, DAY)
        twice = len(m.read_tsv(state / "followed.tsv", ("date", "handle")))
        none_left = m.due(queue, m.followed_handles(state))
    checks = [
        ("the hand list comes first", handles[0] == "clubcommission"),
        ("venues come before acts", handles.index("so36_club") < handles.index("other.act")),
        ("a handle is stored in lower case", "so36_club" in handles),
        ("a venue without a link is left out", "lido" not in [row["slug"] for row in queue]),
        ("a link to a post names no account", "p" not in handles),
        ("a handle seen before comes once", handles.count("so36_club") == 1),
        (
            "the act keeps no place of the venue's handle",
            [r["slug"] for r in queue if r["type"] == "artist"] == ["other"],
        ),
        ("--today marks what next printed", after_today == ["other.act"]),
        ("an @ or a link marks the bare handle, once", twice == 3),
        ("a followed account never comes again", none_left == []),
        ("a typed handle loses its @ and its link", m.bare("@Foo.Bar") == m.bare(link("foo.bar")) == "foo.bar"),
    ]
    failed = [name for name, held in checks if not held]
    for name in failed:
        print(f"FAIL {name}")
    print(f"{len(checks) - len(failed)} of {len(checks)} checks passed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

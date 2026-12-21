#!/usr/bin/env python3
"""Asserts what instagram-links.py lists: an account the API cannot read, never one behind another error.

Usage:
    python3 scripts/test_instagram_links.py

A plain script, not pytest: it counts its checks and exits non-zero on a failed one.
validate-python.yml runs it. Reaches no network and writes nothing.
"""

import argparse
import importlib.util
import json
import pathlib
import sys

HERE = pathlib.Path(__file__).resolve().parent


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("instagram_links", HERE / "instagram-links.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def main():
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    m = load()
    m.AT_ONCE = 2

    def row(name):
        return ("venue", name, name, f"https://www.instagram.com/{name}/", "")

    def run(handles, answers, known=None, limit=None):
        known, asked, saves = dict(known or {}), [], []

        def ask_for(handle):
            asked.append(handle)
            if isinstance(answers[handle], Exception):
                raise answers[handle]
            return answers[handle]

        stopped, _ = m.check(handles, known, ask_for, lambda x: saves.append(dict(x)), limit)
        return known, sorted(asked), saves, stopped

    def stops(status, body):
        try:
            m.verdict(status, body)
        except m.Stopped:
            return True
        return False

    ok, dead = ("alive", 1), ("unreadable", 1)
    full = run(["a", "b"], {"a": ok, "b": dead})
    expired = run(["a", "b", "c"], {"a": ok, "b": m.Stopped("190"), "c": ok})
    busy = run(["a", "b", "c"], {"a": ("alive", 75), "b": ok, "c": ok})
    accounts = m.by_account([row("Live"), row("gone"), row("right"), row("unasked"), row("p/C0de"), row("GONE")])
    listed = m.to_look_at(accounts, {"live": "alive", "gone": "unreadable", "right": "unreadable"}, {"right"})
    group = {"x-business-use-case-usage": json.dumps({"1": [{"call_count": 3, "total_time": 40}]})}
    pages = {
        "venues": [{"name": "V", "slug": "v", "instagramUrl": "x"}, {"name": "W", "slug": "w", "instagramUrl": None}],
        "promoters": [{"name": "P", "slug": "p", "instagramUrl": "y", "websiteUrl": "z"}],
    }
    checks = [
        ("an account with a name is alive", m.verdict(200, {"business_discovery": {"username": "a"}}) == "alive"),
        ("error 110 is unreadable", m.verdict(400, {"error": {"code": 110}}) == "unreadable"),
        ("an expired token stops the run", stops(400, {"error": {"code": 190}})),
        ("a rate limit stops the run", stops(400, {"error": {"code": 4}})),
        ("an empty answer stops the run", stops(200, {})),
        ("every account is asked for", full[1] == ["a", "b"] and full[3] is None),
        ("each batch is saved", full[2] == [{"a": "alive", "b": "unreadable"}]),
        ("a known account is not asked for again", run(["a", "b"], {"b": ok}, {"a": "alive"})[1] == ["b"]),
        ("an error keeps the answers beside it", expired[0] == {"a": "alive"} and expired[2] == [{"a": "alive"}]),
        ("an error stops the next batch and is named", expired[1] == ["a", "b"] and "190" in expired[3]),
        ("the run stops at 75 % of the limit", busy[1] == ["a", "b"] and "75" in busy[3]),
        ("the last account at 75 % is no early stop", run(["a"], {"a": ("alive", 90)})[3] is None),
        ("--limit stops the run", run(["a", "b"], {"a": ok, "b": ok}, limit=1)[1] == ["a"]),
        ("the highest usage counts", m.usage(group | {"x-app-usage": '{"call_count": 12}'}) == 40),
        ("no usage header is no usage", m.usage({}) == 0),
        ("only a row with a link is read", [x[1] for x in m.stored_links(pages.get)] == ["V", "P"]),
        ("the unreadable and the link to a post are listed", [x[1] for x in listed] == ["gone", "GONE", "p/C0de"]),
    ]
    failed = [name for name, held in checks if not held]
    for name in failed:
        print(f"FAIL {name}")
    print(f"{len(checks) - len(failed)} of {len(checks)} checks passed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

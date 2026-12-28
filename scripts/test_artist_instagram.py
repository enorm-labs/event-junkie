#!/usr/bin/env python3
"""Asserts the verdicts artist-instagram.py gives a handle: the folding, a venue handle in a caption, an UNREADABLE.

Usage:
    python3 scripts/test_artist_instagram.py

A plain script, not pytest: it counts its checks and exits non-zero on a failed one.
validate-python.yml runs it. Reaches no network and writes nothing.
"""

import argparse
import importlib.util
import pathlib
import sys

HERE = pathlib.Path(__file__).resolve().parent


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("artist_instagram", HERE / "artist-instagram.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def main():
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    m = load()
    failures, checks = [], 0

    def expect(label, actual, wanted):
        nonlocal checks
        checks += 1
        if actual != wanted:
            failures.append(f"{label}: expected {wanted!r}, got {actual!r}")

    def profile(name, *captions):
        posts = [{"caption": c, "timestamp": f"2026-12-{i + 10:02d}T20:00:00+0000"} for i, c in enumerate(captions)]
        return {"name": name, "media": {"data": posts}}

    events = [
        {
            "title": "MILLIAMPERE w/ GIØ, WILDERÍCH b2b DJ Achim Feuervogel & many more",
            "venue": {"slug": "lokschuppen-berlin", "name": "Lokschuppen Berlin"},
            "artistNames": ["GIØ", "UniKhätu", "DJ Achim Feuervogel"],
        },
        {"title": "BCCO x 240KMH", "venue": {"slug": "muenze", "name": "MUENZE"}, "artistNames": ["UniKhätu"]},
    ]
    terms = m.context("UniKhätu", events, {"muenze": "muenze_berlin"})

    expect("accents fold", m.fold("UniKhätu"), m.fold("UniKhatu"))
    expect("Ø folds to o", m.fold("GIØ"), "gio")
    expect("case folds", m.holds("see you at LOKSCHUPPEN berlin", "Lokschuppen Berlin"), True)
    expect("an umlaut spelt out", m.holds("tonight at Münze", "MUENZE"), True)
    expect("whole words only", m.holds("giorgio played", "GIØ"), False)
    expect("a long name run together", m.holds("djachimfeuervogel", "DJ Achim Feuervogel"), True)
    expect("a short name run together does not count", m.holds("liability", "Lia"), False)
    expect("a short name as a word counts", m.holds("lia brln", "Lia"), True)
    expect("the act's own name is no term", ("act", "UniKhätu") in terms, False)
    expect("a title's parts are terms", ("title", "240KMH") in terms, True)
    expect("a filler part is no term", ("title", "many more") in terms, False)
    expect("a venue handle is a term", ("venue", "muenze_berlin") in terms, True)

    confirmed = m.judge("UniKhätu", terms, "unikhatu", profile("UniKhatu", "nothing here", "@muenze_berlin was wild"))
    expect("a venue handle in a caption confirms", confirmed["verdict"], m.CONFIRMED)
    expect("the matching caption's date", [x[0] for x in confirmed["matches"]], ["2026-12-11"])
    expect("the handle and the name both hold it", confirmed["named"], ["name", "handle"])

    other_handle = m.judge("UniKhätu", terms, "kkkkkkkhatu_____", profile("UNIKHÄTU", "b2b with gio tonight"))
    expect("the name in the profile name alone", other_handle["named"], ["name"])
    expect("a co-billed act in a caption confirms", other_handle["verdict"], m.CONFIRMED)

    expect("a name match only", m.judge("UniKhätu", terms, "unikhatu", profile("x", "hello"))["verdict"], m.LIKELY)
    expect("a venue only", m.judge("UniKhätu", terms, "zz", profile("x", "MUENZE friday"))["verdict"], m.LIKELY)
    expect("neither", m.judge("UniKhätu", terms, "zz", profile("x", "hello"))["verdict"], m.NO_MATCH)
    expect("no captions", m.judge("UniKhätu", terms, "zz", {"name": "x"})["verdict"], m.NO_MATCH)
    unreadable = m.judge("UniKhätu", terms, "unikhatu", "unreadable")
    expect("an unreadable answer", unreadable["verdict"], m.UNREADABLE)
    expect("an unreadable block says why", "personal account" in "\n".join(m.block(unreadable)), True)

    expect("API error 110 is unreadable", m.links.verdict(400, {"error": {"code": 110}}), "unreadable")

    def asker(answers):
        def ask_for(handle):
            if isinstance(answers[handle], Exception):
                raise answers[handle]
            return answers[handle]

        return ask_for

    good, none = (profile("UniKhatu", "MUENZE"), 10), ("unreadable", 10)
    results, stopped = m.check("UniKhätu", terms, ["a", "unikhatu"], asker({"a": none, "unikhatu": good}))
    expect("a CONFIRMED handle exits 0", m.exit_code(results, stopped), 0)
    results, stopped = m.check("UniKhätu", terms, ["a"], asker({"a": none}))
    expect("no CONFIRMED handle exits 1", m.exit_code(results, stopped), 1)
    results, stopped = m.check(
        "UniKhätu", terms, ["a", "b"], asker({"a": none, "b": m.links.Stopped("Graph error 190")})
    )
    expect("another error stops the run", (len(results), m.exit_code(results, stopped)), (1, 2))
    results, stopped = m.check("UniKhätu", terms, ["unikhatu", "b"], asker({"unikhatu": (good[0], 80), "b": none}))
    expect("the rate-limit stop exits 2, even after a CONFIRMED", (len(results), m.exit_code(results, stopped)), (1, 2))
    results, stopped = m.check("UniKhätu", terms, ["unikhatu"], asker({"unikhatu": (good[0], 80)}))
    expect("a high usage after the last handle is no stop", stopped, None)

    for failure in failures:
        print(f"FAIL {failure}")
    print(f"{checks - len(failures)}/{checks} checks passed")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())

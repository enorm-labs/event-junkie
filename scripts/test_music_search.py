#!/usr/bin/env python3
"""Asserts which Jamendo tracks music-search.py lets through, the credit line it writes, and that the key stays masked.

Usage:
    python3 scripts/test_music_search.py

A plain script, not pytest: it exits non-zero on the first failed check. validate-python.yml runs it. It reads
music-search-fixture.json, a saved API answer with the key masked, and calls no API.
"""

import argparse
import copy
import importlib.util
import json
import pathlib
import sys

HERE = pathlib.Path(__file__).resolve().parent


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("music_search", HERE / "music-search.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def check(condition, message):
    if not condition:
        sys.exit(f"FAIL {message}")


def main():
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    ms = load()
    tracks = {
        t["id"]: t for t in json.loads((HERE / "music-search-fixture.json").read_text(encoding="utf-8"))["results"]
    }

    passed = {i for i, t in tracks.items() if ms.usable(t)}
    check(passed == {"1904515"}, f"only the CC BY track passes, got {sorted(passed)}")

    for url, name in [
        ("http://creativecommons.org/licenses/by/3.0/", "CC BY 3.0"),
        ("https://creativecommons.org/licenses/by/4.0", "CC BY 4.0"),
        ("http://creativecommons.org/licenses/by/2.5/br/", "CC BY 2.5"),
        ("http://creativecommons.org/publicdomain/zero/1.0/", "CC0"),
        ("http://creativecommons.org/licenses/by-nc/3.0/", None),
        ("http://creativecommons.org/licenses/by-sa/3.0/", None),
        ("http://creativecommons.org/licenses/by-nd/3.0/", None),
        ("http://creativecommons.org/licenses/by-nc-nd/2.0/de/", None),
        ("http://creativecommons.org/licenses/by/3.0/extra", None),
        ("", None),
        (None, None),
    ]:
        check(ms.licence_name(url) == name, f"{url!r} names {ms.licence_name(url)!r}, not {name!r}")

    no_download = copy.deepcopy(tracks["1904515"])
    no_download["audiodownload_allowed"] = False
    check(not ms.usable(no_download), "a CC BY track whose artist forbids the download is refused")
    no_download["audiodownload_allowed"], no_download["audiodownload"] = True, ""
    check(not ms.usable(no_download), "a CC BY track with no download URL is refused")

    line = ms.credit(tracks["1904515"])
    check(
        line == "Track: Sevennotes - Downtempo Chill (CC BY 3.0) via Jamendo: jamendo.com/track/1904515",
        f"the credit names artist, title, licence, Jamendo and the track page: {line}",
    )

    check(ms.duration(110) == "1:50" and ms.duration(65) == "1:05", "durations print as m:ss")

    key = "abc12345"
    masked = ms.mask(f"https://api.jamendo.com/v3.0/tracks/?client_id={key}&limit=3 and {key}", key)
    check(key not in masked and masked.count("MASKED") == 2, f"the key is masked in a URL and in free text: {masked}")
    check(
        "MASKED" in (HERE / "music-search-fixture.json").read_text(encoding="utf-8"), "the fixture's own key is masked"
    )

    shown = ms.describe(tracks["1904515"])
    check(
        "https://www.jamendo.com/track/1904515" in shown and "CC BY 3.0" in shown,
        "a listed track shows its page and licence",
    )
    print("music-search: all checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())

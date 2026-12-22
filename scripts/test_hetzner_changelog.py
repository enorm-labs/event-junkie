#!/usr/bin/env python3
"""Asserts which Hetzner changelog entries hetzner-changelog.py keeps, and that a feed it cannot read is exit 2
rather than nothing new (#7213).

Usage:
    python3 scripts/test_hetzner_changelog.py

A plain script, not pytest: it counts its checks and exits non-zero on a failed run.
validate-python.yml runs it. Reaches no network; hetzner-changelog-fixture.rss is the newest 60 items of the
feed of 2026-12-22.
"""

import argparse
import contextlib
import datetime
import importlib.util
import io
import json
import pathlib
import sys
import tempfile
import urllib.error

HERE = pathlib.Path(__file__).resolve().parent
FIXTURE = HERE / "hetzner-changelog-fixture.rss"


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("hetzner_changelog", HERE / "hetzner-changelog.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def main():
    argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter).parse_args()
    hc = load()
    feed = FIXTURE.read_text(encoding="utf-8")
    entries = hc.parse_feed(feed)
    failures = []
    checks = 0

    def expect(name, actual, expected):
        nonlocal checks
        checks += 1
        if actual != expected:
            failures.append(f"{name}: expected {expected!r}, got {actual!r}")

    def kept(since="2025-12-01"):
        return {entry["title"] for entry in hc.select(entries, datetime.date.fromisoformat(since))}

    def run(content, *args):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory) / "feed.rss"
            path.write_text(content, encoding="utf-8")
            out = io.StringIO()
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(io.StringIO()):
                code = hc.main(["--feed", str(path), *args])
            return code, out.getvalue()

    year = kept()
    for title in (
        'Field "deprecated" was removed',
        "Network subnet type server is deprecated",
        "Link headers are deprecated",
        "Data Center endpoints return HTTP 410 Gone",
        "Omitted DNS pointers not allowed on change",
        "Remove Datacenters properties for Primary IPs and Servers",
        "Volume endpoints allow generalised resource targets",
    ):
        expect(f"keeps {title!r}", title in year, True)
    for title in (
        "Fedora 45 is now available",
        "Debian 11 image is unavailable for new servers",
        "Fedora 43 image is deprecated",
        "New Hetzner Inference API",
        "Load Balancer health checks now report why a target is unhealthy",
        "Load Balancers no longer support SHA-1 TLS signature algorithms",
    ):
        expect(f"drops {title!r}", title in year, False)
    ubuntu = "Private Networks auto-configuration is available via cloud-init"
    expect("an Ubuntu image entry counts", ubuntu in year, True)
    expect("the whole year", len(year), 27)
    expect("the window starts on its day", kept("2026-11-02"), {'Field "deprecated" was removed'})
    expect("nothing after the last one", kept("2026-11-03"), set())

    first = entries[0]
    anchor = "https://docs.hetzner.cloud/changelog#2026-12-01-inference-api"
    expect("the guid is the dated anchor", first["guid"], anchor)
    expect("the date", first["date"], "2026-12-01")
    expect("the categories", first["categories"], ["API", "Inference"])
    expect("the text is plain", "<" in first["text"], False)

    code, out = run(feed, "--since", "2026-10-01", "--json")
    report = json.loads(out)
    expect("exit 0 with entries", code, 0)
    expect("the JSON names the window", report["since"], "2026-10-01")
    expect("the JSON entries", len(report["entries"]), 5)
    expect("exit 0 with none", run(feed, "--since", "2027-01-01")[0], 0)
    expect("exit 2 on an empty file", run("")[0], 2)
    expect("exit 2 on HTML", run("<!DOCTYPE html><html><body>maintenance</body></html>")[0], 2)
    one_item = feed[: feed.index("<item>", feed.index("<item>") + 1)] + "</channel></rss>"
    expect("exit 2 on a short feed", run(one_item)[0], 2)
    undated = feed.replace("<pubDate>", "<published>").replace("</pubDate>", "</published>")
    expect("exit 2 on an item without a date", run(undated)[0], 2)

    def refuse(url):
        raise urllib.error.URLError("no route")

    with contextlib.redirect_stderr(io.StringIO()):
        expect("exit 2 on a missing file", hc.main(["--feed", "/nonexistent"]), 2)
        hc.fetch = refuse
        expect("exit 2 when the feed cannot be fetched", hc.main([]), 2)

    for failure in failures:
        print(f"FAIL {failure}", file=sys.stderr)
    print(f"{checks - len(failures)}/{checks} checks passed")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())

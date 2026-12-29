#!/usr/bin/env python3
"""Asserts what shadowed-helpers.py reports: a venue declaration with a shared name, kind and receiver, and no other.

Usage:
    python3 scripts/test_shadowed_helpers.py

A plain script, not pytest: it counts its checks and exits non-zero on the first failure.
validate-python.yml runs it. Reaches no network.
"""

import argparse
import contextlib
import importlib.util
import io
import pathlib
import sys
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("shadowed_helpers", HERE / "shadowed-helpers.py")
sh = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sh)

SHARED = '''package de.norm.events.scraper

val WHITESPACE = Regex("""\\s+""")

internal val SENTENCE_BREAK = Regex("""(?<=[.!?])\\s+|\\n""")

private val PRIVATE_HELPER = Regex("x")

fun Element.textAt(cssQuery: String): String? = selectFirst(cssQuery)?.text()

fun descriptionText(element: Element): String? = null

fun parseClock(
    clock: String?,
): LocalTime? = null
'''

VENUE = '''package de.norm.events.scraper.atrane

class ATraneScraper {
    private fun Element.textAt(selector: String): String? = null

    private fun Document.textAt(selector: String): String? = null

    fun read(element: Element) {
        val descriptionText = element.text()
    }

    private companion object {
        val WHITESPACE = Regex("""[\\s\\u00A0]+""")
        private val PRIVATE_HELPER = Regex("y")
        fun parseClock(text: String): LocalTime? = null
    }
}

private val SENTENCE_BREAK = Regex("""\\n""")
'''

checks = 0


def check(condition, message):
    global checks
    if not condition:
        print(f"FAIL: {message}", file=sys.stderr)
        sys.exit(1)
    checks += 1


def tree(root, venue):
    scraper = root / sh.SCRAPER
    (scraper / "atrane").mkdir(parents=True)
    (scraper / "TextExtensions.kt").write_text(SHARED, encoding="utf-8")
    (scraper / "atrane" / "ATraneScraper.kt").write_text(venue, encoding="utf-8")
    return scraper


def run(root):
    out, err = io.StringIO(), io.StringIO()
    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
        code = sh.main(["check", "--root", str(root)])
    return code, out.getvalue().splitlines()


def main():
    argparse.ArgumentParser(description=__doc__.split("\n", 1)[0]).parse_args()

    with tempfile.TemporaryDirectory() as tmp:
        scraper = tree(pathlib.Path(tmp), VENUE)
        found = sh.findings(scraper)
        names = [line.split("  ")[1] for line in found]

        check("val WHITESPACE" in names, "a companion val with a shared name is reported")
        check("val SENTENCE_BREAK" in names, "an internal shared name counts, and a file-level venue val is reported")
        check("fun Element.textAt" in names, "a function with the shared receiver is reported")
        check("fun Document.textAt" not in names, "an overload on another receiver is not reported")
        check("fun parseClock" in names, "a function with the shared name and no receiver is reported")
        check(not any("descriptionText" in n for n in names), "a property never matches a shared function")
        check(not any("PRIVATE_HELPER" in n for n in names), "a private shared declaration is not a shared name")
        check(len(found) == 4, f"exactly four findings, got {len(found)}: {found}")
        check(found[0].startswith("atrane/ATraneScraper.kt:"), "a finding names the venue file relative to scraper/")
        check(
            any(line.startswith("atrane/ATraneScraper.kt:13  val WHITESPACE") for line in found),
            "a finding carries the declaration's line number",
        )
        check("(shared in TextExtensions.kt)" in found[0], "a finding names the shared file")

        code, lines = run(pathlib.Path(tmp))
        check(code == 1 and len(lines) == 4, "check exits 1 and prints one line per finding")

    with tempfile.TemporaryDirectory() as tmp:
        tree(pathlib.Path(tmp), "package de.norm.events.scraper.atrane\n\nprivate val OWN_NAME = 1\n")
        code, lines = run(pathlib.Path(tmp))
        check(code == 0 and lines == [], "check exits 0 and prints nothing on a tree with no finding")

    print(f"shadowed-helpers: {checks} checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())

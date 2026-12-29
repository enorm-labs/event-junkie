#!/usr/bin/env python3
"""Report a venue scraper declaration that hides a shared helper of the scraper package.

A venue file that declares a shared name, such as `WHITESPACE` or `parseClock`, uses its own declaration and not the
shared one, and nothing warns. A rewrite that trusts the name then changes what the venue parses (#7614, #7626).

The shared names are the declarations at column 0 of `scraper/*.kt` that are not private. A finding is a `val`, `var`
or `fun` in `scraper/<venue>/` with the same kind, name and receiver. This reads declaration lines with a regex, not
a Kotlin parser: a shape it misses goes unreported, which is no worse than having no check.
"""

import argparse
import pathlib
import re
import sys

SCRAPER = pathlib.Path("events-importer/src/main/kotlin/de/norm/events/scraper")

DECLARATION = re.compile(
    r"^(?P<indent>[ \t]*)"
    r"(?P<modifiers>(?:(?:private|internal|public|protected|override|inline|const|operator|infix|tailrec|suspend)\s+)*)"
    r"(?P<kind>val|var|fun)\s+(?:<[^>]*>\s*)?(?:(?P<receiver>[\w.<>?, *]+?)\.)?(?P<name>[A-Za-z_]\w*)\s*[(:=]",
    re.MULTILINE,
)


def declarations(text):
    """Yields (match, kind, receiver) for each declaration line; a `var` counts as a property, like a `val`."""
    for match in DECLARATION.finditer(text):
        kind = "fun" if match["kind"] == "fun" else "val"
        yield match, kind, (match["receiver"] or "").replace(" ", "")


def shared_names(scraper):
    names = {}
    for path in sorted(scraper.glob("*.kt")):
        for match, kind, receiver in declarations(path.read_text(encoding="utf-8")):
            if match["indent"] == "" and "private" not in match["modifiers"]:
                names.setdefault((kind, match["name"], receiver), path.name)
    return names


def findings(scraper):
    shared = shared_names(scraper)
    found = []
    for path in sorted(scraper.glob("*/**/*.kt")):
        text = path.read_text(encoding="utf-8")
        for match, kind, receiver in declarations(text):
            home = shared.get((kind, match["name"], receiver))
            if home:
                line = text.count("\n", 0, match.start()) + 1
                name = f"{receiver}.{match['name']}" if receiver else match["name"]
                found.append(f"{path.relative_to(scraper)}:{line}  {kind} {name}  (shared in {home})")
    return found


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = parser.add_subparsers(dest="command", required=True)
    check = sub.add_parser("check", help="exit 1 when a venue declaration hides a shared scraper name")
    check.add_argument("--root", type=pathlib.Path, default=pathlib.Path(__file__).resolve().parent.parent)
    args = parser.parse_args(argv)

    found = findings(args.root / SCRAPER)
    for line in found:
        print(line)
    if found:
        print(
            f"{len(found)} venue declaration(s) hide a shared scraper name."
            " Delete one whose body equals the shared one, and rename any other with the venue's name"
            " (parseClashTime, ESCHSCHLORAQUE_DOORS_LABELS).",
            file=sys.stderr,
        )
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())

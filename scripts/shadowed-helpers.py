#!/usr/bin/env python3
"""Report a venue scraper declaration that hides a shared helper of the scraper package.

A venue file that declares a shared name, such as `WHITESPACE` or `parseClock`, uses its own declaration and not the
shared one, and nothing warns. A rewrite that trusts the name then changes what the venue parses (#7614, #7626).

The shared names are the declarations at column 0 of `scraper/*.kt` that are not private. A finding is a `val`, `var`
or `fun` in `scraper/<venue>/` with the same kind, name and receiver. This reads declaration lines with a regex, not
a Kotlin parser: a shape it misses goes unreported, which is no worse than having no check.

A venue formatter that copies a shared one is a finding too: a `DateTimeFormatter.ofPattern("<pattern>")` in
`scraper/<venue>/` with no further argument and no chained call, whose pattern a shared top-level `val` built the same
way has. Each copy has a name of its own, so the name check cannot see it (#7668). A copy with a locale, a resolver
style or a builder parses differently, and is not reported.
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

SHARED_FORMATTER = re.compile(
    r"^(?:(?:internal|public)\s+)?val\s+(?P<name>[A-Za-z_]\w*)(?:\s*:\s*DateTimeFormatter)?\s*=\s*"
    r'DateTimeFormatter\.ofPattern\(\s*"(?P<pattern>[^"\\]*)"\s*\)[ \t]*$',
    re.MULTILINE,
)

FORMATTER = re.compile(r'DateTimeFormatter\.ofPattern\(\s*"(?P<pattern>[^"\\]*)"\s*\)(?!\s*\.)')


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


def shared_formatters(scraper):
    """Maps a pattern to the shared formatter (name, file) that builds it with no further argument."""
    formatters = {}
    for path in sorted(scraper.glob("*.kt")):
        for match in SHARED_FORMATTER.finditer(path.read_text(encoding="utf-8")):
            formatters.setdefault(match["pattern"], (match["name"], path.name))
    return formatters


def findings(scraper):
    shared = shared_names(scraper)
    formatters = shared_formatters(scraper)
    found = []
    for path in sorted(scraper.glob("*/**/*.kt")):
        text = path.read_text(encoding="utf-8")
        for match, kind, receiver in declarations(text):
            home = shared.get((kind, match["name"], receiver))
            if home:
                line = text.count("\n", 0, match.start()) + 1
                name = f"{receiver}.{match['name']}" if receiver else match["name"]
                found.append((path, line, f"{kind} {name}  (shared in {home})"))
        for match in FORMATTER.finditer(text):
            if match["pattern"] in formatters:
                line = text.count("\n", 0, match.start()) + 1
                name, home = formatters[match["pattern"]]
                found.append((path, line, f'formatter "{match["pattern"]}"  (shared as {name} in {home})'))
    return [f"{path.relative_to(scraper)}:{line}  {what}" for path, line, what in sorted(found)]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = parser.add_subparsers(dest="command", required=True)
    check = sub.add_parser("check", help="exit 1 when a venue declaration hides or copies a shared scraper helper")
    check.add_argument("--root", type=pathlib.Path, default=pathlib.Path(__file__).resolve().parent.parent)
    args = parser.parse_args(argv)

    found = findings(args.root / SCRAPER)
    for line in found:
        print(line)
    if found:
        print(
            f"{len(found)} venue declaration(s) hide or copy a shared scraper helper."
            " Delete one whose body equals the shared one, and rename any other with the venue's name"
            " (parseClashTime, ESCHSCHLORAQUE_DOORS_LABELS). Replace a copied formatter with the shared one it names.",
            file=sys.stderr,
        )
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())

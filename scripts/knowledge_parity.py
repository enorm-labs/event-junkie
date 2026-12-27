#!/usr/bin/env python3
"""The knowledge notes under docs/knowledge/, against the code and the skills they name.

A note writes a query instead of copying our data, so a renamed filter, event type or genre family
leaves the query wrong with nothing failing. The README's table names the skills that read each note,
and a skill that stops reading the notes leaves the table wrong. This checks both, and the format
the README asks for: every section of a note ends with a `Checked:` date.

Reaches no network and writes nothing. `scripts/knowledge-parity.sh` is the entry point.
"""

import argparse
import datetime
import math
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
NOTES = ROOT / "docs/knowledge"
EVENT_ENUMS = ROOT / "events-core/src/main/kotlin/de/norm/events/event/EventEnums.kt"
GENRE_FAMILY = ROOT / "events-core/src/main/kotlin/de/norm/events/genretag/GenreFamily.kt"
SCHEMAS = (ROOT / "events-frontend/src/api/schema.d.ts", ROOT / "events-admin/src/api/schema.d.ts")
SKILLS = ROOT / ".agents/skills"

API_REF = re.compile(r"/api/[A-Za-z0-9/_{}.-]*(?:\?[^\s`)\]]*)?")
CHECKED = re.compile(r"^Checked: (\d{4}-\d{2}-\d{2})\s*$")
MAX_AGE_DAYS = 180  # docs/knowledge/README.md § The short version
# The re-check starts early and takes a share a day, so sections dated on one day do not fall due together (#7443).
RECHECK_AFTER_DAYS = 150
MIN_SHARE = 5
FENCE = re.compile(r"^\s*(```|~~~)")
SKILL_REF = re.compile(r"`/([a-z][a-z0-9-]*)")
PLACEHOLDER = re.compile(r"[<…]")


def event_types(text: str) -> set[str]:
    body = re.search(r"enum class EventType \{(.*?);", text, re.S)
    return set(re.findall(r"\b([A-Z][A-Z_]*)\b", body.group(1))) if body else set()


def genre_families(text: str) -> set[str]:
    return set(re.findall(r'^\s*[A-Z][A-Z_]*\("([a-z-]+)"\)', text, re.M))


def schema_operations(text: str) -> dict[str, set[str] | None]:
    """Each GET path of a generated openapi-typescript file, to its query parameter names (None: takes none)."""
    paths: dict[str, str] = {}
    current = None
    for line in text.split("\n"):
        start = re.match(r'^ {4}"(/[^"]*)": \{$', line)
        if start:
            current = start.group(1)
            continue
        get = re.match(r'^ {8}get: operations\["([^"]+)"\];$', line)
        if current and get:
            paths[current] = get.group(1)
    queries: dict[str, set[str] | None] = {}
    operations = text.split("export interface operations {", 1)[-1]
    for name in set(paths.values()):
        block = re.search(r"^ {4}" + re.escape(name) + r": \{\n(.*?)^ {4}\};$", operations, re.M | re.S)
        if not block:
            continue
        query = re.search(r"^ {12}query\?: \{\n(.*?)^ {12}\};$", block.group(1), re.M | re.S)
        queries[name] = set(re.findall(r"^ {16}([A-Za-z_][A-Za-z0-9_]*)\??:", query.group(1), re.M)) if query else None
    return {path: queries.get(op) for path, op in paths.items()}


def match_path(ref: str, operations: dict[str, set[str] | None]) -> str | None:
    for path in operations:
        pattern = "^" + re.sub(r"\\\{[^}]+\\\}", "[^/]+", re.escape(path)) + "$"
        if re.match(pattern, ref):
            return path
    return None


def unfenced(text: str) -> list[str]:
    lines, fenced = [], False
    for line in text.split("\n"):
        if FENCE.match(line):
            fenced = not fenced
            continue
        lines.append("" if fenced else line)
    return lines


def check_query(where: str, ref: str, operations: dict, types: set[str], families: set[str]) -> list[str]:
    path, _, query = ref.partition("?")
    path = path.rstrip("/") or path
    found = match_path(path, operations)
    if found is None:
        return [f"{where}: {path} is not a GET path of the API"]
    errors = []
    allowed = operations[found]
    for pair in filter(None, query.split("&")):
        name, _, value = pair.partition("=")
        if PLACEHOLDER.search(name):
            continue
        if allowed is None or name not in allowed:
            errors.append(f"{where}: {found} takes no query parameter `{name}`")
        elif PLACEHOLDER.search(value) or not value:
            continue
        elif name == "eventType" and value not in types:
            errors.append(f"{where}: eventType={value} is not an EventType")
        elif name == "family" and value not in families:
            errors.append(f"{where}: family={value} is not a GenreFamily slug")
    return errors


def check_note(rel: str, text: str, operations: dict, types: set[str], families: set[str]) -> list[str]:
    errors = []
    name = pathlib.PurePath(rel).name
    if name.startswith("type-"):
        wanted = name.removeprefix("type-").removesuffix(".md").upper()
        if wanted not in types:
            errors.append(f"{rel}: {wanted} is not an EventType; the file name follows the enum")
    for number, line in enumerate(text.split("\n"), 1):
        for ref in API_REF.findall(line):
            errors += check_query(f"{rel}:{number}", ref, operations, types, families)
    # A section of facts ends with its sources and a date. A section of rules or links has neither.
    section, needs_date, has_date = None, False, False
    for line in unfenced(text) + ["## "]:
        if line.startswith("## "):
            if section and needs_date and not has_date:
                errors.append(f"{rel}: section `{section}` has a `Sources:` line but no `Checked: YYYY-MM-DD` line")
            section, needs_date, has_date = line[3:].strip(), False, False
        elif CHECKED.match(line):
            has_date = True
        elif line.startswith("Sources:"):
            needs_date = True
    return errors


def check_readme(readme: pathlib.Path, notes: list[pathlib.Path]) -> list[str]:
    rel = readme.relative_to(ROOT)
    listed: dict[str, str] = {}
    for line in readme.read_text(encoding="utf-8").split("\n"):
        row = re.match(r"^\| \[([a-z0-9-]+\.md)\]\(\1\) +\|[^|]*\|([^|]*)\|$", line)
        if row:
            listed[row.group(1)] = row.group(2)
    names = {note.name for note in notes}
    errors = [f"{rel}: {name} has no row in the table of notes" for name in sorted(names - listed.keys())]
    errors += [f"{rel}: the table lists {name}, which does not exist" for name in sorted(listed.keys() - names)]
    for name, readers in sorted(listed.items()):
        for skill in SKILL_REF.findall(readers):
            skill_file = SKILLS / skill / "SKILL.md"
            if not skill_file.is_file():
                errors.append(f"{rel}: {name} is read by /{skill}, which is not a skill")
            elif "docs/knowledge" not in skill_file.read_text(encoding="utf-8"):
                skill_rel = skill_file.relative_to(ROOT)
                errors.append(f"{rel}: {name} is read by /{skill}, but {skill_rel} never names docs/knowledge")
    return errors


def dated_sections(rel: str, text: str) -> list[tuple[datetime.date, str]]:
    """Each section of a note that carries a `Checked:` date, with that date."""
    found, section = [], None
    for line in unfenced(text):
        if line.startswith("## "):
            section = line[3:].strip()
        date = CHECKED.match(line)
        if date:
            found.append((datetime.date.fromisoformat(date.group(1)), f"{rel} § {section}"))
    return found


def todays_share(sections: list[tuple[datetime.date, str]], today: datetime.date) -> tuple[int, list[str]]:
    """The due count, and the oldest due sections to check today: enough to clear them all before MAX_AGE_DAYS."""
    due = sorted(s for s in sections if (today - s[0]).days >= RECHECK_AFTER_DAYS)
    if not due:
        return 0, []
    days_left = max(1, MAX_AGE_DAYS - (today - due[0][0]).days)
    share = max(MIN_SHARE, math.ceil(len(due) / days_left))
    lines = []
    for date, label in due[:share]:
        late = " (overdue)" if (today - date).days > MAX_AGE_DAYS else ""
        lines.append(f"{label}: checked {date.isoformat()}{late}")
    return len(due), lines


def due(today: datetime.date) -> int:
    sections = []
    for note in sorted(p for p in NOTES.glob("*.md") if p.name != "README.md"):
        sections += dated_sections(str(note.relative_to(ROOT)), note.read_text(encoding="utf-8"))
    count, lines = todays_share(sections, today)
    if not count:
        print(f"knowledge notes: not due, no section checked {RECHECK_AFTER_DAYS} or more days ago")
        return 0
    print(
        f"knowledge notes: DUE, {count} sections checked {RECHECK_AFTER_DAYS}+ days ago; check these {len(lines)} today"
    )
    print("\n".join(lines))
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument("command", nargs="?", choices=["check", "due"], default="check")
    today = datetime.date.today()
    parser.add_argument("--today", type=datetime.date.fromisoformat, default=today, help=argparse.SUPPRESS)
    args = parser.parse_args()
    if args.command == "due":
        return due(args.today)
    for required in (NOTES / "README.md", EVENT_ENUMS, GENRE_FAMILY, SCHEMAS[0]):
        if not required.is_file():
            print(f"knowledge-parity: {required.relative_to(ROOT)} is missing; the check cannot run", file=sys.stderr)
            return 1
    types = event_types(EVENT_ENUMS.read_text(encoding="utf-8"))
    families = genre_families(GENRE_FAMILY.read_text(encoding="utf-8"))
    operations: dict[str, set[str] | None] = {}
    for schema in SCHEMAS:
        if schema.is_file():
            operations.update(schema_operations(schema.read_text(encoding="utf-8")))
    if not types or not families or not operations:
        print("knowledge-parity: an enum or a schema read as empty; the check no longer fits it", file=sys.stderr)
        return 1
    notes = sorted(p for p in NOTES.glob("*.md") if p.name != "README.md")
    errors = check_readme(NOTES / "README.md", notes)
    for note in notes:
        errors += check_note(str(note.relative_to(ROOT)), note.read_text(encoding="utf-8"), operations, types, families)
    if errors:
        print("\n".join(errors), file=sys.stderr)
        print("\nFix the note, or the table in docs/knowledge/README.md, by that README's rules.", file=sys.stderr)
        return 1
    print(f"Every knowledge note agrees with the API, the enums and the skills that read it ({len(notes)} notes).")
    return 0


if __name__ == "__main__":
    sys.exit(main())

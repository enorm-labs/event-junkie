#!/usr/bin/env python3
"""List the @Suppress annotations in the Kotlin sources that nothing fires on (#6350).

Neither detekt nor the Kotlin compiler reports a suppression with nothing behind it. This strips every
`@Suppress(...)` and `@file:Suppress(...)` from the `*.kt` files under `events-*/src` and
`detekt-rules/src`, runs detekt and the compiler on the stripped copy, and matches what fires back to
each annotation, per file, rule name and annotated declaration.

    python3 scripts/stale-suppressions.py > stale.tsv     # path<TAB>line<TAB>rule, one per stale name
    python3 scripts/stale-suppressions.py --keep          # leave the stripped copy for a by-hand check

It works in a throwaway `git worktree add --detach` of HEAD and removes it on exit, also on failure, so
the caller's checkout and build directories are never touched. It refuses a checkout with uncommitted
changes to tracked files, because the copy would not carry them. One Gradle call, about ten minutes.

A name is matched against detekt by rule id, `detekt:`/rule-set forms and the aliases in DETEKT_ALIASES
(`UNUSED_PARAMETER` is an alias of `UnusedParameter`, `unused` of the `UnusedPrivate*` rules), and against
the compiler through COMPILER_WARNINGS. A compiler-style name that table does not map is reported as
UNKNOWN on stderr, never as stale: the #6346 `ResponseCache.kt` trap. `@Suppress` text inside a string
literal or a comment is not an annotation and is left alone.

Exit 0 when the measurement ran, stale or not: this is a tool, not a gate. Exit 2 when it could not
measure: uncommitted changes, a failed worktree, or a module with no detekt report.
"""

import argparse
import json
import os
import pathlib
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import urllib.parse

ROOT = pathlib.Path(__file__).resolve().parent.parent
SOURCE_GLOBS = ("events-*/src/**/*.kt", "detekt-rules/src/**/*.kt")
GRADLE_TASKS = (
    "detekt",
    "detektMain",
    "detektTest",
    "compileKotlin",
    "compileTestKotlin",
    "compileTestFixturesKotlin",
)
DETEKT_REPORTS = ("detekt.sarif", "main.sarif", "test.sarif")

# From detekt 2.0.0-alpha.7's default-detekt-config.yml, the `aliases:` of each rule. Re-read it on a detekt bump.
DETEKT_ALIASES = {
    "SuspendFunWithCoroutineScopeReceiver": ("SuspendFunctionOnCoroutineScope",),
    "ClassNaming": ("ClassName",),
    "EnumNaming": ("EnumEntryName",),
    "FunctionNameMaxLength": ("FunctionMaxNameLength",),
    "FunctionNameMinLength": ("FunctionMinNameLength",),
    "FunctionNaming": ("FunctionName",),
    "InvalidPackageDeclaration": ("PackageDirectoryMismatch",),
    "ObjectPropertyNaming": ("ObjectPropertyName",),
    "PackageNaming": ("PackageName",),
    "VariableNaming": ("PropertyName",),
    "Deprecation": ("DEPRECATION",),
    "UnsafeCast": ("UNCHECKED_CAST",),
    "DoubleMutabilityForCollection": ("DoubleMutability",),
    "UnusedParameter": ("UNUSED_PARAMETER", "unused"),
    "UnusedPrivateClass": ("unused",),
    "UnusedPrivateFunction": ("unused",),
    "UnusedPrivateProperty": ("unused",),
    "UnusedVariable": ("UNUSED_VARIABLE", "unused"),
    "VarCouldBeVal": ("CanBeVal",),
}

# The compiler's warning text, to the name that suppresses it. A name missing here is UNKNOWN, never stale.
COMPILER_WARNINGS = (
    (re.compile(r"^Unchecked cast"), "UNCHECKED_CAST"),
    (re.compile(r"^Parameter '.*' is never used"), "UNUSED_PARAMETER"),
    (re.compile(r"^Variable '.*' is never used"), "UNUSED_VARIABLE"),
    (re.compile(r"^(The )?[Aa]ssigned value is never read|^The value .* is never used"), "UNUSED_VALUE"),
    (re.compile(r"is deprecated\b"), "DEPRECATION"),
    (re.compile(r"^No cast needed"), "USELESS_CAST"),
    (re.compile(r"^Unnecessary safe call"), "UNNECESSARY_SAFE_CALL"),
    (re.compile(r"^Unnecessary non-null assertion"), "UNNECESSARY_NOT_NULL_ASSERTION"),
    (re.compile(r"^Elvis operator \(\?:\) always returns the left operand"), "USELESS_ELVIS"),
    (re.compile(r"^Name shadowed"), "NAME_SHADOWING"),
    (re.compile(r"^This declaration needs opt-in"), "OPT_IN_USAGE"),
)
COMPILER_NAMES = {name for _, name in COMPILER_WARNINGS}
COMPILER_SHAPE = re.compile(r"^[A-Z][A-Z0-9]*(_[A-Z0-9]+)+$")

ANNOTATION = re.compile(r"@(file:|[a-z]+:)?Suppress\s*\(")
WARNING = re.compile(r"^w: (?:file://)?(/\S+?\.kts?):(\d+):\d+ (.*)$")
COMPILE_FAILED = re.compile(r"Execution failed for task '([^']*:compile\w*Kotlin)'")


def lex(text):
    """(blanked, strings): the text with comments and string literals blanked, newlines kept, and each
    code-level string literal as (start, end, value)."""
    out = list(text)
    strings = []
    n = len(text)

    def blank(a, b):
        for k in range(a, min(b, n)):
            if out[k] != "\n":
                out[k] = " "

    # A stack of modes: ["code", brace depth] for code and template code, ["str", start] or ["raw", start] in a literal.
    stack = [["code", 0]]
    i = 0
    while i < n:
        mode = stack[-1]
        c = text[i]
        if mode[0] == "code":
            if text.startswith("//", i):
                j = text.find("\n", i)
                j = n if j < 0 else j
                blank(i, j)
                i = j
            elif text.startswith("/*", i):
                depth, j = 1, i + 2
                while j < n and depth:
                    if text.startswith("/*", j):
                        depth, j = depth + 1, j + 2
                    elif text.startswith("*/", j):
                        depth, j = depth - 1, j + 2
                    else:
                        j += 1
                blank(i, j)
                i = j
            elif text.startswith('"""', i):
                stack.append(["raw", i])
                blank(i, i + 3)
                i += 3
            elif c == '"':
                stack.append(["str", i])
                blank(i, i + 1)
                i += 1
            elif c == "'":
                j = i + 1
                if j < n and text[j] == "\\":
                    j += 2
                    while j < n and text[j] != "'":
                        j += 1
                else:
                    j += 1
                blank(i, j + 1)
                i = j + 1
            elif len(stack) > 1 and c == "{":
                mode[1] += 1
                i += 1
            elif len(stack) > 1 and c == "}":
                if mode[1] == 0:
                    stack.pop()
                    blank(i, i + 1)
                else:
                    mode[1] -= 1
                i += 1
            else:
                i += 1
            continue
        if text.startswith("${", i):
            blank(i, i + 2)
            stack.append(["code", 0])
            i += 2
        elif mode[0] == "str" and c == "\\":
            blank(i, i + 2)
            i += 2
        elif mode[0] == "str" and c in '"\n':
            blank(i, i + 1)
            stack.pop()
            if len(stack) == 1:
                strings.append((mode[1], i + 1, text[mode[1] + 1 : i]))
            i += 1
        elif mode[0] == "raw" and text.startswith('"""', i):
            j = i
            while j < n and text[j] == '"':
                j += 1
            blank(i, j)
            stack.pop()
            if len(stack) == 1:
                strings.append((mode[1], j, text[mode[1] + 3 : j - 3]))
            i = j
        else:
            blank(i, i + 1)
            i += 1
    return "".join(out), strings


def close_paren(masked, start):
    """The index of the `)` that closes the `(` just before [start], in blanked text."""
    depth = 1
    for i in range(start, len(masked)):
        if masked[i] == "(":
            depth += 1
        elif masked[i] == ")":
            depth -= 1
            if not depth:
                return i
    return len(masked) - 1


def line_of(text, index):
    return text.count("\n", 0, index) + 1


def declaration_range(masked, start_line, end_line, base):
    """(first, last) line of the declaration an annotation on [start_line, end_line], indented [base], sits on.

    1-based. [masked] is the blanked text with the annotations cut out. Past the annotation, the other
    annotations come first, then the declaration's own line. It ends before the next line, outside every
    bracket, indented no deeper than the annotation.
    """
    lines = masked.split("\n")

    def indent(k):
        return len(lines[k - 1]) - len(lines[k - 1].lstrip())

    first = start_line
    # Annotations and KDoc above belong to the same declaration, and detekt may report from there.
    while first > 1:
        above = lines[first - 2]
        if above.strip().startswith("@") or (above and not above.strip() and indent(first - 1) >= base):
            first -= 1
        else:
            break
    begin = end_line if lines[end_line - 1].strip() else end_line + 1
    depth, seen, last = 0, False, min(begin, len(lines))
    for k in range(begin, len(lines) + 1):
        line = lines[k - 1]
        code = line.strip()
        if code and depth <= 0:
            if indent(k) < base or (seen and indent(k) <= base):
                break
            seen = seen or not code.startswith("@")
        depth += sum(line.count(c) for c in "([{") - sum(line.count(c) for c in ")]}")
        if code:
            last = k
    return first, last


def strip(path, text):
    """(stripped text, annotations) for one file. Each annotation is a dict: path, line, names [(name, line)], range."""
    masked, strings = lex(text)
    found = []
    for m in ANNOTATION.finditer(masked):
        end = close_paren(masked, m.end())
        names = [(value, line_of(text, s)) for s, _, value in strings if m.end() <= s < end]
        found.append((m.start(), end + 1, m.group(1) == "file:", names))
    total = text.count("\n") + 1
    cut = _cut(masked, found, keep_blanks=True)
    annotations = []
    for start, end, file_level, names in found:
        first, last = line_of(text, start), line_of(text, end - 1)
        prefix = text[text.rfind("\n", 0, start) + 1 : start]
        base = len(prefix) - len(prefix.lstrip())
        span = (1, total) if file_level else declaration_range(cut, first, last, base)
        annotations.append({"path": path, "line": first, "names": names, "range": span})
    return _cut(text, found), annotations


def _cut(text, found, keep_blanks=False):
    """[text] with each found annotation removed, its newlines kept so every line number holds.

    A line left as only whitespace becomes empty, unless [keep_blanks]: in blanked text a line of spaces
    is a comment, and declaration_range reads it as one.
    """
    out, last = [], 0
    for start, end, _, _ in found:
        out.append(text[last:start])
        out.append("\n" * text.count("\n", start, end))
        # The blank after an annotation, so code that followed it keeps the annotation's indent.
        while end < len(text) and text[end] in " \t":
            end += 1
        last = end
    out.append(text[last:])
    joined = "".join(out)
    if keep_blanks:
        return joined
    return "\n".join("" if not line.strip() else line for line in joined.split("\n"))


def relative(uri, root):
    """A SARIF or compiler path, relative to [root] in POSIX form."""
    if uri.startswith("file:"):
        uri = urllib.parse.unquote(urllib.parse.urlparse(uri).path)
    path = pathlib.PurePosixPath(uri)
    if not path.is_absolute():
        return str(path)
    real_root = os.path.realpath(root)
    real = os.path.realpath(str(path))
    if real.startswith(real_root + os.sep):
        return pathlib.Path(os.path.relpath(real, real_root)).as_posix()
    return str(path)


def parse_sarif(document, root):
    """(findings [(path, line, rule id)], rule ids the run knows) from one detekt SARIF document."""
    findings, known = [], set()
    for run in document.get("runs", []):
        known.update(rule["id"] for rule in run.get("tool", {}).get("driver", {}).get("rules", []))
        for result in run.get("results", []):
            for location in result.get("locations", []):
                physical = location.get("physicalLocation", {})
                uri = physical.get("artifactLocation", {}).get("uri")
                line = physical.get("region", {}).get("startLine")
                if uri and line:
                    findings.append((relative(uri, root), line, result.get("ruleId", "")))
    return findings, known


def parse_warnings(output, root):
    """(warnings [(path, line, name)], unmapped [(path, line, text)]) from the compiler's `w:` lines."""
    warnings, unmapped = [], []
    for raw in output.splitlines():
        m = WARNING.match(raw.strip())
        if not m:
            continue
        path, line, message = relative(m.group(1), root), int(m.group(2)), m.group(3)
        name = next((name for pattern, name in COMPILER_WARNINGS if pattern.search(message)), None)
        if name:
            warnings.append((path, line, name))
        else:
            unmapped.append((path, line, message))
    return sorted(set(warnings)), sorted(set(unmapped))


def detekt_matcher(name, known):
    """A predicate over SARIF rule ids (`detekt.<set>.<Rule>`) for the findings [name] suppresses.

    None when no rule the run knows answers to [name]."""
    parts = [tuple(rule.split(".", 2)[1:]) for rule in known if rule.count(".") >= 2]
    sets = {s for s, _ in parts}
    rules = {r for _, r in parts}
    bare = re.sub(r"^detekt[:.]", "", name)
    aliased = {rule for rule, aliases in DETEKT_ALIASES.items() if name in aliases and rule in rules}
    if bare == "all":
        return lambda rule_id: True
    if bare in sets:
        return lambda rule_id: rule_id.split(".")[1:2] == [bare]
    pieces = re.split(r"[:.]", bare)
    if len(pieces) == 2 and pieces[0] in sets and pieces[1] in rules:
        return lambda rule_id: rule_id.split(".")[1:] == pieces
    if bare in rules or aliased:
        targets = aliased | ({bare} if bare in rules else set())
        return lambda rule_id: rule_id.rsplit(".", 1)[-1] in targets
    return None


def classify(annotations, findings, warnings, known):
    """Each (annotation, name) as LOAD-BEARING, STALE or UNKNOWN: a list of (verdict, path, line, name)."""
    by_file = {}
    for path, line, rule_id in findings:
        by_file.setdefault(path, []).append((line, rule_id))
    compiled = {}
    for path, line, name in warnings:
        compiled.setdefault(path, []).append((line, name))
    verdicts = []
    for note in annotations:
        lo, hi = note["range"]
        for name, line in note["names"]:
            matcher = detekt_matcher(name, known)
            detekt_hit = matcher is not None and any(
                lo <= at <= hi and matcher(rule_id) for at, rule_id in by_file.get(note["path"], [])
            )
            compiler_hit = any(lo <= at <= hi and fired == name for at, fired in compiled.get(note["path"], []))
            if detekt_hit or compiler_hit:
                verdict = "LOAD-BEARING"
            elif COMPILER_SHAPE.match(name) and name not in COMPILER_NAMES:
                verdict = "UNKNOWN"
            elif matcher is not None or name in COMPILER_NAMES:
                verdict = "STALE"
            else:
                verdict = "UNKNOWN"
            verdicts.append((verdict, note["path"], line, name))
    return verdicts


def summary(annotations, verdicts, unmapped):
    count = {v: sum(1 for verdict, *_ in verdicts if verdict == v) for v in ("LOAD-BEARING", "STALE", "UNKNOWN")}
    files = len({note["path"] for note in annotations})
    return (
        f"{len(annotations)} annotations in {files} files, {len(verdicts)} (annotation, rule) pairs: "
        f"{count['LOAD-BEARING']} load-bearing, {count['STALE']} stale, {count['UNKNOWN']} unknown; "
        f"{len(unmapped)} compiler warnings with no mapping"
    )


def git(*args, cwd=ROOT):
    return subprocess.run(["git", *args], cwd=cwd, capture_output=True, text=True)


def measure(tree, keep):
    annotations = []
    for pattern in SOURCE_GLOBS:
        for path in sorted(tree.glob(pattern)):
            text = path.read_text(encoding="utf-8")
            if "Suppress" not in text:
                continue
            stripped, found = strip(path.relative_to(tree).as_posix(), text)
            if found:
                path.write_text(stripped, encoding="utf-8")
                annotations.extend(found)
    print(f"stripped {len(annotations)} annotations; running Gradle in {tree}", file=sys.stderr)

    command = f'eval "$(scripts/jdk-env.sh)" && ./gradlew {" ".join(GRADLE_TASKS)} --rerun-tasks --continue'
    result = subprocess.run(["bash", "-c", command], cwd=tree, capture_output=True, text=True)
    output = result.stdout + result.stderr

    findings, known = [], set()
    missing = []
    modules = sorted({pathlib.PurePosixPath(note["path"]).parts[0] for note in annotations})
    for module in modules:
        for report in DETEKT_REPORTS:
            sarif = tree / module / "build/reports/detekt" / report
            if not sarif.exists():
                missing.append(f"{module}/build/reports/detekt/{report}")
                continue
            more, names = parse_sarif(json.loads(sarif.read_text(encoding="utf-8")), tree)
            findings.extend(more)
            known |= names
    # Detekt fails its tasks on the findings this provokes; a compile task that fails leaves its warnings unread.
    failed = sorted(set(COMPILE_FAILED.findall(output)))
    if missing or failed:
        for line in output.splitlines()[-40:]:
            print(line, file=sys.stderr)
        what = [f"no detekt report: {', '.join(missing)}"] if missing else []
        what += [f"failed: {', '.join(failed)}"] if failed else []
        print(f"{'; '.join(what)}; nothing measured", file=sys.stderr)
        return 2

    warnings, unmapped = parse_warnings(output, tree)
    verdicts = classify(annotations, findings, warnings, known)
    for verdict, path, line, name in verdicts:
        if verdict == "STALE":
            print(f"{path}\t{line}\t{name}")
        elif verdict == "UNKNOWN":
            print(f"UNKNOWN {path}:{line} {name}", file=sys.stderr)
    for path, line, message in unmapped:
        print(f"UNMAPPED WARNING {path}:{line} {message}", file=sys.stderr)
    print(summary(annotations, verdicts, unmapped), file=sys.stderr)
    if keep:
        print(f"kept the stripped copy at {tree}; remove it with: git worktree remove --force {tree}", file=sys.stderr)
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--keep", action="store_true", help="keep the stripped worktree and its reports")
    args = parser.parse_args()

    dirty = git("status", "--porcelain", "--untracked-files=no")
    if dirty.returncode:
        print(dirty.stderr.strip() or "not a git checkout", file=sys.stderr)
        return 2
    if dirty.stdout.strip():
        print("uncommitted changes to tracked files; commit or stash them, the copy is HEAD", file=sys.stderr)
        return 2

    scratch = pathlib.Path(tempfile.mkdtemp(prefix="stale-suppressions-"))
    tree = scratch / "tree"
    added = git("worktree", "add", "--detach", str(tree), "HEAD")
    if added.returncode:
        print(added.stderr.strip(), file=sys.stderr)
        shutil.rmtree(scratch, ignore_errors=True)
        return 2

    # SIGTERM becomes an exception, so the finally below removes the worktree on a kill too.
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(143))
    keep = args.keep
    try:
        return measure(tree, keep)
    except BaseException:
        keep = False
        raise
    finally:
        if not keep:
            git("worktree", "remove", "--force", str(tree))
            shutil.rmtree(scratch, ignore_errors=True)
            git("worktree", "prune")


if __name__ == "__main__":
    sys.exit(main())

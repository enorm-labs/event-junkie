#!/usr/bin/env python3
"""unowned-pins.py — version pins that no bot, reminder or prompt reads (#6721).

Usage:
  scripts/unowned-pins.py              # one line per unowned pin; exit 1 when there is one
  scripts/unowned-pins.py --all        # every pin found, with its owner
  scripts/unowned-pins.py --root DIR   # scan another checkout (the test uses this)

Exit 0 every pin has an owner, 1 some pin has none, 2 the scan could not run.

A pin is a version, checksum, commit or image tag written into a file that no package manager reads:
a `NAME_VERSION=` in a script, an env pin in a workflow, a Terraform `*_version` default, an image
literal in Kotlin or a script. It is owned when its name, or the image's repository, appears in one of
OWNER_FILES. That is a text match: a name in a comment counts. The test is coarse on purpose, because
the sweep that runs this (`/update-dependencies`) asks a person about every hit.

The files Dependabot and Renovate read by their ecosystem (Dockerfiles, compose, package.json, the
Gradle catalogue, Kubernetes manifests, the pre-commit config) are not scanned. A deliberate exception
goes in `.unowned-pins-ignore`, one name per line, with its reason after a `#`.
"""

import argparse
import pathlib
import re
import subprocess
import sys

OWNER_FILES = (
    ".github/renovate.json5",
    ".github/dependabot.yml",
    ".agents/skills/update-dependencies/SKILL.md",
)
OWNER_GLOBS = (".github/workflows/*-reminder.yml",)
IGNORE_FILE = ".unowned-pins-ignore"

# Paths whose versions an ecosystem owns, or that only describe pins: prose, fixtures and tests.
SKIP = re.compile(
    r"(^|/)(docs/|node_modules/|src/test/resources/|\.github/renovate\.json5$|\.github/dependabot\.yml$)"
    r"|^deploy/.*\.ya?ml$"
    r"|(^|/)(Dockerfile[^/]*|compose[^/]*\.ya?ml|package(-lock)?\.json|libs\.versions\.toml|\.pre-commit-config\.yaml)$"
    r"|\.(md|lock|lock\.hcl|html|json)$"
    r"|(^|/)test_[^/]*\.py$|-test\.sh$|(^|/)scripts/unowned-pins\.py$"
)

PIN_SUFFIX = r"_(?:VERSION|SHA256(?:_[A-Z0-9]+)?|COMMIT|DIGEST|IMAGE)"
# `readonly NAME_VERSION=1.2`, `NAME_VERSION='1.2'`, `NAME_VERSION = "1.2"` in a script.
ASSIGNMENT = re.compile(r"^\s*(?:readonly\s+|export\s+)?([A-Z][A-Z0-9_]*" + PIN_SUFFIX + r")\s*=\s*['\"]?([^'\"\s$]+)")
# `  NAME_VERSION: 1.2` under a workflow's `env:`; a `${{ }}` value is a reference, not a pin.
WORKFLOW_ENV = re.compile(r"^\s+([A-Z][A-Z0-9_]*" + PIN_SUFFIX + r"):\s*['\"]?([^'\"\s$]+)")
TF_VARIABLE = re.compile(r'^variable\s+"([a-z0-9_]+_(?:version|checksums))"')
TF_DEFAULT = re.compile(r"^\s*default\s*=\s*(.+)$")
# `"registry/name:1.2"`, `"name:1.2-alpine"` or `"name@sha256:…"`: a tag starting with a digit, or a digest.
IMAGE = re.compile(
    r"[\"']((?:[a-z0-9.-]+/)*[a-z0-9][a-z0-9._-]*)(?::(v?\d+\.[0-9][A-Za-z0-9._-]*))?(@sha256:[0-9a-f]{64})?[\"']"
)
# An event's `sourceId` is `<source>:<id>` and reads as an image tag: `"stadtklubhaus_hennigsdorf:3590.839.1"`.
SOURCE_ID = re.compile(r"\bsourceId\b")
IMAGE_SUFFIXES = (".kt", ".kts", ".sh", ".ts", ".js", ".mjs", ".py")
NOT_IMAGES = {"localhost", "http", "https", "127.0.0.1", "0.0.0.0"}


def tracked_files(root):
    result = subprocess.run(["git", "-C", str(root), "ls-files"], capture_output=True, text=True)
    if result.returncode != 0:
        raise SystemExit(f"unowned-pins.py: git ls-files failed in {root}: {result.stderr.strip()}")
    return [line for line in result.stdout.splitlines() if line and not SKIP.search(line)]


def find_pins(root, path):
    """Yields (line number, name, value) for every pin in one file."""
    try:
        lines = (root / path).read_text(encoding="utf-8").splitlines()
    except (UnicodeDecodeError, FileNotFoundError, IsADirectoryError):
        return
    workflow = path.startswith(".github/workflows/") and path.endswith((".yml", ".yaml"))
    terraform = path.endswith(".tf")
    images = path.endswith(IMAGE_SUFFIXES)
    open_variable = None
    for number, line in enumerate(lines, 1):
        if terraform:
            if match := TF_VARIABLE.match(line):
                open_variable = (number, match.group(1))
            elif open_variable and (match := TF_DEFAULT.match(line)):
                yield open_variable[0], open_variable[1], match.group(1).strip()
                open_variable = None
            elif line.startswith("}"):
                open_variable = None
            continue
        if workflow:
            if match := WORKFLOW_ENV.match(line):
                yield number, match.group(1), match.group(2)
            continue
        # A value without a digit is a word (`SHORT_VERSION = "##"`), not a version.
        if (match := ASSIGNMENT.match(line)) and any(char.isdigit() for char in match.group(2)):
            yield number, match.group(1), match.group(2)
        if images:
            for match in IMAGE.finditer(line):
                if SOURCE_ID.search(line, 0, match.start()):
                    continue
                name, tag, digest = match.groups()
                if (tag or digest) and name not in NOT_IMAGES and not name.replace(".", "").isdigit():
                    yield number, name, (f":{tag}" if tag else "") + (digest or "")


def owner_text(root):
    """Each owner file's path and text. A missing file is an error: an empty owner list owns nothing."""
    owners = []
    for name in OWNER_FILES:
        file = root / name
        if not file.is_file():
            raise SystemExit(f"unowned-pins.py: owner file {name} does not exist")
        owners.append((name, file.read_text(encoding="utf-8")))
    for pattern in OWNER_GLOBS:
        owners.extend(
            (str(file.relative_to(root)), file.read_text(encoding="utf-8")) for file in sorted(root.glob(pattern))
        )
    return owners


def ignored_names(root):
    file = root / IGNORE_FILE
    if not file.is_file():
        return set()
    names = set()
    for line in file.read_text(encoding="utf-8").splitlines():
        name = line.split("#", 1)[0].strip()
        if name:
            names.add(name)
    return names


def owner_of(name, owners):
    # Whole words only: `SCHEMA_VERSION` is not owned because `FLUX_SCHEMA_VERSION` is.
    # The class takes `-`, `.` and `/` too, so `postgres` is not owned because `postgres-exporter` is.
    # A `.` that ends a sentence still ends the name.
    word = re.compile(r"(?<![A-Za-z0-9_./-])" + re.escape(name) + r"(?![A-Za-z0-9_/-]|\.[A-Za-z0-9])")
    for path, text in owners:
        if word.search(text):
            return path
    return None


def main(argv=None):
    parser = argparse.ArgumentParser(
        description="List version pins that no bot, reminder or prompt reads.",
        epilog="Exit 0 every pin has an owner, 1 some pin has none, 2 the scan could not run.",
    )
    parser.add_argument("--root", type=pathlib.Path, help="checkout to scan (default: this repository)")
    parser.add_argument("--all", action="store_true", help="print every pin with its owner, not only the unowned")
    args = parser.parse_args(argv)

    root = (args.root or pathlib.Path(__file__).resolve().parent.parent).resolve()
    try:
        owners = owner_text(root)
        files = tracked_files(root)
    except SystemExit as error:
        print(error, file=sys.stderr)
        return 2
    ignored = ignored_names(root)

    unowned = 0
    for path in files:
        for number, name, value in find_pins(root, path):
            owner = "ignored" if name in ignored else owner_of(name, owners)
            if owner is None:
                unowned += 1
                print(f"{path}:{number} {name} {value}")
            elif args.all:
                print(f"{path}:{number} {name} {value} [{owner}]")
    return 1 if unowned else 0


if __name__ == "__main__":
    sys.exit(main())

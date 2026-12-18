#!/usr/bin/env python3
"""Asserts what `unowned-pins.py` reports: an unowned pin of each shape, and nothing owned, ignored or skipped.

Usage:
    python3 scripts/test_unowned_pins.py

A plain script, not pytest: it counts its checks and exits non-zero when one fails.
"""

import argparse
import importlib.util
import pathlib
import subprocess
import sys
import tempfile

argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()

HERE = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("unowned_pins", HERE / "unowned-pins.py")
unowned_pins = importlib.util.module_from_spec(spec)
spec.loader.exec_module(unowned_pins)

checks = 0
failures = 0


def check(condition, message):
    global checks, failures
    checks += 1
    if not condition:
        failures += 1
        print(f"FAIL: {message}")


FILES = {
    ".github/renovate.json5": "matchStrings: ['OWNED_VERSION:\\\\s*']\n// prometheuscommunity/postgres-exporter\n",
    ".github/dependabot.yml": "version: 2\n",
    ".agents/skills/update-dependencies/SKILL.md": "`TOOL_VERSION` in `bin/tool.sh`, and ghcr.io/owned/image.\n",
    ".github/workflows/thing-reminder.yml": "# watches `node_version`\n",
    ".unowned-pins-ignore": "IGNORED_SHA256   # a reason\n",
    ".github/workflows/build.yml": (
        "env:\n  OWNED_VERSION: 1.2.3\n  LOOSE_VERSION: 4.5.6\n  REF_VERSION: ${{ env.X }}\n"
    ),
    "bin/tool.sh": "readonly TOOL_VERSION=1.0.0\nLOOSE_SHA256='abc123'\nIGNORED_SHA256=def456\nNOT_A_VERSION=##\n",
    "bin/words.py": 'SHORT_VERSION = "##"\nLOOSE_COMMIT = "0a1b2c3"\n',
    "infra/variables.tf": (
        'variable "node_version" {\n  default = "v1"\n}\n\nvariable "other_version" {\n  default = "v2"\n}\n'
    ),
    "src/Test.kt": (
        'val a = "ghcr.io/owned/image:1.0.0"\n'
        'val b = "ghcr.io/loose/image:2.0.1"\n'
        'val c = "postgres:18.1-alpine"\n'
        'val d = "geo:52.5,13.4?q=52.5,13.4(Place)"\n'
        'val e = "localhost:8080"\n'
        'event.sourceId shouldBe "some_venue:3590.839.1"\n'
        'val f = Event(sourceId = "other-venue:1.2.3")\n'
    ),
    "docs/NOTES.md": "LOOSE_VERSION=9.9.9\n",
    "events-x/Dockerfile": "FROM loose/base:1.2.3\n",
}

with tempfile.TemporaryDirectory() as tmp:
    root = pathlib.Path(tmp)
    for name, text in FILES.items():
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
    subprocess.run(["git", "init", "-q", str(root)], check=True)
    subprocess.run(["git", "-C", str(root), "add", "-A"], check=True)

    result = subprocess.run(
        [sys.executable, str(HERE / "unowned-pins.py"), "--root", str(root)], capture_output=True, text=True
    )
    reported = {line.split()[1] for line in result.stdout.splitlines()}

    check(result.returncode == 1, f"exit 1 when a pin is unowned, got {result.returncode}: {result.stderr}")
    expected = {"LOOSE_VERSION", "LOOSE_SHA256", "LOOSE_COMMIT", "other_version", "ghcr.io/loose/image", "postgres"}
    check(reported == expected, f"reports {sorted(reported)}, expected {sorted(expected)}")
    check("OWNED_VERSION" not in reported, "a name Renovate reads is owned")
    check("TOOL_VERSION" not in reported, "a name the prompt reads is owned")
    check("node_version" not in reported, "a name a reminder workflow reads is owned")
    check("IGNORED_SHA256" not in reported, "a name in the ignore file is not reported")
    check("REF_VERSION" not in reported, "a `${{ }}` value is a reference, not a pin")
    check("SHORT_VERSION" not in reported and "NOT_A_VERSION" not in reported, "a value with no digit is not a pin")
    check("geo" not in reported and "localhost" not in reported, "a geo URI and a host:port are not images")
    check("some_venue" not in reported and "other-venue" not in reported, "a sourceId value is not an image")
    check("loose/base" not in reported, "a Dockerfile is its ecosystem's, not scanned")
    check(
        result.stdout.count("LOOSE_VERSION") == 1, "a file under docs/ is not scanned: LOOSE_VERSION is reported once"
    )

    # `postgres` must not count as owned because `postgres-exporter` is.
    owners = [("renovate", "prometheuscommunity/postgres-exporter")]
    check(unowned_pins.owner_of("postgres", owners) is None, "a name inside a longer image name is not owned")
    check(unowned_pins.owner_of("postgres-exporter", owners) is None, "an image path is matched whole, not by its tail")
    check(unowned_pins.owner_of("prometheuscommunity/postgres-exporter", owners) == "renovate", "a whole image path is")

    (root / ".github/dependabot.yml").unlink()
    result = subprocess.run(
        [sys.executable, str(HERE / "unowned-pins.py"), "--root", str(root)], capture_output=True, text=True
    )
    check(result.returncode == 2, f"exit 2 when an owner file is missing, got {result.returncode}")

    help_result = subprocess.run(
        [sys.executable, str(HERE / "unowned-pins.py"), "--help"], capture_output=True, text=True
    )
    check(help_result.returncode == 0, "--help exits 0")

print(f"{checks - failures}/{checks} checks passed")
sys.exit(1 if failures else 0)

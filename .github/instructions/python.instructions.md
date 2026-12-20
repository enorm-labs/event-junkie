---
applyTo: "**/*.py,ruff.toml"
paths:
    - "**/*.py"
    - "ruff.toml"
---

# Python

The scripts under `scripts/` and `deploy/`, plus `infra/check_user_data.py`, and nothing else. Not a Python project: no
`pyproject.toml`, no venv, no test runner. `scripts/README.md` § The short version carries the decisions; this is what they mean when you edit a `.py` file.

- **Standard library only, with `argparse`.** The scripts run under whatever `python3` the machine has, where nothing is installed.
  `outline_text.py` and `build_stickers.py` are the exceptions. They run only on a contributor's machine, and their wrappers run
  them through `uv run --frozen` on `tools/branding/uv.lock`. **A new third-party package goes into that lockfile, never a bare `pip install`**, and only
  for a script that only a contributor runs. A CLI library (click, typer) is the same decision as a shell framework, and `scripts/README.md` records both as decided against.
- **`ruff check` and `ruff format`, from the root `ruff.toml`**: line length 120, `target-version = "py312"` (the `python3` on Ubuntu 24.04), rules
  `E`, `F`, `W`, `B`, `I`. The pin is `RUFF_VERSION` in `validate-python.yml`; the commit hook uses the `ruff` on `$PATH` (`brew install ruff`), the
  way ShellCheck does. Without one, `uvx ruff@<RUFF_VERSION>` runs the pinned release. **Not selected on purpose:** `UP031`, because `%`-formatting is
  deliberate in code that runs under whatever `python3` a machine has, and `PLW1510`, because every `subprocess.run` here reads its own `returncode`.
  **`F401` misses an unused `import urllib.request` while another `urllib` submodule is imported**: each import binds the name `urllib`, so one used
  submodule hides the other (#6030). After removing a `urllib` call, search the file for `urllib.<submodule>.` by hand.
- **Tests are plain scripts, not pytest.** Each `test_*.py` under `scripts/` and `deploy/` counts its checks and exits non-zero, and
  `validate-python.yml` runs every one. A handful of files does not justify a runner. The next test follows the same shape, and goes into that workflow. A sibling whose name has a hyphen loads through `importlib.util.spec_from_file_location`.
- **Importing a sibling from a test**: `sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))`, then the import with `# noqa: E402`. The
  files are run, not imported, so there is no package to make and no `__init__.py`.
- **`--help` before anything else.** Every script under `scripts/` answers `-h` or `--help` with exit 0 before it touches a tool, a file or the network,
  and `scripts/index-parity.sh` asserts it. `argparse` gives that for free as long as nothing runs at import time.

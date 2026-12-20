#!/usr/bin/env python3
"""`apply.sh` reaches the forward of the `--env` it is given, and never the node (#6288).

Runs `apply.sh` against a fake `curl`, `kubectl` and `ssh`, so this needs no network. The fake
forward answers and the fake `kubectl` gives no credential, so each run stops before a helper starts.
`../apply_fakes.py` holds the checks that the alerts, dashboards and streams share.

    python3 deploy/dashboards/test_apply_dashboards.py        # exits non-zero on failure

`validate-python.yml` runs this.
"""

import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent.parent))

import apply_fakes  # noqa: E402  (path set above; this file is run, not imported)

APPLY = pathlib.Path(__file__).resolve().parent / "apply.sh"

failures = []
checks = 0


def check(description, condition):
    global checks
    checks += 1
    print("  %-58s %s" % (description, "ok" if condition else "FAILED"))
    if not condition:
        failures.append(description)


apply_fakes.check_env_contract(check, APPLY, "--diff")

_, out, _, _ = apply_fakes.run_apply(APPLY, ["--env", "production", "is-it-healthy.json"])
check("a named file reaches the chosen forward", "cluster: event-junkie-production (http://127.0.0.1:25080)" in out)

code, _, _, calls = apply_fakes.run_apply(APPLY, ["--check", "--diff"])
check("--check with --diff is refused with exit 2", code == 2 and calls == "")

print("\n%d checks, %d failed" % (checks, len(failures)))
sys.exit(1 if failures else 0)

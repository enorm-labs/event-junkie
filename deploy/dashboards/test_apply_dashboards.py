#!/usr/bin/env python3
"""`apply.sh` reaches the forward of the `--env` it is given, and never the node (#6288).

Runs `apply.sh` against a fake `curl`, `kubectl` and `ssh`, so this needs no network. The fake
forward answers and the fake `kubectl` gives no credential, so each run stops before a helper starts.
`../alerts/test_apply_alerts.py` holds the same checks for the alerts.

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


def run_apply(args, extra_env=None):
    return apply_fakes.run_apply(APPLY, args, extra_env)


code, out, err, calls = run_apply(["--diff"], {"EJ_NODE": "ops@10.10.0.1"})
check("a set EJ_NODE is refused with exit 2", code == 2)
check("the refusal names --env", "--env" in err)
check("the refusal reaches no cluster", calls == "")

code, out, err, calls = run_apply(["--diff"])
check("no --env reaches staging's forward on 5080", "cluster: event-junkie-staging (http://127.0.0.1:5080)" in out)
check("no --env reads staging's credential", "kubectl --context event-junkie-staging " in calls)

code, out, err, calls = run_apply(["--env", "production"])
check("--env production reaches 25080", "cluster: event-junkie-production (http://127.0.0.1:25080)" in out)
check("--env production reads production's credential", "kubectl --context event-junkie-production " in calls)
check("a missing credential stops the run with exit 1", code == 1 and "could not read" in err)
check("the production run calls no ssh", "ssh" not in calls)

code, out, err, calls = run_apply(["--env=staging", "--diff"])
check("--env=staging reaches 5080", "cluster: event-junkie-staging (http://127.0.0.1:5080)" in out)

code, out, err, calls = run_apply(["--env", "prod"])
check("an unknown --env is refused with exit 2", code == 2 and "--env" in err and calls == "")

code, out, err, calls = run_apply(["--env", "production", "is-it-healthy.json"])
check("a named file reaches the chosen forward", "cluster: event-junkie-production (http://127.0.0.1:25080)" in out)

code, out, err, calls = run_apply(["--check", "--diff"])
check("--check with --diff is refused with exit 2", code == 2 and calls == "")

print("\n%d checks, %d failed" % (checks, len(failures)))
sys.exit(1 if failures else 0)

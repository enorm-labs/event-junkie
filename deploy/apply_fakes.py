"""Runs a directory's `apply.sh` against a fake `curl`, `kubectl` and `ssh`, for its `test_apply_*.py`.

The fake forward answers, the fake `kubectl` gives no credential, and the fake `ssh` fails. Each call to `kubectl` or
`ssh` is logged, so a test can tell which cluster a run reached and that it opened no SSH.

Imported, not run: `sys.path.insert(0, <deploy/>)` from the test, then `import apply_fakes`.
"""

import os
import pathlib
import subprocess
import tempfile


def run_apply(apply, args, extra_env=None):
    """Run [apply] with fakes first on PATH and `EJ_NODE` unset. Returns (exit code, stdout, stderr, calls)."""
    with tempfile.TemporaryDirectory() as fakes:
        log = pathlib.Path(fakes, "calls.log")
        for name, body in (
            ("curl", "exit 0"),
            ("kubectl", 'echo "kubectl $*" >>"%s"' % log),
            ("ssh", 'echo "ssh $*" >>"%s"; exit 99' % log),
        ):
            tool = pathlib.Path(fakes, name)
            tool.write_text("#!/bin/sh\n%s\n" % body)
            tool.chmod(0o755)
        env = {k: v for k, v in os.environ.items() if k != "EJ_NODE"}
        env["PATH"] = fakes + os.pathsep + env["PATH"]
        env.update(extra_env or {})
        result = subprocess.run(["bash", str(apply), *args], env=env, capture_output=True, text=True)
        calls = log.read_text() if log.exists() else ""
    return result.returncode, result.stdout, result.stderr, calls


def check_env_contract(check, apply, read_only):
    """Each `--env` reaches its own forward and never the node, and a set `EJ_NODE` is refused (#6265, #6288).

    [check] is the test's own counter. [read_only] is a flag of [apply] that changes nothing.
    """
    code, _, err, calls = run_apply(apply, [read_only], {"EJ_NODE": "ops@10.10.0.1"})
    check("a set EJ_NODE is refused with exit 2", code == 2)
    check("the refusal names --env", "--env" in err)
    check("the refusal reaches no cluster", calls == "")

    _, out, _, calls = run_apply(apply, [read_only])
    check("no --env reaches staging's forward on 5080", "cluster: event-junkie-staging (http://127.0.0.1:5080)" in out)
    check("no --env reads staging's credential", "kubectl --context event-junkie-staging " in calls)

    code, out, err, calls = run_apply(apply, ["--env", "production"])
    check("--env production reaches 25080", "cluster: event-junkie-production (http://127.0.0.1:25080)" in out)
    check("--env production reads production's credential", "kubectl --context event-junkie-production " in calls)
    check("a missing credential stops the run with exit 1", code == 1 and "could not read" in err)
    check("the production run calls no ssh", "ssh" not in calls)

    _, out, _, _ = run_apply(apply, ["--env=staging", read_only])
    check("--env=staging reaches 5080", "cluster: event-junkie-staging (http://127.0.0.1:5080)" in out)

    code, _, err, calls = run_apply(apply, ["--env", "prod"])
    check("an unknown --env is refused with exit 2", code == 2 and "--env" in err and calls == "")

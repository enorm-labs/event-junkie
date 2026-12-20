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

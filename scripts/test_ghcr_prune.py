#!/usr/bin/env python3
"""Asserts that ghcr-prune.py deletes an old snapshot with its children and referrer tag, and never a
version that something kept references (#6595), and that a 5xx from GitHub is retried and then stops
the run early instead of failing it (#7071).

Usage:
    python3 scripts/test_ghcr_prune.py

A plain script, not pytest: it counts its checks and exits non-zero on the first failure.
validate-python.yml runs it. Reaches no network and writes nothing.
"""

import argparse
import contextlib
import importlib.util
import io
import pathlib
import sys
import types

HERE = pathlib.Path(__file__).resolve().parent


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("ghcr_prune", HERE / "ghcr-prune.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def digest(name):
    return "sha256:" + name.encode().hex().ljust(64, "0")[:64]


class Registry:
    """A fake package: versions with ids, and the children each index names."""

    def __init__(self):
        self.versions, self.children = [], {}

    def add(self, name, tags=(), day=1, children=()):
        d = digest(name)
        self.versions.append(
            {"id": len(self.versions) + 1, "name": d, "tags": list(tags), "created_at": f"2026-12-{day:02d}"}
        )
        self.children[d] = [digest(c) for c in children]
        return self.versions[-1]["id"]

    def image(self, tag, day, shared=()):
        """An index with two platform manifests, an attestation, and a signed referrer tag."""
        kids = [f"{tag}/amd64", f"{tag}/arm64", f"{tag}/att", *shared]
        ids = {k: self.add(k) for k in kids[:3]}
        ids["index"] = self.add(tag, [tag], day, kids)
        sig = f"{tag}/sig"
        ids["sig"] = self.add(sig)
        ids["referrer"] = self.add(f"{tag}/ref", ["sha256-" + digest(tag).removeprefix("sha256:")], day, [sig])
        return ids

    def plan(self, module, keep, protected=frozenset()):
        return module.plan(self.versions, lambda d: self.children.get(d, []), keep, set(protected))


def run_delete(module, answers, group=(1,), limit=0):
    """delete() against scripted gh answers, "" for a success: (reason, exit message, ids tried, pauses, calls)."""
    tried, pauses, left = [], [], list(answers)

    def gh(args):
        tried.append(int(args[-1].rsplit("/", 1)[1]))
        err = left.pop(0)
        return (1 if err else 0), "", err

    module.gh, module.time = gh, types.SimpleNamespace(sleep=pauses.append)
    budget, reason, died = module.Budget(limit), None, None
    with contextlib.redirect_stdout(io.StringIO()):
        try:
            reason = module.delete("event-junkie/bff", list(group), budget, 0)
        except SystemExit as stop:
            died = str(stop.code)
    return reason, died, tried, [p for p in pauses if p], budget.used


def main():
    argparse.ArgumentParser(description=__doc__.split("\n\n")[0]).parse_args()
    m = load()
    checks = 0

    def check(condition, message):
        nonlocal checks
        checks += 1
        if not condition:
            sys.exit(f"FAIL: {message}")

    r = Registry()
    release = r.image("1.0.0", 1)
    old = r.image("1.0.1-snapshot.1", 2)
    staging = r.image("1.0.1-snapshot.2", 3)
    newest = r.image("1.0.1-snapshot.3", 4)
    kept, groups = r.plan(m, keep=1)

    check(len(groups) == 2, f"two old snapshots go, got {len(groups)}")
    check(groups[0][-1] == old["index"], "the oldest snapshot goes first, its index last")
    check(
        set(groups[0]) == set(old.values()),
        "a snapshot goes with its platforms, attestation, signature and referrer tag",
    )
    check(set(release.values()) <= kept, "a release and everything it references stays")
    check(set(newest.values()) <= kept, "the newest snapshot stays")

    kept, groups = r.plan(m, keep=1, protected={"1.0.1-snapshot.2"})
    check(set(staging.values()) <= kept, "a snapshot a cluster runs stays, however old")
    check([g[-1] for g in groups] == [old["index"]], "only the unprotected old snapshot goes")

    everything, order = list(r.versions), groups[0]
    for cut in range(1, len(order)):
        r.versions = [v for v in everything if v["id"] not in order[:cut]]
        _, again = r.plan(m, keep=1, protected={"1.0.1-snapshot.2"})
        check(again == [order[cut:]], f"a run cut short after {cut} deletes continues with the rest, got {again}")

    r = Registry()
    r.add("shared/amd64")
    r.image("2.0.0", 1, shared=["shared/amd64"])
    r.image("2.0.1-snapshot.1", 2, shared=["shared/amd64"])
    r.image("2.0.1-snapshot.2", 3)
    stray = r.add("stray-untagged")
    kept, groups = r.plan(m, keep=1)
    shared_id = 1
    check(shared_id in kept, "a child a release shares with a deleted snapshot stays")
    check(shared_id not in groups[0], "the shared child is not in the delete group")
    check(
        stray not in kept and all(stray not in g for g in groups),
        "an untagged version nothing deleted references is left alone",
    )

    r = Registry()
    r.image("3.0.1-snapshot.1", 1, shared=["twice"])
    r.image("3.0.1-snapshot.2", 2, shared=["twice"])
    r.add("twice")
    r.image("3.0.1-snapshot.3", 3)
    kept, groups = r.plan(m, keep=1)
    flat = [i for g in groups for i in g]
    check(len(flat) == len(set(flat)), "a child two deleted snapshots share is deleted once")

    budget = m.Budget(3)
    check(budget.spend() and budget.spend(2) and not budget.spend(), "the budget refuses the call that would pass it")

    error_500 = "gh: Internal server error. (HTTP 500)"
    reason, died, tried, pauses, used = run_delete(m, [error_500, "", ""], group=(1, 2))
    check((reason, died) == ("", None), f"a 500 that recovers finishes the group, got {reason or died}")
    check(tried == [1, 1, 2] and used == 3, f"the same version is tried again, each try counted, got {tried}, {used}")

    reason, died, tried, pauses, used = run_delete(m, [error_500] * 3, group=(1, 2))
    check(died is None and "HTTP 500" in reason, f"a 500 on every try stops early and names the error, got {reason}")
    check(tried == [1, 1, 1] and used == 3, f"three tries, and the next version is not touched, got {tried}, {used}")
    check(len(pauses) == 2 and pauses[0] < pauses[1], f"the pause grows between the tries, got {pauses}")

    reason, died, tried, _, _ = run_delete(m, ["gh: HTTP 502", "gh: Not Found (HTTP 404)"])
    check((reason, died) == ("", None), "a 5xx whose delete went through answers 404 next, and counts as deleted")

    reason, died, tried, _, _ = run_delete(m, ["gh: Forbidden (HTTP 403)"])
    check(died and "HTTP 403" in died and tried == [1], f"a 403 ends the run red on the first try, got {died}")

    reason, died, tried, _, used = run_delete(m, [error_500, ""], group=(1, 2), limit=2)
    check(died is None and "budget of 2" in reason, f"retries that use up the budget stop the run early, got {reason}")
    check(tried == [1, 1] and used == 2, f"no call goes past the budget, got {tried}, {used}")

    reason, died, tried, _, _ = run_delete(m, [error_500, "gh: API rate limit exceeded (HTTP 403)"])
    check(died is None and "rate limit" in reason, f"a rate limit on a retry stops early, got {reason or died}")

    print(f"ok: {checks} checks")


if __name__ == "__main__":
    main()

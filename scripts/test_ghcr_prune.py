#!/usr/bin/env python3
"""Asserts that ghcr-prune.py deletes an old snapshot with its children and referrer tag, and never a
version that something kept references (#6595).

Usage:
    python3 scripts/test_ghcr_prune.py

A plain script, not pytest: it counts its checks and exits non-zero on the first failure.
validate-python.yml runs it. Reaches no network and writes nothing.
"""

import argparse
import importlib.util
import pathlib
import sys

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

    print(f"ok: {checks} checks")


if __name__ == "__main__":
    main()

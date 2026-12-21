#!/usr/bin/env python3
"""Delete old snapshot versions from the GHCR packages release.yml publishes on every merge (#6595).

Usage:
    scripts/ghcr-prune.py                                   # list what would go, for all five packages
    scripts/ghcr-prune.py charts/event-junkie               # one package
    scripts/ghcr-prune.py --apply --max-calls 900           # delete, stopping before 900 API calls

Keeps every version with a tag that is not a snapshot (each `X.Y.Z` release, `latest`), the newest
--keep snapshots by creation time, and every version a cluster resolves (scripts/deployed-versions.sh).
Everything a kept version references is kept too.

**Most versions are untagged, and many of them are in use.** An image is an index whose children are
untagged versions: one manifest per platform, plus the buildx SBOM and provenance manifests (#443).
The `sha256-<digest>` tag is the referrers fallback that holds the signature of that digest. So a
snapshot goes with its children and its referrer tag, each version before the one that names it and
the index last: a run cut short leaves the index, and the next run finds the rest from it. An untagged
version that no deleted snapshot references is not touched, only counted.

**The budget is in API calls** because a workflow's GITHUB_TOKEN gets 1,000 an hour per repository;
listing and deleting both count, registry reads do not. ghcr-prune.yml runs daily, so a backlog
clears over several runs (the operator's decision on #6595). A rate limit, or a 5xx on three tries in a
row, stops the run early with exit 0, as the budget does. Any other error exits 1.

Requires gh, authenticated with delete rights for --apply. Without --apply it changes nothing.
"""

import argparse
import concurrent.futures
import json
import pathlib
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

ORG = "enorm-labs"
REGISTRY = "ghcr.io"
PACKAGES = [
    "charts/event-junkie",
    "event-junkie/bff",
    "event-junkie/importer",
    "event-junkie/frontend",
    "event-junkie/injector",
]
SNAPSHOT = re.compile(r"-snapshot\.")
REFERRER = re.compile(r"^sha256-[0-9a-f]{64}$")
ACCEPT = ", ".join(
    [
        "application/vnd.oci.image.index.v1+json",
        "application/vnd.docker.distribution.manifest.list.v2+json",
        "application/vnd.oci.image.manifest.v1+json",
        "application/vnd.docker.distribution.manifest.v2+json",
    ]
)
SERVER_ERROR = re.compile(r"\bHTTP 5\d\d\b")
# Seconds before the second and the third try of a delete that GitHub answered with a 5xx.
RETRY_PAUSES = (10, 30)
REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent


def plan(versions, children_of, keep, protected_tags):
    """What to keep and what to delete, as version ids.

    [versions]: dicts with id, name (the digest), tags and created_at. [children_of]: digest -> the
    digests its index names, empty for a plain manifest. [protected_tags]: tags kept whatever they are.
    Returns (kept_ids, groups), each group a list of ids for one deleted snapshot with its index last,
    oldest snapshot first.
    """
    by_digest = {v["name"]: v for v in versions}
    by_tag = {t: v for v in versions for t in v["tags"]}

    def closure(digest):
        """[digest], its children, and the referrer tags of each, transitively, each after what names it."""
        seen, stack = [], [digest]
        while stack:
            d = stack.pop()
            if d in seen or d not in by_digest:
                continue
            seen.append(d)
            stack.extend(children_of(d))
            referrer = by_tag.get("sha256-" + d.removeprefix("sha256:"))
            if referrer:
                stack.append(referrer["name"])
        return seen

    def is_snapshot(v):
        return v["tags"] and all(SNAPSHOT.search(t) for t in v["tags"])

    snapshots = sorted((v for v in versions if is_snapshot(v)), key=lambda v: v["created_at"], reverse=True)
    roots = [v for v in snapshots[:keep]]
    roots += [v for v in versions if v["tags"] and not is_snapshot(v) and not all(REFERRER.match(t) for t in v["tags"])]
    roots += [v for v in snapshots[keep:] if set(v["tags"]) & protected_tags]
    kept = set()
    for v in roots:
        kept.update(closure(v["name"]))

    groups = []
    for v in reversed(snapshots[keep:]):
        if v["name"] in kept:
            continue
        # Reversed, so the index is last and a signature goes before its referrer tag: a run cut short
        # leaves whatever names the rest, and the next run finds it from there.
        digests = [d for d in reversed(closure(v["name"])) if d not in kept]
        groups.append([by_digest[d]["id"] for d in digests])
        # A child two deleted snapshots share is deleted once.
        kept.update(digests)
    kept_ids = {by_digest[d]["id"] for d in kept if d in by_digest} - {i for g in groups for i in g}
    return kept_ids, groups


class Budget:
    def __init__(self, limit):
        self.limit, self.used = limit, 0

    def spend(self, n=1):
        if self.limit and self.used + n > self.limit:
            return False
        self.used += n
        return True


def gh(args):
    out = subprocess.run(["gh", "api", *args], capture_output=True, text=True)
    return out.returncode, out.stdout, out.stderr


def list_versions(package, budget, pace):
    """Every version of [package], one page at a time so each page is counted against the budget."""
    path = f"/orgs/{ORG}/packages/container/{urllib.parse.quote(package, safe='')}/versions"
    versions, page = [], 1
    while True:
        if not budget.spend():
            return None
        out = subprocess.run(["gh", "api", f"{path}?per_page=100&page={page}"], capture_output=True, text=True)
        if out.returncode != 0:
            sys.exit(f"ghcr-prune.py: {package}: listing page {page} failed: {out.stderr.strip()}")
        batch = json.loads(out.stdout)
        versions += [
            {
                "id": v["id"],
                "name": v["name"],
                "tags": v["metadata"]["container"]["tags"],
                "created_at": v["created_at"],
            }
            for v in batch
        ]
        if len(batch) < 100:
            return versions
        page += 1
        time.sleep(pace)


def registry_token(package):
    url = f"https://{REGISTRY}/token?scope=repository:{ORG}/{package}:pull&service={REGISTRY}"
    with urllib.request.urlopen(url, timeout=30) as response:
        return json.load(response)["token"]


def manifest_children(package, token, digest):
    """The digests an index names, or [] for a plain manifest or one the registry no longer has."""
    request = urllib.request.Request(
        f"https://{REGISTRY}/v2/{ORG}/{package}/manifests/{digest}",
        headers={"Authorization": f"Bearer {token}", "Accept": ACCEPT},
    )
    for attempt in range(5):
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                return [m["digest"] for m in json.load(response).get("manifests", [])]
        except urllib.error.HTTPError as error:
            if error.code == 404:
                return []
            if attempt == 4:
                raise
        # A dropped connection (RemoteDisconnected) is an OSError, not a URLError.
        except OSError:
            if attempt == 4:
                raise
        time.sleep(2**attempt)
    return []


def deployed_versions():
    out = subprocess.run([str(REPO_ROOT / "scripts" / "deployed-versions.sh")], capture_output=True, text=True)
    if out.returncode != 0:
        sys.exit(f"ghcr-prune.py: deployed-versions.sh failed, so nothing is safe to delete: {out.stderr.strip()}")
    versions = {line.split()[1] for line in out.stdout.splitlines() if len(line.split()) == 2}
    if not versions or "(none)" in versions:
        sys.exit("ghcr-prune.py: deployed-versions.sh named no version for some cluster; refusing to delete")
    return versions


def main():
    parser = argparse.ArgumentParser(
        description="Delete old snapshot versions from GHCR (#6595).",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog=__doc__.split("\n\n", 1)[1],
    )
    parser.add_argument("packages", nargs="*", default=PACKAGES, help="packages, default all five")
    parser.add_argument("--apply", action="store_true", help="delete; without it, only list")
    parser.add_argument("--keep", type=int, default=100, help="snapshots to keep per package (default 100)")
    parser.add_argument("--max-calls", type=int, default=0, help="stop before this many GitHub API calls (0: no limit)")
    parser.add_argument("--max-snapshots", type=int, default=0, help="delete at most this many snapshots (0: no limit)")
    parser.add_argument(
        "--pace",
        type=float,
        default=0.45,
        help="seconds between API calls with --apply (default 0.45; 4 keeps a GITHUB_TOKEN under 1,000 an hour)",
    )
    args = parser.parse_args()

    for package in args.packages:
        if package not in PACKAGES:
            sys.exit(f"ghcr-prune.py: {package} is not one of {', '.join(PACKAGES)}")

    budget = Budget(args.max_calls)
    protected = deployed_versions()
    print(f"Protected because a cluster resolves them: {', '.join(sorted(protected))}")
    snapshots_left = args.max_snapshots or None
    totals = {"snapshots": 0, "deleted": 0}
    stopped = ""

    for package in args.packages:
        versions = list_versions(package, budget, args.pace if args.apply else 0)
        if versions is None:
            stopped = f"the budget of {args.max_calls} API calls ran out while listing {package}"
            break
        token = registry_token(package)
        indexes = [v["name"] for v in versions if v["tags"]]
        with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
            fetched = pool.map(manifest_children, [package] * len(indexes), [token] * len(indexes), indexes)
            children = dict(zip(indexes, fetched, strict=True))
        kept, groups = plan(versions, lambda d, c=children: c.get(d, []), args.keep, protected)
        untouched = len(versions) - len(kept) - sum(len(g) for g in groups)
        print(
            f"\n{package}: {len(versions)} versions; keep {len(kept)}; delete {len(groups)} snapshots "
            f"with {sum(len(g) for g in groups)} versions; {untouched} untagged versions left untouched"
        )
        by_id = {v["id"]: v for v in versions}
        for group in groups[:3]:
            index = by_id[group[-1]]
            print(f"  e.g. {', '.join(index['tags'])} ({index['created_at'][:10]}): {len(group)} versions")

        for group in groups:
            if snapshots_left == 0:
                stopped = f"--max-snapshots {args.max_snapshots} reached"
                break
            if args.max_calls and budget.used + len(group) > args.max_calls:
                stopped = f"the budget of {args.max_calls} API calls is spent"
                break
            if args.apply:
                stopped = delete(package, group, budget, args.pace)
                if stopped:
                    break
            else:
                budget.used += len(group)
            totals["deleted"] += len(group)
            totals["snapshots"] += 1
            if snapshots_left:
                snapshots_left -= 1
        if stopped:
            break

    verb = "Deleted" if args.apply else "Dry run, nothing deleted. Would delete"
    print(f"\n{verb}: {totals['snapshots']} snapshots, {totals['deleted']} versions, in {budget.used} API calls.")
    if stopped:
        print(f"Stopped early: {stopped}. The next run continues from the oldest snapshot left.")


def delete(package, group, budget, pace):
    """Delete one snapshot's versions, index last. Returns why it stopped, or "" when it finished."""
    path = f"/orgs/{ORG}/packages/container/{urllib.parse.quote(package, safe='')}/versions"
    for version_id in group:
        for pause in (*RETRY_PAUSES, None):
            # main() checked that the group fits, but not the retries.
            if not budget.spend():
                return f"the budget of {budget.limit} API calls is spent"
            code, _, err = gh(["-X", "DELETE", f"{path}/{version_id}"])
            if code != 0 and "rate limit" in err.lower():
                return f"GitHub answered with a rate limit after {budget.used} calls"
            if code == 0 or not SERVER_ERROR.search(err):
                break
            if pause is None:
                tries = len(RETRY_PAUSES) + 1
                return f"{package}: deleting version {version_id} failed {tries} times in a row: {err.strip()}"
            print(f"  version {version_id}: {err.strip()}; next try in {pause} seconds")
            time.sleep(pause)
        # 404: a child two snapshots shared, deleted with the first, or a 5xx whose delete went through.
        if code != 0 and "404" not in err:
            sys.exit(f"ghcr-prune.py: {package}: deleting version {version_id} failed: {err.strip()}")
        time.sleep(pace)
    return ""


if __name__ == "__main__":
    main()

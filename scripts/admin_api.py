#!/usr/bin/env python3
"""The importer's admin API through the forward `scripts/ej.sh up <env>` opens: its URL, a GET, a call with a JSON
body, every page of a list, the importer's URL for `local`, `staging` or `production`, and the refusal when a
cluster's port holds another's forward. `http_request` is also the JSON call a script sends to an outside API, and
`http_text` the GET that reads a page as text.

Usage:
    import admin_api    # from a sibling script, after sys.path.insert(0, <scripts/>)

Imported, not run: run alone it prints this help. Standard library only, so a script that imports it stays one too.
"""

import argparse
import json
import subprocess
import sys
import time
import urllib.request

PORTS = {"staging": 18081, "production": 28081}
LOCAL_PORT = 8081
ENVS = ("local", *PORTS)
EXIT_FOREIGN_FORWARD = 2
PAGE_SIZE = 100
# Sized well above the events table, the longest list a script pages in full (#7715).
MAX_PAGES = 1000


def base_url(env: str) -> str:
    return f"http://localhost:{PORTS[env]}/api/admin"


def forward_is_ours(env: str) -> bool:
    """Whether a port-forward to the importer on this environment's port runs under its kube context."""
    listing = subprocess.run(["ps", "-eo", "args"], capture_output=True, text=True).stdout
    return any(
        "port-forward" in line and f"event-junkie-{env}" in line and f"{PORTS[env]}:8081" in line
        for line in listing.splitlines()
    )


def forward_refusal(env: str) -> str | None:
    """Why a script must not talk to [env], or None when the forward on its port is that environment's.

    `local` has no forward, so it is never refused.
    """
    if env == "local" or forward_is_ours(env):
        return None
    return f"No event-junkie-{env} forward holds port {PORTS[env]}. Run: scripts/ej.sh up {env}"


def importer_url(env: str) -> str:
    return f"http://localhost:{LOCAL_PORT if env == 'local' else PORTS[env]}"


def add_env_argument(parser: argparse.ArgumentParser, default: str = "local") -> None:
    parser.add_argument(
        "--env",
        choices=ENVS,
        default=default,
        help=f"the importer: local on {LOCAL_PORT}, or a cluster through `scripts/ej.sh up <env>` (default {default})",
    )


def importer_for(env: str) -> str:
    """The importer's URL for [env]. Prints the refusal and exits 2 when a cluster's port holds another's forward."""
    if refusal := forward_refusal(env):
        print(refusal, file=sys.stderr)
        raise SystemExit(EXIT_FOREIGN_FORWARD)
    return importer_url(env)


def http_request(url: str, method: str = "GET", body=None, *, headers: dict | None = None, timeout: int = 30):
    """A JSON call, with a body for a write; `{}` for an empty answer. `headers` names the caller to an outside API."""
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method, headers=headers or {})
    req.add_header("Accept", "application/json")
    if data:
        req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read().decode() or "{}")


def http_text(url: str, *, headers: dict | None = None, timeout: int = 30) -> str:
    """A GET that reads the answer as text, in the charset it declares, UTF-8 when it declares none."""
    with urllib.request.urlopen(urllib.request.Request(url, headers=headers or {}), timeout=timeout) as r:
        return r.read().decode(r.headers.get_content_charset() or "utf-8", errors="replace")


def http_get(url: str):
    """A GET with twice the time, for a full page of a long listing."""
    return http_request(url, timeout=60)


class PartialListing(SystemExit):
    """A listing read short of its `totalElements`, or past its page cap. Uncaught, it prints and exits 1."""


def pages(get, url: str, max_pages: int = MAX_PAGES, pause: float = 0.0) -> list:
    """Every row of a paged list, or `PartialListing`. `get` is the GET to call, so a test can pass a stub.

    The count is checked because a first page and a complete list look alike: see #810.
    """
    rows, page, separator = [], 0, "&" if "?" in url else "?"
    while True:
        body = get(f"{url}{separator}page={page}&size={PAGE_SIZE}")
        total = body["totalElements"]
        rows += body["content"]
        if not body["content"] or len(rows) >= total:
            break
        page += 1
        if page >= max_pages:
            raise PartialListing(f"Stopped after {max_pages} pages of {url}. The listing is not terminating.")
        time.sleep(pause)
    if len(rows) != total:
        raise PartialListing(f"Read {len(rows)} of {total} from {url}. Refusing to act on a partial listing.")
    return rows


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.parse_args()
    parser.print_help()

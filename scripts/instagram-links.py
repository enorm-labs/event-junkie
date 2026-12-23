#!/usr/bin/env python3
"""Lists the stored venue and promoter Instagram links whose account Instagram's API cannot read (#7089).

    python3 scripts/instagram-links.py                  # production, over `scripts/ej.sh up production`
    python3 scripts/instagram-links.py --limit 10       # ask for 10 accounts at most, then stop
    python3 scripts/instagram-links.py --fresh          # ask again for the accounts already read today

Read-only. It asks Business Discovery (ADR-048) for each account once, with the keychain item `instagram-token`.
The API gives one error for a dead handle and for a personal account, so a listed account is a question and no
finding: a person opens it in the app. An account confirmed as right goes into `docs/instagram/unreadable.tsv`, and no
run lists it again.

The nightly Instagram pass shares the rate limit, so the run stops when Meta reports 75 % of it used. Today's answers
are kept in `~/.local/state/event-junkie/instagram/links.tsv`, beside post-slides.py's posts, and the next run goes
on from there.

Exit code: 0 with nothing to look at, 1 with an account to look at, 2 when the run stopped before the end.
"""

import argparse
import concurrent.futures
import datetime
import importlib.util
import json
import pathlib
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from admin_api import add_env_argument, http_get, importer_for, pages  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parent.parent
CONFIRMED = ROOT / "docs/instagram/unreadable.tsv"
ANSWERS = pathlib.Path.home() / ".local/state/event-junkie/instagram/links.tsv"
GRAPH = "https://graph.facebook.com/v26.0/17841471622815307"
UNREADABLE = 110
MAX_USAGE = 75
AT_ONCE = 8
ANSWER_FIELDS = ("handle", "state", "date")
CONFIRMED_FIELDS = ("handle", "note", "confirmed")


class Stopped(Exception):
    """The API answered with something other than an account or error 110, so the run says nothing about the rest."""


def load_follow():
    # The hyphen in the file name rules out a plain import. instagram-follow.py owns the handle and the TSV reader.
    spec = importlib.util.spec_from_file_location("instagram_follow", ROOT / "scripts/instagram-follow.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


follow = load_follow()


def usage(headers):
    """The highest share of a rate limit, in percent, that Meta's two usage headers report."""
    entries = [json.loads(headers.get("x-app-usage") or "{}")]
    for group in json.loads(headers.get("x-business-use-case-usage") or "{}").values():
        entries += group
    return max((e.get(k) or 0 for e in entries for k in ("call_count", "total_cputime", "total_time")), default=0)


def verdict(status, body):
    """`alive` or `unreadable`. Any other answer stops the run: an expired token must not make a link look dead."""
    if status == 200 and (body.get("business_discovery") or {}).get("username"):
        return "alive"
    error = body.get("error") or {}
    if error.get("code") == UNREADABLE:
        return "unreadable"
    raise Stopped(f"Graph error {error.get('code')}/{error.get('error_subcode')}: {error.get('message')}")


def ask(handle, token):
    """What the API says about [handle], and the usage it reports."""
    query = urllib.parse.urlencode({"fields": f"business_discovery.username({handle}){{username}}"})
    request = urllib.request.Request(f"{GRAPH}?{query}", headers={"Authorization": f"Bearer {token}"})
    try:
        with urllib.request.urlopen(request, timeout=30) as answer:
            return verdict(answer.status, json.loads(answer.read())), usage(answer.headers)
    except urllib.error.HTTPError as e:
        try:
            body = json.loads(e.read())
        except ValueError:
            raise Stopped(f"HTTP {e.code} without a JSON answer") from e
        return verdict(e.code, body), usage(e.headers)
    except (urllib.error.URLError, TimeoutError) as e:
        raise Stopped(f"no answer: {e}") from e


def check(handles, known, ask_for, save, limit=None):
    """Asks for each handle that [known] does not hold, some at once, and saves after each batch, so the usage is read
    before the next one. Returns why it stopped early, or None, and the highest usage."""

    def answer(handle):
        try:
            return ask_for(handle)
        except Stopped as e:
            return e

    open_ones = [h for h in handles if h not in known]
    asked_for = open_ones[:limit]
    highest = 0
    with concurrent.futures.ThreadPoolExecutor(AT_ONCE) as pool:
        for start in range(0, len(asked_for), AT_ONCE):
            batch = asked_for[start : start + AT_ONCE]
            answers = dict(zip(batch, pool.map(answer, batch), strict=True))
            refused = {h: a for h, a in answers.items() if isinstance(a, Stopped)}
            read = {h: a for h, a in answers.items() if h not in refused}
            known.update({h: state for h, (state, _) in read.items()})
            save(known)
            highest = max([highest, *(used for _, used in read.values())])
            if refused:
                handle, why = next(iter(refused.items()))
                return f"{handle}: {why}", highest
            if highest >= MAX_USAGE and start + AT_ONCE < len(open_ones):
                return f"Meta reports {highest} % of the rate limit used", highest
    return (f"the limit of {limit} accounts" if len(asked_for) < len(open_ones) else None), highest


def stored_links(admin):
    """The (type, name, slug, link, website) rows of the venues and promoters with an Instagram link."""
    return [
        (kind, x["name"], x["slug"], x["instagramUrl"], x.get("websiteUrl") or "")
        for kind, path in (("venue", "venues"), ("promoter", "promoters"))
        for x in admin(path)
        if x.get("instagramUrl")
    ]


def by_account(rows):
    """The rows by account in lower case. A link that names no account is under the empty string."""
    accounts = {}
    for row in rows:
        accounts.setdefault((follow.handle(row[3]) or "").lower(), []).append(row)
    return accounts


def to_look_at(accounts, known, confirmed):
    """The rows a person opens: an account the API cannot read and nobody confirmed, and a link to no account."""
    return [
        row
        for handle, rows in accounts.items()
        if not handle or (known.get(handle) == "unreadable" and handle not in confirmed)
        for row in rows
    ]


def read_token():
    command = ["security", "find-generic-password", "-s", "instagram-token", "-w"]
    found = subprocess.run(command, capture_output=True, text=True)
    if found.returncode or not found.stdout.strip():
        raise SystemExit("No keychain item instagram-token. Run: scripts/instagram-page-token.sh")
    return found.stdout.strip()


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    add_env_argument(parser, default="production")
    parser.add_argument("--limit", type=int, help="ask for this many accounts at most")
    parser.add_argument("--fresh", action="store_true", help="ask again for the accounts already read today")
    args = parser.parse_args(argv)

    importer, token, today = importer_for(args.env), read_token(), str(datetime.date.today())
    accounts = by_account(stored_links(lambda path: pages(http_get, f"{importer}/api/admin/{path}")))
    saved = [] if args.fresh else follow.read_tsv(ANSWERS, ANSWER_FIELDS)
    known = {row["handle"]: row["state"] for row in saved if row["date"] == today}
    handles = [h for h in accounts if h]

    def save(answers):
        rows = [{"handle": h, "state": s, "date": today} for h, s in answers.items()]
        follow.write_tsv(ANSWERS, ANSWER_FIELDS, rows)

    stopped, highest = check(handles, known, lambda handle: ask(handle, token), save, args.limit)
    confirmed = {row["handle"] for row in follow.read_tsv(CONFIRMED, CONFIRMED_FIELDS)}
    rows = to_look_at(accounts, known, confirmed)
    alive = sum(known.get(h) == "alive" for h in handles)
    asked = sum(h in known for h in handles)
    print(f"{len(handles)} accounts, {asked} read, {alive} alive, {len(rows)} links to look at. Usage {highest} %")
    for row in rows:
        print("\t".join(row))
    if stopped:
        print(
            f"Stopped early, {len(handles) - asked} accounts not read: {stopped}. Run it again later.", file=sys.stderr
        )
        return 2
    return 1 if rows else 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""Asserts that admin_api.pages() reads every page and refuses a partial listing (#810, #5642), and that the forward
guard accepts only this environment's forward on its port, and the local importer with no forward at all, and
what `http_request`, `http_get` and `http_text` put on the wire and read back.

Usage:
    python3 scripts/test_admin_api.py

A plain script, not pytest: it counts its checks and exits non-zero on the first failure.
validate-python.yml runs it. Reaches no network.
"""

import argparse
import contextlib
import email.message
import io
import pathlib
import sys
from unittest import mock

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import admin_api  # noqa: E402


def listing(rows, total=None, asked=None):
    """A fake paged list of [rows] that reports [total] as totalElements, 100 to a page."""

    def get(url):
        if asked is not None:
            asked.append(url)
        page = int(url.split("page=")[1].split("&")[0])
        return {"content": rows[page * 100 : (page + 1) * 100], "totalElements": len(rows) if total is None else total}

    return get


def refusal(get, **kwargs):
    try:
        admin_api.pages(get, "http://x/api/admin/venues", **kwargs)
    except admin_api.PartialListing as error:
        return str(error)
    return None


def ps(*lines):
    """A fake `ps -eo args` that lists [lines]."""
    return mock.patch.object(admin_api.subprocess, "run", return_value=mock.Mock(stdout="\n".join(lines)))


def opened(calls, answer=b'{"a": 1}'):
    """A fake `urlopen` that records each request with its timeout and answers [answer]."""

    def urlopen(request, timeout):
        calls.append((request, timeout))
        return contextlib.closing(io.BytesIO(answer))

    return mock.patch.object(admin_api.urllib.request, "urlopen", urlopen)


def served(body: bytes, content_type: str, calls):
    """A fake `urlopen` that answers [body] under [content_type] and records each request with its timeout."""

    def urlopen(request, timeout):
        calls.append((request, timeout))
        answer = io.BytesIO(body)
        answer.headers = email.message.Message()
        answer.headers["Content-Type"] = content_type
        return answer

    return mock.patch.object(admin_api.urllib.request, "urlopen", urlopen)


def main() -> int:
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    checks = 0

    def check(condition, message):
        nonlocal checks
        if not condition:
            print(f"FAIL: {message}")
            sys.exit(1)
        checks += 1

    rows = list(range(250))
    asked = []
    check(admin_api.pages(listing(rows, asked=asked), "http://x/a") == rows, "every row of three pages, in order")
    check(len(asked) == 3, "the reading stops at totalElements")
    check(asked[0] == "http://x/a?page=0&size=100", "a URL without a query gets one")

    asked = []
    admin_api.pages(listing([1], asked=asked), "http://x/a?sort=name,asc")
    check(asked == ["http://x/a?sort=name,asc&page=0&size=100"], "a URL with a query gets the page parameters appended")

    check(admin_api.pages(listing([]), "http://x/a") == [], "an empty list is read as empty")

    events = list(range(20_850))
    check(admin_api.pages(listing(events), "http://x/events") == events, "209 pages fit the default cap")

    message = refusal(listing(rows[:150], total=250))
    check(message == "Read 150 of 250 from http://x/api/admin/venues. Refusing to act on a partial listing.", "short")
    check(refusal(listing(rows, total=150)) is not None, "a read longer than the total is refused too")

    message = refusal(listing(rows), max_pages=2)
    check(message is not None and message.startswith("Stopped after 2 pages"), "the page cap is a refusal")

    check(issubclass(admin_api.PartialListing, SystemExit), "uncaught, a refusal exits instead of printing a traceback")

    with mock.patch.object(admin_api.time, "sleep") as sleep:
        admin_api.pages(listing(rows), "http://x/a", pause=0.5)
    check(sleep.call_count == 2 and sleep.call_args.args == (0.5,), "the pause falls between pages, not after the last")

    ours = "kubectl --context event-junkie-staging port-forward svc/importer 18081:8081"
    with ps("bash", ours):
        check(admin_api.forward_is_ours("staging"), "the staging forward on 18081 is staging's")
        check(admin_api.forward_refusal("staging") is None, "no refusal when the forward is ours")
    with ps("kubectl --context event-junkie-production port-forward svc/importer 18081:8081"):
        check(not admin_api.forward_is_ours("staging"), "production's context on the staging port is refused")
    with ps(ours):
        check(not admin_api.forward_is_ours("production"), "a forward on another port is not production's")
    with ps():
        message = admin_api.forward_refusal("production")
    check(message == "No event-junkie-production forward holds port 28081. Run: scripts/ej.sh up production", message)

    urls = [admin_api.importer_url(env) for env in admin_api.ENVS]
    expected = ["http://localhost:8081", "http://localhost:18081", "http://localhost:28081"]
    check(urls == expected, f"importer URLs {urls}")
    check(set(admin_api.PORTS) == {"staging", "production"}, "PORTS offers local to the scripts that choose from it")
    with ps() as run:
        check(admin_api.forward_refusal("local") is None, "the local importer is never refused")
        check(admin_api.importer_for("local") == "http://localhost:8081", "local resolves without a forward")
    check(not run.called, "the local importer is checked against ps")
    with ps(ours):
        check(admin_api.importer_for("staging") == "http://localhost:18081", "staging's own forward resolves")
    with ps(), contextlib.redirect_stderr(io.StringIO()) as err:
        try:
            admin_api.importer_for("staging")
            code = None
        except SystemExit as exit_:
            code = exit_.code
    check(code == 2 and "scripts/ej.sh up staging" in err.getvalue(), f"a foreign forward exits {code}, not 2")

    calls = []
    with opened(calls):
        got = admin_api.http_request("http://x/a", method="PUT", body={"b": 2}, headers={"User-Agent": "ej"})
    sent, timeout = calls[0]
    check(got == {"a": 1}, "the answer is the decoded body")
    check(sent.get_method() == "PUT" and sent.data == b'{"b": 2}', "a write carries its method and its JSON body")
    check(sent.get_header("Content-type") == "application/json", "a body names its content type")
    check(sent.get_header("Accept") == "application/json", "every call asks for JSON")
    check(sent.get_header("User-agent") == "ej", "a caller's header is sent")
    check(timeout == 30, "a call waits 30 seconds")

    calls = []
    with opened(calls, answer=b""):
        got = admin_api.http_request("http://x/a")
    sent, _ = calls[0]
    check(got == {}, "an empty answer is an empty object")
    check(sent.get_method() == "GET" and sent.data is None, "a call without a body is a GET")
    check(sent.get_header("Content-type") is None, "no body, no content type")

    calls = []
    with opened(calls):
        admin_api.http_get("http://x/a")
    sent, timeout = calls[0]
    check(sent.get_method() == "GET" and timeout == 60, "http_get is a GET that waits 60 seconds")
    check(sent.get_header("Accept") == "application/json", "http_get asks for JSON too")

    calls = []
    with served("Größe".encode("latin-1"), "text/html; charset=iso-8859-1", calls):
        text = admin_api.http_text("http://x/page", headers={"User-Agent": "event-junkie-test"})
    sent, timeout = calls[0]
    check(text == "Größe", "http_text decodes in the charset the answer declares")
    check(sent.get_header("User-agent") == "event-junkie-test" and timeout == 30, "http_text sends headers, 30 s")
    with served("Größe".encode(), "text/html", []):
        check(admin_api.http_text("http://x/page") == "Größe", "http_text reads UTF-8 when no charset is declared")

    print(f"admin-api: {checks} checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())

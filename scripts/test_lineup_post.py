#!/usr/bin/env python3
"""Asserts that lineup-post.py reads the shortcode of a post URL, tries the venue, the promoters and the acts in that
order, stops at the account that holds the post, lists the posts that name the event when none does, and never asks for
a biography or an instagram.com page.

Usage:
    python3 scripts/test_lineup_post.py

A plain script, not pytest: it counts its checks and exits non-zero on a failure.
validate-python.yml runs it. Reaches no network: both APIs are fakes.
"""

import argparse
import contextlib
import importlib.util
import io
import pathlib
import sys
import tempfile
import urllib.error
from unittest import mock

SCRIPTS = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("lineup_post", SCRIPTS / "lineup-post.py")
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)

EVENT = {
    "id": 7, "title": "Long Night", "eventDate": "2027-01-22", "venueId": 1, "promoterIds": [2],
    "artists": [{"artistId": 3}, {"artistId": 4}],
}  # fmt: skip
ROWS = {
    "venues/1": {"name": "Club", "instagramUrl": "https://www.instagram.com/the.club/"},
    "promoters/2": {"name": "Crew", "instagramUrl": "https://www.instagram.com/crew/"},
    "artists/3": {"name": "Act", "instagramUrl": "https://www.instagram.com/Act_Three/"},
    "artists/4": {"name": "Quiet", "instagramUrl": None},
}


def post(code, caption="", **extra):
    return {
        "permalink": f"https://www.instagram.com/p/{code}/", "timestamp": "2027-01-02T10:00:00+0000",
        "caption": caption, "media_type": "IMAGE", "media_url": "https://cdn.example/a", **extra,
    }  # fmt: skip


def profile(*posts):
    return {"username": "x", "media": {"data": list(posts)}}


def get(url):
    path = url.split("/api/", 1)[1]
    if path == "admin/events/7":
        return EVENT
    if path == "events/2027-01-22-club-long-night":
        return {"id": 7}
    row = ROWS.get(path.removeprefix("admin/"))
    if row is None:
        raise urllib.error.HTTPError(url, 404, "Not Found", {}, None)
    return row


def run(argv, answers, used=10):
    """main() against the fakes: (exit code, output, the handles asked for)."""
    asked, out = [], io.StringIO()

    def ask(handle, token, posts, fields):
        asked.append(handle)
        answer = answers.get(handle, "unreadable")
        if isinstance(answer, Exception):
            raise answer
        return answer, used

    with (
        mock.patch.object(m, "http_get", get),
        mock.patch.object(m, "importer_for", lambda env: "http://importer"),
        mock.patch.object(m.links, "read_token", lambda: "t"),
        mock.patch.object(m.instagram, "ask", ask),
        contextlib.redirect_stdout(out),
        contextlib.redirect_stderr(out),
    ):
        try:
            code = m.main(argv)
        except SystemExit as e:
            code = e.code
    return code, out.getvalue(), asked


def main():
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    checks, failures = 0, []

    def expect(label, got, want):
        nonlocal checks
        checks += 1
        if got != want:
            failures.append(f"{label}: got {got!r}, want {want!r}")

    url = "https://www.instagram.com/reel/AbC-1_x/?igsh=1"
    for text in (url, "https://instagram.com/p/AbC-1_x", "https://www.instagram.com/some.one/reels/AbC-1_x/"):
        expect(f"the shortcode of {text}", m.shortcode(text), "AbC-1_x")
    expect("a story has no shortcode", m.shortcode("https://www.instagram.com/stories/the.club/123/"), None)
    expect("a story is refused", run(["https://www.instagram.com/stories/x/1/", "7"], {})[0], 2)

    code, out, asked = run([url, "7"], {"the.club": profile(post("zzz")), "crew": profile(post("AbC-1_x", "Hi"))})
    expect("the promoter's post is found after the venue", (code, asked), (0, ["the.club", "crew"]))
    expect("the account and the caption are printed", ("@crew  (promoter Crew)" in out, "\nHi\n" in out), (True, True))
    expect("the media link is printed", "IMAGE  https://cdn.example/a" in out, True)
    code, _, _ = run([url, "https://event-junkie.de/en/events/2027-01-22-club-long-night"], {"crew": profile()})
    expect("a public URL names the event", code, 1)
    expect("an unknown event exits 2", run([url, "nope"], {})[0], 2)

    near = profile(post("other", "Line-up for 22.01. is out"), post("old", "Thanks for 12.01."))
    code, out, asked = run([url, "7", "--account", "@Extra"], {"the.club": near})
    expect("every account is tried once", (code, asked), (1, ["the.club", "crew", "act_three", "extra"]))
    expect("a post that names the date is listed", ("/p/other/" in out, "/p/old/" in out), (True, False))
    expect("an unreadable account is named", "@crew  unreadable" in out, True)

    code, out, asked = run([url, "7"], {"the.club": profile()}, used=m.links.MAX_USAGE)
    expect("the run stops near the rate limit", (code, asked, "Stopped early" in out), (2, ["the.club"], True))
    code, _, asked = run([url, "7"], {"the.club": m.links.Stopped("Graph error 190")})
    expect("an expired token stops the run", (code, asked), (2, ["the.club"]))

    for caption, want in (
        ("Fr 22.1. Club", True), ("22. Januar", True), ("JAN 22ND", True), ("22/01/2027", True),
        ("LONG NIGHT returns", True), ("22.10.", False), ("122.01", False), ("22 people", False),
    ):  # fmt: skip
        expect(f"{caption!r} names the event", m.names_event(caption, EVENT), want)

    video = post("v", media_type="VIDEO", media_url=None, thumbnail_url="https://cdn.example/c")
    expect("a withheld video gives its cover", m.media_of(video), [("COVER ONLY", "https://cdn.example/c")])
    slides = [{"media_type": "IMAGE", "media_url": "u1"}, {"media_type": "VIDEO", "media_url": "u2"}]
    expect("a carousel gives each slide", m.media_of(post("c", children={"data": slides})), [
        ("IMAGE", "u1"), ("VIDEO", "u2"),
    ])  # fmt: skip

    with tempfile.TemporaryDirectory() as folder:
        opened = mock.patch.object(m.urllib.request, "urlopen", lambda u, timeout: io.BytesIO(u.encode()))
        with opened:
            paths = m.save([("IMAGE", "u1"), ("VIDEO", "u2")], pathlib.Path(folder) / "new")
        saved = [(p.name, p.read_bytes()) for p in paths]
    expect("the media is saved in order", saved, [("01.jpg", b"u1"), ("02.mp4", b"u2")])

    requests = []

    class Answer(io.BytesIO):
        status, headers = 200, {}

    def urlopen(request, timeout):
        requests.append(request.full_url)
        return Answer(b'{"business_discovery": {"username": "x"}}')

    with mock.patch.object(m.instagram.urllib.request, "urlopen", urlopen):
        m.instagram.ask("the.club", "t", 5, m.MEDIA_FIELDS)
    expect("the request asks for the video", "media_url" in requests[0], True)
    expect("the request never asks for the biography", "biography" in requests[0], False)
    expect("the request goes to the Graph API", requests[0].startswith("https://graph.facebook.com/"), True)

    for failure in failures:
        print(f"FAIL {failure}")
    print(f"{checks - len(failures)}/{checks} checks passed")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())

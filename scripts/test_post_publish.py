#!/usr/bin/env python3
"""Asserts the calls post-publish.py makes, what a refused step leaves behind, and that no message holds the token.

Usage:
    python3 scripts/test_post_publish.py

A plain script, not pytest: it counts its checks and exits non-zero on the first failed run.
validate-python.yml runs it. Reaches no network, no bucket and no keychain, and writes only a temporary directory.
"""

import argparse
import datetime
import importlib.util
import io
import json
import pathlib
import subprocess
import sys
import tempfile
import urllib.error

HERE = pathlib.Path(__file__).resolve().parent
TOKEN = "IGTEST" + "x" * 60
KEYS = "AKTEST:secret"
TODAY = "2026-12-21"


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("post_publish", HERE / "post-publish.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class FakeGraph:
    """Answers as Meta does. [fails] maps a part of a path to the exception it raises."""

    def __init__(self, username="eventjunkie.berlin", status="FINISHED", fails=None):
        self.username, self.status, self.fails = username, status, fails or {}
        self.calls = []

    def __call__(self, url, method="GET", body=None, *, headers=None, timeout=None):
        self.calls.append((method, url, body, headers))
        for part, error in self.fails.items():
            if part in url:
                raise error
        if "assigned_instagram_accounts" in url:
            return {"data": [{"id": "9", "username": "other"}, {"id": "1", "username": self.username}]}
        if "status_code" in url:
            return {"status_code": self.status, "status": "what Meta says"}
        if "permalink" in url:
            return {"permalink": "https://www.instagram.com/p/x/"}
        return {"id": str(len(self.calls))}


def refusal():
    body = json.dumps({"error": {"message": "not allowed"}}).encode()
    return urllib.error.HTTPError("https://graph.facebook.com", 400, "Bad Request", {}, io.BytesIO(body))


def attempt(m, graph, storage_fails=False, post=None):
    """One `send` against the fakes: its answer or error, the bucket commands and the post file after it."""
    commands = []

    def run(command, **_):
        commands.append(command)
        failed = storage_fails and "-T" in command
        return subprocess.CompletedProcess(command, int(failed), "", "denied" if failed else "")

    with tempfile.TemporaryDirectory() as work:
        folder = pathlib.Path(work)
        source = folder / "post.json"
        source.write_text(json.dumps(post or {}), encoding="utf-8")
        for number in (1, 2, 10):
            (folder / f"slide-{number}.jpg").touch()
        meta = m.Meta(TOKEN, graph, sleep=lambda _: None)
        try:
            said = m.send(meta, m.Bucket("instagram/x", KEYS, run), source, m.slide_files(folder), "Caption", TODAY)
        except (m.Refused, OSError) as error:
            said = error
        verbs = ["rm" if "DELETE" in c else "cp" for c in commands]
        assert not any(KEYS in part for c in commands for part in c), "the storage keys show in a command"
        return said, verbs, json.loads(source.read_text(encoding="utf-8")).get("posted")


def comment(day, username="guest", replies=()):
    said = {"id": "1", "timestamp": f"2026-12-{day}T12:00:00+0000", "username": username}
    return said | ({"replies": {"data": [{"username": r} for r in replies]}} if replies else {})


def open_comments(m, *comments, **window):
    """What `unanswered` finds on 21 December for one post with [comments] and one without any."""
    posts = [{"id": "5", "permalink": "with", "comments_count": len(comments)}]
    posts.append({"id": "6", "permalink": "without", "comments_count": 0})
    asked = []

    def graph(url, method="GET", body=None, **_):
        asked.append((method, url))
        if "assigned_instagram_accounts" in url:
            return {"data": [{"id": "1", "username": m.ACCOUNT}]}
        return {"data": list(comments) if "/comments" in url else posts}

    found = m.Meta(TOKEN, graph).unanswered(datetime.datetime(2026, 12, 21, 13, tzinfo=datetime.UTC), **window)
    assert all(method == "GET" for method, _ in asked), "reading the comments writes"
    assert not any("/6/comments" in url for _, url in asked), "a post without comments is asked for them"
    return found


def main():
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    m = load()

    good = FakeGraph()
    link, storage, posted = attempt(m, good)
    created = [body for method, url, body, _ in good.calls if method == "POST" and url.endswith("/media")]
    foreign = FakeGraph(username="someone")
    foreign_said, foreign_storage, _ = attempt(m, foreign)
    broken_said, broken_storage, broken_posted = attempt(m, FakeGraph(status="ERROR"))
    stuck_said, _, _ = attempt(m, FakeGraph(status="IN_PROGRESS"))
    denied_said, denied_storage, denied_posted = attempt(m, FakeGraph(fails={"media_publish": refusal()}))
    silent_said, silent_storage, silent_posted = attempt(m, FakeGraph(fails={"media_publish": TimeoutError("late")}))
    unsent_graph = FakeGraph()
    unsent_said, unsent_storage, unsent_posted = attempt(m, unsent_graph, storage_fails=True)
    nameless = attempt(m, FakeGraph(fails={"permalink": refusal()}))
    story_graph = FakeGraph()
    _, story_storage, story_posted = attempt(m, story_graph, post={"kind": "tonight"})
    story_created = [body for method, url, body, _ in story_graph.calls if method == "POST" and url.endswith("/media")]
    with tempfile.TemporaryDirectory() as work:
        stale = pathlib.Path(work) / "post.json"
        stale.write_text(json.dumps({"kind": "tonight", "from": "2026-01-02"}), encoding="utf-8")
        try:
            m.run_publish(argparse.Namespace(post=stale, apply=True))
            stale_said = None
        except m.Refused as error:
            stale_said = error
    errors = (foreign_said, broken_said, stuck_said, denied_said, silent_said, unsent_said)

    with tempfile.TemporaryDirectory() as work:
        for name in ("slide-1.jpg", "slide-2.jpg", "cover-alt.jpg", "cover-photo.jpg"):
            (pathlib.Path(work) / name).touch()
        sent = [p.name for p in m.slide_files(pathlib.Path(work))]

    def newest(posts):
        def graph(url, *_, **__):
            if "assigned_instagram_accounts" in url:
                return {"data": [{"id": "1", "username": m.ACCOUNT}]}
            return {"data": posts}

        return m.Meta(TOKEN, graph).newest()

    late = newest([{"timestamp": "2026-12-22T23:30:00+0000", "permalink": "https://www.instagram.com/p/late/"}])
    reel = {"timestamp": "2026-12-23T20:00:00+0000", "permalink": "r", "media_product_type": "REELS"}
    past_reel = newest([reel, {"timestamp": "2026-12-20T10:00:00+0000", "permalink": "p"}])
    only_reels = newest([reel])
    with tempfile.TemporaryDirectory() as work:
        root = pathlib.Path(work)
        for name, day in (("a", "2026-12-20"), ("b", "2026-12-21"), ("c", "unconfirmed"), ("d", None)):
            (root / name).mkdir()
            (root / name / "post.json").write_text(json.dumps({"posted": day} if day else {}), encoding="utf-8")
        (root / "e").mkdir()
        (root / "e/post.json").write_text(json.dumps({"kind": "tonight", "posted": "2026-12-22"}), encoding="utf-8")
        marked = m.marked_last(root)

    checks = [
        ("the newest post's day is Berlin's", late == ("2026-12-23", "https://www.instagram.com/p/late/")),
        ("an empty account has no newest post", newest([]) is None),
        ("a reel is passed over for the post before it", past_reel == ("2026-12-20", "p")),
        ("an account of reels only has no newest post", only_reels is None),
        ("the last marked post is the latest day, not unconfirmed nor a story", marked == "2026-12-21"),
        ("a post newer than the last marked one is named", "p/late" in (m.unmarked(late, marked) or "")),
        ("a marked newest post is not named", m.unmarked(("2026-12-21", "x"), "2026-12-21") is None),
        ("the other cover and the photo are not sent", sent == ["slide-1.jpg", "slide-2.jpg"]),
        ("the post goes to our account, not to the first one", any("/1/media_publish" in c[1] for c in good.calls)),
        ("the post's link comes back", link == "https://www.instagram.com/p/x/"),
        ("a published post is marked with the day", posted == TODAY),
        ("slide 10 comes after slide 2", [b["image_url"][-6:] for b in created[:3]] == ["-1.jpg", "-2.jpg", "10.jpg"]),
        ("the carousel holds every slide and the caption", created[3]["children"].count(",") == 2),
        ("the caption goes out as written", created[3]["caption"] == "Caption"),
        ("a post is published once", sum("media_publish" in url for _, url, _, _ in good.calls) == 1),
        ("the slides are deleted after the post", storage == ["cp"] * 3 + ["rm"] * 3),
        ("no URL holds the token", all(TOKEN not in url for _, url, _, _ in good.calls)),
        ("another account's token uploads nothing", foreign_storage == [] and "someone" in str(foreign_said)),
        ("a slide Meta rejects is named", "slide 1: what Meta says" in str(broken_said)),
        ("a rejected slide leaves nothing public", broken_storage[-1] == "rm" and broken_posted is None),
        ("a slide that never finishes ends the run", "did not finish" in str(stuck_said)),
        ("a refused publish says why", "publish: not allowed" in str(denied_said)),
        ("a refused publish can be tried again", denied_posted is None and denied_storage[-1] == "rm"),
        ("a publish without an answer blocks a second run", silent_posted == m.UNCONFIRMED),
        ("a publish without an answer leaves no slide", silent_storage[-1] == "rm"),
        ("a failed upload publishes nothing", unsent_posted is None and unsent_storage == ["cp", "rm"]),
        ("a failed upload creates no container", all(method == "GET" for method, *_ in unsent_graph.calls)),
        ("a missing link does not undo the mark", nameless[2] == TODAY and "instagram.com" in nameless[0]),
        ("a comment without a reply is open", open_comments(m, comment(20), comment(21)) == [("with", 2)]),
        ("a reply from us closes a comment", open_comments(m, comment(20, replies=["x", m.ACCOUNT])) == []),
        ("a reply from somebody else does not", open_comments(m, comment(20, replies=["x"])) == [("with", 1)]),
        ("our own comment is not open", open_comments(m, comment(20, m.ACCOUNT)) == []),
        ("an old comment is not named again", open_comments(m, comment(13)) == []),
        ("one day back leaves out the day before", open_comments(m, comment(19), comment(21), days=1) == [("with", 1)]),
        ("no error holds the token", all(TOKEN not in str(e) for e in errors)),
        (
            "a story goes out as one story container, without a caption",
            story_created == [{"image_url": story_created[0]["image_url"], "media_type": "STORIES"}],
        ),
        ("a story is published once", sum("media_publish" in c[1] for c in story_graph.calls) == 1),
        ("a published story is marked and its image deleted", story_posted == TODAY and story_storage == ["cp", "rm"]),
        ("a story of another day is refused before anything", "is for 2026-01-02" in str(stale_said)),
    ]
    failed = [name for name, held in checks if not held]
    for name in failed:
        print(f"FAIL {name}")
    print(f"{len(checks) - len(failed)} of {len(checks)} checks passed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""Publishes a post that post-slides.py built to our Instagram account, through Meta's Content Publishing API.

    python3 scripts/post-publish.py token                           # once per token: store the publishing token
    python3 scripts/post-publish.py publish $IG/<post>              # dry run: build, check the token, show the post
    python3 scripts/post-publish.py publish $IG/<post> --apply
    python3 scripts/post-publish.py comments                        # read-only: posts with comments we did not answer
    python3 scripts/post-publish.py unmarked                        # read-only: a post on Instagram not marked posted

With `--apply` the post is public, so run it only after a person has looked at the slides. It builds the post again and
stops when a slide or the caption changed since the last build, because nobody has seen that one. It refuses a post that
is marked as posted.

Every post is tagged with the place Berlin: Meta takes the id of the Facebook Page of a place as `location_id`. Both the
dry run and `--apply` read that Page first, and stop when its name is not Berlin. Meta takes no music for a feed post:
the operator adds it in the app, Edit then Replace Audio, right after the post is live.

`publish` refuses a `tonight` story. Meta takes no link sticker for a story, and Instagram adds none to a story that is
already live, so the operator uploads `slide-1.jpg` in the app with its sticker, then runs `post-slides.py posted`. A
story is not on the profile grid, so `unmarked` leaves it out.

Meta fetches each slide from a public URL. The slides go to the public bucket of our own images under `instagram/` and
are deleted at the end, also after a failure. The keys come from the keychain items `infra/.envrc` loads too.

`comments` counts the comments of the last 7 days, or of `--days`, that have no reply from us, and links their posts. A
like is no reply: Meta does not say what we liked. It prints no name and no text: what people write to us is for the
operator to read, in the app.

$IG is `~/.local/state/event-junkie/instagram`, where post-slides.py keeps the posts. `unmarked` compares the newest
post on the account with the last post marked as posted under `$IG/`. A post uploaded in the app and never marked
leaves the turn of the covers one behind, so it names that post. A reel is posted in the app and has no cover in that
turn, so `unmarked` passes over it.

The token belongs to an app of its own, with Unified Login. The calls here need instagram_basic,
instagram_content_publish and instagram_manage_comments. The importer's token (ADR-048) cannot publish, and stays that
way. `token` reads it without echo, checks that it is for our account, and stores it in the keychain item
`instagram-publish-token`.
"""

import argparse
import datetime
import getpass
import hashlib
import importlib.util
import json
import pathlib
import re
import subprocess
import sys
import time
import urllib.error
import zoneinfo

ROOT = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
from admin_api import http_request  # noqa: E402

GRAPH = "https://graph.facebook.com/v27.0"
ACCOUNT = "eventjunkie.berlin"
KEYCHAIN_ITEM = "instagram-publish-token"
BUCKET = "event-junkie-images-own"
REGION = "fsn1"
ENDPOINT = f"{REGION}.your-objectstorage.com"
BUCKET_KEYS = ("event-junkie-s3-access-key", "event-junkie-s3-secret-key")
POLL_SECONDS = 3
POLLS = 60
UNCONFIRMED = "unconfirmed"
COMMENT_DAYS = 7
POSTS = 25
BERLIN = zoneinfo.ZoneInfo("Europe/Berlin")
# The Facebook Page of the place "Berlin, Germany". `Meta.place` reads its name before a post uses it.
LOCATION = "111175118906315"


class Refused(Exception):
    """A step that Meta, the bucket or a check refused. The message never holds the token."""


def load_slides():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("post_slides", ROOT / "scripts/post-slides.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


post_slides = load_slides()


class Meta:
    """The publishing calls. The token goes in a header, so no URL holds it."""

    def __init__(self, token, request=http_request, sleep=time.sleep):
        self.token = token
        self.request = request
        self.sleep = sleep

    def call(self, step, path, method="GET", body=None):
        headers = {"Authorization": f"Bearer {self.token}"}
        try:
            return self.request(f"{GRAPH}/{path}", method, body, headers=headers, timeout=60)
        except urllib.error.HTTPError as error:
            raise Refused(f"{step}: {reason(error)}") from None

    def account(self):
        """The id of our account. `/me` is the system user behind the token, not the account."""
        listed = self.call("read the account", "me/assigned_instagram_accounts?fields=id,username").get("data", [])
        for account in listed:
            if account.get("username") == ACCOUNT:
                return account["id"]
        names = ", ".join(a.get("username", "?") for a in listed) or "no account"
        raise Refused(f"the token reaches {names}, not {ACCOUNT}")

    def place(self):
        """The name of the place every post is tagged with. Stops when it is not Berlin."""
        name = self.call("read the location", f"{LOCATION}?fields=name").get("name", "")
        if "Berlin" not in name:
            raise Refused(f"the location {LOCATION} is {name or 'nameless'}, not Berlin. Correct LOCATION")
        return name

    def container(self, step, account, body):
        created = self.call(step, f"{account}/media", "POST", body)["id"]
        for _ in range(POLLS):
            status = self.call(step, f"{created}?fields=status_code,status")
            if status.get("status_code") == "FINISHED":
                return created
            if status.get("status_code") in ("ERROR", "EXPIRED"):
                raise Refused(f"{step}: {status.get('status') or status['status_code']}")
            self.sleep(POLL_SECONDS)
        raise Refused(f"{step}: Meta did not finish it in {POLLS * POLL_SECONDS} seconds")

    def carousel(self, account, urls, caption):
        """The container of the whole post, ready to publish."""
        slides = [
            self.container(f"slide {number}", account, {"image_url": url, "is_carousel_item": True})
            for number, url in enumerate(urls, 1)
        ]
        body = {"media_type": "CAROUSEL", "children": ",".join(slides), "caption": caption, "location_id": LOCATION}
        return self.container("carousel", account, body)

    def publish(self, account, container):
        return self.call("publish", f"{account}/media_publish", "POST", {"creation_id": container})["id"]

    def link(self, media):
        return self.call("read the post", f"{media}?fields=permalink").get("permalink", "")

    def newest(self):
        """The day (in Berlin) and the link of the newest post on the account, or None on an empty account.

        A reel has no cover in the turn of the grounds, so it is passed over.
        """
        fields = "timestamp,permalink,media_product_type"
        listed = self.call("read the posts", f"{self.account()}/media?fields={fields}&limit={POSTS}")["data"]
        posts = [post for post in listed if post.get("media_product_type") != "REELS"]
        if not posts:
            return None
        stamp = datetime.datetime.strptime(posts[0]["timestamp"], "%Y-%m-%dT%H:%M:%S%z")
        return stamp.astimezone(BERLIN).date().isoformat(), posts[0]["permalink"]

    def unanswered(self, now, days=COMMENT_DAYS):
        """The link and the number of open comments of each recent post that has one."""
        listed = self.call("read the posts", f"{self.account()}/media?fields=id,permalink,comments_count&limit={POSTS}")
        found = []
        for post in listed["data"]:
            if not post["comments_count"]:
                continue
            fields = "id,timestamp,username,replies.limit(50){username}"
            comments = self.call("read the comments", f"{post['id']}/comments?fields={fields}&limit=100")["data"]
            if number := sum(is_open(c, now, days) for c in comments):
                found.append((post["permalink"], number))
        return found


def is_open(comment, now, days):
    """Whether a comment is recent, not ours, and without a reply from us."""
    written = datetime.datetime.strptime(comment["timestamp"], "%Y-%m-%dT%H:%M:%S%z")
    replies = comment.get("replies", {}).get("data", [])
    return (
        now - written <= datetime.timedelta(days=days)
        and comment["username"] != ACCOUNT
        and all(r["username"] != ACCOUNT for r in replies)
    )


def reason(error):
    """What Meta says in the body of an error, or the status alone."""
    try:
        said = json.loads(error.read().decode())["error"]
        return said.get("error_user_msg") or said["message"]
    except (ValueError, KeyError, TypeError):
        return f"HTTP {error.code}"


class Bucket:
    """The slides of one post in the public bucket, for as long as Meta needs them."""

    def __init__(self, folder, keys, run=subprocess.run):
        self.folder = folder
        self.keys = keys
        self.run = run
        self.sent = []

    def curl(self, url, content, *arguments):
        """One signed request. The keys go to curl on stdin, so they do not show in `ps`."""
        command = ["curl", "-sS", "--fail-with-body", "--max-time", "60", "--aws-sigv4", f"aws:amz:{REGION}:s3"]
        command += ["-H", f"x-amz-content-sha256: {hashlib.sha256(content).hexdigest()}", *arguments, "-K", "-", url]
        done = self.run(command, input=f'user = "{self.keys}"\n', capture_output=True, text=True)
        if done.returncode:
            raise Refused(f"object storage: {(done.stdout or done.stderr).strip()[:200]}")

    def put(self, files):
        for file in files:
            url = f"https://{BUCKET}.{ENDPOINT}/{self.folder}/{file.name}"
            # Before the upload, so one that fails half-way is deleted too.
            self.sent.append(url)
            headers = ("-H", "x-amz-acl: public-read", "-H", "Content-Type: image/jpeg")
            self.curl(url, file.read_bytes(), *headers, "-T", str(file))
        return self.sent

    def clear(self):
        for url in self.sent:
            self.curl(url, b"", "-X", "DELETE")


def slide_files(folder):
    return sorted(folder.glob("slide-*.jpg"), key=lambda p: int(p.stem.split("-")[1]))


def digest(folder):
    """A hash of everything the post shows."""
    parts = [*slide_files(folder), folder / "caption.txt"]
    return hashlib.sha256(b"".join(p.read_bytes() for p in parts if p.exists())).hexdigest()


def send(meta, bucket, source, files, caption, today):
    """Publishes the post and returns its link. Marks the post file, so a second run is refused."""
    account = meta.account()
    meta.place()
    _, post = post_slides.read_post(source)
    try:
        urls = bucket.put(files)
        container = meta.carousel(account, urls, caption)
        # Without an answer to the last call nobody knows whether the post is public, so the mark is set before it.
        post_slides.write_post(source, post | {"posted": UNCONFIRMED})
        try:
            media = meta.publish(account, container)
        except Refused:
            post_slides.write_post(source, post)
            raise
    finally:
        try:
            bucket.clear()
        except Refused as error:
            print(f"The slides are still public under {bucket.folder}: {error}", file=sys.stderr)
    post_slides.write_post(source, post | {"posted": today})
    try:
        return meta.link(media)
    except (Refused, OSError):
        return f"https://www.instagram.com/{ACCOUNT}/"


def keychain(item, hint):
    command = ["security", "find-generic-password", "-s", item, "-w"]
    done = subprocess.run(command, capture_output=True, text=True)
    if done.returncode:
        raise Refused(f"no keychain item {item}. {hint}")
    return done.stdout.strip()


def read_token():
    return keychain(KEYCHAIN_ITEM, "Run: python3 scripts/post-publish.py token")


def run_token(_):
    token = re.sub(r"\s", "", getpass.getpass("Instagram token (not shown): "))
    if not re.fullmatch(r"[A-Za-z0-9_-]{50,}", token):
        raise Refused(f"that is no token: {len(token)} characters, or a sign a token never has")
    Meta(token).account()
    # On stdin, so the token does not show in `ps`.
    store = f"add-generic-password -U -s {KEYCHAIN_ITEM} -a eventjunkie -w {token}\n"
    subprocess.run(["security", "-i"], input=store, capture_output=True, text=True)
    if read_token() != token:
        raise Refused(f"the keychain did not take {KEYCHAIN_ITEM}")
    print(f"Stored for {ACCOUNT} in the keychain item {KEYCHAIN_ITEM}")
    return 0


def run_publish(args):
    source, post = post_slides.read_post(args.post)
    source = source.resolve()
    folder = source.parent
    if post.get("posted") == UNCONFIRMED:
        raise Refused(
            f"the last run got no answer. Look at {ACCOUNT}: take `posted` out of {source} if it is not there"
        )
    if post.get("posted"):
        raise Refused(f"posted on {post['posted']} already")
    if post.get("kind") == "tonight":
        raise Refused(
            "a story goes up in the app, because Instagram adds no link sticker to a live story. Upload "
            f"{folder / 'slide-1.jpg'} with the sticker post-slides.py build printed, then run: "
            f"python3 scripts/post-slides.py posted {folder}"
        )
    before = digest(folder)
    if post_slides.run_build(argparse.Namespace(post=source)):
        raise Refused("the slides do not fit")
    if args.apply and digest(folder) != before:
        raise Refused("a slide or the caption changed since the last build. Look at it, then run this again")

    files = slide_files(folder)
    caption = (folder / "caption.txt").read_text(encoding="utf-8").strip()
    meta = Meta(read_token())
    if not args.apply:
        meta.account()
        place = meta.place()
        print(
            f"\n{caption}\n\nDry run: {len(files)} slides for {ACCOUNT}, at {place}. Nothing was published. "
            "Add --apply to publish"
        )
        return 0
    keys = ":".join(keychain(item, "docs/CREDENTIALS.md names it") for item in BUCKET_KEYS)
    bucket = Bucket(f"instagram/{folder.name}-{before[:12]}", keys)
    print(f"Published: {send(meta, bucket, source, files, caption, post_slides.berlin_today().isoformat())}")
    print("Now add music in the app: the post, ..., Edit, Replace Audio")
    return 0


def marked_last(root):
    """The day of the last post marked as posted under [root], or None. "unconfirmed" is no day, and a story no post."""
    days = []
    for source in root.glob("*/post.json"):
        post = json.loads(source.read_text(encoding="utf-8"))
        posted = "" if post.get("kind") == "tonight" else post.get("posted", "")
        if re.fullmatch(r"\d{4}-\d{2}-\d{2}", posted):
            days.append(posted)
    return max(days, default=None)


def unmarked(newest, marked):
    """The line for a post on Instagram that is newer than the last one marked, or None."""
    if newest and (not marked or newest[0] > marked):
        return (
            f"{newest[1]}, posted on {newest[0]}, is not marked as posted (the last marked: {marked or 'none'}). "
            "Run post-slides.py posted on its folder, so the next cover takes the right ground"
        )
    return None


def run_unmarked(_):
    said = unmarked(Meta(read_token()).newest(), marked_last(post_slides.OUT))
    print(said or "Every post on Instagram is marked as posted")
    return 0


def run_comments(args):
    found = Meta(read_token()).unanswered(datetime.datetime.now(datetime.UTC), args.days)
    for link, number in found:
        print(f"{number} without a reply from us: {link}")
    if not found:
        print(f"No comment without a reply from us, last {args.days} day(s)")
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("token", help="prompt for the publishing token and store it in the keychain")
    publish = commands.add_parser("publish", help="publish a built post; a dry run without --apply")
    publish.add_argument("post", type=pathlib.Path, help="the folder of the post, or its post.json")
    publish.add_argument("--apply", action="store_true", help="publish it for everyone to see")
    comments = commands.add_parser("comments", help="count the recent comments without a reply from us; read-only")
    comments.add_argument("--days", type=int, default=COMMENT_DAYS, metavar="N", help="how far back (default 7)")
    commands.add_parser("unmarked", help="name a post on Instagram that is not marked as posted; read-only")
    args = parser.parse_args()
    run = {"token": run_token, "publish": run_publish, "comments": run_comments, "unmarked": run_unmarked}
    try:
        return run[args.command](args)
    except KeyError as error:
        print(f"Refused: Meta's answer has no {error}", file=sys.stderr)
        return 1
    except Refused as error:
        print(f"Refused: {error}", file=sys.stderr)
        return 1
    except OSError as error:
        print(f"No answer: {error}. If this was the publish step, look at {ACCOUNT} first", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())

#!/usr/bin/env python3
"""Finds a track a reel may use on Jamendo, and fetches it into a post folder for post-reel-sound.py (#7566).

    python3 scripts/music-search.py search house
    python3 scripts/music-search.py search "deep house" --min 90 --max 240 --limit 10
    python3 scripts/music-search.py fetch 1904515 build/reel/

Only a track under CC0 or CC BY is listed or fetched: no NC, ND or SA, the rule post-slides.py applies to a cover
photo. The account takes donations, so NC is out. A reel is a derivative of the track, so ND is out. SA would put the
whole reel under the track's licence.

The API asks for a key: the operator's `client_id`, in ~/.config/jamendo/client-id, mode 0600 (docs/CREDENTIALS.md).
It is masked in every line this prints.

Jamendo's API terms (§4.1) ask for three things beside each track: the artist, Jamendo as the provider, and a direct
link to the track's page. The credit line carries all three, and the CC BY credit with them.

This proposes. The operator listens and picks.
"""

import argparse
import json
import pathlib
import re
import sys
import urllib.error
import urllib.parse
import urllib.request

API = "https://api.jamendo.com/v3.0/tracks/"
KEY_FILE = pathlib.Path.home() / ".config" / "jamendo" / "client-id"
USER_AGENT = "event-junkie-spike/0.1 ( https://github.com/enorm-labs/event-junkie )"

# CC BY in any version and port, and CC0. The API's own `ccnc`/`ccnd`/`ccsa` flags narrow the query, and this decides.
FREE_LICENCE = re.compile(
    r"https?://creativecommons\.org/(?:licenses/(?P<by>by)/(?P<version>\d\.\d)(?:/(?P<port>[a-z]{2}))?"
    r"|publicdomain/(?P<zero>zero)/1\.0)/?"
)


def read_key(path=KEY_FILE):
    """The client_id, or an exit that says how to make the file. A file others can read is refused."""
    if not path.is_file():
        sys.exit(
            f"no key: {path} is missing.\n"
            "Register an app at https://devportal.jamendo.com/, then in a terminal of your own:\n"
            f"  mkdir -p {path.parent} && install -m 600 /dev/null {path} && pbpaste > {path}"
        )
    if path.stat().st_mode & 0o077:
        sys.exit(f"{path} can be read by others: chmod 600 {path}")
    return path.read_text(encoding="utf-8").strip()


def mask(text, key):
    """Text with the key gone, so an error or a URL can be printed."""
    text = re.sub(r"client_id=[^&\s\"]+", "client_id=MASKED", text)
    return text.replace(key, "MASKED") if key else text


def licence_name(url):
    """`CC BY 3.0` or `CC0` for a free licence URL; None for any other."""
    match = FREE_LICENCE.fullmatch(url or "")
    if not match:
        return None
    if match["zero"]:
        return "CC0"
    return f"CC BY {match['version']}"


def usable(track):
    """Whether a track may go under a reel: a free licence, and a download the artist allows."""
    return bool(
        licence_name(track.get("license_ccurl")) and track.get("audiodownload_allowed") and track.get("audiodownload")
    )


def credit(track):
    """The caption line: CC BY's credit and the API terms' provider and link, in one."""
    return (
        f"Track: {track['artist_name']} - {track['name']} ({licence_name(track['license_ccurl'])}) "
        f"via Jamendo: jamendo.com/track/{track['id']}"
    )


def duration(seconds):
    return f"{int(seconds) // 60}:{int(seconds) % 60:02d}"


def query(key, **params):
    url = API + "?" + urllib.parse.urlencode({"client_id": key, "format": "json", **params})
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "application/json"})
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            data = json.loads(response.read().decode())
    except (urllib.error.URLError, OSError) as error:
        sys.exit(f"Jamendo did not answer: {mask(str(error), key)}")
    headers = data.get("headers", {})
    if headers.get("status") != "success":
        sys.exit(f"Jamendo refused: {mask(headers.get('error_message') or json.dumps(headers), key)}")
    return data.get("results", [])


def filters(minimum, maximum):
    return {
        "durationbetween": f"{minimum}_{maximum}",
        "include": "licenses musicinfo",
        "ccnc": "false",
        "ccnd": "false",
        "ccsa": "false",
    }


def describe(track):
    tags = (track.get("musicinfo") or {}).get("tags") or {}
    genres = f"  [{', '.join(tags['genres'])}]" if tags.get("genres") else ""
    return "\n".join(
        [
            f"{track['id']}  {track['artist_name']} - {track['name']}  ({duration(track['duration'])}){genres}",
            f"    licence  {licence_name(track['license_ccurl'])}  {track['license_ccurl']}",
            f"    page     {track['shareurl']}",
            f"    credit   {credit(track)}",
        ]
    )


def search(key, words, minimum, maximum, limit):
    # Ask for more than the limit: the API lets a few through that this refuses, as one without a download.
    results = query(key, fuzzytags=words, limit=min(limit * 2, 200), **filters(minimum, maximum))
    tracks = [t for t in results if usable(t)][:limit]
    for track in tracks:
        print(describe(track))
    refused = len(results) - len([t for t in results if usable(t)])
    print(f"\n{len(tracks)} track(s) under CC0 or CC BY" + (f"; {refused} refused" if refused else ""))
    print("Listen before you pick. Put the credit line in the caption.")
    return 0 if tracks else 1


def fetch(key, track_id, folder):
    results = query(key, id=track_id, include="licenses musicinfo")
    if not results:
        sys.exit(f"no track {track_id} on Jamendo")
    track = results[0]
    if not usable(track):
        sys.exit(
            f"{track_id}: {track.get('license_ccurl')} with download {track.get('audiodownload_allowed')} is not usable"
        )
    folder.mkdir(parents=True, exist_ok=True)
    audio = folder / f"track-{track_id}.mp3"
    request = urllib.request.Request(track["audiodownload"], headers={"User-Agent": USER_AGENT})
    try:
        with urllib.request.urlopen(request, timeout=120) as response:
            audio.write_bytes(response.read())
    except (urllib.error.URLError, OSError) as error:
        sys.exit(f"download failed: {mask(str(error), key)}")
    note = folder / f"track-{track_id}.credit.txt"
    note.write_text(f"{credit(track)}\nlicence {track['license_ccurl']}\npage {track['shareurl']}\n", encoding="utf-8")
    print(describe(track))
    print(f"\nwrote {audio} and {note}")
    print(f"next: python3 scripts/post-reel-sound.py <reel>.mp4 --music {audio} --drop <seconds>")
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(description="Find a CC0 or CC BY track on Jamendo for a reel, and fetch it.")
    commands = parser.add_subparsers(dest="command", required=True)
    find = commands.add_parser("search", help="list usable tracks for a genre or words")
    find.add_argument("words", nargs="+", help="a genre or words, matched against Jamendo's tags")
    find.add_argument("--min", type=int, default=60, help="shortest track in seconds (default 60)")
    find.add_argument("--max", type=int, default=300, help="longest track in seconds (default 300)")
    find.add_argument("--limit", type=int, default=20, help="tracks to list (default 20, at most 100)")
    get = commands.add_parser("fetch", help="download one track and its credit into a post folder")
    get.add_argument("id", help="the track id that search printed")
    get.add_argument("folder", type=pathlib.Path, help="the post folder")
    args = parser.parse_args(argv)

    key = read_key()
    if args.command == "search":
        return search(key, " ".join(args.words), args.min, args.max, max(1, min(args.limit, 100)))
    return fetch(key, args.id, args.folder)


if __name__ == "__main__":
    sys.exit(main())

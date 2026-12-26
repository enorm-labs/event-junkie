#!/usr/bin/env python3
"""A local copy of MusicBrainz's artists, so the match scripts answer from a file, not one request a second (#7362).

    python3 scripts/musicbrainz-mirror.py load             # the latest full export; does nothing when it is loaded
    python3 scripts/musicbrainz-mirror.py load --force     # load again anyway
    python3 scripts/musicbrainz-mirror.py load --if-older 7   # only when the loaded dump is more than 7 days old
    python3 scripts/musicbrainz-mirror.py status           # dump, age, row counts, file size
    python3 scripts/musicbrainz-mirror.py lookup 'Accept'  # the candidates musicbrainz-match.py would weigh, as JSON
    python3 scripts/musicbrainz-mirror.py links <mbid>     # the artist's URL relationships, as JSON

For local tools only. The importer's artist tick asks musicbrainz.org and never reads this file (ADR-031).
`musicbrainz-match.py` and `musicbrainz-review.py collect` read it through `--source`.

`load` reads `LATEST` from the full-export directory and streams two archives of that dump. From
`mbdump.tar.bz2` (CC0) it keeps `area`, `artist`, `artist_alias`, `artist_type` and `iso_3166_1`, and joins
`l_artist_url`, `link`, `link_type` and `url` into one `url_rel` row per artist link, the links step C reads.
From `mbdump-derived.tar.bz2` it keeps `artist_tag` and `tag`. The members are in alphabetical order, so each
stream stops after the last member it needs. `url` comes late, so the core archive is read almost whole.
The mirror is built in a new file and renamed over the old one only when complete, so a failed load keeps
the previous mirror.

**The tags are CC BY-NC-SA, and they are for a person's review only.** No tag from this file goes into a
database, a fixture, a commit or a published page. Showing tags on the site needs attribution, share-alike
and a LEGAL.md entry, and is a separate decision.

The file is `~/.cache/event-junkie/musicbrainz.sqlite`, shared by every worktree; `EJ_MUSICBRAINZ_DB`
names another. A lookup gives every artist whose folded name, sort name or alias equals the folded query,
in the shape of the search API's answer, so `decide()` in musicbrainz-match.py weighs it unchanged.
The name index holds folded names: after a change to `fold`, `load` rebuilds it from the stored tables
without a download, and `status` says when it is stale.

Exit 0 on success, 1 when `status` or `lookup` finds no mirror, 2 when `load` fails.
"""

import argparse
import datetime
import importlib.util
import json
import os
import pathlib
import re
import sqlite3
import sys
import tarfile
import urllib.request

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from match_spike import FOLD_VERSION, fold  # noqa: E402

HERE = pathlib.Path(__file__).resolve().parent
EXPORTS = "https://data.metabrainz.org/pub/musicbrainz/data/fullexport/"
CORE = ("area", "artist", "artist_alias", "artist_type", "iso_3166_1", "l_artist_url", "link", "link_type", "url")
DERIVED = ("artist_tag", "tag")
TOP_TAGS = 10
BATCH = 50_000
# A fold change makes every stored `names` row stale. FOLD_VERSION and a probe's fold are stored, so `load` sees
# the change and rebuilds the index from the stored tables, without a download. A lookup refuses a stale index (#7419).
FOLD_PROBE = "Ä‐’ und ß"
EXIT_NO_MIRROR = 1
EXIT_LOAD_FAILED = 2

SCHEMA = """
CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL);
CREATE TABLE area (id INTEGER PRIMARY KEY, name TEXT NOT NULL);
CREATE TABLE country (area INTEGER PRIMARY KEY, code TEXT NOT NULL);
CREATE TABLE artist_type (id INTEGER PRIMARY KEY, name TEXT NOT NULL);
CREATE TABLE artist (
    id INTEGER PRIMARY KEY, gid TEXT NOT NULL, name TEXT NOT NULL, sort_name TEXT NOT NULL,
    begin TEXT, type INTEGER, area INTEGER, comment TEXT, ended INTEGER NOT NULL
);
CREATE TABLE alias (artist INTEGER NOT NULL, name TEXT NOT NULL, sort_name TEXT);
CREATE TABLE tag (id INTEGER PRIMARY KEY, name TEXT NOT NULL);
CREATE TABLE artist_tag (artist INTEGER NOT NULL, tag INTEGER NOT NULL, count INTEGER NOT NULL);
CREATE TABLE names (folded TEXT NOT NULL, artist INTEGER NOT NULL, PRIMARY KEY (folded, artist)) WITHOUT ROWID;
CREATE TABLE artist_url (
    artist INTEGER NOT NULL, link INTEGER NOT NULL, url INTEGER NOT NULL, link_order INTEGER NOT NULL
);
CREATE TABLE link (id INTEGER PRIMARY KEY, link_type INTEGER NOT NULL, ended INTEGER NOT NULL);
CREATE TABLE link_type (id INTEGER PRIMARY KEY, name TEXT NOT NULL);
CREATE TABLE url (id INTEGER PRIMARY KEY, url TEXT NOT NULL);
"""
# The four relationship tables become this one, in the order the API lists an artist's url-rels.
URL_REL = """
CREATE TABLE url_rel AS
SELECT au.artist, lt.name AS type, u.url, l.ended, au.link_order
  FROM artist_url au JOIN link l ON l.id = au.link JOIN link_type lt ON lt.id = l.link_type JOIN url u ON u.id = au.url;
DROP TABLE artist_url; DROP TABLE link; DROP TABLE link_type; DROP TABLE url;
CREATE INDEX url_rel_artist ON url_rel (artist);
"""
INDEXES = """
CREATE INDEX alias_artist ON alias (artist);
CREATE INDEX artist_gid ON artist (gid);
CREATE INDEX artist_tag_artist ON artist_tag (artist);
"""

# PostgreSQL's COPY text format: \N is null, and a backslash escapes a tab, a newline or itself.
ESCAPE = re.compile(r"\\(.)")
ESCAPES = {"t": "\t", "n": "\n", "r": "\r", "b": "\b", "f": "\f", "v": "\v", "\\": "\\"}


def db_path() -> pathlib.Path:
    return pathlib.Path(
        os.environ.get("EJ_MUSICBRAINZ_DB") or pathlib.Path.home() / ".cache/event-junkie/musicbrainz.sqlite"
    )


def user_agent() -> str:
    # The one place the project names itself to MusicBrainz; the hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("musicbrainz_match", HERE / "musicbrainz-match.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module.USER_AGENT


def fetch(url: str, agent: str):
    return urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": agent}), timeout=60)


def copy_rows(stream):
    """The rows of one dump member, each a list of values with None for null."""
    for raw in stream:
        fields = raw.decode("utf-8").rstrip("\n").split("\t")
        yield [None if f == r"\N" else ESCAPE.sub(lambda m: ESCAPES.get(m[1], m[1]), f) for f in fields]


def begin_of(year, month, day):
    """The API's life-span begin: as much of YYYY-MM-DD as is known."""
    if not year:
        return None
    return "-".join(p.zfill(w) for p, w in ((year, 4), (month, 2), (day, 2)) if p)


def batches(rows):
    rows = iter(rows)
    while batch := [row for _, row in zip(range(BATCH), rows, strict=False)]:
        yield batch


def put(db, table: str, rows: list) -> None:
    if rows:
        marks = ",".join("?" * len(rows[0]))
        db.executemany(f"INSERT OR IGNORE INTO {table} VALUES ({marks})", rows)


def folded_names(pairs) -> list:
    """(folded name, artist id) for each (artist id, name) whose fold is not empty."""
    return [(f, artist) for artist, name in pairs if name and (f := fold(name))]


def load_member(db, name: str, stream, wanted: dict) -> None:
    """Load one member. `wanted` collects the link and url ids `l_artist_url` names, so the far larger
    `link` and `url` keep only those rows."""
    for rows in batches(copy_rows(stream)):
        if name == "area":
            put(db, "area", [(r[0], r[2]) for r in rows])
        elif name in ("iso_3166_1", "artist_type", "tag"):
            put(db, {"iso_3166_1": "country"}.get(name, name), [(r[0], r[1]) for r in rows])
        elif name == "artist":
            put(
                db,
                "artist",
                [(r[0], r[1], r[2], r[3], begin_of(*r[4:7]), r[10], r[11], r[13] or None, r[16] == "t") for r in rows],
            )
            put(db, "names", folded_names([(r[0], r[2]) for r in rows] + [(r[0], r[3]) for r in rows]))
        elif name == "artist_alias":
            # The search matches an alias by its name, not its sort name, and so does decide().
            put(db, "alias", [(r[1], r[2], r[7]) for r in rows])
            put(db, "names", folded_names([(r[1], r[2]) for r in rows]))
        elif name == "artist_tag":
            put(db, "artist_tag", [(r[0], r[1], r[2]) for r in rows])
        elif name == "l_artist_url":
            put(db, "artist_url", [(r[2], r[1], r[3], r[6]) for r in rows])
            wanted.setdefault("link", set()).update(int(r[1]) for r in rows)
            wanted.setdefault("url", set()).update(int(r[3]) for r in rows)
        elif name == "link":
            put(db, "link", [(r[0], r[1], r[10] == "t") for r in rows if int(r[0]) in wanted.get("link", ())])
        elif name == "link_type":
            put(db, "link_type", [(r[0], r[6]) for r in rows if (r[4], r[5]) == ("artist", "url")])
        elif name == "url":
            put(db, "url", [(r[0], r[2]) for r in rows if int(r[0]) in wanted.get("url", ())])


def stream_members(db, url: str, wanted: tuple, agent: str) -> None:
    """Load each wanted member of the archive at `url`, and stop reading after the last one."""
    left = set(wanted)
    ids: dict = {}
    with fetch(url, agent) as response, tarfile.open(fileobj=response, mode="r|bz2") as archive:
        for member in archive:
            name = member.name.rsplit("/", 1)[-1]
            if not member.name.startswith("mbdump/") or name not in left:
                continue
            print(f"  {name} ({member.size / 1e6:.0f} MB)", file=sys.stderr)
            load_member(db, name, archive.extractfile(member), ids)
            left.discard(name)
            if not left:
                return
    raise ValueError(f"{url} ends without {', '.join(sorted(left))}")


def stored_meta(path: pathlib.Path, key: str) -> str | None:
    if not path.is_file():
        return None
    try:
        with sqlite3.connect(f"file:{path}?mode=ro", uri=True) as db:
            return db.execute("SELECT value FROM meta WHERE key = ?", (key,)).fetchone()[0]
    except (sqlite3.Error, TypeError):
        return None


def stored_dump(path: pathlib.Path) -> str | None:
    return stored_meta(path, "dump")


def fold_mark() -> str:
    """The fold the `names` index is built with: the version a change to fold() raises, and the probe as a backstop."""
    return f"{FOLD_VERSION}:{fold(FOLD_PROBE)}"


def fold_is_current(path: pathlib.Path) -> bool:
    return stored_meta(path, "fold") == fold_mark()


def refold(path: pathlib.Path) -> None:
    """Rebuild `names` from the stored artists and aliases with the current fold."""
    print(f"musicbrainz-mirror: the fold changed, rebuilding the name index of {path}", file=sys.stderr)
    with sqlite3.connect(path) as db:
        db.execute("DELETE FROM names")
        for rows in batches(db.execute("SELECT id, name, sort_name FROM artist")):
            put(db, "names", folded_names([(r[0], r[1]) for r in rows] + [(r[0], r[2]) for r in rows]))
        for rows in batches(db.execute("SELECT artist, name FROM alias")):
            put(db, "names", folded_names(rows))
        db.execute("INSERT OR REPLACE INTO meta VALUES ('fold', ?)", (fold_mark(),))


def load(path: pathlib.Path, exports: str, force: bool, if_older: int | None = None) -> int:
    held = stored_dump(path)
    if held and not fold_is_current(path):
        try:
            refold(path)
        except sqlite3.Error as error:
            print(f"musicbrainz-mirror: the name index rebuild failed, the old index stays: {error}", file=sys.stderr)
            return EXIT_LOAD_FAILED
    if if_older is not None and held and dump_age_days(held) <= if_older:
        print(f"musicbrainz-mirror: dump {held} is {dump_age_days(held)} days old, not more than {if_older}")
        return 0
    agent = user_agent()
    with fetch(exports + "LATEST", agent) as response:
        dump = response.read().decode().strip()
    if not force and held == dump:
        print(f"musicbrainz-mirror: dump {dump} is loaded already ({path})")
        return 0
    path.parent.mkdir(parents=True, exist_ok=True)
    building = path.with_name(path.name + ".loading")
    building.unlink(missing_ok=True)
    started = datetime.datetime.now()
    print(f"musicbrainz-mirror: loading dump {dump} into {path}", file=sys.stderr)
    try:
        db = sqlite3.connect(building)
        db.executescript("PRAGMA journal_mode = OFF; PRAGMA synchronous = OFF;" + SCHEMA)
        stream_members(db, f"{exports}{dump}/mbdump.tar.bz2", CORE, agent)
        stream_members(db, f"{exports}{dump}/mbdump-derived.tar.bz2", DERIVED, agent)
        db.executescript(INDEXES + URL_REL)
        db.executemany(
            "INSERT INTO meta VALUES (?, ?)",
            [("dump", dump), ("loaded_at", started.isoformat(timespec="seconds")), ("fold", fold_mark())],
        )
        db.commit()
        db.close()
    except (OSError, ValueError, sqlite3.Error, tarfile.TarError) as error:
        building.unlink(missing_ok=True)
        print(f"musicbrainz-mirror: the load failed, the previous mirror stays: {error}", file=sys.stderr)
        return EXIT_LOAD_FAILED
    building.replace(path)
    seconds = (datetime.datetime.now() - started).total_seconds()
    print(f"musicbrainz-mirror: dump {dump} loaded in {seconds:.0f} s, {path.stat().st_size / 1e6:.0f} MB")
    return 0


def dump_age_days(dump: str, today: datetime.date | None = None) -> int:
    """Days since the export named `dump` (`20261226-002605`) was made."""
    return ((today or datetime.date.today()) - datetime.datetime.strptime(dump[:8], "%Y%m%d").date()).days


def open_mirror(max_age_days: int, path: pathlib.Path | None = None):
    """(connection, dump) for a mirror at most `max_age_days` old, or (None, why not)."""
    path = path or db_path()
    dump = stored_dump(path)
    if dump is None:
        return None, f"no mirror at {path} (python3 scripts/musicbrainz-mirror.py load)"
    if (age := dump_age_days(dump)) > max_age_days:
        return None, f"the mirror's dump {dump} is {age} days old, more than {max_age_days}"
    if not fold_is_current(path):
        return None, "the name fold changed since the mirror was loaded (python3 scripts/musicbrainz-mirror.py load)"
    return sqlite3.connect(f"file:{path}?mode=ro", uri=True), dump


def lookup(db, name: str) -> list:
    """Every artist one of whose names folds to `name`'s fold, shaped like a search API candidate."""
    wanted = fold(name)
    if not wanted:
        return []
    rows = db.execute(
        """SELECT a.id, a.gid, a.name, a.sort_name, a.begin, t.name, c.code, ar.name, a.comment, a.ended
             FROM names n JOIN artist a ON a.id = n.artist
             LEFT JOIN artist_type t ON t.id = a.type
             LEFT JOIN area ar ON ar.id = a.area
             LEFT JOIN country c ON c.area = a.area
            WHERE n.folded = ? ORDER BY a.id""",
        (wanted,),
    ).fetchall()
    candidates = []
    for artist_id, gid, artist_name, sort_name, begin, kind, country, area, comment, ended in rows:
        aliases = db.execute("SELECT name, sort_name FROM alias WHERE artist = ?", (artist_id,)).fetchall()
        tags = db.execute(
            """SELECT g.name, t.count FROM artist_tag t JOIN tag g ON g.id = t.tag
                WHERE t.artist = ? AND t.count > 0 ORDER BY t.count DESC, g.name LIMIT ?""",
            (artist_id, TOP_TAGS),
        ).fetchall()
        candidate = {"id": gid, "name": artist_name, "sort-name": sort_name}
        optional = {"type": kind, "country": country, "disambiguation": comment}
        candidate.update({k: v for k, v in optional.items() if v})
        if area:
            candidate["area"] = {"name": area}
        candidate["life-span"] = {"begin": begin, "ended": bool(ended)}
        candidate["aliases"] = [{"name": n, "sort-name": s} for n, s in aliases]
        candidate["tags"] = [{"name": n, "count": c} for n, c in tags]
        candidates.append(candidate)
    return candidates


def links(db, mbid: str) -> list:
    """The artist's URL relationships, in the API's order: type, url and whether it ended."""
    rows = db.execute(
        """SELECT r.type, r.url, r.ended FROM url_rel r JOIN artist a ON a.id = r.artist
            WHERE a.gid = ? ORDER BY r.link_order, r.type, r.url""",
        (mbid,),
    ).fetchall()
    return [{"type": kind, "url": url, "ended": bool(ended)} for kind, url, ended in rows]


def status(path: pathlib.Path) -> int:
    dump = stored_dump(path)
    if dump is None:
        print(f"musicbrainz-mirror: no mirror at {path}")
        return EXIT_NO_MIRROR
    with sqlite3.connect(f"file:{path}?mode=ro", uri=True) as db:
        loaded = db.execute("SELECT value FROM meta WHERE key = 'loaded_at'").fetchone()[0]
        # A mirror loaded before url_rel existed has no such table; `load --force` adds it.
        held = {r[0] for r in db.execute("SELECT name FROM sqlite_master WHERE type = 'table'")}
        tables = [t for t in ("artist", "alias", "artist_tag", "url_rel") if t in held]
        counts = {t: db.execute(f"SELECT count(*) FROM {t}").fetchone()[0] for t in tables}
    print(f"dump       {dump} ({dump_age_days(dump)} days old), loaded {loaded}")
    print(f"file       {path}, {path.stat().st_size / 1e6:.0f} MB")
    print("rows       " + ", ".join(f"{t} {n:,}" for t, n in counts.items()))
    if not fold_is_current(path):
        print("fold       stale: the name fold changed since the load; run `load` to rebuild the name index")
    return 0


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--exports", default=EXPORTS, help="the full-export directory (default: %(default)s)")
    sub = parser.add_subparsers(dest="command", required=True)
    load_cmd = sub.add_parser("load", help="load the latest dump; nothing when it is loaded already")
    load_cmd.add_argument("--force", action="store_true", help="load even when the latest dump is loaded")
    load_cmd.add_argument("--if-older", type=int, metavar="DAYS", help="load only when the loaded dump is older")
    sub.add_parser("status", help="the loaded dump, its age, the row counts and the file size")
    lookup_cmd = sub.add_parser("lookup", help="the candidates for one name, as JSON")
    lookup_cmd.add_argument("name")
    links_cmd = sub.add_parser("links", help="one artist's URL relationships, by MBID, as JSON")
    links_cmd.add_argument("mbid")
    args = parser.parse_args(argv)

    path = db_path()
    if args.command == "load":
        return load(path, args.exports, args.force, args.if_older)
    if args.command == "status":
        return status(path)
    if stored_dump(path) is None:
        print(f"musicbrainz-mirror: no mirror at {path}", file=sys.stderr)
        return EXIT_NO_MIRROR
    with sqlite3.connect(f"file:{path}?mode=ro", uri=True) as db:
        found = links(db, args.mbid) if args.command == "links" else lookup(db, args.name)
        print(json.dumps(found, indent=1, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())

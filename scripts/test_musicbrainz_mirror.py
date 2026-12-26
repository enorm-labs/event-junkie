#!/usr/bin/env python3
"""Asserts what musicbrainz-mirror.py loads from a dump, what a lookup finds, and that a failed load keeps the mirror.

Usage:
    python3 scripts/test_musicbrainz_mirror.py

A plain script, not pytest: it counts its checks and exits non-zero on the first failed run.
validate-python.yml runs it. Reaches no network: the dump is a tiny pair of archives under a temporary
directory, read through a file:// URL.
"""

import argparse
import contextlib
import datetime
import importlib.util
import io
import os
import pathlib
import sqlite3
import sys
import tarfile
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
N = r"\N"


def load(name, file):
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location(name, HERE / file)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def row(*fields):
    return "\t".join(fields) + "\n"


def artist(artist_id, gid, name, sort_name, year=N, kind=N, area=N, comment=""):
    # The 19 columns of MusicBrainz's artist table; only the ones the mirror reads vary.
    return row(artist_id, gid, name, sort_name, year, N, N, N, N, N, kind, area, N, comment, "0", N, "f", N, N)


def alias(alias_id, artist_id, name, sort_name):
    return row(alias_id, artist_id, name, N, "0", N, N, sort_name, N, N, N, N, N, N, "f", "f")


def l_artist_url(rel_id, link_id, artist_id, url_id, order):
    return row(rel_id, link_id, artist_id, url_id, "0", N, order, "", "")


def link(link_id, link_type_id, ended="f"):
    return row(link_id, link_type_id, N, N, N, N, N, N, "0", N, ended)


def link_type(type_id, entity0, entity1, name):
    return row(type_id, N, "0", "g" + type_id, entity0, entity1, name, "", "", "", "", N, "f", "f", "0", "0")


CORE = {
    "TIMESTAMP": "2026-12-26\n",
    "mbdump/area": row("81", "g-de", "Germany", "1", "0", N, N, N, N, N, N, N, "f", "")
    + row("107", "g-jp", "Japan", "1", "0", N, N, N, N, N, N, N, "f", "")
    + row("5099", "g-berlin", "Berlin", "3", "0", N, N, N, N, N, N, N, "f", ""),
    "mbdump/area_alias": row("1", "81", "Deutschland"),
    "mbdump/artist": artist("1", "mbid-accept-de", "Accept", "Accept", "1976", "2", "81", "German heavy metal")
    + artist("2", "mbid-accept-jp", "Accept", "Accept", N, "2", "107")
    + artist("3", "mbid-motorhead", "Motörhead", "Motörhead", "1975", "2")
    + artist("4", "mbid-moutso", "Pete Moutso", "Moutso, Pete", kind="1", area="5099")
    + artist("5", "mbid-simon", "Simon & Garfunkel", "Simon & Garfunkel")
    + artist("6", "mbid-tab", r"Tab\tName", r"Tab\tName")
    + artist("7", "mbid-blink", "blink\u2010182", "blink\u2010182"),
    "mbdump/artist_alias": alias("10", "5", "Kwanza Posse", "Posse, Kwanza")
    + alias("11", "4", "P. Moutso", "Zzz Sort"),
    "mbdump/artist_alias_type": row("1", "Artist name"),
    "mbdump/artist_type": row("1", "Person", N, "1", N, "g1") + row("2", "Group", N, "2", N, "g2"),
    "mbdump/iso_3166_1": row("81", "DE") + row("107", "JP"),
    "mbdump/l_artist_url": l_artist_url("900", "700", "1", "800", "1")
    + l_artist_url("901", "701", "1", "801", "0")
    + l_artist_url("902", "702", "1", "802", "2"),
    "mbdump/link": link("700", "188") + link("701", "978") + link("702", "978", ended="t") + link("703", "188"),
    "mbdump/link_type": link_type("188", "artist", "url", "bandcamp")
    + link_type("978", "artist", "url", "free streaming")
    + link_type("979", "release", "url", "free streaming"),
    "mbdump/recording": row("never", "read"),
    "mbdump/url": row("800", "g-u1", "https://accept.bandcamp.com/", "0", N)
    + row("801", "g-u2", "https://open.spotify.com/artist/abc", "0", N)
    + row("802", "g-u3", "https://open.spotify.com/artist/old", "0", N)
    + row("803", "g-u4", "https://never.example/", "0", N),
}
DERIVED = {
    "mbdump/annotation": row("1", "a"),
    "mbdump/artist_tag": row("1", "100", "5", N) + row("1", "101", "9", N) + row("1", "102", "0", N),
    "mbdump/release_tag": row("1", "100", "1", N),
    "mbdump/tag": row("100", "heavy metal", "1") + row("101", "rock", "1") + row("102", "unloved", "1"),
}


def archive(path, members):
    with tarfile.open(path, "w:bz2") as tar:
        for name, text in members.items():
            data = text.encode("utf-8")
            info = tarfile.TarInfo(name)
            info.size = len(data)
            tar.addfile(info, io.BytesIO(data))


def exports(root, dump, core, derived):
    folder = root / dump
    folder.mkdir(parents=True, exist_ok=True)
    archive(folder / "mbdump.tar.bz2", core)
    archive(folder / "mbdump-derived.tar.bz2", derived)
    (root / "LATEST").write_text(dump + "\n")
    return root.as_uri() + "/"


def main() -> int:
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    checks = 0

    def check(condition, message):
        nonlocal checks
        if not condition:
            print(f"FAIL: {message}")
            sys.exit(1)
        checks += 1

    mirror = load("musicbrainz_mirror", "musicbrainz-mirror.py")
    match = load("musicbrainz_match", "musicbrainz-match.py")
    today = datetime.date.today()
    dump = today.strftime("%Y%m%d") + "-002605"

    with tempfile.TemporaryDirectory() as tmp:
        root = pathlib.Path(tmp)
        db_file = root / "cache" / "musicbrainz.sqlite"
        os.environ["EJ_MUSICBRAINZ_DB"] = str(db_file)
        url = exports(root / "exports", dump, CORE, DERIVED)
        quiet = io.StringIO()

        with contextlib.redirect_stderr(quiet), contextlib.redirect_stdout(quiet):
            code = mirror.main(["--exports", url, "load"])
        check(code == 0, f"the load succeeds: {quiet.getvalue()}")
        check(mirror.stored_dump(db_file) == dump, "the mirror records the dump it holds")
        check(not db_file.with_name(db_file.name + ".loading").exists(), "the build file is renamed away")

        db, opened = mirror.open_mirror(14)
        check(opened == dump, "a fresh mirror opens")

        accept = mirror.lookup(db, "accept")
        check([c["id"] for c in accept] == ["mbid-accept-de", "mbid-accept-jp"], "both artists named Accept are found")
        check(accept[0]["country"] == "DE" and accept[1]["country"] == "JP", "the country comes from iso_3166_1")
        check(accept[0]["type"] == "Group" and accept[0]["disambiguation"] == "German heavy metal", "type and comment")
        check(accept[0]["life-span"] == {"begin": "1976", "ended": False}, "the begin year, as the API gives it")
        check(accept[0]["area"] == {"name": "Germany"}, "the area by name")
        check(
            [t["name"] for t in accept[0]["tags"]] == ["rock", "heavy metal"],
            "tags by count, and a tag counted 0 is left out",
        )
        state, tiebreak, chosen = match.decide("Accept", accept)
        check((state, tiebreak, chosen["id"]) == ("exact", "country=DE", "mbid-accept-de"), "decide() weighs them")

        moutso = mirror.lookup(db, "Moutso, Pete")
        check([c["id"] for c in moutso] == ["mbid-moutso"], "a sort name finds its artist")
        check("country" not in moutso[0] and moutso[0]["area"] == {"name": "Berlin"}, "a city area has no country")
        check(mirror.lookup(db, "P. Moutso")[0]["id"] == "mbid-moutso", "an alias finds its artist")
        check(mirror.lookup(db, "Zzz Sort") == [], "an alias's sort name does not, as in the search")
        check(mirror.lookup(db, "MOTORHEAD")[0]["id"] == "mbid-motorhead", "case and accents fold away")
        check(mirror.lookup(db, "Simon and Garfunkel")[0]["id"] == "mbid-simon", "`and` reads as `&`")
        check(mirror.lookup(db, "blink-182")[0]["id"] == "mbid-blink", "a typographic hyphen reads as `-`")
        check(mirror.lookup(db, "Tab\tName")[0]["name"] == "Tab\tName", "a COPY escape is read back")
        check(mirror.lookup(db, "Sadtember") == [] and mirror.lookup(db, " ! ") == [], "no match is an empty list")
        check(db.execute("SELECT count(*) FROM artist_tag").fetchone()[0] == 3, "release_tag is not loaded")
        check(
            mirror.links(db, "mbid-accept-de")
            == [
                {"type": "free streaming", "url": "https://open.spotify.com/artist/abc", "ended": False},
                {"type": "bandcamp", "url": "https://accept.bandcamp.com/", "ended": False},
                {"type": "free streaming", "url": "https://open.spotify.com/artist/old", "ended": True},
            ],
            "an artist's links, in link order, with the ended one marked",
        )
        check(mirror.links(db, "mbid-motorhead") == [], "an artist without links has none")
        check(db.execute("SELECT count(*) FROM url_rel").fetchone()[0] == 3, "a url no artist links is not kept")
        tables = {r[0] for r in db.execute("SELECT name FROM sqlite_master WHERE type = 'table'")}
        check(not tables & {"artist_url", "link", "link_type", "url"}, "the four source tables are dropped")
        db.close()

        before = db_file.stat().st_mtime_ns
        quiet = io.StringIO()
        with contextlib.redirect_stderr(quiet), contextlib.redirect_stdout(quiet):
            code = mirror.main(["--exports", url, "load"])
        check(code == 0 and "loaded already" in quiet.getvalue(), "a loaded dump is not loaded again")
        check(db_file.stat().st_mtime_ns == before, "and the file is untouched")
        quiet = io.StringIO()
        with contextlib.redirect_stderr(quiet), contextlib.redirect_stdout(quiet):
            code = mirror.main(["--exports", root.as_uri() + "/nowhere/", "load", "--if-older", "7"])
        check(code == 0 and "not more than 7" in quiet.getvalue(), "--if-older skips a young mirror without a request")

        stale = sqlite3.connect(db_file)
        stale.execute("UPDATE meta SET value = 'an older fold' WHERE key = 'fold'")
        stale.execute("DELETE FROM names")
        stale.commit()
        stale.close()
        quiet = io.StringIO()
        with contextlib.redirect_stdout(quiet):
            mirror.status(db_file)
        check("fold       stale" in quiet.getvalue(), "status names a stale fold")
        db, why = mirror.open_mirror(14)
        check(db is None and "fold changed" in why, f"a stale name index is refused, so no lookup reads it: {why}")
        quiet = io.StringIO()
        with contextlib.redirect_stderr(quiet):
            check(match.use_source("auto") == "api", "auto falls back to the API from a stale name index")
        quiet = io.StringIO()
        with contextlib.redirect_stderr(quiet), contextlib.redirect_stdout(quiet):
            code = mirror.main(["--exports", root.as_uri() + "/nowhere/", "load", "--if-older", "7"])
        check(code == 0 and "rebuilding the name index" in quiet.getvalue(), "a fold change rebuilds the names offline")
        check(mirror.fold_is_current(db_file), "and records the current fold")
        db, _ = mirror.open_mirror(14)
        check(mirror.lookup(db, "Moutso, Pete")[0]["id"] == "mbid-moutso", "sort names are folded again")
        check(mirror.lookup(db, "P. Moutso")[0]["id"] == "mbid-moutso", "and aliases")
        check(mirror.lookup(db, "blink-182")[0]["id"] == "mbid-blink", "and primary names")
        db.close()

        broken = {k: v for k, v in DERIVED.items() if k != "mbdump/tag"}
        url = exports(root / "exports", dump, CORE, broken)
        quiet = io.StringIO()
        with contextlib.redirect_stderr(quiet), contextlib.redirect_stdout(quiet):
            code = mirror.main(["--exports", url, "load", "--force"])
        check(code == mirror.EXIT_LOAD_FAILED, "an archive without a needed member fails the load")
        check("ends without tag" in quiet.getvalue(), f"and names the member: {quiet.getvalue()}")
        check(mirror.stored_dump(db_file) == dump, "the previous mirror stays")
        check(not db_file.with_name(db_file.name + ".loading").exists(), "and the half-built file goes")

        check(mirror.dump_age_days("20261210-002605", datetime.date(2026, 12, 26)) == 16, "the age is in days")
        check(mirror.open_mirror(14, root / "none.sqlite")[0] is None, "no file, no mirror")
        old = sqlite3.connect(db_file)
        old.execute("UPDATE meta SET value = '20200101-000000' WHERE key = 'dump'")
        old.commit()
        old.close()
        db, why = mirror.open_mirror(14)
        check(db is None and "more than 14" in why, f"a stale mirror is refused: {why}")

        quiet = io.StringIO()
        with contextlib.redirect_stderr(quiet):
            check(match.use_source("auto") == "api", "auto falls back to the API from a stale mirror")
        check("asking the API instead" in quiet.getvalue(), "and says so on stderr")
        with contextlib.redirect_stderr(io.StringIO()):
            try:
                match.use_source("local")
                check(False, "local refuses a stale mirror")
            except SystemExit as stop:
                check(stop.code == match.EXIT_CANNOT_RUN, "local exits 2 without a usable mirror")

        fresh = sqlite3.connect(db_file)
        fresh.execute("UPDATE meta SET value = ? WHERE key = 'dump'", (dump,))
        fresh.commit()
        fresh.close()
        with contextlib.redirect_stderr(io.StringIO()):
            check(match.use_source("auto") == "local", "auto takes a fresh mirror")
        row_ = match.match("Accept")
        check(row_["state"] == "exact" and row_["source"] == "local", "a row says the mirror answered")
        check(match.use_source("api") == "api" and match.current_source() == "api", "api ignores the mirror")

    print(f"musicbrainz-mirror: {checks} checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())

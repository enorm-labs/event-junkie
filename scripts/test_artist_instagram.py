#!/usr/bin/env python3
"""Asserts the verdicts artist-instagram.py gives a handle, and what --apply writes for a CONFIRMED one: the handle
and the profile's website, each only into an empty field. For a venue or a promoter, the lines it prints instead.

Usage:
    python3 scripts/test_artist_instagram.py

A plain script, not pytest: it counts its checks and exits non-zero on a failed one.
validate-python.yml runs it. Reaches no network and writes nothing.
"""

import argparse
import contextlib
import importlib.util
import io
import pathlib
import sys
from unittest import mock

HERE = pathlib.Path(__file__).resolve().parent


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("artist_instagram", HERE / "artist-instagram.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def main():
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    m = load()
    failures, checks = [], 0

    def expect(label, actual, wanted):
        nonlocal checks
        checks += 1
        if actual != wanted:
            failures.append(f"{label}: expected {wanted!r}, got {actual!r}")

    def profile(name, *captions):
        posts = [{"caption": c, "timestamp": f"2026-12-{i + 10:02d}T20:00:00+0000"} for i, c in enumerate(captions)]
        return {"name": name, "media": {"data": posts}}

    events = [
        {
            "title": "MILLIAMPERE w/ GIØ, WILDERÍCH b2b DJ Achim Feuervogel & many more",
            "venue": {"slug": "lokschuppen-berlin", "name": "Lokschuppen Berlin"},
            "artistNames": ["GIØ", "UniKhätu", "DJ Achim Feuervogel"],
        },
        {"title": "BCCO x 240KMH", "venue": {"slug": "muenze", "name": "MUENZE"}, "artistNames": ["UniKhätu"]},
    ]
    terms = m.context("UniKhätu", events, {"muenze": "muenze_berlin"})

    expect("accents fold", m.fold("UniKhätu"), m.fold("UniKhatu"))
    expect("Ø folds to o", m.fold("GIØ"), "gio")
    expect("case folds", m.holds("see you at LOKSCHUPPEN berlin", "Lokschuppen Berlin"), True)
    expect("an umlaut spelt out", m.holds("tonight at Münze", "MUENZE"), True)
    expect("whole words only", m.holds("giorgio played", "GIØ"), False)
    expect("a long name run together", m.holds("djachimfeuervogel", "DJ Achim Feuervogel"), True)
    expect("a short name run together does not count", m.holds("liability", "Lia"), False)
    expect("a short name as a word counts", m.holds("lia brln", "Lia"), True)
    expect("the act's own name is no term", ("act", "UniKhätu") in terms, False)
    expect("a title's parts are terms", ("title", "240KMH") in terms, True)
    expect("a filler part is no term", ("title", "many more") in terms, False)
    expect("a venue handle is a term", ("venue", "muenze_berlin") in terms, True)

    confirmed = m.judge("UniKhätu", terms, "unikhatu", profile("UniKhatu", "nothing here", "@muenze_berlin was wild"))
    expect("a venue handle in a caption confirms", confirmed["verdict"], m.CONFIRMED)
    expect("the matching caption's date", [x[0] for x in confirmed["matches"]], ["2026-12-11"])
    expect("the handle and the name both hold it", confirmed["named"], ["name", "handle"])
    with_site = m.judge("UniKhätu", terms, "unikhatu", {**profile("UniKhatu"), "website": "https://x.de"})
    expect("the verdict carries the website", with_site["website"], "https://x.de")

    other_handle = m.judge("UniKhätu", terms, "kkkkkkkhatu_____", profile("UNIKHÄTU", "b2b with gio tonight"))
    expect("the name in the profile name alone", other_handle["named"], ["name"])
    expect("a co-billed act in a caption confirms", other_handle["verdict"], m.CONFIRMED)

    expect("a name match only", m.judge("UniKhätu", terms, "unikhatu", profile("x", "hello"))["verdict"], m.LIKELY)
    expect("a venue only", m.judge("UniKhätu", terms, "zz", profile("x", "MUENZE friday"))["verdict"], m.LIKELY)
    expect("neither", m.judge("UniKhätu", terms, "zz", profile("x", "hello"))["verdict"], m.NO_MATCH)
    expect("no captions", m.judge("UniKhätu", terms, "zz", {"name": "x"})["verdict"], m.NO_MATCH)
    unreadable = m.judge("UniKhätu", terms, "unikhatu", "unreadable")
    expect("an unreadable answer", unreadable["verdict"], m.UNREADABLE)
    expect("an unreadable block says why", "personal account" in "\n".join(m.block(unreadable)), True)

    expect("API error 110 is unreadable", m.links.verdict(400, {"error": {"code": 110}}), "unreadable")

    def asker(answers):
        def ask_for(handle):
            if isinstance(answers[handle], Exception):
                raise answers[handle]
            return answers[handle]

        return ask_for

    good, none = (profile("UniKhatu", "MUENZE"), 10), ("unreadable", 10)
    results, stopped = m.check("UniKhätu", terms, ["a", "unikhatu"], asker({"a": none, "unikhatu": good}))
    expect("a CONFIRMED handle exits 0", m.exit_code(results, stopped), 0)
    results, stopped = m.check("UniKhätu", terms, ["a"], asker({"a": none}))
    expect("no CONFIRMED handle exits 1", m.exit_code(results, stopped), 1)
    results, stopped = m.check(
        "UniKhätu", terms, ["a", "b"], asker({"a": none, "b": m.links.Stopped("Graph error 190")})
    )
    expect("another error stops the run", (len(results), m.exit_code(results, stopped)), (1, 2))
    results, stopped = m.check("UniKhätu", terms, ["unikhatu", "b"], asker({"unikhatu": (good[0], 80), "b": none}))
    expect("the rate-limit stop exits 2, even after a CONFIRMED", (len(results), m.exit_code(results, stopped)), (1, 2))
    results, stopped = m.check("UniKhätu", terms, ["unikhatu"], asker({"unikhatu": (good[0], 80)}))
    expect("a high usage after the last handle is no stop", stopped, None)

    def link(website, name="Max NRG Supply"):
        return m.link_for(name, website)

    sc = "https://soundcloud.com/wutu_dj"
    expect("a SoundCloud profile", link(sc), (m.LINK, "soundcloudUrl", sc))
    expect("a share tracker is dropped", link(f"{sc}?si=abc&utm_source=ig")[2], sc)
    expect("no scheme gets https", link("soundcloud.com/wutu_dj/")[2], sc)
    expect("a SoundCloud track", link(f"{sc}/set-at-muenze")[0], m.IGNORED)
    expect("a SoundCloud short link", link("https://on.soundcloud.com/xyz")[0], m.IGNORED)
    bc = "https://maxnrg.bandcamp.com"
    expect("a Bandcamp profile", link(f"{bc}/music"), (m.LINK, "bandcampUrl", bc))
    expect("a Bandcamp release", link(f"{bc}/album/one")[0], m.IGNORED)
    spotify = "https://open.spotify.com/artist/4Z8W4fKeB5YxbusRsdQVPb"
    expect("a Spotify artist", link(spotify), (m.LINK, "spotifyUrl", spotify))
    expect("a Spotify track", link("https://open.spotify.com/track/1")[0], m.IGNORED)
    yt = "https://www.youtube.com/@maxnrgsupply"
    expect("a YouTube channel", link(yt), (m.LINK, "youtubeUrl", yt))
    expect("a YouTube video", link("https://www.youtube.com/watch?v=abc")[0], m.IGNORED)
    expect("a youtu.be link is a video", link("https://youtu.be/abc")[0], m.IGNORED)
    ra = "https://ra.co/dj/maxnrgsupply"
    expect("an RA DJ page", link(ra), (m.LINK, "residentAdvisorUrl", ra))
    expect("an RA event", link("https://ra.co/events/123")[0], m.IGNORED)
    fb = "https://m.facebook.com/maxnrgsupply"
    expect("a Facebook page", link(fb), (m.LINK, "facebookUrl", fb))
    expect("a Facebook event", link("https://www.facebook.com/events/1")[0], m.IGNORED)
    own = "https://www.maxnrgsupply.de/about?lang=en"
    expect("an own site keeps its query", link(own), (m.LINK, "websiteUrl", own))
    expect("an unknown host is the website", link("https://wutu.de", "Wutu"), (m.LINK, "websiteUrl", "https://wutu.de"))
    expect("a site that does not name the act", link("https://somelabel.com/artists")[0], m.MANUAL)
    tree = "https://linktr.ee/maxnrgsupply"
    expect("a Linktree is the operator's", link(tree), (m.MANUAL, None, tree))
    expect("a ticket shop", link("https://www.eventbrite.de/e/123")[0], m.IGNORED)
    mail = link("mailto:booking@example.de")
    expect("a mailto is ignored", mail[0], m.IGNORED)
    expect("a mailto is not printed", "example.de" in mail[2], False)
    expect("a phone link is ignored", link("tel:+4930123456")[0], m.IGNORED)
    expect("no website", link(None)[0], m.IGNORED)
    expect("an empty website", link("  ")[0], m.IGNORED)

    ig = "https://www.instagram.com/wutu_dj/"
    artist = {"id": 17785, "name": "Wutu", "soundcloudUrl": None, "instagramUrl": None}
    held = {**artist, "instagramUrl": ig}
    lines, body = m.outcome(artist, "wutu_dj", sc)
    expect(
        "the handle and the website share one write, each expecting an empty field",
        body,
        {"instagramUrl": ig, "soundcloudUrl": sc, "expect": {"instagramUrl": None, "soundcloudUrl": None}},
    )
    expect("the LINK lines", lines, [f"LINK  17785 instagramUrl {ig}", f"LINK  17785 soundcloudUrl {sc}"])
    lines, body = m.outcome(artist, "wutu_dj", None)
    expect("an empty instagramUrl is written alone", body, {"instagramUrl": ig, "expect": {"instagramUrl": None}})
    expect("no website still says so", lines[1], f"{m.IGNORED}  the profile has no website")
    lines, body = m.outcome(held, "wutu_dj", sc)
    expect("a stored instagramUrl is KEPT", lines[0], f"KEPT  17785 instagramUrl {ig}")
    expect("a stored instagramUrl is not in the write", body, {"soundcloudUrl": sc, "expect": {"soundcloudUrl": None}})
    lines, _ = m.outcome({**artist, "instagramUrl": "https://www.instagram.com/other/"}, "wutu_dj", None)
    expect("a different stored handle names the confirmed one", lines[0].endswith(f"(the handle is {ig})"), True)
    lines, body = m.outcome({**held, "soundcloudUrl": sc}, "wutu_dj", sc)
    expect("both stored, no write", (lines[1], body), (f"KEPT  17785 soundcloudUrl {sc}", None))
    lines, _ = m.outcome({**held, "soundcloudUrl": "https://soundcloud.com/other"}, "wutu_dj", sc)
    expect("a different stored value names the profile's", lines[1].endswith(f"(the profile names {sc})"), True)
    expect(
        "a Linktree line",
        m.outcome(held, "wutu_dj", tree),
        ([f"KEPT  17785 instagramUrl {ig}", f"MANUAL  17785 {tree}"], None),
    )
    expect("the lines go under the block", m.block(confirmed, ["LINK  x"])[-1], "  LINK  x")

    sent = []
    one = [("wutu_dj", m.outcome(artist, "wutu_dj", sc)[1])]
    expect(
        "one CONFIRMED handle writes",
        (m.write_links(artist, one, lambda i, b: sent.append((i, b))), sent),
        (0, [(17785, one[0][1])]),
    )
    sent.clear()
    expect(
        "two CONFIRMED handles write nothing",
        (m.write_links(artist, one * 2, lambda i, b: sent.append(b)), sent),
        (0, []),
    )
    expect(
        "a KEPT line writes nothing", (m.write_links(artist, [("a", None)], lambda i, b: sent.append(b)), sent), (0, [])
    )

    def refuse(_id, _body):
        raise m.urllib.error.HTTPError("u", 409, "Conflict", {}, None)

    expect(
        "a 409 on the handle exits 2",
        m.write_links(artist, [("wutu_dj", m.outcome(artist, "wutu_dj", None)[1])], refuse),
        2,
    )
    expect("a refused write exits 2", m.write_links(artist, one, refuse), 2)

    def apply_run(answer, stored=artist):
        """main() with --apply against stubs: (exit code, the PATCH bodies sent)."""
        bodies = []
        events = [{"title": "Night", "venue": {"slug": "club", "name": "Club Berlin"}, "artistNames": []}]
        with (
            mock.patch.object(m, "importer_for", lambda env: "http://importer"),
            mock.patch.object(m, "read_billing", lambda *a: (dict(stored), events, {})),
            mock.patch.object(m.links, "read_token", lambda: "t"),
            mock.patch.object(m, "ask", lambda h, t, p: (answer, 10)),
            mock.patch.object(m, "http_request", lambda url, method, body: bodies.append(body)),
            contextlib.redirect_stdout(io.StringIO()),
        ):
            code = m.main(["17785", "@wutu_dj", "--apply"])
        return code, bodies

    code, bodies = apply_run({"name": "Wutu", "media": {"data": [{"caption": "at Club Berlin"}]}, "website": sc})
    expect(
        "--apply on a CONFIRMED handle sends the handle and the website",
        (code, bodies),
        (0, [{"instagramUrl": ig, "soundcloudUrl": sc, "expect": {"instagramUrl": None, "soundcloudUrl": None}}]),
    )
    code, bodies = apply_run({"name": "Wutu", "media": {"data": [{"caption": "hello"}]}, "website": sc})
    expect("--apply on a LIKELY handle sends nothing", (code, bodies), (1, []))
    code, bodies = apply_run({"name": "x", "media": {"data": []}})
    expect("--apply on NO MATCH sends nothing", (code, bodies), (1, []))
    code, bodies = apply_run("unreadable")
    expect("--apply on UNREADABLE sends nothing", (code, bodies), (1, []))

    venue_events = [
        {"title": "BCCO x 240KMH", "venue": {"slug": "muenze", "name": "MUENZE"}, "artistNames": ["UniKhätu"]},
    ]
    venue_terms = m.context("MUENZE", venue_events, {"muenze": "muenze_berlin"}, venues=False)
    expect("a venue's own name is no term", [k for k, _ in venue_terms if k == "venue"], [])
    expect("a venue keeps its acts", ("act", "UniKhätu") in venue_terms, True)
    by_caption = m.judge("MUENZE", venue_terms, "muenze_berlin", profile("MÜNZE", "240KMH tonight"))
    expect("a venue CONFIRMED by a caption", by_caption["verdict"], m.CONFIRMED)
    by_host = m.judge(
        "MUENZE",
        venue_terms,
        "mz",
        {**profile("x"), "website": "muenze.berlin/programm"},
        m.host_of("https://www.muenze.berlin/"),
    )
    expect("a venue CONFIRMED by its website host", (by_host["verdict"], by_host["own_host"]), (m.CONFIRMED, True))
    expect("the host line", "  website on the venue's own host: muenze.berlin/programm" in m.block(by_host), True)
    other_host = m.judge("MUENZE", venue_terms, "mz", {**profile("x"), "website": "https://other.de"}, "muenze.berlin")
    expect("another host does not confirm", other_host["verdict"], m.NO_MATCH)
    expect("a mail link has no host", m.host_of("mailto:a@muenze.berlin"), None)

    promoter_terms = m.context("36 Concerts", venue_events, {"muenze": "muenze_berlin"})
    by_venue = m.judge("36 Concerts", promoter_terms, "36concerts", profile("36 Concerts", "see you at @muenze_berlin"))
    expect("a promoter CONFIRMED by a venue it played", by_venue["verdict"], m.CONFIRMED)
    likely = m.judge("36 Concerts", promoter_terms, "36concerts", profile("36 Concerts", "hello"))
    expect("a promoter's LIKELY", likely["verdict"], m.LIKELY)

    venue = {"slug": "muenze", "name": "MUENZE", "instagramUrl": None, "websiteUrl": None}
    expect(
        "a venue's lines go to the migration",
        m.listing("venue", venue, "muenze_berlin", "https://muenze.berlin"),
        ["MIGRATION  muenze instagram muenze_berlin", "MIGRATION  muenze website https://muenze.berlin"],
    )
    promoter = {"slug": "36concerts", "name": "36 Concerts", "instagramUrl": None, "websiteUrl": "https://36c.de"}
    expect(
        "a promoter's lines go to REVIEWED.tsv, a stored site KEPT",
        m.listing("promoter", promoter, "36concerts", "https://36concerts.de"),
        [
            "REVIEWED  36concerts instagram https://www.instagram.com/36concerts/",
            "KEPT  36concerts websiteUrl https://36c.de",
        ],
    )
    stored = {**venue, "instagramUrl": "https://www.instagram.com/old/"}
    expect(
        "a stored venue handle is KEPT",
        m.listing("venue", stored, "muenze_berlin", None)[0],
        "KEPT  muenze instagramUrl https://www.instagram.com/old/ (the handle is muenze_berlin)",
    )
    expect(
        "a venue's SoundCloud is no website",
        m.listing("venue", venue, "muenze_berlin", sc)[1],
        f"{m.IGNORED}  not a website: {sc}",
    )

    def kind_run(kind, answer, subject):
        """main() for a venue or promoter against stubs: (exit code, output, the requests that wrote)."""
        writes, out = [], io.StringIO()
        with (
            mock.patch.object(m, "importer_for", lambda env: "http://importer"),
            mock.patch.object(m, "read_billing", lambda *a: (dict(subject), venue_events, {"muenze": "muenze_berlin"})),
            mock.patch.object(m.links, "read_token", lambda: "t"),
            mock.patch.object(m, "ask", lambda h, t, p: (answer, 10)),
            mock.patch.object(m, "http_request", lambda *a: writes.append(a)),
            contextlib.redirect_stdout(out),
        ):
            code = m.main(["--kind", kind, subject["slug"], "@x"])
        return code, out.getvalue(), writes

    code, out, writes = kind_run("venue", profile("MUENZE", "240KMH"), venue)
    expect("a CONFIRMED venue prints its MIGRATION line", (code, "MIGRATION  muenze instagram x" in out), (0, True))
    expect("a venue run writes nothing", writes, [])
    code, out, writes = kind_run("promoter", profile("36 Concerts", "hello"), promoter)
    expect("a LIKELY promoter prints no REVIEWED line", (code, "REVIEWED" in out, writes), (1, False, []))

    for argv, label in (
        (["--kind", "venue", "muenze", "x", "--apply"], "--apply with --kind venue is refused"),
        (["--kind", "promoter", "36concerts", "x", "--apply"], "--apply with --kind promoter is refused"),
        (["muenze", "x"], "an artist named by a slug is refused"),
    ):
        try:
            with contextlib.redirect_stderr(io.StringIO()):
                m.main(argv)
            code = None
        except SystemExit as e:
            code = e.code
        expect(label, code, 2)

    expect("the request asks for the website", "website" in m.PROFILE_FIELDS, True)
    expect("the request never asks for the biography", "biography" in m.PROFILE_FIELDS, False)

    for failure in failures:
        print(f"FAIL {failure}")
    print(f"{checks - len(failures)}/{checks} checks passed")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())

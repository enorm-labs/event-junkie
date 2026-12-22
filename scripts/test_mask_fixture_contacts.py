#!/usr/bin/env python3
"""Asserts what mask-fixture-contacts.py masks and what it leaves: a valid mask, escapes kept whole,
Cloudflare values re-encoded, character references decoded and masked (#6741), an address split by an
iCalendar fold joined and found (#6819), and iCalendar UIDs,
handles and the project's own senders untouched (#4855);
and a third party's Google API key masked wherever it stands, and never printed whole (#4964);
and a ditix shop's organizer imprint masked, a short value only inside its own object (#7198).

Usage:
    python3 scripts/test_mask_fixture_contacts.py

A plain script, not pytest: it counts its checks and exits non-zero on the first failure.
validate-python.yml runs it. Reaches no network and no git, and writes nothing.
The addresses and keys below are invented: none belongs to a venue or a person.
"""

import argparse
import importlib.util
import json
import pathlib
import sys

HERE = pathlib.Path(__file__).resolve().parent


def load():
    spec = importlib.util.spec_from_file_location("mask", HERE / "mask-fixture-contacts.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def main() -> int:
    argparse.ArgumentParser(description=__doc__.split("\n\n", 1)[0]).parse_args()
    mask = load()
    checks = 0

    def same(actual, expected, what):
        nonlocal checks
        if actual != expected:
            print(f"FAIL {what}: expected {expected!r}, got {actual!r}")
            sys.exit(1)
        checks += 1

    line, n = mask.mask_line("Tickets: kasse@club-invented.de, Presse: presse@club-invented.de")
    same(line, "Tickets: k-masked@example.de, Presse: p-masked@example.de", "a plain address becomes a valid mask")
    same(n, 2, "both addresses count")
    same(bool(mask.ADDRESS.fullmatch("k-masked@example.de")), True, "the mask is still an address")

    same(mask.mask_line('href="mailto:info@club-invented.de"')[0], 'href="mailto:i-masked@example.de"', "a mailto link")
    same(
        mask.mask_line('"text":"Mail \\u003einfo@club-invented.de"')[0],
        '"text":"Mail \\u003ei-masked@example.de"',
        "a \\u escape stays",
    )
    same(
        mask.mask_line('"text":"Fragen?\\ninfo@club-invented.de"')[0],
        '"text":"Fragen?\\ni-masked@example.de"',
        "a \\n escape stays",
    )
    same(mask.mask_line("mailto%3Ainfo@club-invented.de")[0], "mailto%3Ai-masked@example.de", "a %XX escape stays")
    same(
        mask.mask_line('"text":"Folgt uns\\n@club.invented"')[0],
        '"text":"Folgt uns\\n@club.invented"',
        "a handle after an escape stays",
    )

    same(mask.mask_line("UID:4711@club-invented.de\n")[0], "UID:4711@club-invented.de\n", "an iCalendar UID stays")
    same(
        mask.mask_line("ORGANIZER;CN=Club:mailto:booking@club-invented.de")[0],
        "ORGANIZER;CN=Club:mailto:b-masked@example.de",
        "an ORGANIZER is a contact",
    )
    same(
        mask.mask_line("logo@2x.png and noreply@notify.event-junkie.de")[0],
        "logo@2x.png and noreply@notify.event-junkie.de",
        "an image and our own sender stay",
    )
    same(mask.mask_line("already x-masked@example.de")[1], 0, "a mask is not masked again")

    encoded = mask.cf_encode("info@club-invented.de", 0x42)
    masked_line = mask.mask_line(f'<a data-cfemail="{encoded}">[email protected]</a>')[0]
    value = masked_line.split('data-cfemail="', 1)[1].split('"', 1)[0]
    same(mask.cf_decode(value), "i-masked@example.de", "a Cloudflare value decodes to the mask")
    same(value[:2], "42", "a Cloudflare value keeps its key")

    same(mask.unmasked("Tickets: kasse@club-invented.de"), ["kasse@club-invented.de"], "check finds a plain address")
    same(
        mask.unmasked(f'<a href="/cdn-cgi/l/email-protection#{encoded}">'),
        ["info@club-invented.de"],
        "check decodes a Cloudflare value",
    )
    same(mask.unmasked("UID:4711@club-invented.de"), [], "check skips a UID")
    same(mask.unmasked("Tickets: k-masked@example.de"), [], "check passes a mask")

    def entities(text: str, hexadecimal: bool) -> str:
        return "".join(f"&#x{ord(c):x};" if hexadecimal else f"&#{ord(c)};" for c in text)

    decimal = entities("info@club-invented.de", False)
    same(
        mask.mask_line(f"Mail: {decimal}")[0], "Mail: i-masked@example.de", "a decimal-encoded address becomes the mask"
    )
    same(
        mask.mask_line(f"Mail: {entities('info@club-invented.de', True)}")[0],
        "Mail: i-masked@example.de",
        "a hex-encoded one too",
    )
    mixed = "&#107;&#x75;rs&#64;club-invented&#46;de"
    same(
        mask.mask_line(f'<a href="mailto:{mixed}">{mixed}</a>'),
        ('<a href="mailto:k-masked@example.de">k-masked@example.de</a>', 2),
        "mixed, in a mailto link",
    )
    same(
        mask.mask_line("&#105;nfo@club-invented.de")[0],
        "i-masked@example.de",
        "an address with one encoded letter is masked whole",
    )
    same(mask.mask_line("info&#64;club-invented.de")[0], "i-masked@example.de", "an encoded @ between plain letters")
    same(
        mask.mask_line(f"Tel. &#160;{decimal}")[0],
        "Tel. &#160;i-masked@example.de",
        "a non-address reference in front stays",
    )
    same(mask.mask_line(entities("x-masked@example.de", False))[1], 0, "an encoded example.de address stays")
    same(mask.mask_line("Fish &#38; Chips &#64; the bar")[1], 0, "references that make no address stay")
    same(mask.unmasked(f"Mail: {mixed}"), ["kurs@club-invented.de"], "check decodes an encoded address")
    same(
        mask.unmasked("&#105;nfo@club-invented.de"),
        ["info@club-invented.de"],
        "check reports a partly encoded address once",
    )

    feed = "DESCRIPTION:Reservierung: kasse@club-inv\r\n ented.de\r\nSUMMARY:Konzert\r\n"
    ics = pathlib.Path("feed.ics")
    same(
        mask.unfolded(ics, feed),
        "DESCRIPTION:Reservierung: kasse@club-invented.de\r\nSUMMARY:Konzert\r\n",
        "a feed's fold inside an address is joined",
    )
    same(
        mask.unmasked(mask.unfolded(ics, feed).splitlines()[0]),
        ["kasse@club-invented.de"],
        "check finds the address a fold split",
    )
    same(
        mask.mask_line(mask.unfolded(ics, feed).splitlines(keepends=True)[0]),
        ("DESCRIPTION:Reservierung: k-masked@example.de\r\n", 1),
        "mask masks it whole",
    )
    same(
        mask.numbered_lines(ics, feed),
        [(1, "DESCRIPTION:Reservierung: kasse@club-invented.de"), (3, "SUMMARY:Konzert")],
        "check points at the file line the address starts on",
    )
    same(mask.unfolded(pathlib.Path("page.html"), "a\n b"), "a\n b", "an HTML line break is no fold")
    same(mask.unfolded(pathlib.Path("feed.ics"), "A:x\n\ty"), "A:xy", "an LF feed and a tab fold too")

    key = "AIza" + "Sy" + "0123456789abcdefghijklmnopqrstuvw"
    same(len(key), 39, "the invented key has a real key's length")
    same(
        mask.mask_line(f'<iframe src="https://maps.example.de/embed?key={key}&q=Berlin">')[0],
        f'<iframe src="https://maps.example.de/embed?key={mask.MASKED_KEY}&q=Berlin">',
        "a key in an attribute is masked",
    )
    same(mask.mask_line(f"webcard.mapsKey='{key}';")[1], 1, "a key in a script is masked and counted")
    same(mask.mask_line(f"UID:{key}")[1], 1, "a key on a UID line is masked too")
    same(mask.unmasked_keys(f"src=x?key={mask.MASKED_KEY}"), [], "check passes the placeholder")
    same(mask.unmasked_keys("AIzaShort and AIza-word"), [], "a short AIza word is no key")
    found = mask.unmasked_keys(f"key={key}")
    same(found, ["AIzaSy01…"], "check finds a key and shows only its start")
    same(key in "".join(found), False, "check never prints the whole key")

    organizer = {
        "name": "Invented Events",
        "managingDirector": "Erika Invented",
        "street": "Erfundene Allee",
        "houseNr": "20",
        "zip": "99999",
        "city": "Erfundenstadt",
        "vatId": "DE999999999",
        "customerCarePhoneNumber": "0151 99999999",
        "googleAdsTagId": "AW-999999999",
    }
    location = {"name": "Club", "street": "Clubstraße", "houseNr": "20", "zip": "99999", "city": "Erfundenstadt"}
    payload = json.dumps(
        {"props": {"pageProps": {"event": {"timestamp": 1800000020000, "location": location}, "organizer": organizer}}}
    )
    page = (
        '<html><body><script type="application/ld+json">'
        '{"organizer":{"name":"Invented Events","founder":"Erika Invented"}}</script>'
        "<footer><div>Erika Invented</div><div>Erfundene Allee<!-- --> <!-- -->20</div>"
        "<div>99999<!-- --> <!-- -->Erfundenstadt</div></footer>"
        f'<script id="__NEXT_DATA__" type="application/json">{payload}</script></body></html>'
    )
    flagged = mask.unmasked_imprint(page)
    same(sorted(field for _, field in flagged), sorted(set(organizer) - {"name"}), "check flags every imprint field")
    same({line for line, _ in flagged}, {1}, "check points at the payload's line")
    same(any("Erika" in field for _, field in flagged), False, "check never prints a value")

    masked_page, n = mask.mask_imprint(page)
    same(n, 8, "every imprint field counts once")
    data = json.loads(mask.NEXT_DATA.search(masked_page).group(1))["props"]["pageProps"]
    same(data["organizer"]["managingDirector"], "Max Mustermann", "the director becomes the placeholder")
    same(data["organizer"]["houseNr"], "1", "a short value is masked inside the organizer")
    same(data["organizer"]["name"], "Invented Events", "the shop's name stays")
    same(data["event"]["location"]["houseNr"], "20", "the venue's own house number stays")
    same(data["event"]["location"]["zip"], "99999", "the venue's short postcode stays")
    same(data["event"]["location"]["street"], "Clubstraße", "the venue's own street stays")
    same(data["event"]["timestamp"], 1800000020000, "a short value is never replaced outside the organizer")
    same("Erika Invented" in masked_page, False, "a long value goes everywhere, JSON-LD and footer included")
    same(
        "<div>Musterstraße<!-- --> <!-- -->1</div><div>12345<!-- --> <!-- -->Musterstadt" in masked_page,
        True,
        "the footer address is masked as a whole",
    )
    same(mask.unmasked_imprint(masked_page), [], "check passes a masked page")
    same(mask.mask_imprint(masked_page), (masked_page, 0), "a masked page stays byte for byte")

    kept = page.replace('"0151 99999999"', '"0176 12345678"')
    same(
        "customerCarePhoneNumber" in {field for _, field in mask.unmasked_imprint(kept)},
        False,
        "an invented test number counts as masked",
    )
    same(
        mask.unmasked_imprint("<html><p>Geschäftsführer Erika Invented</p></html>"),
        [],
        "event text without a payload is not an imprint",
    )
    same(mask.mask_imprint('<script id="__NEXT_DATA__">not json</script>')[1], 0, "a payload that is not JSON is left")

    print(f"OK {checks} checks")
    return 0


if __name__ == "__main__":
    sys.exit(main())

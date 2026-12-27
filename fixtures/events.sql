-- The reusable test dataset (#272): the same rows everywhere, no network, one file. Three consumers
-- read it: `scripts/dev-env.sh seed-fixture`, the BFF's `FixtureTest`, which asserts every shape
-- below through the API and so fails the build when a migration breaks this file, and `dast.yml`,
-- which spiders these rows on k3d (#1421). A fixture and not an import, on purpose: `seed-all` and
-- `k3d-rehearsal.sh import` fetch real venue pages, and a scanner or a test should not.
-- `accounts.sql` adds two signed-in accounts on these rows (#4102); every consumer loads it after this file.
--
-- Two halves. The generated half is volume: thirty events over fourteen days, rows on both sides of
-- every filter. The named half is one event per shape, `source_id = 'fixture-<shape>'`, so a test
-- finds the row by name: a multi-artist bill, a festival, sold out, free, no price, no genre, two
-- rooms of one venue on one night, relocated, cancelled, postponed, past, a translated description,
-- and one artist MusicBrainz verified and enriched.
--
-- Dates are relative to today in Berlin, the BFF's day. CURRENT_DATE follows the session zone, which
-- is UTC on CI (#2556). The past row is three days back, because the BFF keeps yesterday's late
-- starts listed until 06:00 (#299). No row has an image: `image_url` needs the
-- attribution triple (V020). Every name is schema-qualified, because psql and the BFF's R2DBC client
-- both run this and only one of them has a session to set `search_path` on.
--
-- **Keeping it current is FixtureTest's job, not memory's.** It asserts that every column of `event`,
-- `venue` and `artist` is set on some row, and that every `EventStatus` and `ArtistRole` value is
-- here. A migration adding a NOT NULL column or a CHECK breaks the load and names the column; a
-- nullable one loads and covers nothing, and the column assertion is what catches that. Add the row,
-- or waive the column in `FixtureTest.WAIVED` with a reason.

INSERT INTO events.venue (name, slug, address, postal_code, district, latitude, longitude, website_url, description, description_language,
                          description_alt, description_alt_language, venue_types, capacity, programme_families, programme_event_types)
VALUES
    ('Kesselhaus Nord', 'kesselhaus-nord', 'Prenzlauer Allee 1', '10405', 'prenzlauer-berg', 52.531000, 13.421000, 'https://kesselhaus-nord.example', 'Ein Club im alten Kesselhaus. Zwei Floors, ein Garten.', 'de',
     'A club in the old boiler house. Two floors and a garden.', 'en', '{club,open-air}', 800, '{electronic}', '{PARTY}'),
    ('Salon Zur Wilden Renate & Co.', 'salon-zur-wilden-renate-co', 'Alt-Stralau 70', '10245', 'friedrichshain', 52.497000, 13.470000, 'https://renate.example', NULL, NULL, NULL, NULL,
     '{bar}', NULL, '{punk}', '{CONCERT}'),
    ('Jazzkeller $& Kreuzberg', 'jazzkeller-kreuzberg', 'Oranienstraße 12', '10999', 'kreuzberg', 52.501000, 13.421000, 'https://jazzkeller.example', 'Small basement stage. Jazz on weekdays, blues at the weekend.', 'en', NULL, NULL,
     '{live-venue,bar}', 60, '{jazz-blues}', '{CONCERT}');

-- A venue we know but do not import (#2766): no event_source row, a programme link, a review date, a programme check (#2993). The three
-- above each get a source, disabled so no scheduler on a seeded stack ever fetches the example URLs, because
-- "imported" means a source points at the venue. A real `EventSource` name, so the admin API can read the rows.
-- Its Instagram and Facebook links (#2839) point at `.example` hosts too, so a spider that follows them leaves nothing.
INSERT INTO events.venue (name, slug, address, postal_code, district, latitude, longitude, website_url, venue_types, programme_url, reviewed_at,
                          programme_checked_at, instagram_url, facebook_url)
VALUES ('Hinterhof Bar', 'hinterhof-bar', 'Weserstraße 99', '12045', 'neukoelln', 52.487000, 13.432000, 'https://hinterhof.example', '{bar}',
        'https://hinterhof.example/programm', '2026-10-06 18:00:00+00', '2026-10-12 09:00:00+00', 'https://instagram.example/hinterhof_bar/',
        'https://facebook.example/hinterhofbar/');

-- A venue that closed for good (ADR-046): it keeps its row and its page, and the venue lists leave it out.
INSERT INTO events.venue (name, slug, address, postal_code, district, latitude, longitude, website_url, venue_types, closed_on)
VALUES ('Alter Güterbahnhof', 'alter-gueterbahnhof', 'Greifswalder Straße 200', '10405', 'prenzlauer-berg', 52.540000, 13.436000,
        'https://gueterbahnhof.example', '{club}', '2026-08-30');

INSERT INTO events.event_source (venue_id, name, slug, url, source_type, enabled)
SELECT id, name, 'fixture-' || slug, website_url, 'A_TRANE', FALSE
FROM events.venue
WHERE slug IN ('kesselhaus-nord', 'salon-zur-wilden-renate-co', 'jazzkeller-kreuzberg');

-- Character tags (#2379): one venue with two, so the list, the detail and the filter each have a row.
INSERT INTO events.venue_character_tag (venue_id, tag, source_url)
SELECT v.id, t.tag, t.source_url
FROM events.venue v
JOIN (VALUES ('queer', 'https://kesselhaus-nord.example/about'), ('awareness-team', 'https://kesselhaus-nord.example/awareness'))
    AS t(tag, source_url) ON true
WHERE v.slug = 'kesselhaus-nord';

-- Stations (#2724): three within walking distance of Kesselhaus Nord, and one beyond it that no page names.
INSERT INTO events.transit_stop (gtfs_stop_id, name, latitude, longitude, lines, imported_at)
VALUES ('fixture-metzer-str', 'Metzer Str.', 52.531700, 13.419000, '{M2}', '2026-10-02 04:45:00+00'),
       ('fixture-senefelderplatz', 'U Senefelderplatz', 52.532200, 13.412600, '{U2}', '2026-10-02 04:45:00+00'),
       ('fixture-danziger-str', 'Prenzlauer Allee/Danziger Str.', 52.539000, 13.423500, '{M2,M10}', '2026-10-02 04:45:00+00'),
       ('fixture-schoenhauser-allee', 'S+U Schönhauser Allee', 52.549100, 13.413400, '{S8,S41,S42,U2,M1,12}', '2026-10-02 04:45:00+00');

INSERT INTO events.promoter (name, slug, website_url, instagram_url)
VALUES ('Nachtschicht Kollektiv', 'nachtschicht-kollektiv', 'https://nachtschicht.example', 'https://instagram.example/nachtschicht/');

INSERT INTO events.artist (name, slug, website_url)
VALUES
    ('Møbius Trio', 'mobius-trio', 'https://mobius.example'),
    ('DJ Überdruck', 'dj-uberdruck', NULL);

INSERT INTO events.genre_tag (name, slug, family)
VALUES
    ('Techno', 'techno', 'electronic'),
    ('Punk', 'punk', 'punk'),
    ('Jazz', 'jazz', 'jazz-blues');

-- The generated half. Thirty events across fourteen days, ten per venue. generate_series keeps the fixture short and the
-- count fixed, and the modulo arithmetic spreads genres, prices and flags so every filter the BFF
-- exposes has rows on both sides of it.
INSERT INTO events.event (venue_id, title, subtitle, description, description_language, event_type, slug, event_date, doors_time, start_time,
                   end_date, end_time, source_url, source_id, ticket_url, genre, price_presale, price_box_office, sold_out, free)
SELECT v.id,
       CASE v.slug
           WHEN 'kesselhaus-nord' THEN 'Nachtschicht #' || n || ' — Techno bis früh'
           WHEN 'salon-zur-wilden-renate-co' THEN 'Punk''s Not Dead Vol. ' || n
           ELSE 'Jazz $& Blues Session ' || n
       END,
       CASE WHEN n % 3 = 0 THEN 'Support: Møbius Trio' END,
       CASE WHEN n % 2 = 0 THEN 'Türöffnung eine Stunde vor Beginn. Keine Fotos auf dem Floor. <b>nicht</b> HTML.' END,
       CASE WHEN n % 2 = 0 THEN 'de' END,
       CASE WHEN v.slug = 'kesselhaus-nord' THEN 'PARTY' ELSE 'CONCERT' END,
       v.slug || '-' || n || '-' || to_char(timezone('Europe/Berlin', now())::date + n, 'YYYY-MM-DD'),
       timezone('Europe/Berlin', now())::date + n,
       TIME '19:00',
       TIME '20:00',
       CASE WHEN v.slug = 'kesselhaus-nord' THEN timezone('Europe/Berlin', now())::date + n + 1 END,
       CASE WHEN v.slug = 'kesselhaus-nord' THEN TIME '08:00' END,
       v.website_url || '/events/' || n,
       'dast-' || v.slug || '-' || n,
       CASE WHEN n % 4 = 0 THEN 'https://tickets.example/' || v.slug || '/' || n END,
       CASE v.slug WHEN 'kesselhaus-nord' THEN 'Techno' WHEN 'salon-zur-wilden-renate-co' THEN 'Punk' ELSE 'Jazz' END,
       CASE WHEN n % 5 <> 0 THEN 12.50 + n END,
       CASE WHEN n % 5 <> 0 THEN 15.00 + n END,
       n = 7,
       n % 5 = 0
FROM events.venue v
         CROSS JOIN generate_series(1, 10) AS n
-- Only the imported venues: the one we do not import has no events.
WHERE EXISTS (SELECT 1 FROM events.event_source s WHERE s.venue_id = v.id);

INSERT INTO events.event_genre_tag (event_id, genre_tag_id)
SELECT e.id, g.id
FROM events.event e
         JOIN events.genre_tag g ON g.name = e.genre
WHERE e.source_id LIKE 'dast-%';

INSERT INTO events.event_artist (event_id, artist_id, role, billing_order)
SELECT e.id, a.id, 'HEADLINER', 0
FROM events.event e
         JOIN events.artist a ON a.slug = CASE WHEN e.event_type = 'PARTY' THEN 'dj-uberdruck' ELSE 'mobius-trio' END
WHERE e.source_id LIKE 'dast-%';

INSERT INTO events.event_promoter (event_id, promoter_id)
SELECT e.id, p.id
FROM events.event e
         CROSS JOIN events.promoter p
WHERE e.source_id LIKE 'dast-%' AND e.event_type = 'PARTY';

-- ============================================================================================
-- The named half: one event per shape, `source_id = 'fixture-<shape>'`. Each row is the whole
-- shape and nothing else, so a test that fails names the one thing that broke.
-- ============================================================================================

-- The cast for the named rows. `mobius-trio` above is the one row a MusicBrainz lookup verified
-- (ADR-031). The MBID is nobody's: the site links it and MusicBrainz answers 404, which is the
-- right outcome for an invented artist and beats borrowing a real act's identity. It is also the one
-- row the enrichment filled (V040), so the artist page has a row with every profile and `founded`,
-- which V040 allows only for an ensemble, and a Wikipedia lead with its credit (V054). Its
-- occupations were read and name no comedian (V094), its genres name jazz (V265), and the read is stamped (V266).
UPDATE events.artist
SET musicbrainz_id = '00000000-0000-4000-8000-000000000272',
    musicbrainz_match = 'EXACT',
    musicbrainz_checked_at = now(),
    musicbrainz_enriched_at = now(),
    artist_type = 'GROUP',
    founded = '2014',
    founded_in = 'Leipzig',
    country = 'DE',
    bandcamp_url = 'https://mobiustrio.bandcamp.example',
    soundcloud_url = 'https://soundcloud.example/mobius-trio',
    discogs_url = 'https://discogs.example/artist/mobius-trio',
    wikidata_url = 'https://wikidata.example/wiki/Q272',
    resident_advisor_url = 'https://ra.example/dj/mobius-trio',
    spotify_url = 'https://spotify.example/artist/mobius-trio',
    deezer_url = 'https://deezer.example/artist/mobius-trio',
    comedian = false,
    wikidata_genres = '{Q8341}',
    wikidata_read_at = now(),
    description = 'Møbius Trio ist eine deutsche Jazz-Band aus Leipzig, die 2014 gegründet wurde und kammermusikalischen Jazz spielt.',
    description_language = 'de',
    description_attribution = 'Wikipedia',
    description_licence_id = 'CC-BY-SA-4.0',
    description_source_url = 'https://de.wikipedia.example/wiki/Møbius_Trio',
    description_alt = 'Møbius Trio is a German jazz band from Leipzig, formed in 2014, that plays chamber jazz.',
    description_alt_language = 'en',
    description_alt_origin = 'WIKIPEDIA',
    description_alt_attribution = 'Wikipedia',
    description_alt_licence_id = 'CC-BY-SA-4.0',
    description_alt_source_url = 'https://en.wikipedia.example/wiki/Møbius_Trio'
WHERE slug = 'mobius-trio';
-- An operator fixed its name by hand, so the enrichment keeps the `ø` and the case (ADR-042).
UPDATE events.artist SET name_pinned = true WHERE slug = 'mobius-trio';

-- `dj-uberdruck` is the row MusicBrainz does not know and Discogs does (ADR-035): the artist page
-- shows its Discogs link with the "Data provided by Discogs." line. The id is nobody's, as above.
-- A Wikidata search by its name found no comedian (V353, ADR-063).
UPDATE events.artist
SET musicbrainz_match = 'NONE',
    musicbrainz_checked_at = now(),
    comedian = false,
    comedian_by_name_at = now(),
    discogs_match = 'EXACT',
    discogs_id = 272,
    discogs_checked_at = now(),
    discogs_url = 'https://discogs.example/artist/272-DJ-Uberdruck'
WHERE slug = 'dj-uberdruck';

INSERT INTO events.artist (name, slug, website_url, description, facebook_url, instagram_url, youtube_url)
VALUES
    ('Anna Kessel', 'anna-kessel', 'https://annakessel.example',
     'Songwriterin aus Leipzig. Zweites Album im Frühjahr.', 'https://facebook.example/annakessel',
     'https://instagram.example/annakessel', 'https://youtube.example/@annakessel'),
    ('Rauhfaser', 'rauhfaser', NULL, NULL, NULL, NULL, NULL),
    ('DJ Nachtfalter', 'dj-nachtfalter', NULL, NULL, NULL, NULL, NULL);

INSERT INTO events.promoter (name, slug, website_url)
VALUES ('Sommerlaune Festival GmbH', 'sommerlaune-festival', 'https://sommerlaune.example');

-- A multi-artist bill: a headliner, two supports and a DJ, in billing order, and one line-up entry
-- the importer derived from the title rather than read from a line-up (V038).
INSERT INTO events.event (venue_id, title, subtitle, event_type, slug, event_date, doors_time, start_time, source_url, source_id, ticket_url,
                          facebook_event_url, genre, price_presale, price_box_office)
SELECT v.id, 'Møbius Trio', 'Support: Anna Kessel, Rauhfaser · Afterparty: DJ Nachtfalter', 'CONCERT',
       'fixture-multi-bill-' || to_char(timezone('Europe/Berlin', now())::date + 3, 'YYYY-MM-DD'), timezone('Europe/Berlin', now())::date + 3, TIME '19:00', TIME '20:00',
       v.website_url || '/events/multi-bill', 'fixture-multi-bill', 'https://tickets.example/multi-bill',
       'https://fb.example/e/multi-bill', 'Jazz', 18.00, 22.00
FROM events.venue v WHERE v.slug = 'jazzkeller-kreuzberg';

INSERT INTO events.event_artist (event_id, artist_id, role, billing_order, title_derived)
SELECT e.id, a.id, r.role, r.billing_order, r.title_derived
FROM events.event e
         CROSS JOIN (VALUES ('mobius-trio', 'HEADLINER', 0, true),
                            ('anna-kessel', 'SUPPORT', 1, false),
                            ('rauhfaser', 'SUPPORT', 2, false),
                            ('dj-nachtfalter', 'DJ', 3, false)) AS r(slug, role, billing_order, title_derived)
         JOIN events.artist a ON a.slug = r.slug
WHERE e.source_id = 'fixture-multi-bill';

INSERT INTO events.event_genre_tag (event_id, genre_tag_id)
SELECT e.id, g.id FROM events.event e, events.genre_tag g WHERE e.source_id = 'fixture-multi-bill' AND g.slug = 'jazz';

-- A festival: three days by the venue's own word (ADR-029), five artists on two stages, one as a guest, a promoter. The running order
-- (#2002) gives one set a start and an end past midnight, one a start alone, and leaves the third without.
INSERT INTO events.event (venue_id, title, subtitle, description, description_language, event_type, slug, event_date, doors_time, start_time,
                          end_date, end_time, source_url, source_id, ticket_url, genre, price_presale, price_box_office)
SELECT v.id, 'Sommerlaune Festival', 'Drei Tage, zwei Bühnen', 'Das Festival im Garten des Kesselhauses. Camping auf der Wiese.', 'de', 'FESTIVAL',
       'fixture-festival-' || to_char(timezone('Europe/Berlin', now())::date + 10, 'YYYY-MM-DD'), timezone('Europe/Berlin', now())::date + 10, TIME '14:00', TIME '16:00',
       timezone('Europe/Berlin', now())::date + 12, TIME '23:00', v.website_url || '/events/sommerlaune', 'fixture-festival', 'https://tickets.example/sommerlaune',
       'Techno', 89.00, 110.00
FROM events.venue v WHERE v.slug = 'kesselhaus-nord';

INSERT INTO events.event_artist (event_id, artist_id, role, billing_order, stage, set_start, set_end)
SELECT e.id, a.id, r.role, r.billing_order, r.stage,
       (e.event_date + r.starts_after)::timestamp AT TIME ZONE 'Europe/Berlin',
       (e.event_date + r.ends_after)::timestamp AT TIME ZONE 'Europe/Berlin'
FROM events.event e
         CROSS JOIN (VALUES ('dj-uberdruck', 'HEADLINER', 0, 'Hauptbühne', INTERVAL '22 hours', INTERVAL '26 hours'),
                            ('dj-nachtfalter', 'DJ', 1, 'Garten', INTERVAL '18 hours', NULL::interval),
                            ('rauhfaser', 'SUPPORT', 2, 'Hauptbühne', NULL::interval, NULL::interval),
                            ('mobius-trio', 'LIVE', 3, 'Garten', NULL::interval, NULL::interval),
                            ('anna-kessel', 'GUEST', 4, 'Garten', NULL::interval, NULL::interval))
    AS r(slug, role, billing_order, stage, starts_after, ends_after)
         JOIN events.artist a ON a.slug = r.slug
WHERE e.source_id = 'fixture-festival';

-- The running order comes from a page that is not the event's own, so the event page credits it (ADR-036).
UPDATE events.event SET lineup_source_url = 'https://timetable.example/sommerlaune' WHERE source_id = 'fixture-festival';

-- The importer read the festival off the page's section, for a title that does not name it (#7416).
UPDATE events.event SET festival_hint = 'Sommerlaune' WHERE source_id = 'fixture-festival';

-- The engine refused to translate the festival's text, and the hash remembers it, so the next import does not buy the same
-- refusal (#2714). The page shows the German text alone.
UPDATE events.event SET description_alt_refused_hash = 'fixture' WHERE source_id = 'fixture-festival';

-- A festival week across the city (#3272), and the festival event linked to it by hand (#3273). It starts within 14 days, so
-- the home page announces it.
INSERT INTO events.festival (slug, name, url, first_day, last_day, notice_de, notice_en)
VALUES ('gartenwoche-nord', 'Gartenwoche Nord', 'https://gartenwoche.example/programm', timezone('Europe/Berlin', now())::date + 9,
        timezone('Europe/Berlin', now())::date + 13, 'Eine Woche Musik in den Gärten des Nordens.', 'A week of music in the gardens of the north.');
UPDATE events.event SET festival_id = (SELECT id FROM events.festival WHERE slug = 'gartenwoche-nord') WHERE source_id = 'fixture-festival';

INSERT INTO events.event_genre_tag (event_id, genre_tag_id)
SELECT e.id, g.id FROM events.event e, events.genre_tag g WHERE e.source_id = 'fixture-festival' AND g.slug = 'techno';

INSERT INTO events.event_promoter (event_id, promoter_id)
SELECT e.id, p.id FROM events.event e, events.promoter p WHERE e.source_id = 'fixture-festival' AND p.slug = 'sommerlaune-festival';

-- Sold out, with the ticket link the venue still shows.
INSERT INTO events.event (venue_id, title, event_type, slug, event_date, start_time, source_url, source_id, ticket_url, genre, price_presale, sold_out)
SELECT v.id, 'Anna Kessel — Ausverkauft', 'CONCERT', 'fixture-sold-out-' || to_char(timezone('Europe/Berlin', now())::date + 4, 'YYYY-MM-DD'), timezone('Europe/Berlin', now())::date + 4, TIME '20:00',
       v.website_url || '/events/sold-out', 'fixture-sold-out', 'https://tickets.example/sold-out', 'Punk', 25.00, true
FROM events.venue v WHERE v.slug = 'salon-zur-wilden-renate-co';

INSERT INTO events.event_artist (event_id, artist_id, role, billing_order)
SELECT e.id, a.id, 'HEADLINER', 0 FROM events.event e, events.artist a WHERE e.source_id = 'fixture-sold-out' AND a.slug = 'anna-kessel';

INSERT INTO events.event_genre_tag (event_id, genre_tag_id)
SELECT e.id, g.id FROM events.event e, events.genre_tag g WHERE e.source_id = 'fixture-sold-out' AND g.slug = 'punk';

-- Free: the venue says so, and there is no price to show.
INSERT INTO events.event (venue_id, title, event_type, slug, event_date, start_time, source_url, source_id, genre, free)
SELECT v.id, 'Jam Session — Eintritt frei', 'CONCERT', 'fixture-free-' || to_char(timezone('Europe/Berlin', now())::date + 5, 'YYYY-MM-DD'), timezone('Europe/Berlin', now())::date + 5, TIME '21:00',
       v.website_url || '/events/jam', 'fixture-free', 'Jazz', true
FROM events.venue v WHERE v.slug = 'jazzkeller-kreuzberg';

INSERT INTO events.event_genre_tag (event_id, genre_tag_id)
SELECT e.id, g.id FROM events.event e, events.genre_tag g WHERE e.source_id = 'fixture-free' AND g.slug = 'jazz';

-- No price, and not free either: the venue asks for a donation, and the note is all it publishes.
INSERT INTO events.event (venue_id, title, event_type, slug, event_date, start_time, source_url, source_id, genre, price_note)
SELECT v.id, 'Rauhfaser — Spende erbeten', 'CONCERT', 'fixture-no-price-' || to_char(timezone('Europe/Berlin', now())::date + 6, 'YYYY-MM-DD'), timezone('Europe/Berlin', now())::date + 6, TIME '20:00',
       v.website_url || '/events/spende', 'fixture-no-price', 'Punk', 'Spende 5–10 €'
FROM events.venue v WHERE v.slug = 'salon-zur-wilden-renate-co';

INSERT INTO events.event_artist (event_id, artist_id, role, billing_order)
SELECT e.id, a.id, 'HEADLINER', 0 FROM events.event e, events.artist a WHERE e.source_id = 'fixture-no-price' AND a.slug = 'rauhfaser';

INSERT INTO events.event_genre_tag (event_id, genre_tag_id)
SELECT e.id, g.id FROM events.event e, events.genre_tag g WHERE e.source_id = 'fixture-no-price' AND g.slug = 'punk';

-- No genre: the source names none, so the row carries no text and no tag, and no genre or family
-- filter may return it.
INSERT INTO events.event (venue_id, title, event_type, slug, event_date, start_time, source_url, source_id, price_presale)
SELECT v.id, 'Offene Bühne', 'SHOW', 'fixture-no-genre-' || to_char(timezone('Europe/Berlin', now())::date + 7, 'YYYY-MM-DD'), timezone('Europe/Berlin', now())::date + 7, TIME '19:30',
       v.website_url || '/events/offene-buehne', 'fixture-no-genre', 5.00
FROM events.venue v WHERE v.slug = 'jazzkeller-kreuzberg';
-- The open stage is bilingual by the venue's word (#2523).
UPDATE events.event SET spoken_languages = '{de,en}' WHERE source_id = 'fixture-no-genre';
-- The open stage is comedy too, so the COMEDY filter finds it beside the SHOW one (#6753).
UPDATE events.event SET extra_event_types = '{COMEDY}' WHERE source_id = 'fixture-no-genre';
-- An operator fixed its title and lineup by hand, so the importer keeps both (ADR-042).
UPDATE events.event SET pinned_fields = '{title,lineup}' WHERE source_id = 'fixture-no-genre';

-- The genre the import kept out, because the venue repeated the title there (V100, #320). Only the
-- importer's data-quality worklist reads it.
INSERT INTO events.event_quality_flag (event_id, kind, value)
SELECT e.id, 'GENRE_EQUALS_TITLE', 'Offene Bühne' FROM events.event e WHERE e.source_id = 'fixture-no-genre';

-- A screening in the original with German subtitles: the spoken language and the subtitles are two facts (#2523).
INSERT INTO events.event (venue_id, title, event_type, slug, event_date, start_time, source_url, source_id, spoken_languages, subtitle_language)
SELECT v.id, 'Paris, Texas (OmU)', 'SCREENING', 'fixture-screening-' || to_char(timezone('Europe/Berlin', now())::date + 8, 'YYYY-MM-DD'), timezone('Europe/Berlin', now())::date + 8, TIME '21:00',
       v.website_url || '/events/paris-texas', 'fixture-screening', '{en}', 'de'
FROM events.venue v WHERE v.slug = 'jazzkeller-kreuzberg';

-- Two rooms of one venue on one night: one venue row, two events, each in its own room (#316). Past
-- the generated fortnight, so that night has exactly these two rows under the venue.
INSERT INTO events.event (venue_id, title, subtitle, room, event_type, slug, event_date, start_time, end_date, end_time, source_url, source_id,
                          genre, price_presale)
SELECT v.id, r.title, r.subtitle, r.subtitle, 'PARTY', 'fixture-' || r.shape || '-' || to_char(timezone('Europe/Berlin', now())::date + 15, 'YYYY-MM-DD'), timezone('Europe/Berlin', now())::date + 15, r.start_time,
       timezone('Europe/Berlin', now())::date + 16, TIME '08:00', v.website_url || '/events/' || r.shape, 'fixture-' || r.shape, 'Techno', 15.00
FROM events.venue v
         CROSS JOIN (VALUES ('room-floor', 'Nachtschicht Floor', 'Floor 1', TIME '23:00'),
                            ('room-garden', 'Nachtschicht Garten', 'Garten', TIME '22:00')) AS r(shape, title, subtitle, start_time)
WHERE v.slug = 'kesselhaus-nord';

INSERT INTO events.event_genre_tag (event_id, genre_tag_id)
SELECT e.id, g.id FROM events.event e, events.genre_tag g WHERE e.source_id IN ('fixture-room-floor', 'fixture-room-garden') AND g.slug = 'techno';

-- Relocated: the venue's note says where and when it went, and the row stays here (ADR-030, #3613).
INSERT INTO events.event (venue_id, title, event_type, status, relocated_to, relocated_on, slug, event_date, start_time, source_url, source_id, genre, price_presale)
SELECT v.id, 'Anna Kessel — verlegt', 'CONCERT', 'RELOCATED', 'Kesselhaus Nord', timezone('Europe/Berlin', now())::date + 90,
       'fixture-relocated-' || to_char(timezone('Europe/Berlin', now())::date + 9, 'YYYY-MM-DD'),
       timezone('Europe/Berlin', now())::date + 9, TIME '20:00', v.website_url || '/events/verlegt', 'fixture-relocated', 'Punk', 20.00
FROM events.venue v WHERE v.slug = 'salon-zur-wilden-renate-co';

-- Cancelled: still published by the venue, still listed, marked.
INSERT INTO events.event (venue_id, title, event_type, status, slug, event_date, start_time, source_url, source_id, genre, price_presale)
SELECT v.id, 'Rauhfaser — abgesagt', 'CONCERT', 'CANCELLED', 'fixture-cancelled-' || to_char(timezone('Europe/Berlin', now())::date + 11, 'YYYY-MM-DD'), timezone('Europe/Berlin', now())::date + 11,
       TIME '20:00', v.website_url || '/events/abgesagt', 'fixture-cancelled', 'Punk', 20.00
FROM events.venue v WHERE v.slug = 'salon-zur-wilden-renate-co';

INSERT INTO events.event_genre_tag (event_id, genre_tag_id)
SELECT e.id, g.id FROM events.event e, events.genre_tag g WHERE e.source_id IN ('fixture-relocated', 'fixture-cancelled') AND g.slug = 'punk';

-- Postponed: the venue says the date moves and names no new one, so the row keeps the date it had.
-- The fourth EventStatus, and `FixtureTest` asserts all four are here.
INSERT INTO events.event (venue_id, title, event_type, status, slug, event_date, start_time, source_url, source_id, genre, price_presale)
SELECT v.id, 'DJ Überdruck — verschoben', 'PARTY', 'POSTPONED', 'fixture-postponed-' || to_char(timezone('Europe/Berlin', now())::date + 17, 'YYYY-MM-DD'), timezone('Europe/Berlin', now())::date + 17,
       TIME '23:00', v.website_url || '/events/verschoben', 'fixture-postponed', 'Techno', 15.00
FROM events.venue v WHERE v.slug = 'kesselhaus-nord';

INSERT INTO events.event_genre_tag (event_id, genre_tag_id)
SELECT e.id, g.id FROM events.event e, events.genre_tag g WHERE e.source_id = 'fixture-postponed' AND g.slug = 'techno';

-- Past: three days back (see the header), so the default list, Tonight and the calendar from today
-- leave it out, while its slug still resolves.
INSERT INTO events.event (venue_id, title, event_type, slug, event_date, start_time, source_url, source_id, genre, price_presale)
SELECT v.id, 'Jazz $& Blues Session — vorbei', 'CONCERT', 'fixture-past-' || to_char(timezone('Europe/Berlin', now())::date - 3, 'YYYY-MM-DD'), timezone('Europe/Berlin', now())::date - 3, TIME '20:00',
       v.website_url || '/events/vorbei', 'fixture-past', 'Jazz', 12.00
FROM events.venue v WHERE v.slug = 'jazzkeller-kreuzberg';

-- A translated description: German from the venue, English by a machine, disclosed as such
-- (ADR-026, ADR-027). The hash is what the translation was made from; any value marks it current.
INSERT INTO events.event (venue_id, title, event_type, slug, event_date, start_time, source_url, source_id, genre, price_presale,
                          description, description_language, description_language_confidence,
                          description_alt, description_alt_language, description_alt_origin, description_alt_engine, description_alt_source_hash)
SELECT v.id, 'Møbius Trio — Albumrelease', 'CONCERT', 'fixture-translated-' || to_char(timezone('Europe/Berlin', now())::date + 13, 'YYYY-MM-DD'), timezone('Europe/Berlin', now())::date + 13, TIME '20:00',
       v.website_url || '/events/albumrelease', 'fixture-translated', 'Jazz', 16.00,
       'Das Trio stellt sein zweites Album vor. Im Anschluss Session mit Gästen.', 'de', 0.990,
       'The trio presents its second album. A session with guests follows.', 'en', 'MACHINE', 'deepl', 'fixture'
FROM events.venue v WHERE v.slug = 'jazzkeller-kreuzberg';

INSERT INTO events.event_artist (event_id, artist_id, role, billing_order)
SELECT e.id, a.id, 'HEADLINER', 0 FROM events.event e, events.artist a WHERE e.source_id = 'fixture-translated' AND a.slug = 'mobius-trio';

INSERT INTO events.event_genre_tag (event_id, genre_tag_id)
SELECT e.id, g.id FROM events.event e, events.genre_tag g WHERE e.source_id = 'fixture-translated' AND g.slug = 'jazz';

-- A description in a non-Latin script (#4665): marked undetermined, and translated into English for both locales.
INSERT INTO events.event (venue_id, title, event_type, slug, event_date, start_time, source_url, source_id, genre,
                          description, description_language, description_language_confidence,
                          description_alt, description_alt_language, description_alt_origin, description_alt_engine, description_alt_source_hash)
SELECT v.id, 'Møbius Trio — Tour', 'CONCERT', 'fixture-undetermined-' || to_char(timezone('Europe/Berlin', now())::date + 14, 'YYYY-MM-DD'), timezone('Europe/Berlin', now())::date + 14, TIME '20:00',
       v.website_url || '/events/tour', 'fixture-undetermined', 'Jazz',
       'Трио представляет свой второй альбом. После концерта джем-сейшн с гостями.', 'und', 0.950,
       'The trio presents its second album. A jam session with guests follows the concert.', 'en', 'MACHINE', 'anthropic', 'fixture'
FROM events.venue v WHERE v.slug = 'jazzkeller-kreuzberg';

-- An operator's pick (#1262): it leads the first page of /events until the window passes, though its date puts it later.
UPDATE events.event SET featured_until = now() + INTERVAL '14 days' WHERE source_id = 'fixture-translated';

-- When each page last read differently: the event sitemap's `lastmod` (#2768). The importer hashes what the page shows,
-- and any value stands in for that here.
UPDATE events.event SET content_hash = 'fixture', content_changed_at = now() - INTERVAL '2 days'
WHERE source_id LIKE 'fixture-%' OR source_id LIKE 'dast-%';

-- Aggregate counts (#482): a view and a ticket click on one event, a search with no result, and the month's shop total.
-- `ON CONFLICT`: a suite loads this file more than once into one database, and these keys hold no event id.
INSERT INTO counters.event_daily (event_id, day, kind, shop_host, n)
SELECT e.id, timezone('Europe/Berlin', now())::date, k.kind, k.host, k.n
FROM events.event e,
     (VALUES ('VIEW', '', 12), ('TICKET_CLICK', 'eventim.de', 3)) AS k(kind, host, n)
WHERE e.source_id = 'fixture-translated'
ON CONFLICT DO NOTHING;
INSERT INTO counters.daily (day, kind, n) VALUES (timezone('Europe/Berlin', now())::date, 'SEARCH_NO_RESULT', 2) ON CONFLICT DO NOTHING;
INSERT INTO counters.shop_monthly (month, shop_host, n)
VALUES (date_trunc('month', timezone('Europe/Berlin', now()))::date, 'eventim.de', 3) ON CONFLICT DO NOTHING;

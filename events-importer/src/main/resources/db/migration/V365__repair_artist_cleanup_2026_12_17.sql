-- The /artist-cleanup run of 2026-12-17. KitKatClub and Lindenpark fused a crew or a band in brackets to the act, and
-- Der Weiße Hase billed two DJs as one line. Golden Gate bills a fourth DJ Boris, who landed on the band's row (V351).
-- NAME_CORRECTIONS folds six losers onto their survivors, which the operator confirmed. A past night is never imported
-- again, so the stored rows change here.
--
-- V150's split shape and V322's merge shape, with `slot` and `slot_join` copied (V328). Each row is keyed on its slug
-- and its source or name, so a database without the row, or a row renamed by hand, is left alone.
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

-- 1. Renames and a split, each act in the old row's place.
CREATE TEMPORARY TABLE replacement (
    old_slug      TEXT NOT NULL,
    source_prefix TEXT NOT NULL,
    slug          TEXT NOT NULL,
    name          TEXT NOT NULL,
    position      INT  NOT NULL
) ON COMMIT DROP;

INSERT INTO replacement (old_slug, source_prefix, slug, name, position) VALUES
    ('kj-11-knallspiel-belgium',     'kitkatclub:',      'kj-11',              'KJ.11',              0),
    ('anke-hachfeld-mila-mar',       'lindenpark:',      'anke-hachfeld',      'Anke Hachfeld',      0),
    ('andy-panthen-lopez-pt-shanai', 'der_weisse_hase:', 'andy-panthen-lopez', 'Andy Panthen Lopez', 0),
    ('andy-panthen-lopez-pt-shanai', 'der_weisse_hase:', 'shanai',             'Shanai',             1);

CREATE TEMPORARY TABLE fused_link ON COMMIT DROP AS
SELECT ea.*, a.slug AS old_slug, r.parts
FROM event_artist ea
JOIN artist a ON a.id = ea.artist_id
JOIN event e ON e.id = ea.event_id
JOIN (SELECT old_slug, source_prefix, count(*) AS parts FROM replacement GROUP BY old_slug, source_prefix) r
    ON r.old_slug = a.slug AND starts_with(e.source_id, r.source_prefix);

INSERT INTO artist (name, slug)
SELECT DISTINCT ON (r.slug) r.name, r.slug
FROM replacement r
WHERE EXISTS (SELECT 1 FROM fused_link f WHERE f.old_slug = r.old_slug)
  AND NOT EXISTS (SELECT 1 FROM artist a WHERE a.slug = r.slug)
ORDER BY r.slug;

UPDATE event_artist ea
SET billing_order = ea.billing_order + f.parts - 1
FROM fused_link f
WHERE f.parts > 1
  AND ea.event_id = f.event_id
  AND ea.billing_order > f.billing_order;

INSERT INTO event_artist (event_id, artist_id, role, billing_order, stage, title_derived, set_start, set_end, slot, slot_join)
SELECT f.event_id, a.id, f.role, f.billing_order + r.position, f.stage, f.title_derived, f.set_start, f.set_end, f.slot, f.slot_join
FROM fused_link f
JOIN replacement r ON r.old_slug = f.old_slug
JOIN artist a ON a.slug = r.slug
ON CONFLICT (event_id, artist_id) DO NOTHING;

DELETE FROM event_artist ea
USING fused_link f
WHERE ea.event_id = f.event_id
  AND ea.artist_id = f.artist_id;

SELECT drop_artist_billed_only_by(old_slug, source_prefix)
FROM (SELECT DISTINCT old_slug, source_prefix FROM replacement) old;

-- 2. Golden Gate's DJ Boris moves from the band's row to a row of its own (V351's shape).
INSERT INTO artist (name, slug)
SELECT 'Boris', 'boris-golden-gate'
WHERE EXISTS (
    SELECT 1
    FROM event_artist ea
    JOIN artist a ON a.id = ea.artist_id
    JOIN event e ON e.id = ea.event_id
    WHERE a.slug = 'boris' AND a.name = 'Boris' AND starts_with(e.source_id, 'golden_gate:')
)
ON CONFLICT (slug) DO NOTHING;

UPDATE event_artist ea
SET artist_id = (SELECT id FROM artist WHERE slug = 'boris-golden-gate')
FROM artist a, event e
WHERE a.id = ea.artist_id
  AND e.id = ea.event_id
  AND a.slug = 'boris'
  AND a.name = 'Boris'
  AND starts_with(e.source_id, 'golden_gate:')
  AND EXISTS (SELECT 1 FROM artist WHERE slug = 'boris-golden-gate')
  AND NOT EXISTS (
      SELECT 1 FROM event_artist taken JOIN artist club ON club.id = taken.artist_id
      WHERE taken.event_id = ea.event_id AND club.slug = 'boris-golden-gate'
  );

-- 3. One act stored twice.
CREATE TEMPORARY TABLE artist_merge (
    loser      TEXT NOT NULL,
    loser_name TEXT NOT NULL,
    survivor   TEXT NOT NULL
) ON COMMIT DROP;

INSERT INTO artist_merge (loser, loser_name, survivor) VALUES
    ('dean-is-home', 'Dean is Home', 'deanishome'),
    ('trust-the-girl', 'Trust The Girl', 'dj-trust-the-girl'),
    ('plattenpia', 'Plattenpia', 'platten-pia'),
    ('little-a', 'Little A', 'dj-little-a'),
    ('djoy', 'Djoy', 'd-joy'),
    ('schmolli', 'Schmolli', 'dj-schmolli');

-- A night that bills both rows keeps the survivor's own link.
INSERT INTO event_artist (event_id, artist_id, role, billing_order, stage, title_derived, set_start, set_end, slot, slot_join)
SELECT ea.event_id, s.id, ea.role, ea.billing_order, ea.stage, ea.title_derived, ea.set_start, ea.set_end, ea.slot, ea.slot_join
FROM event_artist ea
JOIN artist l ON l.id = ea.artist_id
JOIN artist_merge m ON m.loser = l.slug AND m.loser_name = l.name
JOIN artist s ON s.slug = m.survivor
ON CONFLICT (event_id, artist_id) DO NOTHING;

CREATE TEMPORARY TABLE artist_move ON COMMIT DROP AS
SELECT l.id AS loser_id, l.slug AS loser_slug, s.id AS survivor_id, s.slug AS survivor_slug
FROM artist_merge m
JOIN artist l ON l.slug = m.loser AND l.name = m.loser_name
JOIN artist s ON s.slug = m.survivor;

-- A profile link the loser holds fills the survivor's empty one.
UPDATE artist s
SET website_url = COALESCE(s.website_url, l.website_url),
    facebook_url = COALESCE(s.facebook_url, l.facebook_url),
    instagram_url = COALESCE(s.instagram_url, l.instagram_url),
    youtube_url = COALESCE(s.youtube_url, l.youtube_url),
    bandcamp_url = COALESCE(s.bandcamp_url, l.bandcamp_url),
    soundcloud_url = COALESCE(s.soundcloud_url, l.soundcloud_url),
    discogs_url = COALESCE(s.discogs_url, l.discogs_url),
    wikidata_url = COALESCE(s.wikidata_url, l.wikidata_url),
    resident_advisor_url = COALESCE(s.resident_advisor_url, l.resident_advisor_url),
    spotify_url = COALESCE(s.spotify_url, l.spotify_url)
FROM artist_move mv
JOIN artist l ON l.id = mv.loser_id
WHERE s.id = mv.survivor_id;

UPDATE accounts.follow f
SET entity_id = mv.survivor_id
FROM artist_move mv
WHERE f.kind = 'artist'
  AND f.entity_id = mv.loser_id
  AND NOT EXISTS (
      SELECT 1 FROM accounts.follow own
      WHERE own.account_id = f.account_id AND own.kind = 'artist' AND own.entity_id = mv.survivor_id
  );

DELETE FROM accounts.follow f
USING artist_move mv
WHERE f.kind = 'artist'
  AND f.entity_id = mv.loser_id;

-- The loser's slug becomes an alias of the survivor (V159), so the import and the admin API resolve it there.
UPDATE artist_slug_alias alias
SET artist_id = mv.survivor_id
FROM artist_move mv
WHERE alias.artist_id = mv.loser_id
  AND alias.slug <> mv.survivor_slug;

DELETE FROM artist l
USING artist_move mv
WHERE l.id = mv.loser_id;

INSERT INTO artist_slug_alias (slug, artist_id)
SELECT loser_slug, survivor_id
FROM artist_move
ON CONFLICT (slug) DO NOTHING;

-- The act writes its name `DJ Little A` on its own profile.
UPDATE artist SET name = 'DJ Little A' WHERE slug = 'dj-little-a' AND name = 'DJ little a';

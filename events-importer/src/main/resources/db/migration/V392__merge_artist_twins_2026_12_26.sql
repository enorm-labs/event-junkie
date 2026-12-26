-- The /artist-cleanup run for staging of 2026-12-26: five acts stored twice. Each survivor takes the spelling on the
-- act's own profile: Bonjour Ben on SoundCloud and Resident Advisor, DJ Dreadnought on his own page, NeoBeo on
-- Instagram. Production stores `BonjourBen`, so that one row is renamed there, and its old slug stays as an alias.
-- NAME_CORRECTIONS folds NeoBeo, Bonjour Ben and fatlip, whose two spellings share a key. `toxic` and `Dreadnought`
-- get no correction: a bare entry would catch every act of that name at every venue. The `Dreadnought` row is the
-- Canadian drum & bass DJ, whose `(CAN)` tag V045 stripped. Those two merge only while every link of the loser is on
-- the one venue that billed both spellings.
--
-- V391's merge shape, keyed on slug and on the loser's name, so a database without the pair, or a row renamed by hand,
-- is left alone. A missing survivor is not created.
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

-- Production holds only `BonjourBen`: rename it in place, so its id, links and followers stay.
UPDATE artist
SET name = 'Bonjour Ben', slug = 'bonjour-ben'
WHERE slug = 'bonjourben'
  AND name = 'BonjourBen'
  AND NOT EXISTS (SELECT 1 FROM artist own WHERE own.slug = 'bonjour-ben');

INSERT INTO artist_slug_alias (slug, artist_id)
SELECT 'bonjourben', id
FROM artist
WHERE slug = 'bonjour-ben'
  AND name = 'Bonjour Ben'
  AND NOT EXISTS (SELECT 1 FROM artist own WHERE own.slug = 'bonjourben')
ON CONFLICT (slug) DO NOTHING;

CREATE TEMPORARY TABLE artist_merge (
    loser         TEXT NOT NULL,
    loser_name    TEXT NOT NULL,
    survivor      TEXT NOT NULL,
    source_prefix TEXT
) ON COMMIT DROP;

INSERT INTO artist_merge (loser, loser_name, survivor, source_prefix) VALUES
    ('toxic',       'toxic',       'dj-toxic',       'alte_kantine:'),
    ('neo-beo',     'Neo Beo',     'neobeo',         NULL),
    ('bonjourben',  'BonjourBen',  'bonjour-ben',    NULL),
    ('dreadnought', 'Dreadnought', 'dj-dreadnought', 'void_club:'),
    ('fat-lip',     'Fat Lip',     'fatlip',         NULL);

CREATE TEMPORARY TABLE artist_move ON COMMIT DROP AS
SELECT l.id AS loser_id, l.slug AS loser_slug, s.id AS survivor_id, s.slug AS survivor_slug
FROM artist_merge m
JOIN artist l ON l.slug = m.loser AND l.name = m.loser_name
JOIN artist s ON s.slug = m.survivor
WHERE m.source_prefix IS NULL
   OR NOT EXISTS (
       SELECT 1 FROM event_artist ea
       JOIN event e ON e.id = ea.event_id
       WHERE ea.artist_id = l.id
         AND NOT starts_with(e.source_id, m.source_prefix)
   );

-- A night that bills both rows keeps the survivor's own link.
INSERT INTO event_artist (event_id, artist_id, role, billing_order, stage, title_derived, set_start, set_end, slot, slot_join)
SELECT ea.event_id, mv.survivor_id, ea.role, ea.billing_order, ea.stage, ea.title_derived, ea.set_start, ea.set_end, ea.slot, ea.slot_join
FROM event_artist ea
JOIN artist_move mv ON mv.loser_id = ea.artist_id
ON CONFLICT (event_id, artist_id) DO NOTHING;

-- A profile link the loser holds fills the survivor's empty one, and so does an exact Discogs match.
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
    spotify_url = COALESCE(s.spotify_url, l.spotify_url),
    discogs_id = COALESCE(s.discogs_id, l.discogs_id),
    discogs_match = CASE WHEN s.discogs_id IS NULL AND l.discogs_id IS NOT NULL THEN l.discogs_match ELSE s.discogs_match END,
    discogs_checked_at = CASE WHEN s.discogs_id IS NULL AND l.discogs_id IS NOT NULL THEN l.discogs_checked_at ELSE s.discogs_checked_at END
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

-- The act's own account, from his own page.
UPDATE artist
SET instagram_url = 'https://www.instagram.com/djdreadnought/'
WHERE slug = 'dj-dreadnought'
  AND name = 'DJ Dreadnought'
  AND instagram_url IS NULL;

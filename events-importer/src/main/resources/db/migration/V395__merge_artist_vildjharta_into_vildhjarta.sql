-- The Swedish band Vildhjarta, stored twice: the Uber Eats Music Hall bills it `Vildjharta`, Hole 44 by its own
-- spelling (#7428). NAME_CORRECTIONS folds the misspelling from now on; this folds the stored row. Where only the
-- misspelled row is stored, it is renamed in place, so its id, links and followers stay.
--
-- V392's merge shape for one pair, keyed on slug and on the loser's name, so a database without the pair, or a row
-- renamed by hand, is left alone. The survivor keeps its own MusicBrainz and Discogs match.
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

UPDATE artist
SET name = 'Vildhjarta', slug = 'vildhjarta'
WHERE slug = 'vildjharta'
  AND name = 'Vildjharta'
  AND NOT EXISTS (SELECT 1 FROM artist own WHERE own.slug = 'vildhjarta');

CREATE TEMPORARY TABLE artist_move ON COMMIT DROP AS
SELECT l.id AS loser_id, l.slug AS loser_slug, s.id AS survivor_id, s.slug AS survivor_slug
FROM artist l
JOIN artist s ON s.slug = 'vildhjarta'
WHERE l.slug = 'vildjharta'
  AND l.name = 'Vildjharta';

-- A night that bills both rows keeps the survivor's own link.
INSERT INTO event_artist (event_id, artist_id, role, billing_order, stage, title_derived, set_start, set_end, slot, slot_join)
SELECT ea.event_id, mv.survivor_id, ea.role, ea.billing_order, ea.stage, ea.title_derived, ea.set_start, ea.set_end, ea.slot, ea.slot_join
FROM event_artist ea
JOIN artist_move mv ON mv.loser_id = ea.artist_id
ON CONFLICT (event_id, artist_id) DO NOTHING;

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
SELECT 'vildjharta', id
FROM artist
WHERE slug = 'vildhjarta'
  AND NOT EXISTS (SELECT 1 FROM artist own WHERE own.slug = 'vildjharta')
ON CONFLICT (slug) DO NOTHING;

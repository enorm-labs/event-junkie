-- Adds the artist's Deezer link and reads every EXACT artist's MusicBrainz entity again to fill it (#7476).
--
-- MusicBrainz lists Deezer as `free streaming`, as it lists Spotify. The database does not hold the
-- relations, so every EXACT row goes back into the enrichment once. The read fills only empty
-- columns, so a row that gains nothing is stamped and left as it was.
--
-- Unqualified table name, deliberately: Flyway sets `search_path` from `spring.flyway.schemas`
-- before running this (ADR-004).

ALTER TABLE artist
    ADD COLUMN deezer_url TEXT;

UPDATE artist
SET musicbrainz_enriched_at = NULL
WHERE musicbrainz_match = 'EXACT'
  AND musicbrainz_enriched_at IS NOT NULL;

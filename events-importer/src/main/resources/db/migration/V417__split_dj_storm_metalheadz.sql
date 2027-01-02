-- Artist `dj-storm` billed two acts (#7977): the party DJ of Matrix and MAXXIM, and the drum'n'bass DJ of Metalheadz at
-- Gretchen and Berghain. SOURCE_ARTIST_SLUG_OVERRIDES now sends the second act's billings to `dj-storm-2`. This creates
-- that row, with no links, and moves the two sources' stored links there. The party DJ keeps the row and its followers.
--
-- V351's shape. Keyed on slug, name and source, so a row renamed to another act and every other source's billing are
-- left alone, and a second run changes nothing. Unqualified table names, deliberately: Flyway sets `search_path` from
-- `spring.flyway.schemas` (ADR-004).

CREATE TEMPORARY TABLE storm_link ON COMMIT DROP AS
SELECT ea.event_id, ea.artist_id
FROM event_artist ea
JOIN artist a ON a.id = ea.artist_id
JOIN event e ON e.id = ea.event_id
WHERE a.slug = 'dj-storm'
  AND a.name = 'DJ Storm'
  AND (starts_with(e.source_id, 'gretchen:') OR starts_with(e.source_id, 'berghain:'));

INSERT INTO artist (name, slug)
SELECT 'DJ Storm', 'dj-storm-2'
WHERE EXISTS (SELECT 1 FROM storm_link)
ON CONFLICT (slug) DO NOTHING;

UPDATE event_artist ea
SET artist_id = metalheadz.id
FROM storm_link l
JOIN artist metalheadz ON metalheadz.slug = 'dj-storm-2'
WHERE ea.event_id = l.event_id
  AND ea.artist_id = l.artist_id
  AND NOT EXISTS (
      SELECT 1 FROM event_artist taken
      WHERE taken.event_id = ea.event_id AND taken.artist_id = metalheadz.id
  );

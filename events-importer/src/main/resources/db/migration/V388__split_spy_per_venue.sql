-- Artist `spy` billed three acts (#7275): the resident DJ Spy at Duncker, the 60s power-pop band Spy at Schokoladen and
-- the US hardcore band SPY at Neue Zukunft. SOURCE_ARTIST_SLUG_OVERRIDES now sends Schokoladen's billing to `spy-2` and
-- Neue Zukunft's to `spy-3`. This creates those rows, with no links, and moves each venue's stored links there. The DJ
-- keeps the row, its followers and its rejected MusicBrainz match.
--
-- V351's shape. Keyed on slug, name and source, so a row renamed to another act and every other source's billing are
-- left alone, and a second run changes nothing. The stored name is `SPY`, so `Spy` is accepted too, in case the row is
-- renamed by hand first. Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas`
-- (ADR-004).

CREATE TEMPORARY TABLE spy_venue (
    source_prefix TEXT NOT NULL,
    slug          TEXT NOT NULL,
    name          TEXT NOT NULL
) ON COMMIT DROP;

INSERT INTO spy_venue (source_prefix, slug, name) VALUES
    ('schokoladen:',  'spy-2', 'Spy'),
    ('neue_zukunft:', 'spy-3', 'SPY');

CREATE TEMPORARY TABLE spy_link ON COMMIT DROP AS
SELECT ea.event_id, ea.artist_id, v.slug, v.name
FROM event_artist ea
JOIN artist a ON a.id = ea.artist_id
JOIN event e ON e.id = ea.event_id
JOIN spy_venue v ON starts_with(e.source_id, v.source_prefix)
WHERE a.slug = 'spy'
  AND a.name IN ('SPY', 'Spy');

INSERT INTO artist (name, slug)
SELECT DISTINCT l.name, l.slug
FROM spy_link l
ON CONFLICT (slug) DO NOTHING;

UPDATE event_artist ea
SET artist_id = venue_row.id
FROM spy_link l
JOIN artist venue_row ON venue_row.slug = l.slug
WHERE ea.event_id = l.event_id
  AND ea.artist_id = l.artist_id
  AND NOT EXISTS (
      SELECT 1 FROM event_artist taken
      WHERE taken.event_id = ea.event_id AND taken.artist_id = venue_row.id
  );

-- Artist 313 `Boris` is the Japanese band, matched to MusicBrainz, and Bi Nuu bills it. Berghain, Der Weiße Hase and
-- Duncker bill three DJs of that name on the same row, so their nights showed the band's picture and links (#6530).
-- SOURCE_ARTIST_SLUG_OVERRIDES now sends each club's billing to a row of its own. This creates those rows, with no
-- links, and moves each club's stored links there. The band's row and its followers stay.
--
-- V280's shape for three sources. Keyed on slug, name and source, so a row renamed by hand and every other source's
-- billing are left alone, and a second run changes nothing. Unqualified table names, deliberately: Flyway sets
-- `search_path` from `spring.flyway.schemas` (ADR-004).

CREATE TEMPORARY TABLE boris_club (
    source_prefix TEXT NOT NULL,
    slug          TEXT NOT NULL
) ON COMMIT DROP;

INSERT INTO boris_club (source_prefix, slug) VALUES
    ('berghain:',        'boris-berghain'),
    ('der_weisse_hase:', 'boris-weisser-hase'),
    ('duncker:',         'boris-duncker');

CREATE TEMPORARY TABLE boris_link ON COMMIT DROP AS
SELECT ea.event_id, ea.artist_id, c.slug
FROM event_artist ea
JOIN artist a ON a.id = ea.artist_id
JOIN event e ON e.id = ea.event_id
JOIN boris_club c ON starts_with(e.source_id, c.source_prefix)
WHERE a.slug = 'boris'
  AND a.name = 'Boris';

INSERT INTO artist (name, slug)
SELECT DISTINCT 'Boris', l.slug
FROM boris_link l
ON CONFLICT (slug) DO NOTHING;

UPDATE event_artist ea
SET artist_id = club.id
FROM boris_link l
JOIN artist club ON club.slug = l.slug
WHERE ea.event_id = l.event_id
  AND ea.artist_id = l.artist_id
  AND NOT EXISTS (
      SELECT 1 FROM event_artist taken
      WHERE taken.event_id = ea.event_id AND taken.artist_id = club.id
  );

-- The genre cleanup's verdicts of 2026-12-30 for stored tags. The normalizer now drops or maps each of them, so the next
-- import relinks upcoming rows. `/api/genres` lists every `genre_tag` row, and past events keep their links, so the old
-- tags stay public until removed here.
--
-- Dropped, not genres: formats (a collage session, a cover set, a live radio play, live looping, an open stage's voice
-- art and word art, clubbing), a decade the `&` left alone, a stray word, moods and descriptors, a place and a star.
-- Folded: two black-metal fragments onto `Metal`, a chart-party compound onto `Charts`, a misspelling onto
-- `Industrial`, and German, prefixed or cut-off spellings onto `Singer-Songwriter`, `Rock`, `World Music`,
-- `Free Improvisation`, `Indie` and `Fusion`. A database without a survivor renames the old tag instead.
--
-- `event_genre_tag` follows a deleted tag by `ON DELETE CASCADE`.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

DELETE
FROM genre_tag
WHERE slug IN ('collage-session', 'cover-set', 'live-hoerspiel', 'live-looping', 'voice-art', 'word-art', 'clubbing',
               '1930s', 'art', 'celebration', 'cozy', 'eclectic', 'nostalgic', 'dusseldorf', 'hendrix');

CREATE TEMPORARY TABLE genre_tag_fold (old_slug text, new_slug text, new_name text, new_family text) ON COMMIT DROP;
INSERT INTO genre_tag_fold
VALUES ('blackmetalpunk', 'metal', 'Metal', 'metal'),
       ('melodic-black', 'metal', 'Metal', 'metal'),
       ('guilty-pleasures', 'charts', 'Charts', 'charts'),
       ('industial', 'industrial', 'Industrial', 'wave'),
       ('modern-songwriting', 'singer-songwriter', 'Singer-Songwriter', 'folk'),
       ('rockelementen', 'rock', 'Rock', 'rock'),
       ('weltmusik', 'world-music', 'World Music', 'latin-world'),
       ('weltmusik-brasil', 'world-music', 'World Music', 'latin-world'),
       ('freie-improvisation', 'free-improvisation', 'Free Improvisation', 'jazz-blues'),
       ('queer-indie', 'indie', 'Indie', 'rock'),
       ('70s-jazz-fusio', 'fusion', 'Fusion', 'jazz-blues');

-- One rename per survivor at most: the first old tag of a survivor that does not exist takes its name.
UPDATE genre_tag g
SET name       = f.new_name,
    slug       = f.new_slug,
    family     = f.new_family,
    updated_at = now()
FROM (SELECT DISTINCT ON (new_slug) * FROM genre_tag_fold ORDER BY new_slug, old_slug) f
WHERE g.slug = f.old_slug
  AND NOT EXISTS (SELECT 1 FROM genre_tag held WHERE held.slug = f.new_slug);

INSERT INTO event_genre_tag (event_id, genre_tag_id, origin)
SELECT egt.event_id, target.id, egt.origin
FROM event_genre_tag egt
         JOIN genre_tag old ON old.id = egt.genre_tag_id
         JOIN genre_tag_fold f ON f.old_slug = old.slug
         JOIN genre_tag target ON target.slug = f.new_slug
ON CONFLICT (event_id, genre_tag_id) DO NOTHING;

DELETE
FROM genre_tag
WHERE slug IN (SELECT old_slug FROM genre_tag_fold);

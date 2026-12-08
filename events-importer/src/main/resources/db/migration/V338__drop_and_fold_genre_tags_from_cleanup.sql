-- The genre cleanup's verdicts for stored tags. The normalizer now drops or maps each of them, so the next import relinks
-- upcoming rows. `/api/genres` lists every `genre_tag` row, and past events keep their links, so the old tags stay public
-- until removed here.
--
-- Dropped, not genres: three pop stars Cassiopeia's Fandom Night puts in its genre field, a place, a line-up format and
-- a mood. Folded: `NDH` onto `Neue Deutsche Härte`, `Top40` and three one-off chart-party compounds onto `Charts`, and
-- `alt-indie` onto `Indie`. A database without a survivor renames the old tag instead.
--
-- Split by the night's other tags: `Garage` becomes `UK Garage` beside an electronic tag and `Garage-Rock` otherwise.
-- `Crossover` leaves a night that carries a jazz tag, and stays crossover thrash elsewhere.
--
-- `event_genre_tag` follows a deleted tag by `ON DELETE CASCADE`.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

DELETE
FROM genre_tag
WHERE slug IN ('lady-gaga', 'pitbull', 'ariana-grande', 'potsdam', 'piano-trio', 'mixed-chill');

CREATE TEMPORARY TABLE genre_tag_fold (old_slug text, new_slug text, new_name text, new_family text) ON COMMIT DROP;
INSERT INTO genre_tag_fold
VALUES ('ndh', 'neue-deutsche-harte', 'Neue Deutsche Härte', 'metal'),
       ('top40', 'charts', 'Charts', 'charts'),
       ('alltime-favorites', 'charts', 'Charts', 'charts'),
       ('cartoon-hits', 'charts', 'Charts', 'charts'),
       ('movie-anthems', 'charts', 'Charts', 'charts'),
       ('alt-indie', 'indie', 'Indie', 'rock');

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

INSERT INTO genre_tag (name, slug, family)
SELECT v.name, v.slug, v.family
FROM (VALUES ('UK Garage', 'uk-garage', 'electronic'), ('Garage-Rock', 'garage-rock', 'rock')) v (name, slug, family)
WHERE EXISTS (SELECT 1 FROM genre_tag WHERE slug = 'garage')
ON CONFLICT (slug) DO NOTHING;

INSERT INTO event_genre_tag (event_id, genre_tag_id, origin)
SELECT egt.event_id, target.id, egt.origin
FROM event_genre_tag egt
         JOIN genre_tag garage ON garage.id = egt.genre_tag_id AND garage.slug = 'garage'
         JOIN genre_tag target ON target.slug = CASE
                                                    WHEN EXISTS (SELECT 1
                                                                 FROM event_genre_tag other
                                                                          JOIN genre_tag og ON og.id = other.genre_tag_id
                                                                 WHERE other.event_id = egt.event_id
                                                                   AND og.family = 'electronic') THEN 'uk-garage'
                                                    ELSE 'garage-rock' END
ON CONFLICT (event_id, genre_tag_id) DO NOTHING;

DELETE
FROM genre_tag
WHERE slug = 'garage';

DELETE
FROM event_genre_tag egt
    USING genre_tag crossover
WHERE crossover.id = egt.genre_tag_id
  AND crossover.slug = 'crossover'
  AND EXISTS (SELECT 1
              FROM event_genre_tag other
                       JOIN genre_tag og ON og.id = other.genre_tag_id
              WHERE other.event_id = egt.event_id
                AND og.family = 'jazz-blues');

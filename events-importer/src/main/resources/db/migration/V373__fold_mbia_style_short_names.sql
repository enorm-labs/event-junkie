-- M-BIA's short style names fold onto the names they stand for (events 20188, 20190): `Proggy` is progressive psytrance, which
-- the normalizer already maps to Psytrance, and `Fullon` is Full-On. The scraper now spells both out. The next import
-- relinks upcoming rows, and this migration moves the past ones. A database without the target renames the old tag instead.
--
-- `event_genre_tag` follows a deleted tag by `ON DELETE CASCADE`.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

CREATE TEMPORARY TABLE genre_tag_fold (old_slug text, new_slug text, new_name text, new_family text) ON COMMIT DROP;
INSERT INTO genre_tag_fold
VALUES ('proggy', 'psytrance', 'Psytrance', 'electronic'),
       ('fullon', 'full-on', 'Full-On', 'electronic');

UPDATE genre_tag g
SET name       = f.new_name,
    slug       = f.new_slug,
    family     = f.new_family,
    updated_at = now()
FROM genre_tag_fold f
WHERE g.slug = f.old_slug
  AND NOT EXISTS (SELECT 1 FROM genre_tag held WHERE held.slug = f.new_slug)
  AND g.slug = (SELECT min(first.old_slug) FROM genre_tag_fold first
                JOIN genre_tag present ON present.slug = first.old_slug
                WHERE first.new_slug = f.new_slug);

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

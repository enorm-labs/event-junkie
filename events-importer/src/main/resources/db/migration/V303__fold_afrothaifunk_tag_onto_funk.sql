-- Gretchen's one-off `AfroThaiFunk` folds onto Funk, as V287 folds `Art-Funk`. The normalizer re-links an upcoming event on its next
-- import, and this moves the links an import no longer reaches, then drops the tag from the genre filter. A database with no
-- Funk tag keeps the links, because the delete below then removes nothing it cannot move.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

INSERT INTO event_genre_tag (event_id, genre_tag_id, origin)
SELECT egt.event_id, target.id, egt.origin
FROM event_genre_tag egt
         JOIN genre_tag old ON old.id = egt.genre_tag_id
         JOIN genre_tag target ON target.slug = 'funk'
WHERE old.slug = 'afrothaifunk'
ON CONFLICT (event_id, genre_tag_id) DO NOTHING;

DELETE
FROM genre_tag
WHERE slug = 'afrothaifunk'
  AND EXISTS (SELECT 1 FROM genre_tag WHERE slug = 'funk');

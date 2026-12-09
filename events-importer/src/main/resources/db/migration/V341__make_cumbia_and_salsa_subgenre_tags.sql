-- Cumbia and Salsa become subgenre tags in the Latin family (#6219). The normalizer now maps both words to their own tag, so the
-- next import relinks upcoming rows. Past events keep their links, so this migration re-tags the stored ones.
--
-- A source tag `Latin` on a night whose genre text names cumbia or salsa gets `Cumbia` or `Salsa` beside it. `Latin` goes, unless the
-- text also names a style the normalizer still folds onto `Latin`: "Salsa, Merengue, Bachata" keeps it. An event that pins its genre
-- tags (ADR-042) stays as the operator left it. A derived tag is left for the next import, which derives it again.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

CREATE TEMPORARY TABLE latin_source_link ON COMMIT DROP AS
SELECT egt.id,
       egt.event_id,
       e.genre ~* '\mcumbia\M'                                                                                 AS cumbia,
       e.genre ~* '\msalsa\M'                                                                                  AS salsa,
       e.genre ~* '\m(latin(roots|pop)?|reggaeton|raggaeton|merengue|bachata|samba|bossa|neo[- ]?mexican)\M' AS other_latin
FROM event_genre_tag egt
         JOIN genre_tag latin ON latin.id = egt.genre_tag_id AND latin.slug = 'latin'
         JOIN event e ON e.id = egt.event_id
WHERE egt.origin = 'SOURCE'
  AND NOT ('genres' = ANY (e.pinned_fields))
  AND e.genre ~* '\m(cumbia|salsa)\M';

INSERT INTO genre_tag (name, slug, family)
SELECT v.name, v.slug, 'latin-world'
FROM (VALUES ('Cumbia', 'cumbia'), ('Salsa', 'salsa')) v (name, slug)
WHERE EXISTS (SELECT 1
              FROM latin_source_link l
              WHERE (v.slug = 'cumbia' AND l.cumbia)
                 OR (v.slug = 'salsa' AND l.salsa))
ON CONFLICT (slug) DO NOTHING;

INSERT INTO event_genre_tag (event_id, genre_tag_id, origin)
SELECT l.event_id, g.id, 'SOURCE'
FROM latin_source_link l
         JOIN genre_tag g ON (g.slug = 'cumbia' AND l.cumbia) OR (g.slug = 'salsa' AND l.salsa)
ON CONFLICT (event_id, genre_tag_id) DO NOTHING;

DELETE
FROM event_genre_tag
WHERE id IN (SELECT id FROM latin_source_link WHERE NOT other_latin);

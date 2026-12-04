-- Two one-off genre tags fold onto the subgenre they name: KØPI's `HC-Punk` onto `Hardcore`, and Privatclub's
-- `SonicWaveArtPop` (a band's name for its own sound) onto `Art-Pop`. The normalizer now maps both. The next import
-- relinks upcoming rows, but `/api/genres` lists every `genre_tag` row, so the old tags stay public until folded here.
-- On production on 2026-12-04 each one linked a single upcoming event.
--
-- `event_genre_tag` follows a deleted tag by `ON DELETE CASCADE`.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

CREATE TEMPORARY TABLE genre_tag_fold (old_slug text, new_slug text) ON COMMIT DROP;
INSERT INTO genre_tag_fold
VALUES ('hc-punk', 'hardcore'),
       ('sonicwaveartpop', 'art-pop');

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

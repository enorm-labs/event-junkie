-- Crack Bellmer's genre line bills a bare "Prog" at its trance nights and misspells "Groove" as
-- "Goove". The importer kept both as tags, and "Prog" landed in the rock family. It now drops
-- them as it drops "Progressive" and "Groove". The next import drops the links of upcoming rows,
-- but `/api/genres` lists every `genre_tag` row, so the two tags stay public until deleted here.
-- On production on 2026-11-29 only Crack Bellmer events carried them (events 10649, 15827, 15835).
--
-- `event_genre_tag` follows the tag by `ON DELETE CASCADE`.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas`
-- before running this (ADR-004).

DELETE FROM genre_tag
WHERE slug IN (
    'prog',
    'goove'
);

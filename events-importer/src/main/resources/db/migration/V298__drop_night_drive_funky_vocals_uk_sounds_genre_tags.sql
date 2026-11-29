-- Three stored genre tags name no style: a mood (Gretchen's "Hardwave, Night Drive"), a vocal note
-- (Orangerie Neukölln's "Tech house, funky vocals") and a regional umbrella (Gretchen's "Dancehall,
-- HipHop, UK Sounds, Soca"). The normalizer now drops them. The next import drops the links of
-- upcoming rows, but `/api/genres` lists every `genre_tag` row, so the tags stay public until
-- deleted here. On production on 2026-11-29 each one linked a single event.
--
-- `event_genre_tag` follows the tag by `ON DELETE CASCADE`.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas`
-- before running this (ADR-004).

DELETE FROM genre_tag
WHERE slug IN (
    'night-drive',
    'funky-vocals',
    'uk-sounds'
);

-- The import and the admin API now compose an artist name to NFC before they store it (#6175). This composes the names
-- already stored, because an artist keeps the name it was minted with. Production held one on 2026-12-08: `Núria`, written
-- as `u` and a combining acute accent, which `warnAboutAccentOnlyMatches` read as a different spelling of the billed `Núria`.
--
-- The slug stays: the slugger composes a name before it folds the accents, so both forms already take the same slug.
-- No row is merged for the same reason. Two rows whose names agree once composed hold different slugs only through a
-- slug override, which keeps two acts of one name apart on purpose (#2954).
--
-- The two forms are one name, so the rename keeps `name_changed_at` (V062). Otherwise MusicBrainz and Discogs would
-- check the row again, and a hand-set MusicBrainz id could be lost.
--
-- Unqualified table name, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` before running this (ADR-004).

ALTER TABLE artist DISABLE TRIGGER trg_artist_name_changed_at;

UPDATE artist
SET name = normalize(name, NFC)
WHERE name IS NOT NFC NORMALIZED;

ALTER TABLE artist ENABLE TRIGGER trg_artist_name_changed_at;

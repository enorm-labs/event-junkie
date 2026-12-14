-- V353 — an act without an EXACT MusicBrainz match can take its comedian flag from Wikidata by name (ADR-063, #5733).
--
-- `artist.comedian_by_name_at` is when the artist lookup tick last searched Wikidata for the row's exact name. It marks a
-- `comedian` flag read by name rather than through a verified Wikidata link. The name read repeats it after
-- `app.wikimedia.reread-after`, and an EXACT read later clears it, because a verified identity wins. NULL on every existing row.
--
-- No index: the name read's queue joins the fallback nights not yet over, a few dozen rows.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas`
-- before running this (ADR-004).

ALTER TABLE artist
    ADD COLUMN comedian_by_name_at TIMESTAMPTZ;

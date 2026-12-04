-- How many runs in a row a source's scrape collapsed (#5934): its stale cleanup would have deleted more than half of
-- the twenty or more upcoming rows the source held in the cleanup's window. A collapsed run skips the stale cleanup,
-- and the third in a row runs it, so a venue that really cut its programme is cleaned. Any other complete scrape
-- writes 0; an incomplete scrape leaves the value.
--
-- Nullable with no default: NULL is a source no run has judged since this column was added, and the importer reads
-- it as 0.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas`
-- before running this (ADR-004).

ALTER TABLE event_source
    ADD COLUMN collapse_streak INTEGER CHECK (collapse_streak >= 0);

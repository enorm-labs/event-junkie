-- How many runs in a row a source read a page it could not parse (#7418): a 200 whose markup no longer holds what the
-- parser looks for, as sisy.fan's did for Sisyphos when its markup changed. Such a run still succeeds, so nothing else
-- counts it. Any other successful scrape writes 0; a 304, a failed run and an enrichment run leave the value.
--
-- Nullable with no default: NULL is a source no run has judged since this column was added, and the importer reads
-- it as 0.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas`
-- before running this (ADR-004).

ALTER TABLE event_source
    ADD COLUMN unparsed_page_streak INTEGER CHECK (unparsed_page_streak >= 0);

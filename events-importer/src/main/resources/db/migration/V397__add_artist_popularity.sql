-- How well known an act is, for the operator's picks only (#7491): ListenBrainz's listener count
-- by MusicBrainz id, with the time it was read. The weekly pass fills it for the acts billed in
-- the next 30 days. No public route reads it.
--
-- Unqualified table name, deliberately: Flyway sets `search_path` from `spring.flyway.schemas`
-- before running this (ADR-004).

ALTER TABLE artist
    ADD COLUMN listenbrainz_listeners INTEGER,
    ADD COLUMN listenbrainz_read_at   TIMESTAMPTZ;

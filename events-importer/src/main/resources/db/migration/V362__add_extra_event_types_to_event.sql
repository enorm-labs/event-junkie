-- V362 — the event types an event carries beside its primary type (#6753).
--
-- `event_type` stays the primary type: every scraper sets it, and the card, the detail page, the
-- JSON-LD `@type` and the scope rules read it alone. `extra_event_types` holds further `EventType`
-- names an operator sets in the admin API, such as `{COMEDY}` on a `SHOW`. The BFF's type filter
-- matches an event by either. Empty means none; no source writes it, so no backfill.
--
-- No CHECK on the values, as `event_type` has none: the admin API takes only `EventType` names.
--
-- Unqualified table name: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

ALTER TABLE event
    ADD COLUMN extra_event_types TEXT[] NOT NULL DEFAULT '{}';

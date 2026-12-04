-- A night that ends on its start day before its start ends the next morning. The date-only check let
-- Kater's `22:00 — 08:00` on one day through, and the site showed the night as over before it opened.
-- The importer rolls such an end to the next day before saving; this check is the backstop.
--
-- Unqualified table name, deliberately: Flyway sets `search_path` from `spring.flyway.schemas`
-- before running this (ADR-004).

UPDATE event
SET end_date = end_date + 1
WHERE end_date = event_date
  AND end_time < start_time;

ALTER TABLE event
    ADD CONSTRAINT event_end_time_after_start CHECK (end_date IS NULL OR end_date > event_date OR end_time IS NULL OR start_time IS NULL OR end_time >= start_time);

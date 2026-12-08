-- V337 — feature use joins the daily counts (#6196): share, add to calendar, calendar subscribe, listen links.
--
-- One number per day and kind, as the empty searches of V335. Nothing about the visitor. The BFF deletes the rows
-- after 90 days, with the rest of `counters.daily`.
--
-- Qualified names: Flyway's `search_path` is `events` (ADR-004).

-- Widen the CHECK: the next line adds it back with the old value kept, in the same transaction.
-- squawk-ignore ban-drop-constraint
ALTER TABLE counters.daily DROP CONSTRAINT daily_kind_check;
ALTER TABLE counters.daily ADD CONSTRAINT daily_kind_check
    CHECK (kind IN ('SEARCH_NO_RESULT', 'SHARE', 'ADD_TO_CALENDAR', 'CALENDAR_SUBSCRIBE', 'LISTEN_LINK'));

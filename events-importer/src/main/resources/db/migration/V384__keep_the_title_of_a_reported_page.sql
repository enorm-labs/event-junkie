-- V384 — keep the name of a reported page with the report (#7097).
--
-- A report held only the page's id. The fix of a duplicate removes the reported event, and the resolve after it had no name
-- for the note under the bell (V290), so the reporter got none. The BFF writes the page's name as it is at the report, and
-- the resolve uses it when the page is gone.
--
-- Nullable: a BFF of the previous release inserts without it during the rollout, and a report whose page is already gone has
-- no name to fill in.
--
-- Only `accounts` is qualified: Flyway's `search_path` is `events` (ADR-004).
ALTER TABLE accounts.report ADD COLUMN subject_title TEXT;

UPDATE accounts.report r
SET subject_title = CASE r.kind
    WHEN 'event' THEN (SELECT title FROM event WHERE id = r.subject_id)
    WHEN 'artist' THEN (SELECT name FROM artist WHERE id = r.subject_id)
    WHEN 'promoter' THEN (SELECT name FROM promoter WHERE id = r.subject_id)
    WHEN 'venue' THEN (SELECT name FROM venue WHERE id = r.subject_id)
    END;

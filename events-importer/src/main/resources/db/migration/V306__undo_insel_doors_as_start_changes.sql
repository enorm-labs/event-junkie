-- #5849: from 2026-12-01 Kulturhaus Insel's listing lost the description, so the import stored each night's doors time as its
-- start and logged a START_TIME change a visitor sees as "time changed". The start goes back to the value before that change,
-- and the change is deleted. The next import then writes the start the event page prints, and logs a change only where it differs.
-- A start an operator pinned is left alone, and so is a row whose start moved again since.
UPDATE event e
SET start_time = c.old_value::time
FROM event_change c
WHERE c.event_id = e.id
  AND c.field = 'START_TIME'
  AND c.seen_at >= TIMESTAMPTZ '2026-12-01 00:00:00+00'
  AND e.source_id LIKE 'insel:%'
  AND e.doors_time IS NULL
  AND e.start_time = c.new_value::time
  AND NOT ('startTime' = ANY (e.pinned_fields));

DELETE FROM event_change c
USING event e
WHERE c.event_id = e.id
  AND c.field = 'START_TIME'
  AND c.seen_at >= TIMESTAMPTZ '2026-12-01 00:00:00+00'
  AND e.source_id LIKE 'insel:%'
  AND e.start_time = c.old_value::time;

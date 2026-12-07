-- Soulcat moves a past night's post to a later night, so the import read each recycled post as a moved night
-- (event 12193). The source is now keyed by date and slug; these date changes were never moves.
DELETE FROM event_change c
USING event e
WHERE c.event_id = e.id
  AND starts_with(e.source_id, 'soulcat:')
  AND c.field IN ('EVENT_DATE', 'END_DATE');

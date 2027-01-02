-- #8012: the `eventDate` pin no longer covers the end time, so a row that holds both gets the new pin beside it.
-- The date pin stays, because the row does not say which of the two the operator meant.
UPDATE event
SET pinned_fields = array_append(pinned_fields, 'endTime')
WHERE 'eventDate' = ANY (pinned_fields)
  AND end_time IS NOT NULL
  AND NOT ('endTime' = ANY (pinned_fields));

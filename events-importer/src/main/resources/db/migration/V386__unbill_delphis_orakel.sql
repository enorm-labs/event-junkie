-- The Theater im Delphi joins its bar series to the act with ` x ` now, and the parser billed the series as an act until
-- #7146: `Delphis Orakel x TRISTANO` (event 12436) and `Delphis Orakel x Hedi Yatouji` (event 20278). The first night is
-- past, so no import rebills it, and the series row has a public page. Both nights are repaired here.
--
-- Every step is keyed on the slug and the source id, so a database without the row or the night is left alone, and a
-- second run changes nothing.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

CREATE TEMPORARY TABLE series_link ON COMMIT DROP AS
SELECT ea.event_id, ea.artist_id, ea.billing_order
FROM event_artist ea
JOIN artist a ON a.id = ea.artist_id
JOIN event e ON e.id = ea.event_id
WHERE a.slug = 'delphis-orakel'
  AND e.source_id IN ('theater_im_delphi:569/2026-12-08-18:00', 'theater_im_delphi:581/2027-01-15-18:00');

-- 1. The series leaves the line-up.
DELETE FROM event_artist ea
USING series_link s
WHERE ea.event_id = s.event_id
  AND ea.artist_id = s.artist_id;

-- 2. The acts behind it move up one place, so the act it presented opens the line-up at 0.
UPDATE event_artist ea
SET billing_order = ea.billing_order - 1
FROM series_link s
WHERE ea.event_id = s.event_id
  AND ea.billing_order > s.billing_order;

-- 3. The series row goes when this migration unbilled it and no event bills it any more. A follow names the artist by
-- id with no foreign key, and the BFF's daily cleanup removes a follow whose artist is gone (V195).
DELETE FROM artist a
WHERE a.slug = 'delphis-orakel'
  AND EXISTS (SELECT 1 FROM series_link s WHERE s.artist_id = a.id)
  AND NOT EXISTS (SELECT 1 FROM event_artist ea WHERE ea.artist_id = a.id);

-- Sensorium's point sat 147 m north of its address, Warschauer Platz 18, near Warschauer Straße station. It came from venue
-- batch 5 (2026-10-06), before /add-venue took its points from OpenStreetMap.
--
-- Google's address and name lookups agree on a point south of ours, toward the Spree. OpenStreetMap's address point for
-- no. 18 is 80 m from Google's. The stored value is OpenStreetMap's (ODbL), as V014 says. Google decided which row to
-- change, and none of its numbers are copied here.
--
-- The UPDATE names the value it replaces, so it is a no-op where a hand edit moved the row already. Unqualified table
-- name, deliberately (ADR-004).

UPDATE venue SET latitude = 52.503459, longitude = 13.448086
WHERE slug = 'sensorium' AND latitude = 52.504693 AND longitude = 13.448857;

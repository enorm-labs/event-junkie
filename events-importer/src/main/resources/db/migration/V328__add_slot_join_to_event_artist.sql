-- V328 — how the acts of a line-up slot share their set (#5751): `B2B` for DJs back to back, `FEAT` for an act and its
-- featured guest. A row has a join kind exactly when it has a slot.
--
-- Every slot stored before this migration is a `b2b` (V299), so the backfill sets `B2B` on each. A featuring takes its
-- slot at the source's next import.

ALTER TABLE event_artist
    ADD COLUMN slot_join TEXT;

UPDATE event_artist
SET slot_join = 'B2B'
WHERE slot IS NOT NULL;

ALTER TABLE event_artist
    ADD CONSTRAINT event_artist_slot_join_kind CHECK (slot_join IN ('B2B', 'FEAT')),
    ADD CONSTRAINT event_artist_slot_join_with_slot CHECK ((slot IS NULL) = (slot_join IS NULL));

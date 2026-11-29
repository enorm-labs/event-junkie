-- V299 — the `b2b` slot of a line-up row (#5745). The DJs of one back-to-back slot share a number, from 1 in billing
-- order. An act that plays alone stays NULL. The import boundary writes it, and an admin save keeps the stored one.
--
-- The column starts NULL on every row. Each upcoming event takes its slots at its next import, so no backfill runs.

ALTER TABLE event_artist
    ADD COLUMN slot INTEGER
        CONSTRAINT event_artist_slot_positive CHECK (slot > 0);

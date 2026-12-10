-- Where an ensemble's other-language lead came from, so a machine translation can stand in that slot (#1861).
--
-- V056 filled `description_alt` only from the other wiki's own article. #1861 fills the remainder by machine
-- translation of the one lead there is. The page has to say which it shows, and the enrichment has to let a human
-- article replace a translation, so the origin is stored. `WIKIPEDIA` is the other wiki's article, `MACHINE` a
-- translation of the primary lead.
--
-- `description_alt_refused_hash` follows V108: the lead the engine refused, by its hash, so the next tick does not buy
-- the same refusal.
--
-- Every alt stored before this is the other wiki's article, so the backfill runs before the constraint.
--
-- Unqualified table name, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` before running this (ADR-004).

ALTER TABLE artist
    ADD COLUMN description_alt_origin       TEXT,
    ADD COLUMN description_alt_refused_hash TEXT;

UPDATE artist
SET description_alt_origin = 'WIKIPEDIA'
WHERE description_alt IS NOT NULL;

-- Widen the CHECK to the origin: the next statement adds it back, stricter, in the same transaction.
-- squawk-ignore ban-drop-constraint
ALTER TABLE artist DROP CONSTRAINT artist_description_alt_complete;

ALTER TABLE artist
    ADD CONSTRAINT artist_description_alt_origin_valid
        CHECK (description_alt_origin IS NULL OR description_alt_origin IN ('WIKIPEDIA', 'MACHINE')),
    ADD CONSTRAINT artist_description_alt_complete
        CHECK (
            (description_alt IS NULL AND description_alt_language IS NULL AND description_alt_origin IS NULL)
            OR (description_alt IS NOT NULL AND description_alt_language IS NOT NULL AND description_alt_origin IS NOT NULL)
        );

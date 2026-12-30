-- How big a venue is, as small (up to 250), medium (251 to 999) or large (1000 or more), for a venue that publishes no
-- capacity (#7785). Surprise me and the operator's picks read it. Curated like `capacity`: the admin API and guarded data
-- migrations write it, an import never does.
--
-- Where `capacity` is set, it decides the class, and a stored class must agree with it. `SizeClass.kt` holds the same
-- thresholds. No row has a class yet, so both checks validate on an empty column.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

ALTER TABLE venue
    ADD COLUMN size_class TEXT,
    ADD CONSTRAINT venue_size_class_valid
        CHECK (size_class IS NULL OR size_class IN ('small', 'medium', 'large')),
    ADD CONSTRAINT venue_size_class_matches_capacity
        CHECK (size_class IS NULL OR capacity IS NULL OR size_class = CASE
            WHEN capacity <= 250 THEN 'small'
            WHEN capacity < 1000 THEN 'medium'
            ELSE 'large'
        END);

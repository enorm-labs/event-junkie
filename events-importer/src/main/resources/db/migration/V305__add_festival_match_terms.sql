-- V305 — the words that link an event to a festival without an operator (#3273 follow-up).
--
-- An event whose title holds one of `match_terms` as a whole word, case ignored, and whose days meet the
-- festival's, gets the festival's id. `FestivalLinker` writes it after each import and after each festival save,
-- only where `festival_id` is null. An empty array links nothing, so the rows that exist keep their manual links.
--
-- Unqualified table name, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

ALTER TABLE festival ADD COLUMN match_terms TEXT[] NOT NULL DEFAULT '{}';

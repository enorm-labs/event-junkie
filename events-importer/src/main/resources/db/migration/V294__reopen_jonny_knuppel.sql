-- Jonny Knüppel did not close on 2026-10-31: its site lists nights in November and December, and the operator confirmed
-- on 2026-11-29 that it still runs (ADR-046, #5664). This clears the closure V119 set. The programme link stays as it
-- is, because the seed carries none. It does nothing where the venue is missing.
UPDATE venue
SET closed_on = NULL
WHERE slug = 'jonny-knuppel';

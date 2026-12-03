-- Studio IIII billed a film screening's presenter line and its `DIRECTED BY` credit as DJs, and stored the bare
-- `DIRECTED BY` as the description (event 2026-12-03-studio-iiii-gmbh-bar-night, #5841). The scraper now keeps both lines
-- in the description. The night is past when this runs, and a past night is never imported again, so the repair is here.
--
-- The UPDATE is guarded on the value it replaces, so a description an operator has edited since stays.
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

UPDATE event
SET description = E'GMBH PRESENTS „HARD COPY“ FILM SCREENING\nDIRECTED BY ROSHAN BAYESTEH STARRING LAMIN LEROY GIBBA'
WHERE slug = '2026-12-03-studio-iiii-gmbh-bar-night'
  AND description = 'DIRECTED BY';

SELECT drop_artist_billed_only_by('gmbh-presents-hard-copy-film-screening', 'studio_iiii:');
SELECT drop_artist_billed_only_by('roshan-bayesteh-starring-lamin-leroy-gibba', 'studio_iiii:');

-- The stored German translation of Epica at Admiralspalast turns most of a paragraph bold, because the
-- bold rule paired a marker across another one (#6155). Clearing it lets the next run translate it again.
UPDATE event
SET description_alt = NULL,
    description_alt_language = NULL,
    description_alt_origin = NULL,
    description_alt_engine = NULL,
    description_alt_source_hash = NULL
WHERE slug = '2027-10-01-admiralspalast-epica-the-symphonic-synergy-tour-2027'
  AND description_alt_origin = 'MACHINE';

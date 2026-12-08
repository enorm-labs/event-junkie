-- A machine translation that glued a word ending to an italic span's closing marker (`_METALLICA_s`) shows the
-- underscore on the page (#6206). Clearing it lets the next run translate it again, and the engine now moves the ending
-- inside. The pattern is wider than the Kotlin rule: a row it clears in vain only costs one translation.
UPDATE event
SET description_alt = NULL,
    description_alt_language = NULL,
    description_alt_origin = NULL,
    description_alt_engine = NULL,
    description_alt_source_hash = NULL
WHERE description_alt_origin = 'MACHINE'
  AND description_alt ~ '(^|[^[:alnum:]_])_([^[:space:]_][^_\n]*)?[[:alnum:]]_[[:lower:]]{1,3}([^[:alnum:]_*]|$)';

-- The import now composes an event's title, subtitle and both descriptions to NFC before it stores them (#7219). This
-- composes the text already stored, which the import does not rewrite: past events and fields pinned by hand. The
-- Schaubühne writes `ü` as `u` and a combining diaeresis, so a typed `Stück` did not equal the stored one.
--
-- The `*_search` twins are generated from these columns and follow by themselves. The slug stays: the slugger composes a
-- title before it folds the accents.
--
-- A machine translation was made from the same words, so it stays. Its source hash moves to the composed description,
-- the hash `DescriptionLanguage.hash` takes: SHA-256 of the UTF-8 bytes, as lower-case hex. Without that, every composed
-- row would be translated again. A refused hash moves the same way.
--
-- A NULL `content_hash` is a baseline, not a change (V120): the first import after this stores the hash of the composed
-- text and keeps `content_changed_at`, so the sitemap's `<lastmod>` does not move for text that reads the same.
--
-- Unqualified table name, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` before running this (ADR-004).

-- The trigger would move `updated_at`, and nothing on the page changed.
ALTER TABLE event DISABLE TRIGGER trg_event_updated_at;

UPDATE event
SET description_alt_source_hash  = CASE
                                       WHEN description_alt_source_hash = encode(sha256(convert_to(description, 'UTF8')), 'hex')
                                           THEN encode(sha256(convert_to(normalize(description, NFC), 'UTF8')), 'hex')
                                       ELSE description_alt_source_hash
                                   END,
    description_alt_refused_hash = CASE
                                       WHEN description_alt_refused_hash = encode(sha256(convert_to(description, 'UTF8')), 'hex')
                                           THEN encode(sha256(convert_to(normalize(description, NFC), 'UTF8')), 'hex')
                                       ELSE description_alt_refused_hash
                                   END,
    title                        = normalize(title, NFC),
    subtitle                     = normalize(subtitle, NFC),
    description                  = normalize(description, NFC),
    description_alt              = normalize(description_alt, NFC),
    content_hash                 = NULL
WHERE title IS NOT NFC NORMALIZED
   OR subtitle IS NOT NFC NORMALIZED
   OR description IS NOT NFC NORMALIZED
   OR description_alt IS NOT NFC NORMALIZED;

ALTER TABLE event ENABLE TRIGGER trg_event_updated_at;

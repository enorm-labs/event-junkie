-- Pastiche names its programme page after the month, so the importer now follows the homepage's programme link (#5904).
-- The admin API changes no source URL, so the row moves here.
UPDATE event_source
SET url           = 'https://pasticheinternational.com/',
    etag          = NULL,
    last_modified = NULL,
    updated_at    = now(),
    version       = version + 1
WHERE slug = 'pastiche';

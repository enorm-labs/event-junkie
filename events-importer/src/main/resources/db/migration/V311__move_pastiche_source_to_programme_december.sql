-- Pastiche's programme page `/programme-1` answers 404 (#5848). The homepage now links `/programme-december`, and
-- `/programme` is a stale July page. The admin API changes no source URL, so the row moves here.
UPDATE event_source
SET url           = 'https://pasticheinternational.com/programme-december',
    etag          = NULL,
    last_modified = NULL,
    updated_at    = now(),
    version       = version + 1
WHERE slug = 'pastiche';

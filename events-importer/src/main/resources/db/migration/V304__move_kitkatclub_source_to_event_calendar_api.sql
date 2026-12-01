-- KitKatClub's programme page answers 200 with an error message, and the homepage now links a calendar that JavaScript
-- renders from its own JSON API (#5808). The importer reads that API. The admin API changes no source URL, so the row
-- moves here.
UPDATE event_source
SET url           = 'https://kitkatclub.org/Community/Eventkalender/api/events.php',
    etag          = NULL,
    last_modified = NULL,
    updated_at    = now(),
    version       = version + 1
WHERE slug = 'kitkatclub';

-- The Theaterschiff Potsdam rebuilt its site, and `/spielplan-tickets/` answers 404 (#7258). The programme is now on
-- `/spielplan/`. The admin API changes no source URL, so the row moves here.
UPDATE event_source
SET url           = 'https://www.theaterschiff-potsdam.de/spielplan/',
    etag          = NULL,
    last_modified = NULL,
    updated_at    = now(),
    version       = version + 1
WHERE slug = 'theaterschiff-potsdam';

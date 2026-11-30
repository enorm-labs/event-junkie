-- MAAYA's rebuilt site runs The Events Calendar, and the home page keeps only three teasers (#4175). The importer now
-- reads the plugin's REST API. The admin API changes no source URL, so the row moves here. The source was disabled
-- while the site served no programme, and this release is the one that reads it again.
UPDATE event_source
SET url           = 'https://maaya.de/wp-json/tribe/events/v1/events',
    enabled       = TRUE,
    etag          = NULL,
    last_modified = NULL,
    updated_at    = now(),
    version       = version + 1
WHERE slug = 'maaya';

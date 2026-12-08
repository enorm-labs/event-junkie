-- Duncker Club stored each night's Facebook event as its ticket link (#6168). The page links no ticket shop,
-- and an import keeps a stored ticket link when the scraper sends none.
UPDATE event
SET ticket_url = NULL
WHERE starts_with(source_id, 'duncker:')
  AND ticket_url ~* '^https?://([a-z0-9-]+\.)*facebook\.com/';

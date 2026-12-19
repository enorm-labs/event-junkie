-- SO36 credits New Berlin Konzerte by its domain, `www.berlinkonzerte.de`, and the normalizer now folds that onto
-- `New Berlin Konzerte`. Nothing re-imports the night, so the stored row changes here.
--
-- Where the clean slug already exists, the old row's links and follows move onto it and the old row goes. Otherwise the
-- row is renamed in place, so its id and its follows stay. A missing row is a no-op. Unqualified table names,
-- deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

UPDATE promoter
SET slug = 'new-berlin-konzerte', name = 'New Berlin Konzerte'
WHERE slug = 'www-berlinkonzerte-de'
  AND NOT EXISTS (SELECT 1 FROM promoter s WHERE s.slug = 'new-berlin-konzerte');

INSERT INTO event_promoter (event_id, promoter_id)
SELECT ep.event_id, s.id
FROM event_promoter ep
JOIN promoter l ON l.id = ep.promoter_id AND l.slug = 'www-berlinkonzerte-de'
JOIN promoter s ON s.slug = 'new-berlin-konzerte'
ON CONFLICT (event_id, promoter_id) DO NOTHING;

UPDATE accounts.follow f
SET entity_id = s.id
FROM promoter l, promoter s
WHERE l.slug = 'www-berlinkonzerte-de'
  AND s.slug = 'new-berlin-konzerte'
  AND f.kind = 'promoter'
  AND f.entity_id = l.id
  AND NOT EXISTS (
      SELECT 1 FROM accounts.follow own
      WHERE own.account_id = f.account_id AND own.kind = 'promoter' AND own.entity_id = s.id
  );

-- A follow names the promoter by id, with no foreign key (V195), so the leftovers go by hand.
DELETE FROM accounts.follow f
USING promoter l
WHERE l.slug = 'www-berlinkonzerte-de'
  AND f.kind = 'promoter'
  AND f.entity_id = l.id
  AND EXISTS (SELECT 1 FROM promoter s WHERE s.slug = 'new-berlin-konzerte');

-- The cascade on event_promoter.promoter_id takes the old row's links.
DELETE FROM promoter l
WHERE l.slug = 'www-berlinkonzerte-de'
  AND EXISTS (SELECT 1 FROM promoter s WHERE s.slug = 'new-berlin-konzerte');

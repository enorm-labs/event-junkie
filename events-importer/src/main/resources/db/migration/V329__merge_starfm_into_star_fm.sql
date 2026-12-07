-- Columbia Theater credits the radio station as `Star FM`, and the import stored it as `star-fm` beside the reviewed
-- `starfm` (#5670). The normalizer now folds every spelling onto "Star FM", whose slug is `star-fm`. This merges the rows
-- already stored, because the upsert skips an unchanged event.
--
-- The reviewed row survives, so its id, kind and review date stay. The new row's links and follows move onto it, the new
-- row goes, and the survivor takes the slug and name the normalizer now produces. A no-op where a row is absent.
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` before running this (ADR-004).

-- 1. The loser's events, linked to the survivor. An insert, because an event can already credit both rows.
INSERT INTO event_promoter (event_id, promoter_id)
SELECT ep.event_id, s.id
FROM event_promoter ep
JOIN promoter l ON l.id = ep.promoter_id AND l.slug = 'star-fm'
JOIN promoter s ON s.slug = 'starfm'
ON CONFLICT (event_id, promoter_id) DO NOTHING;

-- 2. Followers, moved unless the account follows the survivor already; the delete takes the rest.
UPDATE accounts.follow f
SET entity_id = s.id
FROM promoter l, promoter s
WHERE l.slug = 'star-fm'
  AND s.slug = 'starfm'
  AND f.kind = 'promoter'
  AND f.entity_id = l.id
  AND NOT EXISTS (
      SELECT 1 FROM accounts.follow own
      WHERE own.account_id = f.account_id AND own.kind = 'promoter' AND own.entity_id = s.id
  );

DELETE FROM accounts.follow f
USING promoter l
WHERE l.slug = 'star-fm'
  AND f.kind = 'promoter'
  AND f.entity_id = l.id
  AND EXISTS (SELECT 1 FROM promoter s WHERE s.slug = 'starfm');

-- 3. The loser, gone. The cascade on event_promoter.promoter_id takes its links.
DELETE FROM promoter
WHERE slug = 'star-fm'
  AND EXISTS (SELECT 1 FROM promoter s WHERE s.slug = 'starfm');

-- 4. The survivor, under the slug and name the normalizer produces. Where only `star-fm` existed, it takes the name.
UPDATE promoter
SET slug = 'star-fm', name = 'Star FM'
WHERE slug IN ('starfm', 'star-fm');

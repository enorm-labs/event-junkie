-- Four acts of ORWOhaus's De Mortem et Diabolum XII, entered by hand in capitals (#5988). The admin API
-- stores a name as typed, and a stored name survives every import, so only a migration changes them.
-- Each row is renamed only where it still carries the capitals, in V068's shape; a slug stays, so no
-- link moves.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas`
-- before running this (ADR-004).

UPDATE artist a
SET name = r.new_name
FROM (VALUES
    ('bolzer', 'BÖLZER', 'Bölzer'),
    ('panzerfaust', 'PANZERFAUST', 'Panzerfaust'),
    ('detresse', 'DETRESSE', 'Detresse'),
    ('phosphorus', 'PHOSPHORUS', 'Phosphorus')
) AS r(slug, old_name, new_name)
WHERE a.slug = r.slug
  AND a.name = r.old_name;

-- Bricks's promoter credit "LDO World" was stored as "Ldo World", because the de-shouter lowered the initialism. A
-- NAME_CORRECTIONS entry reads it now, but an import never rewrites the name of a stored promoter.
--
-- Keyed on slug, and the slug stays, so no link or follow moves. A name changed by hand since is left as it is.
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

UPDATE promoter
SET name = 'LDO World'
WHERE slug = 'ldo-world'
  AND name = 'Ldo World';

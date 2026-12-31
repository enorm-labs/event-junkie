-- `DJ ______`, the blank Crack Bellmer printed for an unnamed DJ, stored as an act (#7841). Its slug `dj` also took Frannz's
-- `DJ TBA`. Both are placeholders now. The Crack Bellmer night is past and is not imported again, so the orphan sweep keeps
-- the row. Two sources bill it, so V092's function does not fit. The name is in the guard, because a real act can take `dj`.
-- Unqualified table name, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

DELETE FROM artist
WHERE slug = 'dj'
  AND name = 'DJ ______';

-- V392 merged `toxic` into DJ Toxic and `dreadnought` into DJ Dreadnought and kept both old slugs as aliases. An import
-- resolves a billing through an alias, so any other act of either name would link to the DJ (#7954). The two venues that
-- bill the DJs so have a source-scoped slug instead. An alias that points at another artist stays.
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).
DELETE FROM artist_slug_alias alias
USING artist a
WHERE a.id = alias.artist_id
  AND (alias.slug, a.slug) IN (('toxic', 'dj-toxic'), ('dreadnought', 'dj-dreadnought'));

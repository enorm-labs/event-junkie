-- The Door bills the DJ duo ABF in capitals, and the de-shouter stored `Abf` (problem report on artist 15685).
-- A row keeps the name whichever import minted it, so the code fix alone changes nothing that exists.
-- The slug stays, so no link moves. A name changed by hand since is left as it is.
--
-- The name is pinned (V101), as V182 pinned HMOT: the rename moves `name_changed_at` (V062), and a later
-- MusicBrainz match would otherwise write its own letter case back.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

UPDATE artist
SET name = 'ABF', name_pinned = true
WHERE slug = 'abf'
  AND name = 'Abf';

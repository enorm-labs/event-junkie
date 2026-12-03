-- Eschschloraque billed `Jonas Poppe & Gast`, and the scraper billed the unnamed guest as the act `Gast` (event 16288,
-- #5842). The scraper now drops it. The night was on 2026-12-02 and is past when this runs, and a past night is never
-- imported again, so its link goes here.
--
-- Only the link goes, keyed on the artist and the source. The artist `gast` stays: the band Gast is billed at Kantine am
-- Berghain, so drop_artist_billed_only_by is not called. A missing row is a no-op. Unqualified table names, deliberately:
-- Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).
DELETE FROM event_artist ea
USING artist a, event e
WHERE a.id = ea.artist_id
  AND e.id = ea.event_id
  AND a.slug = 'gast'
  AND starts_with(e.source_id, 'eschschloraque:');

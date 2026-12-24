-- Rough Trade Berlin bills the singer Chinchilla on 2027-01-28, a night entered by hand. The slug `chinchilla` is the German
-- band of the same name, and the admin API cannot create a second row under an identical name. This adds the singer as
-- `chinchilla-2` and bills her on that night as its headliner. The band keeps its row and its MusicBrainz match.
--
-- Keyed on the night's source id, so a database without the night gets no row the orphan sweep would remove, and a second
-- run changes nothing. Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

INSERT INTO artist (name, slug)
SELECT 'Chinchilla', 'chinchilla-2'
WHERE EXISTS (SELECT 1 FROM event WHERE source_id = 'manual:rough-trade-berlin:2027-01-28-chinchilla')
ON CONFLICT (slug) DO NOTHING;

INSERT INTO event_artist (event_id, artist_id, billing_order, role)
SELECT e.id, a.id, 0, 'HEADLINER'
FROM event e
JOIN artist a ON a.slug = 'chinchilla-2'
WHERE e.source_id = 'manual:rough-trade-berlin:2027-01-28-chinchilla'
  AND NOT EXISTS (SELECT 1 FROM event_artist taken WHERE taken.event_id = e.id AND taken.artist_id = a.id);

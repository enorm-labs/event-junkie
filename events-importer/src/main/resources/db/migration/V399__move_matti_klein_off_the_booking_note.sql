-- Zig Zag Jazz Club titled its 2026-12-30 night `Matti Klein Soul Trio (Reservierungen noch möglich!)`, and the parser kept
-- the booking note in the title and the act (#7544). The parser now drops the note. The night is past by the deploy, and a
-- past night is never imported again, so its title and its link are corrected here. The slug stays, because it is published.
--
-- V381's shape for one act: the act takes the old row's place with its role, stage and set times, and the old row's
-- followers move onto it. Every step is keyed on the slug and the source, so a database without the row, or a same-slug
-- row another source bills, is left alone, and a second run changes nothing.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

UPDATE event
SET title = 'Matti Klein Soul Trio'
WHERE source_id = 'zig_zag_jazz_club:mattikleinsoul26'
  AND title = 'Matti Klein Soul Trio (Reservierungen noch möglich!)';

CREATE TEMPORARY TABLE old_link ON COMMIT DROP AS
SELECT ea.*
FROM event_artist ea
JOIN artist a ON a.id = ea.artist_id
JOIN event e ON e.id = ea.event_id
WHERE a.slug = 'matti-klein-soul-trio-reservierungen-noch-moglich'
  AND starts_with(e.source_id, 'zig_zag_jazz_club:');

-- 1. The act is created only when there is a link to move. A row that exists is reused.
INSERT INTO artist (name, slug)
SELECT 'Matti Klein Soul Trio', 'matti-klein-soul-trio'
WHERE EXISTS (SELECT 1 FROM old_link)
ON CONFLICT (slug) DO NOTHING;

-- 2. The act takes the old row's place. An event that bills the act already keeps that link.
INSERT INTO event_artist (event_id, artist_id, role, billing_order, stage, title_derived, set_start, set_end, slot, slot_join)
SELECT f.event_id, a.id, f.role, f.billing_order, f.stage, f.title_derived, f.set_start, f.set_end, f.slot, f.slot_join
FROM old_link f
JOIN artist a ON a.slug = 'matti-klein-soul-trio'
ON CONFLICT (event_id, artist_id) DO NOTHING;

-- 3. The old link goes.
DELETE FROM event_artist ea
USING old_link f
WHERE ea.event_id = f.event_id
  AND ea.artist_id = f.artist_id;

-- 4. Followers of the old row move onto the act, unless the account follows it already. A follow names the artist by id,
-- with no foreign key (V195). An old row another source still bills keeps them.
CREATE TEMPORARY TABLE old_move ON COMMIT DROP AS
SELECT DISTINCT o.id AS loser_id, a.id AS survivor_id
FROM artist o
JOIN artist a ON a.slug = 'matti-klein-soul-trio'
WHERE o.slug = 'matti-klein-soul-trio-reservierungen-noch-moglich'
  AND EXISTS (SELECT 1 FROM old_link f WHERE f.artist_id = o.id)
  AND NOT EXISTS (SELECT 1 FROM event_artist ea WHERE ea.artist_id = o.id);

UPDATE accounts.follow f
SET entity_id = mv.survivor_id
FROM old_move mv
WHERE f.kind = 'artist'
  AND f.entity_id = mv.loser_id
  AND NOT EXISTS (
      SELECT 1 FROM accounts.follow own
      WHERE own.account_id = f.account_id AND own.kind = 'artist' AND own.entity_id = mv.survivor_id
  );

DELETE FROM accounts.follow f
USING old_move mv
WHERE f.kind = 'artist'
  AND f.entity_id = mv.loser_id;

-- 5. The old row goes, unless another source still bills it.
SELECT drop_artist_billed_only_by('matti-klein-soul-trio-reservierungen-noch-moglich', 'zig_zag_jazz_club:');

-- Hafenbar's parser misread `mit` in its DJ line (#7070), and it now reads both cases. The page announces only the next
-- night, so a past night is never imported again and its line-up is repaired here.
--   * `DJ UPEK mit einem „MALLE SCHLAGER SPEZIAL“` was stored as `DJ Upek mit einem` (event 20230). The act is the
--     venue's `DJ U.P.E.K`, so the link moves to that row (steps 1 to 5).
--   * `DJ A zusammen mit DJ B` lost DJ A on five nights, so DJ A is added there (steps 6 to 8).
--
-- Steps 1 to 5 are V326's shape for one act, with `slot_join` copied (V328). Every step is keyed on the slug and the
-- source, so a database without the row or the night is left alone, and a second run changes nothing.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

CREATE TEMPORARY TABLE replacement (
    old_slug      TEXT NOT NULL,
    source_prefix TEXT NOT NULL,
    slug          TEXT NOT NULL,
    name          TEXT NOT NULL
) ON COMMIT DROP;

INSERT INTO replacement (old_slug, source_prefix, slug, name) VALUES
    ('dj-upek-mit-einem', 'hafenbar:', 'dj-u-p-e-k', 'DJ U.P.E.K');

CREATE TEMPORARY TABLE old_link ON COMMIT DROP AS
SELECT ea.*, r.old_slug, r.slug AS new_slug
FROM event_artist ea
JOIN artist a ON a.id = ea.artist_id
JOIN event e ON e.id = ea.event_id
JOIN replacement r ON r.old_slug = a.slug AND starts_with(e.source_id, r.source_prefix);

-- 1. The act is created only when there is a link to move. A row that exists is reused.
INSERT INTO artist (name, slug)
SELECT DISTINCT ON (r.slug) r.name, r.slug
FROM replacement r
WHERE EXISTS (SELECT 1 FROM old_link f WHERE f.new_slug = r.slug)
  AND NOT EXISTS (SELECT 1 FROM artist a WHERE a.slug = r.slug)
ORDER BY r.slug;

-- 2. The act takes the old row's place, keeping its role, position, stage, title_derived flag, set times and slot. An
-- event that bills the act already keeps that link.
INSERT INTO event_artist (event_id, artist_id, role, billing_order, stage, title_derived, set_start, set_end, slot, slot_join)
SELECT f.event_id, a.id, f.role, f.billing_order, f.stage, f.title_derived, f.set_start, f.set_end, f.slot, f.slot_join
FROM old_link f
JOIN artist a ON a.slug = f.new_slug
ON CONFLICT (event_id, artist_id) DO NOTHING;

-- 3. The old link goes.
DELETE FROM event_artist ea
USING old_link f
WHERE ea.event_id = f.event_id
  AND ea.artist_id = f.artist_id;

-- 4. Followers of the old row move onto the act, unless the account follows it already. A follow names the artist by
-- id, with no foreign key (V195), so nothing else moves it. An old row another source still bills keeps them.
CREATE TEMPORARY TABLE old_move ON COMMIT DROP AS
SELECT DISTINCT o.id AS loser_id, a.id AS survivor_id
FROM replacement r
JOIN artist o ON o.slug = r.old_slug
JOIN artist a ON a.slug = r.slug
WHERE EXISTS (SELECT 1 FROM old_link f WHERE f.artist_id = o.id)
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
SELECT drop_artist_billed_only_by(old_slug, 'hafenbar:')
FROM (SELECT DISTINCT old_slug FROM replacement) old;

-- The first DJ of each night, as the importer writes the name and the slug.
CREATE TEMPORARY TABLE lost_act (
    source_id TEXT NOT NULL,
    slug      TEXT NOT NULL,
    name      TEXT NOT NULL
) ON COMMIT DROP;

INSERT INTO lost_act (source_id, slug, name) VALUES
    ('hafenbar:schlager-party-berlin-2026-10-23', 'dj-u-p-e-k', 'DJ U.P.E.K'),
    ('hafenbar:schlager-party-berlin-2026-10-30', 'dj-u-p-e-k', 'DJ U.P.E.K'),
    ('hafenbar:schlager-party-berlin-2026-11-06', 'dj-punyesh', 'DJ Punyesh'),
    ('hafenbar:kaptains-club-party-berlin-2026-12-05', 'dj-nicman', 'DJ Nicmän'),
    ('hafenbar:schlager-party-berlin-2026-12-18', 'dj-ane-fanta-maria', 'DJ’ane Fanta Maria');

-- The nights that exist and do not bill the act yet.
CREATE TEMPORARY TABLE lost_link ON COMMIT DROP AS
SELECT e.id AS event_id, l.slug, l.name
FROM lost_act l
JOIN event e ON e.source_id = l.source_id
WHERE NOT EXISTS (
    SELECT 1
    FROM event_artist ea
    JOIN artist a ON a.id = ea.artist_id
    WHERE ea.event_id = e.id AND a.slug = l.slug
);

-- 6. An act without a row is created. A row that exists is reused.
INSERT INTO artist (name, slug)
SELECT DISTINCT ON (l.slug) l.name, l.slug
FROM lost_link l
WHERE NOT EXISTS (SELECT 1 FROM artist a WHERE a.slug = l.slug)
ORDER BY l.slug;

-- 7. The stored line-up moves down one place.
UPDATE event_artist ea
SET billing_order = ea.billing_order + 1
FROM lost_link l
WHERE ea.event_id = l.event_id;

-- 8. The act opens the line-up. The two DJs share no slot: `zusammen mit` does not say that they share a set.
INSERT INTO event_artist (event_id, artist_id, role, billing_order)
SELECT l.event_id, a.id, 'DJ', 0
FROM lost_link l
JOIN artist a ON a.slug = l.slug;

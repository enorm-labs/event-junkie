-- The Uber Arena billed two nights as one line, `SDP & The Capital Dance Orchestra`, and the shared conjunction rule
-- keeps `X & the Ys` as one band's name, so both nights bill one fused act (#6046). The right-hand side is an act with
-- its own row. The rule stays, because it reads every other such name correctly. Both nights, 2026-12-04 and
-- 2026-12-05, are past when this runs, and a past night is never imported again, so its link is split here.
--
-- V319's shape: each act takes the fused row's place, keeping its role, stage and set times, and every later act moves
-- down one. Every step is keyed on the slug and the source, so a database without the row, or a same-slug row another
-- source bills, is left alone, and a second run changes nothing.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

CREATE TEMPORARY TABLE replacement (
    old_slug      TEXT NOT NULL,
    source_prefix TEXT NOT NULL,
    slug          TEXT NOT NULL,
    name          TEXT NOT NULL,
    position      INT  NOT NULL
) ON COMMIT DROP;

INSERT INTO replacement (old_slug, source_prefix, slug, name, position) VALUES
    ('sdp-the-capital-dance-orchestra', 'uber_arena:', 'sdp',                         'SDP',                         0),
    ('sdp-the-capital-dance-orchestra', 'uber_arena:', 'the-capital-dance-orchestra', 'The Capital Dance Orchestra', 1);

CREATE TEMPORARY TABLE fused_link ON COMMIT DROP AS
SELECT ea.*, a.slug AS old_slug, r.parts
FROM event_artist ea
JOIN artist a ON a.id = ea.artist_id
JOIN event e ON e.id = ea.event_id
JOIN (SELECT old_slug, source_prefix, count(*) AS parts FROM replacement GROUP BY old_slug, source_prefix) r
    ON r.old_slug = a.slug AND starts_with(e.source_id, r.source_prefix);

-- 1. An act without a row yet is created, only when there is a link to replace. A row that exists is reused.
INSERT INTO artist (name, slug)
SELECT DISTINCT ON (r.slug) r.name, r.slug
FROM replacement r
WHERE EXISTS (SELECT 1 FROM fused_link f WHERE f.old_slug = r.old_slug)
  AND NOT EXISTS (SELECT 1 FROM artist a WHERE a.slug = r.slug)
ORDER BY r.slug;

-- 2. Make room: a link billed after the fused row moves down one for each extra act.
UPDATE event_artist ea
SET billing_order = ea.billing_order + (
    SELECT sum(g.parts - 1)
    FROM fused_link g
    WHERE g.event_id = ea.event_id
      AND g.billing_order < ea.billing_order
)
WHERE EXISTS (
    SELECT 1
    FROM fused_link g
    WHERE g.event_id = ea.event_id
      AND g.billing_order < ea.billing_order
      AND g.parts > 1
);

-- 3. The acts take the fused row's place, keeping its role, stage, title_derived flag, set times and slot. The `&`
-- is not a b2b join, so the two share no new slot number.
INSERT INTO event_artist (event_id, artist_id, role, billing_order, stage, title_derived, set_start, set_end, slot)
SELECT f.event_id, a.id, f.role, f.billing_order + r.position, f.stage, f.title_derived, f.set_start, f.set_end, f.slot
FROM fused_link f
JOIN replacement r ON r.old_slug = f.old_slug
JOIN artist a ON a.slug = r.slug
ORDER BY f.event_id, f.billing_order, r.position
ON CONFLICT (event_id, artist_id) DO NOTHING;

-- 4. The fused link goes.
DELETE FROM event_artist ea
USING fused_link f
WHERE ea.event_id = f.event_id
  AND ea.artist_id = f.artist_id;

-- 5. Followers of the fused row move onto its first act, unless the account follows it already. A follow names the
-- artist by id, with no foreign key (V195), so nothing else moves it. A fused row another source still bills keeps them.
CREATE TEMPORARY TABLE fused_move ON COMMIT DROP AS
SELECT DISTINCT o.id AS loser_id, a.id AS survivor_id
FROM replacement r
JOIN artist o ON o.slug = r.old_slug
JOIN artist a ON a.slug = r.slug
WHERE r.position = 0
  AND EXISTS (SELECT 1 FROM fused_link f WHERE f.artist_id = o.id)
  AND NOT EXISTS (SELECT 1 FROM event_artist ea WHERE ea.artist_id = o.id);

UPDATE accounts.follow f
SET entity_id = mv.survivor_id
FROM fused_move mv
WHERE f.kind = 'artist'
  AND f.entity_id = mv.loser_id
  AND NOT EXISTS (
      SELECT 1 FROM accounts.follow own
      WHERE own.account_id = f.account_id AND own.kind = 'artist' AND own.entity_id = mv.survivor_id
  );

DELETE FROM accounts.follow f
USING fused_move mv
WHERE f.kind = 'artist'
  AND f.entity_id = mv.loser_id;

-- 6. The fused row goes, unless another source still bills it.
SELECT drop_artist_billed_only_by(old_slug, source_prefix)
FROM (SELECT DISTINCT old_slug, source_prefix FROM replacement) old;

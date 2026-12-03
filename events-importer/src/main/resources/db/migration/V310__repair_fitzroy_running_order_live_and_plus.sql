-- Fitzroy's running order for event 16314 billed every slot as a DJ and kept `Viiaan + Lloydfears` as one act (#5843).
-- The scraper now reads a `(live)` note as LIVE and splits a slot at a spaced `+`. The night was on 2026-12-03 and is
-- past when this runs, and a past night is never imported again, so its line-up is repaired here.
--
-- V307's replacement shape, with V154's position for a row that splits into two acts, keyed on the old slug and the
-- source. A row is a no-op where it is missing. The joined row is dropped last: dropping it first would cascade its link
-- away and empty the slot. Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas`
-- (ADR-004).
CREATE TEMPORARY TABLE replacement (
    old_slug      TEXT NOT NULL,
    source_prefix TEXT NOT NULL,
    slug          TEXT NOT NULL,
    name          TEXT NOT NULL,
    position      INT  NOT NULL
) ON COMMIT DROP;

INSERT INTO replacement (old_slug, source_prefix, slug, name, position) VALUES
    ('viiaan-lloydfears', 'fitzroy:', 'viiaan', 'Viiaan', 0),
    ('viiaan-lloydfears', 'fitzroy:', 'lloydfears', 'Lloydfears', 1);

CREATE TEMPORARY TABLE replaced_link ON COMMIT DROP AS
SELECT ea.*, a.slug AS old_slug, r.parts
FROM event_artist ea
JOIN artist a ON a.id = ea.artist_id
JOIN event e ON e.id = ea.event_id
JOIN (SELECT old_slug, source_prefix, count(*) AS parts FROM replacement GROUP BY old_slug, source_prefix) r
    ON r.old_slug = a.slug AND starts_with(e.source_id, r.source_prefix);

-- The live acts of the same night: only the events that bill the joined row, so a DJ set elsewhere stays a DJ set.
UPDATE event_artist ea
SET role = 'LIVE'
FROM artist a
WHERE a.id = ea.artist_id
  AND a.slug IN ('popon', 'siete-catorce')
  AND ea.event_id IN (SELECT event_id FROM replaced_link);

INSERT INTO artist (name, slug)
SELECT DISTINCT ON (r.slug) r.name, r.slug
FROM replacement r
WHERE EXISTS (SELECT 1 FROM replaced_link l WHERE l.old_slug = r.old_slug)
  AND NOT EXISTS (SELECT 1 FROM artist a WHERE a.slug = r.slug)
ORDER BY r.slug;

-- Make room: every link billed after the joined row moves down one per extra act.
UPDATE event_artist ea
SET billing_order = ea.billing_order + (
    SELECT sum(l.parts - 1)
    FROM replaced_link l
    WHERE l.event_id = ea.event_id
      AND l.billing_order < ea.billing_order
)
WHERE EXISTS (
    SELECT 1
    FROM replaced_link l
    WHERE l.event_id = ea.event_id
      AND l.billing_order < ea.billing_order
      AND l.parts > 1
);

-- The acts take the joined row's place, its role, stage and set times, and share one b2b slot: the joined row's, or the
-- next free number of its event (V299).
INSERT INTO event_artist (event_id, artist_id, role, billing_order, stage, title_derived, set_start, set_end, slot)
SELECT l.event_id, a.id, l.role, l.billing_order + r.position, l.stage, l.title_derived, l.set_start, l.set_end,
       coalesce(l.slot, (SELECT coalesce(max(o.slot), 0) + 1 FROM event_artist o WHERE o.event_id = l.event_id))
FROM replaced_link l
JOIN replacement r ON r.old_slug = l.old_slug
JOIN artist a ON a.slug = r.slug
ORDER BY l.event_id, l.billing_order, r.position
ON CONFLICT (event_id, artist_id) DO NOTHING;

DELETE FROM event_artist ea
USING replaced_link l
WHERE ea.event_id = l.event_id
  AND ea.artist_id = l.artist_id;

-- Followers of the joined row move onto its first act, unless the account follows it already. A follow names the
-- artist by id, with no foreign key (V195), so nothing else moves it.
CREATE TEMPORARY TABLE replaced_move ON COMMIT DROP AS
SELECT DISTINCT o.id AS loser_id, a.id AS survivor_id
FROM replacement r
JOIN artist o ON o.slug = r.old_slug
JOIN artist a ON a.slug = r.slug
WHERE r.position = 0
  AND EXISTS (SELECT 1 FROM replaced_link l WHERE l.artist_id = o.id)
  AND NOT EXISTS (SELECT 1 FROM event_artist ea WHERE ea.artist_id = o.id);

UPDATE accounts.follow f
SET entity_id = mv.survivor_id
FROM replaced_move mv
WHERE f.kind = 'artist'
  AND f.entity_id = mv.loser_id
  AND NOT EXISTS (
      SELECT 1 FROM accounts.follow own
      WHERE own.account_id = f.account_id AND own.kind = 'artist' AND own.entity_id = mv.survivor_id
  );

DELETE FROM accounts.follow f
USING replaced_move mv
WHERE f.kind = 'artist'
  AND f.entity_id = mv.loser_id;

SELECT drop_artist_billed_only_by(old_slug, source_prefix) FROM (SELECT DISTINCT old_slug, source_prefix FROM replacement) r;

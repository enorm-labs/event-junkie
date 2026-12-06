-- Three stored rows that are no act, each reported on 2026-12-06 and each billed by a night that is past when this runs.
-- A past night is never imported again, so its link changes here. The scrapers now read all three shapes.
--
--   * 800A typed a performers line as a sentence, `…, Poppe, and Henry Mouat.`, and the last name kept `and` and the
--     full stop (event 17011).
--   * The Humboldt Forum's `Macht hoch die Tür` is a programme's name. Its subline names the orchestra that plays it,
--     `Mikrokonzert #19 des Rundfunk-Sinfonieorchesters Berlin` (events 14982 and 14983).
--   * sisy.fan's `*Chill Halle*` slot is the hall open with no act (event 5429).
--
-- V292's shapes: a replacement keyed on the old slug and the source, and a drop keyed on the slug and the name. A row
-- is a no-op where it is missing or another source bills it too, because staging and production hold different rows.
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

-- 1. The act takes the row's place. The new link is not title-derived: both names come from a line that bills them.
CREATE TEMPORARY TABLE replacement (
    old_slug      TEXT NOT NULL,
    source_prefix TEXT NOT NULL,
    slug          TEXT NOT NULL,
    name          TEXT NOT NULL
) ON COMMIT DROP;

INSERT INTO replacement (old_slug, source_prefix, slug, name) VALUES
    ('and-henry-mouat',    'eight_hundred_a:', 'henry-mouat',                       'Henry Mouat'),
    ('macht-hoch-die-tur', 'humboldt_forum:',  'rundfunk-sinfonieorchester-berlin', 'Rundfunk-Sinfonieorchester Berlin');

CREATE TEMPORARY TABLE replaced_link ON COMMIT DROP AS
SELECT ea.*, a.slug AS old_slug
FROM event_artist ea
JOIN artist a ON a.id = ea.artist_id
JOIN event e ON e.id = ea.event_id
WHERE EXISTS (SELECT 1 FROM replacement r WHERE r.old_slug = a.slug AND starts_with(e.source_id, r.source_prefix));

INSERT INTO artist (name, slug)
SELECT DISTINCT r.name, r.slug
FROM replacement r
WHERE EXISTS (SELECT 1 FROM replaced_link l WHERE l.old_slug = r.old_slug)
  AND NOT EXISTS (SELECT 1 FROM artist a WHERE a.slug = r.slug);

INSERT INTO event_artist (event_id, artist_id, role, billing_order, stage, title_derived, set_start, set_end)
SELECT l.event_id, a.id, l.role, l.billing_order, l.stage, FALSE, l.set_start, l.set_end
FROM replaced_link l
JOIN replacement r ON r.old_slug = l.old_slug
JOIN artist a ON a.slug = r.slug
ORDER BY l.event_id, l.billing_order
ON CONFLICT (event_id, artist_id) DO NOTHING;

DELETE FROM event_artist ea
USING replaced_link l
WHERE ea.event_id = l.event_id
  AND ea.artist_id = l.artist_id;

-- Followers of a replaced row move onto the act, unless the account follows it already. A follow names the
-- artist by id, with no foreign key (V195), so nothing else moves it.
CREATE TEMPORARY TABLE replaced_move ON COMMIT DROP AS
SELECT DISTINCT o.id AS loser_id, a.id AS survivor_id
FROM replacement r
JOIN artist o ON o.slug = r.old_slug
JOIN artist a ON a.slug = r.slug
WHERE EXISTS (SELECT 1 FROM replaced_link l WHERE l.artist_id = o.id)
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

-- 2. A row that is no act goes, where Sisyphos alone bills it (V092).
CREATE TEMPORARY TABLE artist_drop (
    slug          TEXT NOT NULL,
    name          TEXT NOT NULL,
    source_prefix TEXT NOT NULL
) ON COMMIT DROP;

INSERT INTO artist_drop (slug, name, source_prefix) VALUES
    ('chill-halle', '*Chill Halle', 'sisyphos:');

SELECT drop_artist_billed_only_by(d.slug, d.source_prefix)
FROM artist_drop d
JOIN artist a ON a.slug = d.slug AND a.name = d.name;

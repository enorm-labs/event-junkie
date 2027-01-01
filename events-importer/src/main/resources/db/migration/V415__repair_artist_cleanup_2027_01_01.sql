-- The /artist-cleanup run of 2027-01-01: one line that fuses two DJs, and five acts stored twice. The operator confirmed
-- each merge.
--
-- V391 split Der Weiße Hase's line before, and the next import read the venue's unchanged page and made the row again.
-- The night is past now, so no import reads it again.
--
-- Two losers leave their slug as an alias, and NAME_CORRECTIONS folds their spelling. The other three are bare names that
-- another act also takes, and an alias would send every later billing of the name to the DJ. Their importers name the DJ
-- instead, and each merges only while every link of the loser is on that one venue. Two of them took a namesake's
-- profile links by name: the singer BENSH and the Florence neofolk group Zugzwang. So no profile link moves here.
--
-- V391's split and V392's merge shape, keyed on slug and on the loser's name, so a database without the rows, or a row
-- renamed by hand, is left alone. A missing survivor is not created.
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

-- 1. The split, each act in the old row's place.
CREATE TEMPORARY TABLE replacement (
    old_slug      TEXT NOT NULL,
    source_prefix TEXT NOT NULL,
    slug          TEXT NOT NULL,
    name          TEXT NOT NULL,
    position      INT  NOT NULL
) ON COMMIT DROP;

INSERT INTO replacement (old_slug, source_prefix, slug, name, position) VALUES
    ('chaos-techno-berlin-willma-bass', 'der_weisse_hase:', 'chaos-techno-berlin', 'Chaos Techno.Berlin', 0),
    ('chaos-techno-berlin-willma-bass', 'der_weisse_hase:', 'willma-bass',         'Willma Bass',         1);

CREATE TEMPORARY TABLE fused_link ON COMMIT DROP AS
SELECT ea.*, a.slug AS old_slug, r.parts
FROM event_artist ea
JOIN artist a ON a.id = ea.artist_id
JOIN event e ON e.id = ea.event_id
JOIN (SELECT old_slug, source_prefix, count(*) AS parts FROM replacement GROUP BY old_slug, source_prefix) r
    ON r.old_slug = a.slug AND starts_with(e.source_id, r.source_prefix);

INSERT INTO artist (name, slug)
SELECT DISTINCT ON (r.slug) r.name, r.slug
FROM replacement r
WHERE EXISTS (SELECT 1 FROM fused_link f WHERE f.old_slug = r.old_slug)
  AND NOT EXISTS (SELECT 1 FROM artist a WHERE a.slug = r.slug)
ORDER BY r.slug;

UPDATE event_artist ea
SET billing_order = ea.billing_order + f.parts - 1
FROM fused_link f
WHERE f.parts > 1
  AND ea.event_id = f.event_id
  AND ea.billing_order > f.billing_order;

INSERT INTO event_artist (event_id, artist_id, role, billing_order, stage, title_derived, set_start, set_end, slot, slot_join)
SELECT f.event_id, a.id, f.role, f.billing_order + r.position, f.stage, f.title_derived, f.set_start, f.set_end, f.slot, f.slot_join
FROM fused_link f
JOIN replacement r ON r.old_slug = f.old_slug
JOIN artist a ON a.slug = r.slug
ON CONFLICT (event_id, artist_id) DO NOTHING;

DELETE FROM event_artist ea
USING fused_link f
WHERE ea.event_id = f.event_id
  AND ea.artist_id = f.artist_id;

SELECT drop_artist_billed_only_by(old_slug, source_prefix)
FROM (SELECT DISTINCT old_slug, source_prefix FROM replacement) old;

-- 2. One act stored twice. A `source_prefix` marks a bare name: it guards the merge and leaves no alias.
CREATE TEMPORARY TABLE artist_merge (
    loser         TEXT NOT NULL,
    loser_name    TEXT NOT NULL,
    survivor      TEXT NOT NULL,
    source_prefix TEXT
) ON COMMIT DROP;

INSERT INTO artist_merge (loser, loser_name, survivor, source_prefix) VALUES
    ('the-time-rag-department', 'The Time Rag Department', 'time-rag-department', NULL),
    ('future-moon',             'Future Moon',             'futuremoon',          NULL),
    ('bensh',                   'BENSH',                   'dj-bensh',            'frannz:'),
    ('zugzwang',                'Zugzwang',                'dj-zugzwang',         'ritter_butzke:'),
    ('blow-up',                 'Blow-Up',                 'dj-blow-up',          'soulcat:');

CREATE TEMPORARY TABLE artist_move ON COMMIT DROP AS
SELECT l.id AS loser_id, l.slug AS loser_slug, s.id AS survivor_id, s.slug AS survivor_slug, m.source_prefix
FROM artist_merge m
JOIN artist l ON l.slug = m.loser AND l.name = m.loser_name
JOIN artist s ON s.slug = m.survivor
WHERE m.source_prefix IS NULL
   OR NOT EXISTS (
       SELECT 1 FROM event_artist ea
       JOIN event e ON e.id = ea.event_id
       WHERE ea.artist_id = l.id
         AND NOT starts_with(e.source_id, m.source_prefix)
   );

-- A night that bills both rows keeps the survivor's own link.
INSERT INTO event_artist (event_id, artist_id, role, billing_order, stage, title_derived, set_start, set_end, slot, slot_join)
SELECT ea.event_id, mv.survivor_id, ea.role, ea.billing_order, ea.stage, ea.title_derived, ea.set_start, ea.set_end, ea.slot, ea.slot_join
FROM event_artist ea
JOIN artist_move mv ON mv.loser_id = ea.artist_id
ON CONFLICT (event_id, artist_id) DO NOTHING;

UPDATE accounts.follow f
SET entity_id = mv.survivor_id
FROM artist_move mv
WHERE f.kind = 'artist'
  AND f.entity_id = mv.loser_id
  AND NOT EXISTS (
      SELECT 1 FROM accounts.follow own
      WHERE own.account_id = f.account_id AND own.kind = 'artist' AND own.entity_id = mv.survivor_id
  );

DELETE FROM accounts.follow f
USING artist_move mv
WHERE f.kind = 'artist'
  AND f.entity_id = mv.loser_id;

UPDATE artist_slug_alias alias
SET artist_id = mv.survivor_id
FROM artist_move mv
WHERE alias.artist_id = mv.loser_id
  AND alias.slug <> mv.survivor_slug;

DELETE FROM artist l
USING artist_move mv
WHERE l.id = mv.loser_id;

INSERT INTO artist_slug_alias (slug, artist_id)
SELECT loser_slug, survivor_id
FROM artist_move
WHERE source_prefix IS NULL
ON CONFLICT (slug) DO NOTHING;

-- 3. The DJs' own accounts. DJ Bensh's posts name Frannz Club, and Ritter Butzke's page links DJ Zugzwang's profile.
UPDATE artist
SET instagram_url = 'https://www.instagram.com/dj_bensh/'
WHERE slug = 'dj-bensh' AND name = 'DJ Bensh' AND instagram_url IS NULL;

UPDATE artist
SET website_url = 'http://www.djbensh.com/'
WHERE slug = 'dj-bensh' AND name = 'DJ Bensh' AND website_url IS NULL;

UPDATE artist
SET instagram_url = 'https://www.instagram.com/dj.zugzwang/'
WHERE slug = 'dj-zugzwang' AND name = 'DJ Zugzwang' AND instagram_url IS NULL;

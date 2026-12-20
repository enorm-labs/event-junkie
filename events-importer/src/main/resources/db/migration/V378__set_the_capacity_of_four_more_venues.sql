-- V378 — the capacity of four venues that had none, which the operator set on 2026-12-20.
--
-- Three depart from the rule of V375. Revier Südost's and Zitadelle's figures are their open-air areas, not a room.
-- ROSA's comes from the press before the club opened, because the club publishes none.
--
-- The update keeps a capacity someone already set by hand.

UPDATE venue
SET capacity = figure.capacity
FROM (VALUES
    -- https://punchlineberlin.com/de/about
    ('punch-l-ne-club', 800),
    -- https://www.reviersuedost.de/vermietung (open air in summer; 500 seated)
    ('revier-sudost', 1000),
    -- https://www.the-berliner.com/music-clubs/new-openeing-kink-club-rosa/ (the whole club)
    ('rosa', 1200),
    -- the operator's figure for the open-air grounds; the largest hall, Alte Kaserne, seats 300
    ('zitadelle', 10000)
) AS figure (slug, capacity)
WHERE venue.slug = figure.slug
  AND venue.capacity IS NULL;

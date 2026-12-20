-- V376 — the capacity of three more venues that had none, under the rule of V375: what the largest room holds, from the
-- venue, its operator or an official city page (read on 2026-12-20).
--
-- The update keeps a capacity someone already set by hand.

UPDATE venue
SET capacity = figure.capacity
FROM (VALUES
    -- https://convention.visitberlin.de/en/event-planning/berlin-convention-finder/venues/alte-munze-berlin (Prägehalle, the largest hall, standing)
    ('alte-munze', 700),
    -- https://www.planetarium.berlin/en/about-us/events (Einstein Hall, the largest room)
    ('archenhold-sternwarte', 292),
    -- https://www.berlin.de/kunst-und-kultur-pankow/einrichtungen/wabe/raeume-technik-gastronomie/ (concerts without seating)
    ('wabe', 400)
) AS figure (slug, capacity)
WHERE venue.slug = figure.slug
  AND venue.capacity IS NULL;

-- V403 — the capacity of twelve large venues that had none, which the operator set on 2026-12-30.
--
-- The first five follow the rule of V375. The rest come from Wikipedia or a listing site, on the operator's word.
-- Matrix's and Berghain's figures are the whole club, not one floor.
--
-- The update keeps a capacity someone already set by hand.

UPDATE venue
SET capacity = figure.capacity
FROM (VALUES
    -- https://www.berlin.de/sehenswuerdigkeiten/3561238-3558930-theater-des-westens.html
    ('theater-des-westens', 1600),
    -- https://www.visitberlin.de/de/matrix (five floors)
    ('matrix', 2500),
    -- https://berlinerdom.de/en/dates/seating-plan
    ('berliner-dom', 1390),
    -- https://www.berliner-ensemble.de/en/ (the Großes Haus)
    ('berliner-ensemble', 700),
    -- https://www.berlin.de/landesdenkmalamt/_assets/pdf-und-zip/veranstaltungen/berliner-denkmaltage/2007_wittmannenglert_text.pdf (seated)
    ('kaiser-wilhelm-gedachtnis-kirche', 700),
    -- https://de.wikipedia.org/wiki/Theater_am_Potsdamer_Platz
    ('theater-am-potsdamer-platz', 1754),
    -- https://de.wikipedia.org/wiki/Haus_der_Berliner_Festspiele (the Große Bühne)
    ('haus-der-berliner-festspiele', 999),
    -- https://de.wikipedia.org/wiki/Berghain (the whole club)
    ('berghain-panorama-bar', 1500),
    -- https://www.reiseland-brandenburg.de/poi/barnimer-land/buehnen/sparkassen-arena-bernau/
    ('s-arena-bernau', 2000),
    -- https://feverup.com/en/berlin/venue/sisyphos-nightclub
    ('sisyphos', 1500),
    -- https://bridebook.com/de/wedding-venues/waschhaus-potsdam-potsdam--deaXqn15gl (the Arena, standing)
    ('waschhaus-potsdam', 1200),
    -- https://theaterkompass.de/theaterverzeichnisse/organisation/54 (the whole house, its halls joined)
    ('schaubuhne-am-lehniner-platz', 1030)
) AS figure (slug, capacity)
WHERE venue.slug = figure.slug
  AND venue.capacity IS NULL;

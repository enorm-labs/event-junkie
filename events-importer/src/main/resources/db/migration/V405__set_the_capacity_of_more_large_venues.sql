-- V405 — the capacity of fifteen more large venues that had none, which the operator set on 2026-12-30.
--
-- The first eight come from the venue, its operator or visitBerlin. The rest come from Wikipedia or a listing site,
-- on the operator's word. Haus der Visionäre's 1500 is the operator's own figure: between hall 1 seated, 1000, and
-- the whole site, 2500, which counts Sonnenraum and the Hoppetosse, two venues of their own.
--
-- The update keeps a capacity someone already set by hand.

UPDATE venue
SET capacity = figure.capacity
FROM (VALUES
    -- https://www.meow.berlin/ (the Marktplatz, outdoor)
    ('holzmarkt', 2500),
    -- https://sageberlin.com/event-booking.html (the whole site, standing)
    ('sage-beach', 1500),
    -- https://markthalleneun.de/en/catering-events (visitBerlin's convention finder says 800)
    ('markthalle-neun', 1200),
    -- https://pferdesportpark-berlin-karlshorst.de/gastronomie/ (the Tribünenhalle, for a party)
    ('trabrennbahn-karlshorst', 1200),
    -- https://live.kesselhaus-berlin.de/downloads/ (the Kesselhaus, standing)
    ('kulturbrauerei', 1050),
    -- https://www.visitberlin.de/en/latest-berlins-club-scene
    ('amt', 1000),
    -- https://www.reviersuedost.de/vermietung (the Valley)
    ('rso-berlin', 1000),
    -- https://www.spsg.de/en/rental-locations/eventlocation/charlottenburg-palace-large-orangery (the Große Orangerie)
    ('schloss-charlottenburg', 1000),
    -- https://expomap.ru/en/places/flughafen-tempelhof/ (Hangar 6; the operator's price sheet gives the same)
    ('flughafen-tempelhof', 3800),
    -- https://www.eventinc.de/eventlocation/berlin/havanna-berlin (the whole club)
    ('havanna', 1600),
    ('haus-der-visionare', 1500),
    -- https://www.eventlocations.com/de/venues/birgit-bier (standing)
    ('birgit', 1500),
    -- https://www.eventlocations.com/de/venues/oxi-club-berlin (standing)
    ('oxi', 1200),
    -- https://de.wikipedia.org/wiki/Apostel-Paulus-Kirche_(Berlin-Schöneberg)
    ('apostel-paulus-kirche', 1200),
    -- https://www.eventinc.de/eventlocation/berlin/klunkerkranich (the whole site)
    ('klunkerkranich', 1000)
) AS figure (slug, capacity)
WHERE venue.slug = figure.slug
  AND venue.capacity IS NULL;

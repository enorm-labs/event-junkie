-- V375 — the capacity of venues that had none, each from the page named beside it.
--
-- The figure is what the largest room holds, standing where the room is used that way, as the venue, its operator or an
-- official city page states it (read on 2026-12-20). A listing portal, the press or Wikipedia is no source here.
--
-- The update keeps a capacity someone already set by hand.

UPDATE venue
SET capacity = figure.capacity
FROM (VALUES
    -- https://808.berlin/ (bar and event area together)
    ('808-nachtklub-berlin', 650),
    -- https://www.visitberlin.de/de/astra-kulturhaus
    ('astra-kulturhaus', 2000),
    -- https://www.ballhauswedding.de/ballhauswedding
    ('ballhaus-wedding', 250),
    -- https://tausendberlin.com/
    ('bar-tausend', 200),
    -- https://www.bka-theater.de/vermietung.php
    ('bka-theater', 240),
    -- https://www.buergerhaus-neuenhagen.de/seite/121391/saal.html
    ('burgerhaus-neuenhagen', 498),
    -- https://claerchensball.haus/event-space/
    ('clarchens-ballhaus', 199),
    -- https://www.colosseumberlin.com/saal1
    ('colosseum', 525),
    -- https://columbia-theater.de/wp-content/uploads/2026/03/columbia-theater-venue-specs-2026-v2.pdf
    ('columbia-theater', 800),
    -- https://www.berlin.de/ba-charlottenburg-wilmersdorf/ueber-den-bezirk/spazieren-und-wandern/kiezspaziergaenge/artikel.432362.php
    ('deutsche-oper-berlin', 1859),
    -- https://www.dstrkt.de/location
    ('dstrkt', 600),
    -- https://fez-berlin.de/service/vermietung-eventservice/tagungs-und-seminarraeume/saele
    ('fez-berlin', 559),
    -- https://www.palast.berlin/preise-saalplan/
    ('friedrichstadt-palast', 1899),
    -- https://www.humboldtforum.org/wp-content/uploads/2026/06/HF_Vermietungsbroschuere.pdf (Saal 1, the largest hall; the foyer takes 800)
    ('humboldt-forum', 500),
    -- https://www.potsdam.de/de/content/obelisk-cabaret
    ('kabarett-obelisk', 192),
    -- https://distel-berlin.de/haeufige-fragen-faq/
    ('kabarett-theater-distel', 400),
    -- https://komplex.berlin/halle-a
    ('komplex-berlin', 750),
    -- https://kulturhausbabelsberg.de/de/saal-70-qm/?file=files/KULTURHAUS/MISC/pdf-dateien-download/Bestuhlung/KHB_SAAL_Bestuhlung_2024.pdf&cid=7720
    ('kulturhaus-babelsberg', 70),
    -- https://kulturhaus-spandau.de/ev_place/theatersaal/
    ('kulturhaus-spandau', 144),
    -- https://kulturhaeuser-production.s3.eu-central-1.amazonaws.com/uploads/redactor_assets/documents/521/Lido_Venue_Specs_2026.pdf
    ('lido', 600),
    -- https://lindenpark.de/ueber-uns/
    ('lindenpark-potsdam', 800),
    -- https://maaya.de/spaces/gallery/ (the indoor gallery; the partly open-air pool area takes 900)
    ('maaya', 550),
    -- https://www.maxxim-berlin.de/location
    ('maxxim', 400),
    -- https://migas.berlin/accessibility/ (about 60 seated and 20 to 30 standing)
    ('migas', 90),
    -- https://ofenhaus-bernau.de/
    ('ofenhaus-am-gaswerk', 200),
    -- https://www.orangerie-nk.de/locations/orangerie
    ('orangerie-neukolln', 120),
    -- https://www.orwohaus.de/vermietung/proberaeume/
    ('orwohaus', 900),
    -- https://www.pankeculture.com/about/
    ('panke-culture', 300),
    -- https://www.prachtwerkberlin.com/event-location-berlin
    ('prachtwerk', 250),
    -- https://www.radialsystem.de/de/vermietung/
    ('radialsystem', 650),
    -- https://www.scala-werder.de/de/info
    ('scala-kulturpalast', 222),
    -- https://www.visitberlin.de/de/scheinbar-variete
    ('scheinbar-variete', 60),
    -- https://www.berlin.de/tickets/theater/tipps/buehnen/2224979-2903274-schlossparktheater.html
    ('schlosspark-theater', 473),
    -- https://www.silent-green.net/fileadmin/user_upload/PDFs/silent_green_Portfolio_Betonhalle_EN.pdf
    ('silent-green', 999),
    -- https://slaughterhouse-berlin.de/vermietung-und-booking/
    ('slaughterhouse', 100),
    -- https://www.spindlerklatt.com/
    ('spindler-klatt', 1200),
    -- https://stadthalle-falkensee.de/veranstalter/bestuhlung/
    ('stadthalle-falkensee', 784),
    -- https://www.parkaue.de/theater/vermietung/
    ('theater-an-der-parkaue', 400),
    -- https://www.theaterschiff-potsdam.de/kulturort/
    ('theaterschiff-potsdam', 160),
    -- https://zbarberlin.com/rent-a-cinema/
    ('z-bar', 55),
    -- https://www.zku-berlin.org/fileadmin/user_upload/zku/downloads/Portfolio_Vermietung_ZKU_2026_lo_res.pdf
    ('zk-u', 400)
) AS figure (slug, capacity)
WHERE venue.slug = figure.slug
  AND venue.capacity IS NULL;

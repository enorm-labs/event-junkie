-- V377 — the Instagram account of venues that had no link. Each account is linked on the venue's own site, or names the
-- venue or its operator in its profile (read through Business Discovery on 2026-12-20).
--
-- Only the link: `instagram_venue` is the list the importer reads (ADR-048), and stays as it is. The update keeps a link
-- someone already set by hand.

UPDATE venue
SET instagram_url = 'https://www.instagram.com/' || account.handle || '/'
FROM (VALUES
    ('admiralspalast', 'admiralspalast.berlin'),
    ('archenhold-sternwarte', 'planetarium.berlin'),
    ('backsteinboot', 'backsteinboot'),
    ('berghain-panorama-bar', 'berghain_ostgut'),
    ('burgerhaus-neuenhagen', 'buergerhaus_neuenhagen'),
    ('capitol-konigs-wusterhausen', 'capitol_kulturkino_kw'),
    ('deutsche-oper-berlin', 'deutscheoperberlin'),
    ('domane-dahlem', 'domaene.dahlem'),
    ('fabrik-potsdam', 'fabrikpotsdam'),
    ('fez-berlin', 'fez.berlin'),
    ('freiland-potsdam', 'freiland_potsdam'),
    ('gutshof-britz', 'schlossbritz'),
    ('hans-otto-theater', 'hansottotheater'),
    ('helleum-ii', 'planetarium.berlin'),
    ('heynhofe', 'heynhoefe'),
    ('humboldt-forum', 'humboldtforum'),
    ('jonny-knuppel', 'jonnyknueppel'),
    ('kaiser-wilhelm-gedachtnis-kirche', 'gedaechtniskircheberlin'),
    ('kantine-am-berghain', 'berghain_ostgut'),
    ('klubhaus-ludwigsfelde', 'klubhausludwigsfelde'),
    ('komplex-berlin', 'komplex.berlin'),
    ('kulturgiesserei', 'kulturgiesserei'),
    ('kulturhaus-babelsberg', 'awokulturhausbabelsberg'),
    ('lindenpark-potsdam', 'lindenpark.potsdam'),
    ('markthalle-neun', 'markthalleneun'),
    ('neue-kammerspiele', 'neuekammerspiele'),
    ('philharmonie-berlin', 'berlinphil'),
    ('pirschheide', 'pirschheide'),
    ('planetarium-am-insulaner', 'planetarium.berlin'),
    ('scala-kulturpalast', 'scalakulturpalast'),
    ('slaughterhouse', 'slaughterhouse_berlin'),
    ('stadthalle-am-steintor', 'stadthalle_am_steintor'),
    ('t-werk', 't_werk_potsdam'),
    ('theater-an-der-parkaue', 'theateranderparkaue'),
    ('theaterschiff-potsdam', 'theaterschiffpotsdam'),
    ('uber-platz', 'uberplatzberlin'),
    ('waschhaus-potsdam', 'waschhauspotsdam'),
    ('wilhelm-foerster-sternwarte', 'planetarium.berlin'),
    ('zebrano-theater', 'zebranotheater'),
    ('zeiss-grossplanetarium', 'planetarium.berlin')
) AS account (slug, handle)
WHERE venue.slug = account.slug
  AND venue.instagram_url IS NULL;

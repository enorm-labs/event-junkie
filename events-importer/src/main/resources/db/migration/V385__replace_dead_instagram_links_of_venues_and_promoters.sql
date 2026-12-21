-- Instagram links whose account is gone (#7089). scripts/instagram-links.py asked Business Discovery for the account of
-- every venue and promoter link on 2026-12-21, and a person opened each one it could not read. A NULL is an account with
-- no successor known. Kantine am Berghain shared Berghain's old account and has none of its own.
--
-- Each update names the dead link, so a link someone set by hand since stays.

UPDATE venue
SET instagram_url = 'https://www.instagram.com/' || link.current || '/'
FROM (VALUES
    ('800a-bar-cabaret', '800aberlin', '800a_berlin'),
    ('berghain-panorama-bar', 'berghain_ostgut', 'berghain_panoramabar'),
    ('club-ost', 'club.ost', 'club_ost'),
    ('giri', 'giri.berlin', 'giri.berlino'),
    ('kallasch', 'kallaschundmoabiterbarprojekt', 'kallaschund_moabiterbarprojekt'),
    ('kantine-am-berghain', 'berghain_ostgut', NULL),
    ('torte', 'torte.bar.berlin', 'torte_bar_berlin')
) AS link (slug, dead, current)
WHERE venue.slug = link.slug
  AND venue.instagram_url = 'https://www.instagram.com/' || link.dead || '/';

UPDATE promoter
SET instagram_url = 'https://www.instagram.com/' || link.current || '/'
FROM (VALUES
    ('gotobeat', 'gotobeatmusic', NULL),
    ('headline-concerts', 'headlineconcertslive', 'headline_concerts'),
    ('iconic-pop-nights', 'iconicpopnights', NULL),
    ('jazzkeller-69', 'jazzkeller69', NULL),
    ('stand-in-front', 'standinfrontgmbh', NULL)
) AS link (slug, dead, current)
WHERE promoter.slug = link.slug
  AND promoter.instagram_url = 'https://www.instagram.com/' || link.dead || '/';

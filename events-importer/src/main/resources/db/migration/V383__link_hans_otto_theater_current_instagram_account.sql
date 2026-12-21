-- The Hans Otto Theater's Instagram link (V377) names an account that no longer exists, though the theatre's own site
-- still links it. The theatre posts its programme as `hans_otto_theater_potsdam` (read through Business Discovery on
-- 2026-12-21). The update names the dead link, so a link someone set by hand since stays.

UPDATE venue
SET instagram_url = 'https://www.instagram.com/hans_otto_theater_potsdam/'
WHERE slug = 'hans-otto-theater'
  AND instagram_url = 'https://www.instagram.com/hansottotheater/';

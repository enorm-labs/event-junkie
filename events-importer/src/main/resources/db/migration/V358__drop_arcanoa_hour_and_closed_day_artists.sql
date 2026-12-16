-- Arcanoa billed the hours of a night (`19-21h`, event 18649) and its closed day (`geschlossener Ruhetag`, event 18646) as
-- acts (#6677). The scraper now reads the hours as the start and end and skips the closed day. A forced import re-keys the
-- events, but the artist rows stay, so they go here. A row goes only where no other source bills it (V092).

SELECT drop_artist_billed_only_by('19-21h', 'arcanoa:');
SELECT drop_artist_billed_only_by('geschlossener-ruhetag', 'arcanoa:');

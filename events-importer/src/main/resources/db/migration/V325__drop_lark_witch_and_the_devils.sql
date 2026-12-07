-- LARK billed the title of its night `MAVKA, THE WITCH AND THE DEVILS` (post 7817, 2026-12-06) as the acts `Mavka` and
-- `The Witch And The Devils` (#6092). The second is half of the night's name, not an act. The scraper now reads the
-- `PROGRAM:` block of the description, but a past night is never imported again, so the stored row goes here.
-- The row goes only where no other source bills it (V092).

SELECT drop_artist_billed_only_by('the-witch-and-the-devils', 'lark:');

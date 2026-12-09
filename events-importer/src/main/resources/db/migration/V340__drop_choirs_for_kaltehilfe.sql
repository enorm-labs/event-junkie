-- SO36 billed the name of its benefit night `CHOIRS FOR KÄLTEHILFE` (event 11759, 2026-12-09) as the act `Choirs For
-- Kältehilfe` (#6216). The night's acts are the three choirs of its subtitle. The scraper now drops a `<choirs> for <cause>`
-- billing and reads the subtitle's acts, but a past night is never imported again, so the stored row goes here.
-- The row goes only where no other source bills it (V092).

SELECT drop_artist_billed_only_by('choirs-for-kaltehilfe', 'so36:');

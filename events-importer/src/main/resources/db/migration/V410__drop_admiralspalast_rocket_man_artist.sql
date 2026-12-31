-- Admiralspalast's `Rocket Man - Das Elton John Biopical`, filed as a concert, billed `Rocket Man` as an act on its three
-- nights in May 2027 (#7818). The row took the MusicBrainz match of an unrelated person, and the orphan sweep keeps a row
-- with an exact match. The match is on the row, so it goes with it. The scraper bills nobody for a biopical now.
-- The row goes only where no other source bills it (V092).

SELECT drop_artist_billed_only_by('rocket-man', 'admiralspalast:');

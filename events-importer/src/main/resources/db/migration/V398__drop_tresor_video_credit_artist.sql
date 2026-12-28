-- Tresor's `Live Video Performance by Pixelflowers`, stored as a DJ on its 28.–31.12 nights (#7540).
-- It credits the night's video, not an act. The nights are past by the deploy, and a re-import does not rewrite a past row.
-- The row goes only where no other source bills it (V092).

SELECT drop_artist_billed_only_by('live-video-performance-by-pixelflowers', 'tresor:');

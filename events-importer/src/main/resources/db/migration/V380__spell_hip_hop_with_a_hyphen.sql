-- V380 — the hip-hop tag is spelled "Hip-Hop", as Duden and Merriam-Webster spell it, not "Hip Hop".
--
-- An import inserts a tag only when its slug is new, so the stored name follows the normalizer only through this rename.
-- The slug stays `hip-hop`, so no URL or filter changes.

UPDATE genre_tag SET name = 'Hip-Hop', updated_at = now() WHERE slug = 'hip-hop' AND name = 'Hip Hop';

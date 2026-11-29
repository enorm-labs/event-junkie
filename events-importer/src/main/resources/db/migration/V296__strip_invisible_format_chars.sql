-- The name and title cleaners now drop invisible format characters: zero-width space, non-joiner and joiner, word
-- joiner, byte-order mark, soft hyphen. This strips them from the rows already stored, because an artist or a promoter
-- keeps the name it was minted with, and a past event is never imported again. Production held two artists and two
-- event titles on 2026-11-29. The slugs stay as they are: the slugger already drops these characters.

UPDATE artist
SET name = regexp_replace(name, '[\u200B-\u200D\u2060\uFEFF\u00AD]', '', 'g')
WHERE name ~ '[\u200B-\u200D\u2060\uFEFF\u00AD]';

UPDATE promoter
SET name = regexp_replace(name, '[\u200B-\u200D\u2060\uFEFF\u00AD]', '', 'g')
WHERE name ~ '[\u200B-\u200D\u2060\uFEFF\u00AD]';

UPDATE event
SET title    = regexp_replace(title, '[\u200B-\u200D\u2060\uFEFF\u00AD]', '', 'g'),
    subtitle = regexp_replace(subtitle, '[\u200B-\u200D\u2060\uFEFF\u00AD]', '', 'g')
WHERE title ~ '[\u200B-\u200D\u2060\uFEFF\u00AD]'
   OR subtitle ~ '[\u200B-\u200D\u2060\uFEFF\u00AD]';

-- V293 — Humboldthain Club moved its site to humbikult.com; the old host serves only an iframe of it (#5666).
--
-- The importer now links every event to the new host, but a past event is never re-imported. Each condition keeps a link someone set by hand.

UPDATE venue SET website_url = 'https://www.humbikult.com' WHERE slug = 'humboldthain-club' AND website_url = 'https://www.humboldthain.com';

UPDATE event SET source_url = 'https://www.humbikult.com/'
WHERE starts_with(source_id, 'humboldthain:') AND source_url = 'https://www.humboldthain.com/';

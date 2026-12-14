-- V352 — an MBID held by more than one artist row stays on the oldest row only (#6549).
--
-- V351 split the DJ Boris off the band Boris into three rows with no MBID. The lookup sweep then matched each new row
-- by name to the band's MBID, and the enrichment copied the band's picture, text and links onto it. The sweep now
-- refuses an MBID another row holds. This repairs the rows it already wrote: on staging the three Boris rows, on
-- production none, because the operator rejected them by hand on 2026-12-14.
--
-- Each newer row gets a rejection and the same clear as `DELETE /api/admin/artists/{id}/musicbrainz-id`
-- (`MusicBrainzRejectionStore.clearMatch`). The oldest row keeps its match.

CREATE TEMPORARY TABLE newer_holder ON COMMIT DROP AS
SELECT a.id, a.musicbrainz_id
FROM artist a
WHERE a.musicbrainz_id IS NOT NULL
  AND EXISTS (SELECT 1 FROM artist o WHERE o.musicbrainz_id = a.musicbrainz_id AND o.id < a.id);

INSERT INTO artist_musicbrainz_rejection (artist_id, musicbrainz_id)
SELECT id, musicbrainz_id
FROM newer_holder
ON CONFLICT DO NOTHING;

UPDATE artist
SET musicbrainz_id = NULL,
    musicbrainz_match = 'AMBIGUOUS',
    musicbrainz_checked_at = now(),
    musicbrainz_enriched_at = NULL,
    description = CASE WHEN description_attribution IS NULL THEN description END,
    description_language = CASE WHEN description_attribution IS NULL THEN description_language END,
    description_attribution = NULL,
    description_licence_id = NULL,
    description_source_url = NULL,
    description_alt = NULL,
    description_alt_language = NULL,
    description_alt_attribution = NULL,
    description_alt_licence_id = NULL,
    description_alt_source_url = NULL,
    description_alt_origin = NULL,
    description_alt_refused_hash = NULL,
    image_url = CASE WHEN image_source_url LIKE 'https://commons.wikimedia.org/%' THEN NULL ELSE image_url END,
    image_attribution = CASE WHEN image_source_url LIKE 'https://commons.wikimedia.org/%' THEN NULL ELSE image_attribution END,
    image_licence_id = CASE WHEN image_source_url LIKE 'https://commons.wikimedia.org/%' THEN NULL ELSE image_licence_id END,
    image_source_url = CASE WHEN image_source_url LIKE 'https://commons.wikimedia.org/%' THEN NULL ELSE image_source_url END,
    website_url = NULL,
    facebook_url = NULL,
    instagram_url = NULL,
    youtube_url = NULL,
    bandcamp_url = NULL,
    soundcloud_url = NULL,
    discogs_url = NULL,
    wikidata_url = NULL,
    resident_advisor_url = NULL,
    spotify_url = NULL,
    artist_type = NULL,
    founded = NULL,
    founded_in = NULL,
    country = NULL,
    comedian = NULL,
    wikidata_genres = NULL,
    wikidata_read_at = NULL,
    discogs_id = NULL,
    discogs_match = 'UNCHECKED',
    discogs_checked_at = NULL
WHERE id IN (SELECT id FROM newer_holder);

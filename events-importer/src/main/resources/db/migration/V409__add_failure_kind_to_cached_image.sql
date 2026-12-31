-- The closed set of causes beside the free text of `failure_reason`, for a metric tag and a worklist check (#7294).
-- Null on a row that has not failed. A blank derivative has a `failure_reason` and no `failed_at`, so it stays null too.
ALTER TABLE cached_image
    ADD COLUMN failure_kind TEXT
        CONSTRAINT ck_cached_image_failure_kind
            CHECK (failure_kind IN ('TOO_LARGE', 'HTTP_ERROR', 'THROTTLED', 'NOT_AN_IMAGE', 'ROBOTS', 'URL_REFUSED', 'FETCH_FAILED'));

UPDATE cached_image
SET failure_kind =
        CASE
            WHEN failure_reason = 'HTTP 429' THEN 'THROTTLED'
            WHEN failure_reason LIKE 'HTTP %' THEN 'HTTP_ERROR'
            WHEN failure_reason LIKE 'declared larger than %' OR failure_reason LIKE 'larger than %' THEN 'TOO_LARGE'
            WHEN failure_reason IN ('not an allowed image type', 'unreadable image header', 'empty body') THEN 'NOT_AN_IMAGE'
            WHEN failure_reason LIKE '%RobotsDisallowedException' THEN 'ROBOTS'
            WHEN failure_reason LIKE '%host does not resolve' THEN 'FETCH_FAILED'
            WHEN failure_reason LIKE 'redirect refused: %'
                OR failure_reason IN ('malformed URL', 'scheme is not http or https', 'no host', 'resolves to a blocked address')
                THEN 'URL_REFUSED'
            ELSE 'FETCH_FAILED'
        END
WHERE failed_at IS NOT NULL;

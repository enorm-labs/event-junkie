-- V371 — a series follow (#6935): a recurring night at one venue, the dates whose title has the same series key
-- (`SeriesDateSwap.seriesKey` in the BFF). Nothing stores a series, so the follow holds the venue in `venue_id` and the
-- key in `query`, and `name` keeps the title the visitor followed, for the Following page.
--
-- `entity_id` stays NULL: `follow_entity_key` is unique on (account_id, kind, entity_id), and two nights at one venue would
-- collide there. Every existing index and `ON CONFLICT` clause stays as it is, so the previous BFF reads and writes on
-- through the rollout. It lists follows by a join on `entity_id`, which a series follow does not have.

-- Each CHECK is widened: the line after the drop adds it back with every old case kept, in the same transaction.
-- squawk-ignore ban-drop-constraint
ALTER TABLE accounts.follow DROP CONSTRAINT follow_kind_check;
ALTER TABLE accounts.follow ADD CONSTRAINT follow_kind_check
    CHECK (kind IN ('artist', 'venue', 'promoter', 'festival', 'search', 'watch', 'series'));

ALTER TABLE accounts.follow ADD COLUMN venue_id BIGINT;

-- squawk-ignore ban-drop-constraint
ALTER TABLE accounts.follow DROP CONSTRAINT follow_target;
ALTER TABLE accounts.follow ADD CONSTRAINT follow_target CHECK (
    (kind = 'search' AND query IS NOT NULL AND entity_id IS NULL AND mbid IS NULL AND venue_id IS NULL)
        OR (kind = 'watch' AND mbid IS NOT NULL AND entity_id IS NULL AND query IS NULL AND venue_id IS NULL)
        OR (kind = 'series' AND venue_id IS NOT NULL AND query IS NOT NULL AND entity_id IS NULL AND mbid IS NULL)
        OR (kind NOT IN ('search', 'watch', 'series') AND entity_id IS NOT NULL AND query IS NULL AND mbid IS NULL
            AND venue_id IS NULL));

ALTER TABLE accounts.follow ADD CONSTRAINT follow_series_name
    CHECK (kind <> 'series' OR (name IS NOT NULL AND length(name) BETWEEN 1 AND 200));

CREATE UNIQUE INDEX follow_series_key ON accounts.follow (account_id, venue_id, query) WHERE kind = 'series';
-- The new-date match and the orphan sweep read series follows by venue.
CREATE INDEX follow_series_venue_idx ON accounts.follow (venue_id) WHERE kind = 'series';

-- A new date of a followed night names the night: `about_id` is its venue.
-- squawk-ignore ban-drop-constraint
ALTER TABLE accounts.notification DROP CONSTRAINT notification_about_kind_check;
ALTER TABLE accounts.notification ADD CONSTRAINT notification_about_kind_check
    CHECK (about_kind IN ('artist', 'venue', 'promoter', 'rsvp', 'report', 'series'));

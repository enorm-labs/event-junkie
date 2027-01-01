-- V414 — the links an operator removed from an artist row (#5564).
--
-- The import and the lookups fill an empty link column, so a link removed at an act's request would come back
-- with the next run. Every automatic fill skips a kind listed here. Setting a link by hand deletes its row.
-- `kind` is a link column of `artist` without `_url`.

CREATE TABLE artist_link_refusal (
    artist_id BIGINT NOT NULL REFERENCES artist (id) ON DELETE CASCADE,
    kind TEXT NOT NULL
        CONSTRAINT artist_link_refusal_kind
            CHECK (kind IN ('website', 'facebook', 'instagram', 'youtube', 'bandcamp', 'soundcloud', 'discogs', 'wikidata',
                            'resident_advisor', 'spotify', 'deezer')),
    refused_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (artist_id, kind)
);

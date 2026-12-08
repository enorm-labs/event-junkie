-- V335 — the `counters` schema: aggregate counts with no visitor in them (#482).
--
-- One integer per thing counted. No row holds an IP, a user agent, a session, an account or a search term,
-- so two counts can never be told apart by who caused them. The BFF adds to them and deletes the daily rows
-- after 90 days (LEGAL.md §7). The monthly shop totals have no event in them and stay, for #480.
--
-- No foreign key into `events`, as for RSVPs (V202): `bff` may only read there, and an importer delete must
-- not fail on a count. A count whose event is gone ages out with the rest.
--
-- Qualified names: Flyway's `search_path` is `events` (ADR-004). V193 created the `bff` role.

CREATE SCHEMA counters;

-- `shop_host` is the host of the link clicked, for a click, and '' otherwise: a NULL would defeat the key.
CREATE TABLE counters.event_daily
(
    event_id  BIGINT NOT NULL,
    day       DATE   NOT NULL,
    kind      TEXT   NOT NULL CHECK (kind IN ('VIEW', 'TICKET_CLICK', 'SOURCE_CLICK')),
    shop_host TEXT   NOT NULL DEFAULT '',
    n         BIGINT NOT NULL CHECK (n > 0),
    PRIMARY KEY (event_id, day, kind, shop_host)
);

CREATE INDEX event_daily_day_idx ON counters.event_daily (day);

CREATE TABLE counters.daily
(
    day  DATE   NOT NULL,
    kind TEXT   NOT NULL CHECK (kind IN ('SEARCH_NO_RESULT')),
    n    BIGINT NOT NULL CHECK (n > 0),
    PRIMARY KEY (day, kind)
);

-- The first day of the month, in Berlin.
CREATE TABLE counters.shop_monthly
(
    month     DATE   NOT NULL CHECK (extract(DAY FROM month) = 1),
    shop_host TEXT   NOT NULL,
    n         BIGINT NOT NULL CHECK (n > 0),
    PRIMARY KEY (month, shop_host)
);

GRANT USAGE ON SCHEMA counters TO bff;
GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA counters TO bff;
GRANT DELETE ON counters.event_daily, counters.daily TO bff;

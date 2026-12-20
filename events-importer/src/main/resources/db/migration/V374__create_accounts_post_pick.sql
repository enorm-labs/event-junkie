-- V374 — the events the operator picks for the Instagram posts, on the event page.
--
-- `account.can_pick_posts` is the allowlist, false for every account. Only the importer's admin API sets it; the BFF
-- reads it. The picks are one shared list with no account in it, so a row is not personal data. They are private:
-- "Our pick" on the site is `events.event.featured_until`, and nothing here changes a public page.
--
-- No foreign key into `events`, as for RSVPs (V202): the BFF's daily cleanup deletes a pick whose event is gone.
-- Qualified names: Flyway's `search_path` is `events` (ADR-004). `bff` gets its privileges from V193's default
-- privileges on `accounts`.

ALTER TABLE accounts.account ADD COLUMN can_pick_posts BOOLEAN NOT NULL DEFAULT false;

CREATE TABLE accounts.post_pick
(
    event_id  BIGINT      NOT NULL PRIMARY KEY,
    picked_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

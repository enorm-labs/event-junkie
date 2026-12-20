-- V379 — "Our pick" from the event page (#7025), for an account the operator allowed.
--
-- `account.can_pick_featured` is the allowlist, false for every account. Only the importer's admin API sets it. It is
-- apart from `can_pick_posts` (V374), because an Instagram pick is private and this one changes a public page.
--
-- The BFF may update `featured_until` and no other column of `events.event`. V193 gave it only SELECT there.
-- Qualified names: Flyway's `search_path` is `events` (ADR-004).

ALTER TABLE accounts.account ADD COLUMN can_pick_featured BOOLEAN NOT NULL DEFAULT false;

GRANT UPDATE (featured_until) ON events.event TO bff;

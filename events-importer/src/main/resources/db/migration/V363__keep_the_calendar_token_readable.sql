-- V363 — keep the private calendar link's secret readable, so "My calendar" can show it on every visit (#6771).
--
-- V361 kept only the hash, so a visitor who left the page could not get the address back, and a new link broke every
-- subscription. The feed still finds the row by `token_hash`. A row from before this keeps a NULL `token`: its secret
-- was never stored and cannot be shown, so its holder makes a new link to see one.
--
-- Qualified names: Flyway's `search_path` is `events` (ADR-004).

ALTER TABLE accounts.calendar_token
    ADD COLUMN token TEXT;

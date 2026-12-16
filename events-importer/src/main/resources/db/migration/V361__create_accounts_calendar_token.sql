-- V361 — the secret behind an account's private calendar feed of its RSVPs (#4023).
--
-- One row per account: a new link replaces the hash, so the old URL stops working at once. Only the
-- hash is stored, as for sessions (ADR-053). The account's deletion removes the row by the cascade.
--
-- Qualified names: Flyway's `search_path` is `events` (ADR-004). `bff` gets its privileges from V193's
-- default privileges on `accounts`.

CREATE TABLE accounts.calendar_token
(
    account_id UUID PRIMARY KEY REFERENCES accounts.account (id) ON DELETE CASCADE,
    token_hash TEXT        NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

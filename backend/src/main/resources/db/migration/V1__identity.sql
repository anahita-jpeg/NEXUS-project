-- V1: identity module (users and refresh tokens).
--
-- Flyway applies migrations in version order exactly once and records each one in
-- flyway_schema_history. A migration that has been applied is NEVER edited; changes go into a new
-- V<n>__*.sql file. That is what makes every environment's schema reproducible.

CREATE TABLE users (
    id            uuid         PRIMARY KEY,
    email         varchar(320) NOT NULL,
    password_hash varchar(100) NOT NULL,          -- BCrypt hash, never the password itself
    display_name  varchar(100) NOT NULL,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    updated_at    timestamptz  NOT NULL DEFAULT now()
);
-- Case-insensitive uniqueness: "Ana@x.com" and "ana@x.com" are the same account.
-- The application also lower-cases emails, and this index is the final guarantee under concurrency.
CREATE UNIQUE INDEX ux_users_email_lower ON users (lower(email));

CREATE TABLE refresh_tokens (
    id          uuid        PRIMARY KEY,
    user_id     uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    -- SHA-256 of the random token. A database leak therefore does not leak usable tokens.
    token_hash  char(64)    NOT NULL UNIQUE,
    expires_at  timestamptz NOT NULL,
    revoked_at  timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_refresh_tokens_user ON refresh_tokens (user_id);

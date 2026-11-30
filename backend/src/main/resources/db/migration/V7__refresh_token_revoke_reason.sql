-- V7: record WHY a refresh token was revoked.
--
-- Found by the browser end-to-end test: a page reload that aborts an in-flight refresh means the browser never
-- stores the rotated cookie, so the next request presents the just-rotated token and reuse detection logged the user
-- out. With the reason recorded, a token ROTATED within a short grace period can be told apart from real reuse
-- (an old stolen token, or one revoked by LOGOUT), which must still revoke the whole session.
ALTER TABLE refresh_tokens ADD COLUMN revoked_reason varchar(16)
    CHECK (revoked_reason IN ('ROTATED', 'LOGOUT', 'REVOKED_ALL'));

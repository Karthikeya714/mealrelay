-- Phase 9.5: e-mail verification, password reset and two-factor sign-in.
--
-- users:
--   email_verified_at   when the person proved they own the address (null = not verified, cannot sign in). Accounts that
--                       existed before this migration are treated as verified, because they could sign in before.
--   security_stamp      raised whenever the password is reset; every signed-in session remembers the value it started
--                       with and is signed out when it no longer matches.
--   mfa_*               authenticator-app (TOTP) sign-in. The secret is stored ENCRYPTED by the application (never in
--                       clear); mfa_last_step stops a code being used twice; the counters limit guessing.
ALTER TABLE users
    ADD COLUMN email_verified_at    TIMESTAMPTZ,
    ADD COLUMN security_stamp       BIGINT      NOT NULL DEFAULT 0,
    ADD COLUMN mfa_enabled          BOOLEAN     NOT NULL DEFAULT FALSE,
    ADD COLUMN mfa_secret           VARCHAR(255),
    ADD COLUMN mfa_last_step        BIGINT,
    ADD COLUMN mfa_failed_attempts  INTEGER     NOT NULL DEFAULT 0,
    ADD COLUMN mfa_locked_until     TIMESTAMPTZ;

UPDATE users SET email_verified_at = created_at;

ALTER TABLE users
    ADD CONSTRAINT ck_users_mfa_has_secret CHECK (NOT mfa_enabled OR mfa_secret IS NOT NULL),
    ADD CONSTRAINT ck_users_mfa_attempts CHECK (mfa_failed_attempts >= 0);

-- One-time links sent by e-mail. Only the SHA-256 hash of a token is stored, so the database alone cannot be used to
-- verify an address or reset a password.
CREATE TABLE email_tokens (
    id          BIGSERIAL   PRIMARY KEY,
    user_id     BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    purpose     VARCHAR(30) NOT NULL,
    token_hash  CHAR(64)    NOT NULL,
    expires_at  TIMESTAMPTZ NOT NULL,
    used_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_email_tokens_purpose CHECK (purpose IN ('VERIFY_EMAIL', 'RESET_PASSWORD')),
    CONSTRAINT uq_email_tokens_hash UNIQUE (token_hash)
);
CREATE INDEX idx_email_tokens_user_purpose ON email_tokens (user_id, purpose, created_at DESC);

-- One-time recovery codes for a lost authenticator. Stored as hashes; each works once.
CREATE TABLE mfa_recovery_codes (
    id          BIGSERIAL   PRIMARY KEY,
    user_id     BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    code_hash   CHAR(64)    NOT NULL,
    used_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_mfa_recovery_codes UNIQUE (user_id, code_hash)
);
CREATE INDEX idx_mfa_recovery_codes_user ON mfa_recovery_codes (user_id);

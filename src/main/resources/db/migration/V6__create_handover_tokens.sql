-- Phase 6: who closed a pickup, and one-time handover codes (the content of the delivery QR code).

ALTER TABLE pickup_assignments
    ADD COLUMN closed_by_user_id BIGINT REFERENCES users (id);

-- A handover token proves that the person holding the food is at the recipient's door. Only the SHA-256 hash of
-- the token is stored, so a copy of the database cannot be used to confirm a delivery. A token is single-use
-- (used_at), can be replaced by a newer one (revoked_at) and is short-lived (expires_at).
CREATE TABLE handover_tokens (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    assignment_id      BIGINT       NOT NULL REFERENCES pickup_assignments (id),
    token_hash         VARCHAR(64)  NOT NULL,
    created_by_user_id BIGINT       NOT NULL REFERENCES users (id),
    expires_at         TIMESTAMPTZ  NOT NULL,
    used_at            TIMESTAMPTZ,
    used_by_user_id    BIGINT REFERENCES users (id),
    revoked_at         TIMESTAMPTZ,
    version            BIGINT       NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_handover_tokens_hash UNIQUE (token_hash),
    CONSTRAINT ck_handover_tokens_hash_length CHECK (char_length(token_hash) = 64),
    CONSTRAINT ck_handover_tokens_used_or_revoked CHECK (used_at IS NULL OR revoked_at IS NULL),
    CONSTRAINT ck_handover_tokens_used_by CHECK ((used_at IS NULL) = (used_by_user_id IS NULL))
);

-- At most one usable token per assignment: creating a new code revokes the previous one first.
CREATE UNIQUE INDEX uq_handover_tokens_one_live
    ON handover_tokens (assignment_id) WHERE used_at IS NULL AND revoked_at IS NULL;
CREATE INDEX idx_handover_tokens_assignment ON handover_tokens (assignment_id);

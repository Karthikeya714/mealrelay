CREATE TABLE notifications (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    recipient_user_id BIGINT       NOT NULL REFERENCES users (id),
    donation_id       BIGINT REFERENCES food_donations (id),
    type              VARCHAR(40)  NOT NULL,
    title             VARCHAR(150) NOT NULL,
    message           VARCHAR(500) NOT NULL,
    status            VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    delivery_attempts INTEGER      NOT NULL DEFAULT 0,
    last_attempt_at   TIMESTAMPTZ,
    read_at           TIMESTAMPTZ,
    version           BIGINT       NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_notifications_status CHECK (status IN ('PENDING', 'DELIVERED', 'FAILED')),
    CONSTRAINT ck_notifications_type CHECK (type IN
        ('DONATION_RESERVED', 'DONATION_CANCELLED', 'PICKUP_ASSIGNED', 'DONATION_PICKED_UP',
         'DONATION_DELIVERED', 'DEADLINE_REMINDER', 'DONATION_EXPIRED')),
    CONSTRAINT ck_notifications_attempts_non_negative CHECK (delivery_attempts >= 0)
);

-- "My unread notifications" and "pending items to deliver" are the expected hot queries.
CREATE INDEX idx_notifications_recipient_read ON notifications (recipient_user_id, read_at);
CREATE INDEX idx_notifications_status ON notifications (status);
CREATE INDEX idx_notifications_donation ON notifications (donation_id);

CREATE TABLE audit_logs (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_user_id BIGINT REFERENCES users (id),   -- NULL = system action (e.g. scheduled expiry)
    action        VARCHAR(100)  NOT NULL,
    entity_type   VARCHAR(50)   NOT NULL,
    entity_id     BIGINT        NOT NULL,
    details       VARCHAR(2000),                  -- must not contain passwords or personal data
    occurred_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ck_audit_logs_action_not_blank CHECK (length(btrim(action)) > 0),
    CONSTRAINT ck_audit_logs_entity_type_not_blank CHECK (length(btrim(entity_type)) > 0)
);

CREATE INDEX idx_audit_logs_entity ON audit_logs (entity_type, entity_id);
CREATE INDEX idx_audit_logs_actor ON audit_logs (actor_user_id);
CREATE INDEX idx_audit_logs_occurred_at ON audit_logs (occurred_at);

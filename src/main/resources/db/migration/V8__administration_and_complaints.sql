-- Phase 8: account suspension, the reason behind an organization decision, complaints, and indexes for reports.

-- Who suspended an account, when and why. enabled = false already stops the sign-in; these record the decision.
ALTER TABLE users
    ADD COLUMN suspended_at         TIMESTAMPTZ,
    ADD COLUMN suspension_reason    VARCHAR(500),
    ADD COLUMN suspended_by_user_id BIGINT REFERENCES users (id);

-- The reason for the latest rejection or suspension of an organization (shown to its users).
ALTER TABLE organizations
    ADD COLUMN status_reason VARCHAR(500);

-- A complaint is raised by a person who took part in a donation and is reviewed by an administrator.
CREATE TABLE complaints (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    reporter_user_id    BIGINT        NOT NULL REFERENCES users (id),
    donation_id         BIGINT        NOT NULL REFERENCES food_donations (id),
    category            VARCHAR(30)   NOT NULL,
    description         VARCHAR(1000) NOT NULL,
    status              VARCHAR(20)   NOT NULL DEFAULT 'OPEN',
    reviewed_by_user_id BIGINT REFERENCES users (id),
    reviewed_at         TIMESTAMPTZ,
    resolution_note     VARCHAR(1000),
    version             BIGINT        NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ck_complaints_status CHECK (status IN ('OPEN', 'IN_REVIEW', 'RESOLVED', 'DISMISSED')),
    CONSTRAINT ck_complaints_category CHECK (category IN
        ('FOOD_SAFETY', 'NO_SHOW', 'WRONG_QUANTITY', 'BEHAVIOUR', 'OTHER')),
    CONSTRAINT ck_complaints_description_not_blank CHECK (length(btrim(description)) > 0),
    -- a closed complaint records who decided, when and why
    CONSTRAINT ck_complaints_closed_has_review
        CHECK (status NOT IN ('RESOLVED', 'DISMISSED')
               OR (reviewed_by_user_id IS NOT NULL AND reviewed_at IS NOT NULL
                   AND resolution_note IS NOT NULL AND length(btrim(resolution_note)) > 0))
);

CREATE INDEX idx_complaints_status_created ON complaints (status, created_at);
CREATE INDEX idx_complaints_reporter ON complaints (reporter_user_id);
CREATE INDEX idx_complaints_donation ON complaints (donation_id);
-- one open complaint per person, donation and category: a double click cannot file it twice
CREATE UNIQUE INDEX uq_complaints_one_open
    ON complaints (reporter_user_id, donation_id, category) WHERE status IN ('OPEN', 'IN_REVIEW');

-- new event types for notifications
ALTER TABLE notifications DROP CONSTRAINT ck_notifications_type;
ALTER TABLE notifications ADD CONSTRAINT ck_notifications_type CHECK (type IN
    ('DONATION_RESERVED', 'DONATION_CANCELLED', 'PICKUP_ASSIGNED', 'DONATION_PICKED_UP',
     'DONATION_DELIVERED', 'DEADLINE_REMINDER', 'DONATION_EXPIRED',
     'RESERVATION_RELEASED', 'PICKUP_CANCELLED', 'PICKUP_FAILED',
     'ORGANIZATION_STATUS_CHANGED', 'COMPLAINT_FILED', 'COMPLAINT_UPDATED'));

-- report queries filter confirmed deliveries by time, and donations by creation time
CREATE INDEX idx_delivery_confirmations_confirmed_at ON delivery_confirmations (confirmed_at) WHERE status = 'CONFIRMED';
CREATE INDEX idx_food_donations_created_at ON food_donations (created_at);
CREATE INDEX idx_pickup_assignments_status_closed ON pickup_assignments (status, closed_at);

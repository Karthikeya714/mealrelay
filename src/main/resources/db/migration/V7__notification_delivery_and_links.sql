-- Phase 7: retry scheduling, once-only reminders, links to the relevant page, and the event types added in this phase.

ALTER TABLE notifications
    -- when a failed (transient) delivery may be tried again; NULL means "due now"
    ADD COLUMN next_attempt_at TIMESTAMPTZ,
    -- makes a notification once-only: reminders are created with a key such as "reminder:12:34", so running the
    -- reminder job twice (or on two servers) cannot create the same reminder twice
    ADD COLUMN dedupe_key VARCHAR(120),
    -- the page in this application that the notification points to, always a path on this site
    ADD COLUMN link_path VARCHAR(200);

ALTER TABLE notifications DROP CONSTRAINT ck_notifications_type;
ALTER TABLE notifications ADD CONSTRAINT ck_notifications_type CHECK (type IN
    ('DONATION_RESERVED', 'DONATION_CANCELLED', 'PICKUP_ASSIGNED', 'DONATION_PICKED_UP',
     'DONATION_DELIVERED', 'DEADLINE_REMINDER', 'DONATION_EXPIRED',
     'RESERVATION_RELEASED', 'PICKUP_CANCELLED', 'PICKUP_FAILED'));

-- A link may only point inside this site: it starts with one "/" and is never a "//host" address.
ALTER TABLE notifications ADD CONSTRAINT ck_notifications_link_path
    CHECK (link_path IS NULL OR (link_path LIKE '/%' AND link_path NOT LIKE '//%'));

CREATE UNIQUE INDEX uq_notifications_dedupe_key ON notifications (dedupe_key) WHERE dedupe_key IS NOT NULL;

-- The dispatcher's hot query: pending notifications that are due.
CREATE INDEX idx_notifications_pending_due ON notifications (next_attempt_at, id) WHERE status = 'PENDING';

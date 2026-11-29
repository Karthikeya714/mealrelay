CREATE TABLE food_donations (
    id                    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    donor_user_id         BIGINT         NOT NULL REFERENCES users (id),
    donor_organization_id BIGINT REFERENCES organizations (id),
    title                 VARCHAR(150)   NOT NULL,
    description           VARCHAR(1000),
    food_category         VARCHAR(30)    NOT NULL,
    quantity              NUMERIC(12, 3) NOT NULL,
    unit                  VARCHAR(20)    NOT NULL,
    prepared_at           TIMESTAMPTZ    NOT NULL,
    storage_requirement   VARCHAR(20)    NOT NULL,
    handling_notes        VARCHAR(1000),
    allergen_info         VARCHAR(500),
    pickup_address_line   VARCHAR(200)   NOT NULL,
    pickup_city           VARCHAR(100)   NOT NULL,
    pickup_postal_code    VARCHAR(20),
    pickup_latitude       NUMERIC(9, 6),
    pickup_longitude      NUMERIC(9, 6),
    pickup_deadline       TIMESTAMPTZ    NOT NULL,
    status                VARCHAR(20)    NOT NULL DEFAULT 'DRAFT',
    rejection_reason      VARCHAR(500),
    version               BIGINT         NOT NULL DEFAULT 0,
    created_at            TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT ck_food_donations_status CHECK (status IN
        ('DRAFT', 'AVAILABLE', 'RESERVED', 'PICKED_UP', 'COMPLETED', 'EXPIRED', 'CANCELLED', 'REJECTED')),
    CONSTRAINT ck_food_donations_category CHECK (food_category IN
        ('COOKED_MEALS', 'BAKERY', 'FRUIT_AND_VEGETABLES', 'DAIRY', 'PACKAGED', 'BEVERAGES', 'OTHER')),
    CONSTRAINT ck_food_donations_unit CHECK (unit IN ('KILOGRAM', 'LITRE', 'PORTION', 'ITEM')),
    CONSTRAINT ck_food_donations_storage CHECK (storage_requirement IN
        ('AMBIENT', 'REFRIGERATED', 'FROZEN', 'HOT_HELD')),
    CONSTRAINT ck_food_donations_quantity_positive CHECK (quantity > 0),
    CONSTRAINT ck_food_donations_title_not_blank CHECK (length(btrim(title)) > 0),
    -- Food must be picked up after it was prepared.
    CONSTRAINT ck_food_donations_deadline_after_prepared CHECK (pickup_deadline > prepared_at),
    CONSTRAINT ck_food_donations_latitude
        CHECK (pickup_latitude IS NULL OR pickup_latitude BETWEEN -90 AND 90),
    CONSTRAINT ck_food_donations_longitude
        CHECK (pickup_longitude IS NULL OR pickup_longitude BETWEEN -180 AND 180),
    CONSTRAINT ck_food_donations_coordinates_together
        CHECK ((pickup_latitude IS NULL) = (pickup_longitude IS NULL)),
    -- A rejected listing must say why.
    CONSTRAINT ck_food_donations_rejected_has_reason
        CHECK (status <> 'REJECTED' OR (rejection_reason IS NOT NULL AND length(btrim(rejection_reason)) > 0))
);

-- Discovery and expiry queries filter on status and order/compare by deadline.
CREATE INDEX idx_food_donations_status_deadline ON food_donations (status, pickup_deadline);
CREATE INDEX idx_food_donations_donor_status ON food_donations (donor_user_id, status);
CREATE INDEX idx_food_donations_category_status ON food_donations (food_category, status);
CREATE INDEX idx_food_donations_donor_org ON food_donations (donor_organization_id);

CREATE TABLE donation_reservations (
    id                        BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    donation_id               BIGINT       NOT NULL REFERENCES food_donations (id),
    recipient_organization_id BIGINT       NOT NULL REFERENCES organizations (id),
    reserved_by_user_id       BIGINT       NOT NULL REFERENCES users (id),
    status                    VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    reserved_at               TIMESTAMPTZ  NOT NULL DEFAULT now(),
    closed_at                 TIMESTAMPTZ,
    closed_by_user_id         BIGINT REFERENCES users (id),
    close_reason              VARCHAR(500),
    version                   BIGINT       NOT NULL DEFAULT 0,
    created_at                TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at                TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_donation_reservations_status
        CHECK (status IN ('ACTIVE', 'CANCELLED', 'EXPIRED', 'FULFILLED')),
    -- Only an ACTIVE reservation may be open; every other state records when it closed.
    CONSTRAINT ck_donation_reservations_closed_consistency
        CHECK ((status = 'ACTIVE') = (closed_at IS NULL))
);

-- Core safety rule: a donation can have at most ONE active reservation, enforced by the
-- database itself. Closed reservations stay as history.
CREATE UNIQUE INDEX uq_donation_reservations_one_active
    ON donation_reservations (donation_id) WHERE status = 'ACTIVE';
CREATE INDEX idx_donation_reservations_donation ON donation_reservations (donation_id);
CREATE INDEX idx_donation_reservations_recipient_status
    ON donation_reservations (recipient_organization_id, status);
CREATE INDEX idx_donation_reservations_reserved_by ON donation_reservations (reserved_by_user_id);

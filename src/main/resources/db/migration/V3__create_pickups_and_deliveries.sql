CREATE TABLE pickup_assignments (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    reservation_id    BIGINT       NOT NULL REFERENCES donation_reservations (id),
    transport_mode    VARCHAR(20)  NOT NULL DEFAULT 'VOLUNTEER',
    volunteer_user_id BIGINT REFERENCES users (id),
    status            VARCHAR(20)  NOT NULL DEFAULT 'ASSIGNED',
    assigned_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    picked_up_at      TIMESTAMPTZ,
    delivered_at      TIMESTAMPTZ,
    closed_at         TIMESTAMPTZ,
    closed_reason     VARCHAR(500),
    version           BIGINT       NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_pickup_assignments_status
        CHECK (status IN ('ASSIGNED', 'PICKED_UP', 'DELIVERED', 'FAILED', 'CANCELLED')),
    CONSTRAINT ck_pickup_assignments_transport_mode
        CHECK (transport_mode IN ('VOLUNTEER', 'RECIPIENT_TRANSPORT', 'DONOR_DELIVERY')),
    -- A volunteer-mode pickup must name the volunteer.
    CONSTRAINT ck_pickup_assignments_volunteer_required
        CHECK (transport_mode <> 'VOLUNTEER' OR volunteer_user_id IS NOT NULL),
    CONSTRAINT ck_pickup_assignments_picked_up_timestamp
        CHECK (status NOT IN ('PICKED_UP', 'DELIVERED') OR picked_up_at IS NOT NULL),
    CONSTRAINT ck_pickup_assignments_delivered_timestamp
        CHECK (status <> 'DELIVERED' OR delivered_at IS NOT NULL),
    CONSTRAINT ck_pickup_assignments_closed_timestamp
        CHECK (status NOT IN ('FAILED', 'CANCELLED') OR closed_at IS NOT NULL)
);

-- At most one in-progress assignment per reservation. FAILED/CANCELLED rows remain as history,
-- so a failed pickup can later be reassigned.
CREATE UNIQUE INDEX uq_pickup_assignments_one_open
    ON pickup_assignments (reservation_id) WHERE status IN ('ASSIGNED', 'PICKED_UP');
CREATE INDEX idx_pickup_assignments_reservation ON pickup_assignments (reservation_id);
CREATE INDEX idx_pickup_assignments_volunteer_status ON pickup_assignments (volunteer_user_id, status);

CREATE TABLE delivery_confirmations (
    id                    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    assignment_id         BIGINT      NOT NULL REFERENCES pickup_assignments (id),
    status                VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    delivered_quantity    NUMERIC(12, 3),
    confirmed_by_user_id  BIGINT REFERENCES users (id),
    confirmed_at          TIMESTAMPTZ,
    notes                 VARCHAR(500),
    version               BIGINT      NOT NULL DEFAULT 0,
    created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_delivery_confirmations_status
        CHECK (status IN ('PENDING', 'CONFIRMED', 'REJECTED', 'DISPUTED')),
    CONSTRAINT ck_delivery_confirmations_quantity_positive
        CHECK (delivered_quantity IS NULL OR delivered_quantity > 0),
    -- Impact figures come from CONFIRMED rows, so a confirmation must be complete.
    CONSTRAINT ck_delivery_confirmations_confirmed_complete
        CHECK (status <> 'CONFIRMED'
               OR (delivered_quantity IS NOT NULL
                   AND confirmed_by_user_id IS NOT NULL
                   AND confirmed_at IS NOT NULL))
);

-- One delivery record per assignment prevents counting a handover twice.
CREATE UNIQUE INDEX uq_delivery_confirmations_assignment ON delivery_confirmations (assignment_id);
CREATE INDEX idx_delivery_confirmations_status ON delivery_confirmations (status);

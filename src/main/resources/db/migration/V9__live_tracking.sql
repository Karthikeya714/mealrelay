-- Phase 8.5: live location of a volunteer who is carrying food.
-- Only the LATEST position of an assignment is kept (one row per assignment, replaced on every update): there is no
-- movement history. The row is deleted when the delivery is confirmed, fails or is cancelled, and the application
-- also removes any leftover row after a short retention time.
CREATE TABLE volunteer_locations (
    assignment_id   BIGINT       PRIMARY KEY REFERENCES pickup_assignments (id) ON DELETE CASCADE,
    latitude        NUMERIC(9,6) NOT NULL,
    longitude       NUMERIC(9,6) NOT NULL,
    accuracy_meters INTEGER,
    updated_at      TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_volunteer_locations_latitude CHECK (latitude BETWEEN -90 AND 90),
    CONSTRAINT ck_volunteer_locations_longitude CHECK (longitude BETWEEN -180 AND 180),
    CONSTRAINT ck_volunteer_locations_accuracy CHECK (accuracy_meters IS NULL OR accuracy_meters BETWEEN 0 AND 100000)
);

CREATE INDEX idx_volunteer_locations_updated_at ON volunteer_locations (updated_at);

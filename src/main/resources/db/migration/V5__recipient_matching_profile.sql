-- Phase 4: what a recipient organization can handle, used to explain and rank donation matches.
-- All new columns are optional or default to "no special capability", so existing rows stay valid.

ALTER TABLE organizations
    ADD COLUMN max_travel_km     INTEGER,
    ADD COLUMN has_refrigeration BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN has_freezer       BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT ck_organizations_max_travel_km
        CHECK (max_travel_km IS NULL OR max_travel_km BETWEEN 1 AND 500);

-- Food categories a recipient prefers. No rows means "no preference".
CREATE TABLE organization_preferred_categories (
    organization_id BIGINT      NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    food_category   VARCHAR(30) NOT NULL,
    PRIMARY KEY (organization_id, food_category),
    CONSTRAINT ck_org_preferred_categories_value
        CHECK (food_category IN ('COOKED_MEALS', 'BAKERY', 'FRUIT_AND_VEGETABLES', 'DAIRY',
                                 'PACKAGED', 'BEVERAGES', 'OTHER'))
);

-- Identity and organization profile. Enum-like columns are VARCHAR + CHECK so the
-- database rejects invalid values even if application code is bypassed.
-- All timestamps are TIMESTAMPTZ (stored as UTC instants).

CREATE TABLE organizations (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name                VARCHAR(150)  NOT NULL,
    organization_type   VARCHAR(20)   NOT NULL,
    verification_status VARCHAR(20)   NOT NULL DEFAULT 'PENDING',
    verified_at         TIMESTAMPTZ,
    verified_by_user_id BIGINT,
    address_line        VARCHAR(200)  NOT NULL,
    city                VARCHAR(100)  NOT NULL,
    postal_code         VARCHAR(20),
    latitude            NUMERIC(9, 6),
    longitude           NUMERIC(9, 6),
    contact_phone       VARCHAR(30),
    version             BIGINT        NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ck_organizations_type
        CHECK (organization_type IN ('DONOR', 'RECIPIENT')),
    CONSTRAINT ck_organizations_verification_status
        CHECK (verification_status IN ('PENDING', 'VERIFIED', 'REJECTED', 'SUSPENDED')),
    CONSTRAINT ck_organizations_name_not_blank CHECK (length(btrim(name)) > 0),
    CONSTRAINT ck_organizations_latitude CHECK (latitude IS NULL OR latitude BETWEEN -90 AND 90),
    CONSTRAINT ck_organizations_longitude CHECK (longitude IS NULL OR longitude BETWEEN -180 AND 180),
    CONSTRAINT ck_organizations_coordinates_together
        CHECK ((latitude IS NULL) = (longitude IS NULL)),
    -- A VERIFIED organization must record when it was verified.
    CONSTRAINT ck_organizations_verified_has_timestamp
        CHECK (verification_status <> 'VERIFIED' OR verified_at IS NOT NULL)
);

CREATE INDEX idx_organizations_type_status ON organizations (organization_type, verification_status);

CREATE TABLE users (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email           VARCHAR(254)  NOT NULL,
    password_hash   VARCHAR(100)  NOT NULL,
    display_name    VARCHAR(100)  NOT NULL,
    role            VARCHAR(20)   NOT NULL,
    organization_id BIGINT REFERENCES organizations (id),
    enabled         BOOLEAN       NOT NULL DEFAULT TRUE,
    version         BIGINT        NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ck_users_role CHECK (role IN ('DONOR', 'RECIPIENT', 'VOLUNTEER', 'ADMIN')),
    CONSTRAINT ck_users_email_lowercase CHECK (email = lower(email)),
    CONSTRAINT ck_users_display_name_not_blank CHECK (length(btrim(display_name)) > 0),
    -- Recipients act on behalf of an organization, so it is mandatory for them.
    CONSTRAINT ck_users_recipient_has_organization
        CHECK (role <> 'RECIPIENT' OR organization_id IS NOT NULL)
);

CREATE UNIQUE INDEX uq_users_email ON users (email);
CREATE INDEX idx_users_organization ON users (organization_id);
CREATE INDEX idx_users_role ON users (role);

ALTER TABLE organizations
    ADD CONSTRAINT fk_organizations_verified_by
        FOREIGN KEY (verified_by_user_id) REFERENCES users (id);

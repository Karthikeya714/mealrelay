# MealRelay domain model (Phase 1)

The schema is created only by the Flyway migrations in `src/main/resources/db/migration`
(`V1`-`V4`). Hibernate runs with `ddl-auto: validate`: it checks at startup that the entities match
the schema and never creates or changes tables.

## Entity relationship diagram

```mermaid
erDiagram
    ORGANIZATIONS ||--o{ USERS : "has members (organization_id)"
    USERS ||--o{ ORGANIZATIONS : "verified_by_user_id"
    USERS ||--o{ FOOD_DONATIONS : "donor_user_id"
    ORGANIZATIONS ||--o{ FOOD_DONATIONS : "donor_organization_id (optional)"
    FOOD_DONATIONS ||--o{ DONATION_RESERVATIONS : "donation_id"
    ORGANIZATIONS ||--o{ DONATION_RESERVATIONS : "recipient_organization_id"
    USERS ||--o{ DONATION_RESERVATIONS : "reserved_by_user_id / closed_by_user_id"
    DONATION_RESERVATIONS ||--o{ PICKUP_ASSIGNMENTS : "reservation_id"
    USERS ||--o{ PICKUP_ASSIGNMENTS : "volunteer_user_id (optional)"
    PICKUP_ASSIGNMENTS ||--o| DELIVERY_CONFIRMATIONS : "assignment_id (unique)"
    USERS ||--o{ DELIVERY_CONFIRMATIONS : "confirmed_by_user_id"
    USERS ||--o{ NOTIFICATIONS : "recipient_user_id"
    FOOD_DONATIONS ||--o{ NOTIFICATIONS : "donation_id (optional)"
    USERS ||--o{ AUDIT_LOGS : "actor_user_id (null = system)"
```

## Design decisions

- **Login identity vs organization profile.** `users` holds only sign-in data (email, password hash,
  display name, role). `organizations` holds the organization profile and its verification status.
  A user belongs to at most one organization; a RECIPIENT must belong to one (database check).
- **One role per user:** `DONOR`, `RECIPIENT`, `VOLUNTEER`, `ADMIN`.
- **Reservations and assignments are history tables.** Cancelled, expired or failed rows stay; a new
  row is added for a new attempt. Partial unique indexes allow only one *open* row at a time.
- **Delivery confirmation holds the actual delivered quantity.** Phase 8 impact figures must come from
  `CONFIRMED` rows, not from the listed quantity.
- **Exact quantities:** `NUMERIC(12,3)` / `BigDecimal`. Coordinates: `NUMERIC(9,6)`.
- **Timestamps:** every timestamp is `TIMESTAMPTZ`, mapped to `java.time.Instant`, with the Hibernate
  JDBC time zone set to UTC. `created_at`/`updated_at` are set by Hibernate.
- **Optimistic locking:** every table except `audit_logs` has a `version` column (`@Version`) so two
  conflicting edits of one row cannot silently overwrite each other.
- **Enums** are stored as readable strings (`EnumType.STRING`) and guarded by `CHECK` constraints.
- **Identifiers** are `BIGINT` identity columns. Authorization must never rely on an ID being hard to
  guess; ownership checks arrive with the workflows (Phase 2 onward).
- **Personal data minimisation.** Stored: email, display name, password hash, organization address and an
  organization contact phone, and pickup addresses of listings. Not stored: personal phone numbers,
  date of birth, government IDs, photos. Audit log `details` must not contain passwords or personal data.

## Enums

| Enum | Values |
| --- | --- |
| `Role` | DONOR, RECIPIENT, VOLUNTEER, ADMIN |
| `OrganizationType` | DONOR, RECIPIENT |
| `VerificationStatus` | PENDING, VERIFIED, REJECTED, SUSPENDED |
| `DonationStatus` | DRAFT, AVAILABLE, RESERVED, PICKED_UP, COMPLETED, EXPIRED, CANCELLED, REJECTED |
| `FoodCategory` | COOKED_MEALS, BAKERY, FRUIT_AND_VEGETABLES, DAIRY, PACKAGED, BEVERAGES, OTHER |
| `QuantityUnit` | KILOGRAM, LITRE, PORTION, ITEM |
| `StorageRequirement` | AMBIENT, REFRIGERATED, FROZEN, HOT_HELD |
| `ReservationStatus` | ACTIVE, CANCELLED, EXPIRED, FULFILLED |
| `TransportMode` | VOLUNTEER, RECIPIENT_TRANSPORT, DONOR_DELIVERY |
| `AssignmentStatus` | ASSIGNED, PICKED_UP, DELIVERED, FAILED, CANCELLED |
| `DeliveryStatus` | PENDING, CONFIRMED, REJECTED, DISPUTED |
| `NotificationType` | DONATION_RESERVED, DONATION_CANCELLED, PICKUP_ASSIGNED, DONATION_PICKED_UP, DONATION_DELIVERED, DEADLINE_REMINDER, DONATION_EXPIRED |
| `NotificationStatus` | PENDING, DELIVERED, FAILED |

`REJECTED` is added to the donation states so an unsuitable listing can be rejected with a reason.
These enums define the *allowed values*. The rules for moving between them are implemented in the
service layer in the phases that need them (3, 5, 6, 7).

## Tables, constraints and indexes

PK = identity primary key. All foreign keys are `NOT NULL` unless noted.

### `organizations`
| Constraint / index | Purpose |
| --- | --- |
| `ck_organizations_type`, `ck_organizations_verification_status` | allowed enum values |
| `ck_organizations_name_not_blank` | name is not empty |
| `ck_organizations_latitude/longitude`, `ck_organizations_coordinates_together` | valid range; both or neither |
| `ck_organizations_verified_has_timestamp` | `VERIFIED` requires `verified_at` |
| FK `verified_by_user_id` -> users (nullable) | who verified it |
| `idx_organizations_type_status` | admin verification queue, recipient lists |

### `users`
| Constraint / index | Purpose |
| --- | --- |
| `uq_users_email` (unique) + `ck_users_email_lowercase` | case-insensitive unique email (stored lowercase) |
| `ck_users_role` | allowed roles |
| `ck_users_display_name_not_blank` | name is not empty |
| `ck_users_recipient_has_organization` | RECIPIENT must have an organization |
| FK `organization_id` -> organizations (nullable) | membership |
| `idx_users_organization`, `idx_users_role` | membership and role lookups |

### `food_donations`
| Constraint / index | Purpose |
| --- | --- |
| `ck_food_donations_status/category/unit/storage` | allowed enum values |
| `ck_food_donations_quantity_positive` | quantity > 0 |
| `ck_food_donations_deadline_after_prepared` | pickup deadline after preparation time |
| `ck_food_donations_title_not_blank` | title is not empty |
| `ck_food_donations_latitude/longitude`, `..._coordinates_together` | valid pickup coordinates |
| `ck_food_donations_rejected_has_reason` | `REJECTED` requires a reason |
| FK `donor_user_id` -> users; `donor_organization_id` -> organizations (nullable) | ownership |
| `idx_food_donations_status_deadline` | discovery and expiry scans |
| `idx_food_donations_donor_status` | donor dashboard |
| `idx_food_donations_category_status` | category filters |
| `idx_food_donations_donor_org` | FK lookup |

### `donation_reservations`
| Constraint / index | Purpose |
| --- | --- |
| `ck_donation_reservations_status` | allowed values |
| `ck_donation_reservations_closed_consistency` | `closed_at` set exactly when the status is not `ACTIVE` |
| `uq_donation_reservations_one_active` (partial unique, `WHERE status = 'ACTIVE'`) | **at most one active reservation per donation** (the Phase 5 concurrency guarantee rests on this) |
| FKs: `donation_id`, `recipient_organization_id`, `reserved_by_user_id`, `closed_by_user_id` (nullable) | who, what, for whom |
| `idx_donation_reservations_donation`, `..._recipient_status`, `..._reserved_by` | history and recipient views |

### `pickup_assignments`
| Constraint / index | Purpose |
| --- | --- |
| `ck_pickup_assignments_status`, `..._transport_mode` | allowed values |
| `ck_pickup_assignments_volunteer_required` | `VOLUNTEER` mode requires a volunteer |
| `ck_pickup_assignments_picked_up_timestamp` / `..._delivered_timestamp` / `..._closed_timestamp` | status and its timestamp agree |
| `uq_pickup_assignments_one_open` (partial unique, `status IN ('ASSIGNED','PICKED_UP')`) | one in-progress assignment per reservation; failed ones can be reassigned |
| FK `reservation_id`; `volunteer_user_id` (nullable) | links |
| FK `closed_by_user_id` (nullable, added in V6) | who cancelled or failed it |
| `idx_pickup_assignments_reservation`, `..._volunteer_status` | task lists |

### `handover_tokens` (added in V6)
| Constraint / index | Purpose |
| --- | --- |
| `uq_handover_tokens_hash` (unique), `ck_handover_tokens_hash_length` (64) | only the SHA-256 hash of the token is stored |
| `uq_handover_tokens_one_live` (partial unique, `used_at IS NULL AND revoked_at IS NULL`) | one usable token per assignment |
| `ck_handover_tokens_used_or_revoked`, `ck_handover_tokens_used_by` | a token is used or revoked, never both; a used token names who used it |
| FK `assignment_id`, `created_by_user_id`, `used_by_user_id` | links |

### `delivery_confirmations`
| Constraint / index | Purpose |
| --- | --- |
| `ck_delivery_confirmations_status` | allowed values |
| `ck_delivery_confirmations_quantity_positive` | delivered quantity > 0 when present |
| `ck_delivery_confirmations_confirmed_complete` | `CONFIRMED` requires quantity, confirmer and time |
| `uq_delivery_confirmations_assignment` (unique) | one confirmation per assignment: no double counting |
| FK `assignment_id`; `confirmed_by_user_id` (nullable) | links |
| `idx_delivery_confirmations_status` | impact queries |

### `notifications`
| Constraint / index | Purpose |
| --- | --- |
| `ck_notifications_status`, `ck_notifications_type` | allowed values |
| `ck_notifications_attempts_non_negative` | attempts >= 0 |
| FK `recipient_user_id`; `donation_id` (nullable) | links |
| `idx_notifications_recipient_read` | unread notifications per user |
| `idx_notifications_status`, `idx_notifications_donation` | delivery processing, FK lookup |
| `next_attempt_at`, `uq_notifications_dedupe_key` (partial unique), `idx_notifications_pending_due` (added in V7) | retry scheduling; once-only reminders; the dispatcher's due-notifications query |
| `link_path`, `ck_notifications_link_path` (added in V7) | the page a notification points to: always a path on this site |
| `ck_notifications_type` (replaced in V7) | adds `RESERVATION_RELEASED`, `PICKUP_CANCELLED`, `PICKUP_FAILED` |

### `audit_logs`
| Constraint / index | Purpose |
| --- | --- |
| `ck_audit_logs_action_not_blank`, `..._entity_type_not_blank` | meaningful entries |
| FK `actor_user_id` (nullable; null = system) | who acted |
| `idx_audit_logs_entity`, `..._actor`, `..._occurred_at` | history by entity, actor, time |

The application maps `AuditLog` as `@Immutable` (never updated by Hibernate). The database does not
yet block `UPDATE`/`DELETE` on this table; that hardening is left to Phase 9.

## What is intentionally not in this phase

This describes the original schema (`V1` to `V4`). Later phases added `V5` (recipient matching profile, Phase 4) and
`V6` (handover tokens and `closed_by_user_id`, Phase 6) as new migrations.
Never edit an applied migration; add a new one.

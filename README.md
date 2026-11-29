# MealRelay

MealRelay is a food-surplus rescue platform. It helps food donors coordinate with verified recipient
organizations and volunteers so suitable surplus food is collected and distributed safely before its
pickup deadline.

> **Status: Phase 3 (donation management).** Users can register, sign in and sign out; administrators
> verify recipient organizations; donors create, edit, publish and cancel surplus-food listings.
> Recipients cannot see or reserve donations yet (Phases 4 and 5). See [Roadmap](#roadmap).

**Food safety:** the platform must not assume that all surplus food is safe to redistribute. Donors
will provide accurate handling details and unsuitable donations must be rejectable. Local food-safety
regulations apply and are the responsibility of the participants.

The full phase-by-phase plan is in [MealRelay_Phase_Wise_Development_Plan.md](MealRelay_Phase_Wise_Development_Plan.md).

## Scope

The core workflow (built over later phases):

1. A donor publishes a surplus-food listing (quantity, preparation time, storage needs, pickup location, deadline).
2. MealRelay finds eligible recipient organizations and ranks suitable donations.
3. A verified recipient reserves a donation.
4. A volunteer accepts the pickup.
5. Collection and delivery are confirmed and recorded.
6. The platform tracks outcomes, failed pickups and verified impact.

Not yet built (see roadmap): authentication, donation workflows, matching, reservations, notifications, analytics, Docker, CI.

## Tech stack

| Area | Choice |
| --- | --- |
| Language / build | Java 21 (bytecode level), Maven (via the included wrapper) |
| Framework | Spring Boot 3.5.16 (Spring MVC, Spring Data JPA, Bean Validation) |
| Views | Thymeleaf, Bootstrap 5.3.8 (loaded from jsDelivr CDN with SRI hashes) |
| Database | PostgreSQL, schema managed by Flyway migrations |
| Tests | JUnit 5, Spring Boot Test, MockMvc, `@DataJpaTest` against real PostgreSQL |

Dependencies are added only when their phase begins (Spring Security in Phase 2, Testcontainers in Phase 5, and so on).

## Architecture overview

MealRelay is a **modular monolith**: one deployable Spring Boot application, server-rendered pages,
one PostgreSQL database. Package root: `com.mealrelay`.

| Package | Responsibility |
| --- | --- |
| `controller` | HTTP only: map requests, bind and validate input, choose a view. No business rules. |
| `service` | Business logic, authorization/ownership checks and transaction boundaries. |
| `repository` | Spring Data JPA repositories, one per entity. |
| `entity` | JPA entities and enums. |
| `dto` | Request/response objects, so entities are never bound directly to forms (prevents mass assignment). |
| `exception` | Domain exceptions and their mapping to error pages/responses. |
| `security` | Spring Security configuration (Phase 2). |
| `config` | Spring configuration classes. |

Packages that are still empty contain only a `package-info.java` describing their purpose.

Design rules: constructor injection, DTOs plus server-side validation, Flyway for schema changes
(Hibernate `ddl-auto` is `none`), configuration and secrets taken from the environment.

```
Browser --> Controller --> Service --> Repository --> PostgreSQL
              (view/DTO)   (rules, tx)   (JPA)
```

## Domain model

Full documentation with the ER diagram, every constraint and every index is in
[docs/domain-model.md](docs/domain-model.md). Summary:

- **User** - login identity with one role: DONOR, RECIPIENT, VOLUNTEER or ADMIN. Belongs to at most one organization (mandatory for recipients).
- **Organization** - donor or recipient profile with a verification status (recipients must be admin-verified before reserving).
- **FoodDonation** - quantity and unit, food category, preparation time, pickup location, storage requirement, safe pickup deadline, listing status. Owned by a donor.
- **DonationReservation** - a recipient organization's claim on one donation. The database allows only one ACTIVE reservation per donation.
- **PickupAssignment** - who collects a reserved donation. Failed or cancelled assignments are kept and can be reassigned.
- **DeliveryConfirmation** - what was actually delivered (exact quantity); one per assignment.
- **Notification** - in-app messages with delivery status and attempt count.
- **AuditLog** - append-only record of who did what and when.

```
Organization 1--* User            User 1--* FoodDonation      FoodDonation 1--* DonationReservation
DonationReservation 1--* PickupAssignment      PickupAssignment 1--0..1 DeliveryConfirmation
User 1--* Notification            User 0..1--* AuditLog
```

## Getting started

### Prerequisites

- JDK 21 or newer (the build targets Java 21). Check `JAVA_HOME`: if it points to an older JDK (for example 17) the build fails with `release version 21 not supported`.
- PostgreSQL reachable from your machine, with an empty database (default name `mealrelay`). Flyway creates all tables on first start.
- For the tests: a second, disposable PostgreSQL database (default name `mealrelay_test`).
- No separate Maven install is needed; use `mvnw` / `mvnw.cmd`.

### Configuration

Secrets are never committed. Copy the example file and edit it:

```
copy .env.example .env      # Windows
cp .env.example .env        # macOS / Linux
```

`.env` (git-ignored) is read automatically when the app starts from the project root. You can also set
the same names as normal environment variables. `DB_USERNAME`, `DB_PASSWORD`, `TEST_DB_USERNAME` and
`TEST_DB_PASSWORD` have no defaults on purpose; the matching profile will not start without them.

### Run

```
./mvnw spring-boot:run          # macOS / Linux / Git Bash
mvnw.cmd spring-boot:run        # Windows cmd / PowerShell
```

Then open http://localhost:8080/ (landing page) and http://localhost:8080/health (returns `{"status":"UP","application":"mealrelay"}`).

The `/health` endpoint is a liveness check only; it does not test the database connection.

### First administrator (development only)

ADMIN accounts can never be created through the public registration page. To get one locally, put
`DEV_ADMIN_EMAIL` and `DEV_ADMIN_PASSWORD` (your own choice, at least 8 characters) in `.env` or the
environment. On startup the `dev` profile creates that admin if the email is unused. The runner exists
only under the `dev` profile; nothing is hardcoded, and the password is never logged. A production
admin procedure is a Phase 10 task.

### Accounts, roles and security

- **Roles:** DONOR, RECIPIENT, VOLUNTEER (self-registration) and ADMIN (bootstrap only). Each signed-in user lands on `/donor/home`, `/recipient/home`, `/volunteer/home` or `/admin/home`; `/dashboard` redirects by role. The navigation shows only links for the user's role.
- **Passwords:** BCrypt hashes only. 8 to 72 bytes (BCrypt ignores anything past 72 bytes, so longer passwords are refused). Passwords are never logged or sent back to the browser.
- **Authorization in two layers:** URL rules in `SecurityConfig`, plus `@PreAuthorize` on the admin service methods, which also re-check in the database that the acting user is an enabled ADMIN.
- **CSRF:** enabled for every form, including login and logout. Logout is POST only. Sessions are migrated on login (fixation protection); the cookie is `HttpOnly` and `SameSite=Lax`, with a 30-minute timeout.
- **Cookie `Secure` flag:** on by default (`SESSION_COOKIE_SECURE=true`). The `dev` profile turns it off because plain `http://localhost` cannot send secure cookies. Set it to true behind HTTPS.
- **Headers:** a Content-Security-Policy limits scripts and styles to this site and the Bootstrap CDN.
- **Organization verification:** a new recipient organization is PENDING. An admin verifies or rejects it at `/admin/organizations`; each decision is written to the audit log. `RecipientEligibilityService.requireVerifiedRecipient(userId)` is the backend rule for "only verified recipients may accept donations"; Phase 5 reservations must call it. Verification applies to recipient organizations only; donor organizations stay PENDING and that has no effect.
- **Registration rules** live in `RegistrationService`: ADMIN is refused even if posted, only whitelisted form fields are bound, and the email is trimmed and lowercased.

### Donations (donor workflow)

Donors manage listings under `/donor/**`: a dashboard with a count per status (`/donor/home`), a list
with filters, sorting and paging (`/donor/donations`), and create, edit, publish and cancel pages. A new
listing is saved as a DRAFT; publishing (DRAFT to AVAILABLE) requires handling notes and allergen
information. Only the owner (or an admin, at service level) can change a listing, and edits are refused
once it is reserved or handed over. The full rules, state table and validation list are in
[docs/donation-lifecycle.md](docs/donation-lifecycle.md).

Set `APP_TIME_ZONE` (for example `Asia/Kolkata`) to the zone in which your donors type and read times.
It defaults to UTC. Times are always stored in UTC.

### Database migrations

Flyway runs automatically at startup and applies `src/main/resources/db/migration/V*.sql` in order.
Hibernate runs with `ddl-auto: validate`, so the app refuses to start if entities and schema disagree.
Never edit a migration that has been applied; add a new `V<n>__description.sql` instead.

### Profiles

| Profile | Use | Database |
| --- | --- | --- |
| `dev` (default) | Local development | PostgreSQL from `DB_*` settings; template caching off; non-secure session cookie; optional dev admin bootstrap |
| `test` | Automated tests | PostgreSQL from `TEST_DB_*` settings (a separate, disposable database) |

### Build and test

```
./mvnw verify
```

The persistence tests (`@DataJpaTest`) run against real PostgreSQL, not an in-memory database, so
constraints, partial unique indexes and column types behave as in production. Set
`TEST_DB_USERNAME` and `TEST_DB_PASSWORD` (and `TEST_DB_URL` if needed) before running `verify`, or
put them in `.env`. Flyway creates the schema in the test database on the first run; the tests roll
back their data. Testcontainers (no manual database needed) is planned for Phase 5.

## Roadmap

0 setup (done) - 1 domain model (done) - 2 authentication and verification (done) - 3 donation management (this) -
4 matching - 5 reservations and concurrency - 6 pickup and delivery - 7 notifications and expiry -
8 analytics and admin - 9 hardening - 10 release. Details and acceptance criteria are in the plan file.

## Known limitations (Phase 3)

- Listings are not expired automatically. An open listing past its deadline shows a "deadline passed" badge until scheduled expiry (Phase 7).
- Admins can modify any donation in the service layer, but there is no admin page for donations yet (Phase 8).
- One time zone for the whole installation (`APP_TIME_ZONE`); no per-user time zones.
- No maximum "hours after preparation" rule: the platform does not judge food safety. Local regulations apply to donors.
- Two simultaneous edits of one listing are caught by an optimistic lock and show a message; that path is not covered by an automated test.
- Cancelling a donation does not yet notify anyone (Phase 7).

- No brute-force protection on login (no rate limiting or lockout); planned for the hardening phase.
- Registering with an email that already exists reveals that the email is registered (a common usability trade-off; login errors are generic).
- No email verification and no password reset yet.
- Suspending accounts and organizations, and a rejection reason, are Phase 8. Organization `verified_at`/`verified_by` record the latest admin decision for both outcomes.
- The `Secure` cookie flag over HTTPS and the optimistic-lock conflict message for two admins deciding at once were not exercised in a test.
- Donation workflows do not exist yet; status transition rules are added with them (Phases 3, 5, 6, 7).
- Tests need a PostgreSQL database that you provide; they do not start one themselves.
- Flyway logs a warning when the PostgreSQL server is newer than the Flyway version supports (seen with PostgreSQL 18.3); migrations still apply.
- `audit_logs` is append-only by convention in the application, not yet enforced by the database.
- Bootstrap is loaded from a CDN, so the landing page styling needs internet access.
- Docker, CI and deployment are not set up.

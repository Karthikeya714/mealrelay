# MealRelay

MealRelay is a food-surplus rescue platform. It helps food donors coordinate with verified recipient
organizations and volunteers so suitable surplus food is collected and distributed safely before its
pickup deadline.

> **Status: Phase 9.5 (account security: e-mail verification, password reset, two-factor sign-in, QR token out of the URL; see [docs/account-security.md](docs/account-security.md)) on top of Phase 9 (testing, security and hardening review; see [docs/security-and-testing.md](docs/security-and-testing.md)), on top of Phase 8.5 (live delivery tracking) on top of Phase 8 (impact analytics and administration).** Recipients can follow a volunteer who chooses to share their location, with a road or rough arrival estimate; see [docs/tracking.md](docs/tracking.md).
>
> Phase 8 (impact analytics and administration): Administrators get a dashboard of confirmed deliveries (per unit, no estimates), organization and account suspension, complaint review and an audit log; see [docs/analytics.md](docs/analytics.md). Earlier: Phase 7 (notifications and automatic expiry). Users can register, sign in and sign out;
> administrators verify recipient organizations; donors create, edit, publish and cancel surplus-food
> listings; verified recipients see ranked, explained recommendations and can reserve a donation, which
> no other organization can then claim; volunteers accept pickups and deliver the food, and the receiving
> organization confirms the handover with a one-time QR code. Everyone gets in-app notifications and
> deadline reminders, and overdue donations expire automatically. See [Roadmap](#roadmap).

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

Not yet built (see roadmap): analytics, admin tools, Docker, CI.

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

### Finding donations (recipient workflow)

Verified recipients get a home page with their best matches, a filterable list at `/recipient/donations`
(category, quantity, deadline, distance, sort, paging), a detail page and a matching profile at
`/recipient/profile` (location, travel limit, refrigeration and freezer, preferred categories). Every
recommendation shows a 0 to 100 score and the reasons behind it. The score is a fixed, documented rule
(not artificial intelligence), matching never reserves food, and unverified recipients see nothing.
Exclusions, scoring, filters and settings are documented in [docs/matching.md](docs/matching.md).

### Reservations: transaction and concurrency strategy

A verified recipient reserves a donation from its detail page; the exact pickup address is then shown on
the reservation page. Reserving is one database transaction that never trusts the browser's view of the
donation:

1. The organization's row is locked, so its own reservations run one at a time (its limit of active
   reservations, default 5, stays exact).
2. Status, deadline, suitability and the donation's version are re-read from the database.
3. The donation is claimed with **one atomic conditional UPDATE**
   (`... SET status='RESERVED' WHERE id=? AND status='AVAILABLE' AND pickup_deadline > now AND version=?`).
   PostgreSQL locks the row for the update, so a concurrent claim waits, re-checks the condition on the
   committed row and updates **zero rows**; exactly one claim can succeed. Zero rows becomes a clear
   "already reserved" message.
4. The reservation row and the audit entry are written in the same transaction. A partial unique index
   (`one ACTIVE reservation per donation`) is a last line of defence in the database itself.

Releasing locks the reservation row (`SELECT ... FOR UPDATE`) so two releases cannot both succeed.
Nothing relies on Java `synchronized` blocks or disabled buttons; the double-submit script only saves a
click, and a repeated request is answered safely by the server (the same organization asking again gets
its existing reservation). Release rules, history, audit and limits are in
[docs/reservations.md](docs/reservations.md). The concurrency tests use real threads and real commits
against PostgreSQL: ten organizations racing for one donation produce exactly one winner, and removing
the claim and the index made the test fail.

### Pickup, delivery and the QR handover

A reserved donation shows up on the volunteers' **pickup board** (cities only). A volunteer accepts it and
then sees both addresses; the recipient can instead choose to collect the food itself. The carrier marks the
food picked up, and the receiving organization confirms the delivery and the quantity it really received.

- **One winner:** accepting locks the reservation row, and a partial unique index allows one open assignment per
  reservation, so two volunteers cannot hold the same pickup. Ten volunteers racing produced exactly one winner,
  and removing the lock and the index made the same test report ten.
- **Controlled lifecycle:** `ASSIGNED, PICKED_UP, DELIVERED, FAILED, CANCELLED`, with every move checked by
  `AssignmentTransitions` and every actor and time recorded. Cancelling is possible only before pickup; failed or
  cancelled pickups return to the board and can be reassigned.
- **QR handover:** the volunteer makes a code, the recipient scans it with a phone and confirms. The QR holds only a
  link with a 256-bit random token; only its hash is stored; it is single-use and expires after 30 minutes; the
  image is drawn on the server so the token is never sent to a third party.

Full rules, privacy table and settings: [docs/pickups.md](docs/pickups.md).

### Notifications, reminders and automatic expiry

Every signed-in role has a notification center (the bell in the navigation bar, `/notifications`). Reserving,
releasing and each pickup step notify the other parties, in the same database transaction as the event. A background
job (every minute by default) does three things, each safe to repeat and safe across restarts because its state is in
the database:

- **Expires** donations past their pickup deadline: AVAILABLE ones, and RESERVED ones nobody collected (their reservation
  closes and a volunteer who has not collected is released). Food that was **picked up or delivered is never touched**,
  however late. The decisive step is one conditional `UPDATE`, each donation is its own transaction, and expiry is
  audited with the system as actor.
- **Reminds** the recipient organization and the assigned volunteer when reserved food is within an hour of its deadline.
  Each reminder is once-only (a unique key plus `ON CONFLICT DO NOTHING`).
- **Delivers** notifications through channels, recording the status and attempts. Transient failures retry with a wait that
  doubles (30 s up to 1 h) and give up after 5 attempts; permanent ones fail at once. Delivery uses row locks that skip
  rows another worker holds, so nothing is delivered twice. Email can be added behind the `NotificationChannel`
  interface; **no email sender is included**.

Time-based rules are tested with a movable clock. Full rules, who is told what and the settings:
[docs/notifications.md](docs/notifications.md).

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
back their data, except the concurrency tests (`ReservationConcurrencyTests`, `PickupConcurrencyTests`), which
must really commit and delete everything they create afterwards. Testcontainers is not used: it needs a container engine,
which was not available on the development machine, so the plan's "equivalent setup" (a real, disposable
PostgreSQL) is used instead.

## Roadmap

0 setup (done) - 1 domain model (done) - 2 authentication and verification (done) - 3 donation management (done) -
4 matching (done) - 5 reservations and concurrency (done) - 6 pickup and delivery (done) -
7 notifications and expiry (done) - 8 analytics and admin (done) - 9 hardening (this) - 10 release.
Details and acceptance criteria are in the plan file.

## Known limitations (Phase 7)

- In-app notifications only. There is no email, SMS or push sender (the `NotificationChannel` interface for one exists), so none is claimed to work.
- Volunteers are not notified when a new pickup appears on the board; they use the board.
- Notifications are never deleted automatically (no retention rule), and there is no admin page for notifications or failed deliveries (Phase 8).
- One reminder per person per reservation, at the first run inside the one-hour window; there is no second, closer reminder.
- Food on the road never expires and has no transit-time limit: nothing warns or fails automatically when a delivery takes very long.
- Expiry and reminders are as punctual as the scheduler interval (default one minute). Several servers may run the jobs together safely, but this was tested with threads on one machine, not with two real servers.
- The Phase 7 pages were checked with automated tests and one real HTTP run with the real scheduler, not in a browser by a person.

### Carried over from Phase 6

- No GPS tracking and no maps (excluded by the plan for this phase): volunteers get addresses, not routes.
- Only volunteer pickups and recipient self-collection are offered; donor delivery exists in the database only.
- A recipient cannot reject or dispute a delivery in the app; it can confirm a smaller quantity. A failed delivery (after pickup) ends the donation as EXPIRED.
- Any enabled volunteer account can take pickups (at most 3 at once, `mealrelay.pickups.max-active-per-volunteer`); there is no vetting, vehicle or availability profile.
- The QR code can be read by the in-app scanner (`/recipient/scan`, which needs https or `localhost` for the camera), by a phone's camera app, or by pasting the link. For phones set `mealrelay.pickups.public-base-url` (`MEALRELAY_PICKUPS_PUBLIC_BASE_URL`) to an address the phone can reach; see [docs/pickups.md](docs/pickups.md). The scanner was not tried with a physical camera.
- There are no admin pages for pickups or reservations; admins can cancel or fail a pickup in the service layer only (Phase 8).
- The Phase 6 pages were checked with automated tests and one real HTTP run, not in a browser by a person, and the QR code was decoded by software, not scanned with a phone.
- The concurrency tests use a real PostgreSQL but not Testcontainers (no container engine here); they pass, and they fail when the protections are removed.

### Carried over from Phase 5

- An uncollected reservation past its deadline is expired by the scheduled job; before the job runs it can still be released, which also expires the donation.
- Releasing a reservation cancels a pickup that has not collected the food yet, and is refused once the food is picked up.
- At most 5 active reservations per organization (`mealrelay.reservations.max-active-per-organization`); there is no per-donation quantity split, so a donation is claimed whole.

### Carried over from Phase 4

- Donors can press "Use my current location" on the donation form (browser permission, https or `localhost` only) to give an exact position instead of relying on the address lookup; recipients' positions still come from their address (see `docs/matching.md`). The location button was tested with a fake location API in automated tests, not with a real device.
- Distances are straight-line estimates, not driving distances. They come from the typed address, which is looked up on OpenStreetMap Nominatim when it is saved (see "Address lookup" in `docs/matching.md`). If an address cannot be found the record is still saved and the distance factor is neutral. If only the city is found, the point is the middle of the city. The lookup needs internet access and sends the address to the Nominatim server.
- Matching examines at most 500 open donations per request (earliest deadlines first); see [docs/matching.md](docs/matching.md).
- Recommendations show the city only; the exact pickup address appears on the reservation page after reserving.
- The matching rule is not personalised and does not learn from history.

### Carried over from Phase 3

- An open listing past its deadline shows a "deadline passed" badge until the scheduled job expires it (at most about a minute by default).
- Admins can modify any donation in the service layer, but there is no admin page for donations yet (Phase 8).
- One time zone for the whole installation (`APP_TIME_ZONE`); no per-user time zones.
- No maximum "hours after preparation" rule: the platform does not judge food safety. Local regulations apply to donors.
- Two simultaneous edits of one listing are caught by an optimistic lock and show a message; that path is not covered by an automated test.
- Cancelling an unreserved donation notifies nobody (nobody holds a stake in it).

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

## Known limitations (Phase 8)

- Only confirmed deliveries count as delivered impact; quantities are per unit and never converted to meals.
- Email notifications still do not exist (in-app only).
- The new pages and the charts were checked with automated tests and one HTTP run, not looked at in a browser by a person.
- Complaints cannot be attached to organizations or accounts directly, only to a donation the reporter took part in.
- Suspended accounts keep their history; there is no account deletion.

## Known limitations (Phase 8.5)

- Live tracking works only while the volunteer keeps the page open with the screen on (a web page cannot track in the background), only while the food is on the way, and only if the volunteer presses Start sharing.
- The arrival time is an estimate without traffic. If the public OSRM demo server cannot be reached, a rough straight-line estimate is shown and labelled as rough.
- Map tiles come from OpenStreetMap's public servers (light use only); the volunteer's and organization's coordinates go to the OSRM server for routing.
- Not tried with a moving phone or looked at in a browser by a person; tests use fake positions and a stub routing server.

## Known limitations (Phase 9)

Full details, the test report and the findings are in [docs/security-and-testing.md](docs/security-and-testing.md).

- There is no sign-in attempt limit or rate limiting for passwords (the two-factor step does limit wrong codes). Password reset, e-mail verification and two-factor sign-in exist since Phase 9.5, see below.
- The one-time handover token is no longer part of a URL (Phase 9.5). Never enable `org.hibernate` or Spring web/security debug logging in production (it prints password hashes and URLs).
- Two advisories on `spring-webmvc` 6.2.19 are fixed only in Spring Framework 7; they concern features this application does not use. Re-check when upgrading Spring Boot.
- Not tested: Testcontainers (no container engine here), a browser end-to-end run, load, a penetration test, real phones, real e-mail.
- Coverage is 96.6 % of instructions (JaCoCo report in `target/site/jacoco` after `./mvnw verify`).

## Known limitations (Phase 9.5)

Details in [docs/account-security.md](docs/account-security.md).

- E-mail is sent through an SMTP server you configure; it was **not** tried against a real mail server here. In development the messages (with their links) are printed in the console.
- New accounts must confirm their e-mail address before they can sign in. Accounts that existed before the migration were marked confirmed.
- Two-factor sign-in (authenticator app codes) is optional for everyone, including administrators; nothing forces it. If the phone and all recovery codes are lost there is no self-service way back in (an administrator must turn it off in the database).
- Authenticator secrets are encrypted with `MEALRELAY_MFA_KEY`; losing or changing the key makes saved authenticators unusable. Without a key the feature is off.
- There is still no limit on wrong passwords at sign-in and no CAPTCHA.
- The QR code and e-mail links keep their token after a `#`; this was tested with HTTP requests, not on a real phone or in several browsers.

# MealRelay

[![CI](https://github.com/Karthikeya714/mealrelay/actions/workflows/ci.yml/badge.svg)](https://github.com/Karthikeya714/mealrelay/actions/workflows/ci.yml)

**Rescue surplus food before it goes to waste.** MealRelay is a full-stack Java platform that connects food donors
(restaurants, caterers, events) with verified recipient organizations (NGOs, shelters, community kitchens) and
volunteers, so suitable surplus food is collected and delivered before its pickup deadline.

![MealRelay landing page](docs/screenshots/01-landing.png)

> **Food safety:** the platform does not assume all surplus food is safe to redistribute. Donors must give accurate
> handling details, unsuitable donations can be rejected, and local food-safety regulations remain the responsibility
> of the participants.

## Contents

[Screenshots](#screenshots) · [Features](#features) · [How it works](#how-it-works) · [Tech stack](#tech-stack) ·
[Architecture](#architecture) · [Data model](#data-model) · [Quick start](#quick-start) · [Configuration](#configuration) ·
[API overview](#api-overview) · [Testing](#testing-and-quality) · [Security](#security) · [Deployment](docs/deployment.md) ·
[Documentation](#documentation) · [Roadmap](#roadmap) · [Known limitations](#known-limitations)

## Screenshots

All screenshots are taken from a running instance with fictional demo data (made-up people, organizations and
addresses).

### Donors, recipients and matching

| Donor dashboard | New donation |
| --- | --- |
| ![Donor home](docs/screenshots/04-donor-home.png) | ![New donation form](docs/screenshots/06-donor-new-donation.png) |

| Ranked recommendations, with reasons | Donation detail and reserve |
| --- | --- |
| ![Recommendations for a recipient](docs/screenshots/07-recipient-recommendations.png) | ![Donation detail](docs/screenshots/09-recipient-donation-detail.png) |

### Pickup, delivery and live tracking

| Volunteer pickup board | Volunteer sharing location |
| --- | --- |
| ![Pickup board](docs/screenshots/12-volunteer-pickup-board.png) | ![Assignment with live sharing](docs/screenshots/13-volunteer-assignment.png) |

![Recipient tracking the volunteer on a map, with a road estimate](docs/screenshots/11-live-tracking.png)

### Administration and impact

![Admin dashboard with confirmed-delivery analytics](docs/screenshots/15-admin-dashboard.png)

| Verify organizations | Audit log |
| --- | --- |
| ![Organization verification](docs/screenshots/16-admin-organizations.png) | ![Audit log](docs/screenshots/17-admin-audit-log.png) |

### Account security and mobile

| Account security (two-factor) | On a phone |
| --- | --- |
| ![Account security](docs/screenshots/18-account-security.png) | <img src="docs/screenshots/14-mobile-landing.png" alt="Mobile landing page" width="260"> |

More: [register](docs/screenshots/02-register.png), [sign in](docs/screenshots/03-login.png),
[donor listings](docs/screenshots/05-donor-donations.png), [find donations](docs/screenshots/08-recipient-find-donations.png),
[reservation](docs/screenshots/10-recipient-reservation.png).

## Features

**Donors**
- Create, edit, publish and cancel surplus-food listings: quantity and unit, category, preparation time, storage needs,
  handling notes, allergens, pickup location and a safe pickup deadline.
- Dashboard with counts per status; filters, sorting and paging.

**Recipient organizations**
- Admin-verified before they can reserve anything.
- Ranked recommendations with a 0 to 100 score **and the reasons behind it**. The score is a fixed, documented rule,
  not AI, and matching never reserves food.
- Reserve a donation: exactly one organization can win it, even when many try at the same instant.
- Confirm delivery with the quantity actually received, using a one-time QR code (or collect the food themselves).
- Follow the volunteer on a map with a road-based arrival estimate (only if the volunteer chooses to share).

**Volunteers**
- Pickup board showing cities only; the exact addresses appear after accepting.
- Controlled lifecycle: assigned, picked up, delivered, failed or cancelled; failed pickups return to the board.
- Optional live location sharing; only the latest position is kept and it is deleted when the delivery ends.

**Administrators**
- Verify, reject or suspend organizations; suspend or reactivate accounts.
- Impact dashboard: only **confirmed** deliveries count, quantities stay per unit and are never converted into
  "meals".
- Review complaints; append-only audit log of who did what and when.

**Everyone**
- In-app notifications and deadline reminders; overdue donations expire automatically.
- E-mail verification, password reset by e-mail, and optional authenticator-app two-factor sign-in.

## How it works

1. A **donor** publishes a listing (quantity, preparation time, storage, pickup location, deadline).
2. MealRelay ranks suitable donations for each **verified recipient** and explains why.
3. A recipient **reserves** a donation; no other organization can claim it.
4. A **volunteer** accepts the pickup (or the recipient collects it) and marks it picked up.
5. The volunteer shows a **one-time QR code**; the recipient scans it and confirms what was really received.
6. The platform records outcomes, failed pickups and verified impact.

## Tech stack

| Area | Choice |
| --- | --- |
| Language / build | Java 21 (bytecode level), Maven via the included wrapper |
| Framework | Spring Boot 3.5.16: Spring MVC, Spring Data JPA, Spring Security 6, Bean Validation |
| Views | Thymeleaf, Bootstrap 5.3.8 (CDN with SRI hashes); Leaflet, Chart.js and jsQR are vendored |
| Database | PostgreSQL, schema managed by Flyway migrations (V1 to V11) |
| Maps and routing | OpenStreetMap tiles; OSRM for road estimates (falls back to a labelled rough estimate) |
| Tests | JUnit 5, Spring Boot Test, MockMvc, Mockito, real PostgreSQL; JaCoCo coverage |

## Architecture

A **modular monolith**: one deployable Spring Boot application, server-rendered pages, one PostgreSQL database.
Package root: `com.mealrelay`.

```mermaid
flowchart LR
    B[Browser] -->|HTML forms, CSRF| C[Controllers]
    C -->|DTOs| S[Services<br/>rules, authorization, transactions]
    S --> R[Repositories<br/>Spring Data JPA]
    R --> D[(PostgreSQL<br/>Flyway migrations)]
    S -.-> M[Mail gateway<br/>smtp or log]
    S -.-> G[Geocoding and routing<br/>OpenStreetMap, OSRM]
    J[Scheduled jobs<br/>expiry, reminders, delivery] --> S
```

| Package | Responsibility |
| --- | --- |
| `controller` | HTTP only: map requests, bind and validate input, choose a view. No business rules. |
| `service` | Business logic, authorization and ownership checks, transaction boundaries. |
| `repository` | Spring Data JPA repositories. |
| `entity` / `dto` | JPA entities; request/response objects so entities are never bound to forms (no mass assignment). |
| `security` / `config` | Spring Security, authentication, two-factor, mail and application configuration. |
| `exception` | Domain exceptions and their mapping to error pages. |

Design rules: constructor injection, server-side validation and authorization, Flyway for every schema change
(`ddl-auto: validate`), secrets only from the environment.

### Data model

```mermaid
erDiagram
    ORGANIZATION ||--o{ USER : "has members"
    USER ||--o{ FOOD_DONATION : "donates"
    FOOD_DONATION ||--o{ DONATION_RESERVATION : "is claimed by"
    ORGANIZATION ||--o{ DONATION_RESERVATION : "holds"
    DONATION_RESERVATION ||--o{ PICKUP_ASSIGNMENT : "is collected by"
    PICKUP_ASSIGNMENT ||--o| DELIVERY_CONFIRMATION : "ends with"
    PICKUP_ASSIGNMENT ||--o{ HANDOVER_TOKEN : "proves handover with"
    PICKUP_ASSIGNMENT ||--o| VOLUNTEER_LOCATION : "latest position"
    USER ||--o{ NOTIFICATION : "receives"
    USER |o--o{ AUDIT_LOG : "acts in"
    USER ||--o{ COMPLAINT : "raises"
```

Only one ACTIVE reservation per donation is allowed (a partial unique index), and failed or cancelled pickups are kept
and can be reassigned. Every table, constraint and index is documented in [docs/domain-model.md](docs/domain-model.md).

### Concurrency: one winner

Reserving never trusts the browser's view of a donation. It is one database transaction that locks the organization's
row, re-reads status and deadline, then claims the donation with **one atomic conditional `UPDATE`**
(`... SET status='RESERVED' WHERE id=? AND status='AVAILABLE' AND pickup_deadline > now ...`). A concurrent claim
updates zero rows, and a partial unique index (one ACTIVE reservation per donation) is a last line of defence.
Accepting a pickup works the same way. The concurrency tests use real threads and real commits: ten organizations racing
for one donation produce exactly one winner, and removing the protections makes the tests fail. Details:
[docs/reservations.md](docs/reservations.md), [docs/pickups.md](docs/pickups.md).

## Quick start

### Fastest: Docker Compose

Needs only Docker. It starts the application and its own PostgreSQL with **fictional demo data**:

```
cp .env.example .env            # Windows: copy .env.example .env
# edit .env: set DB_PASSWORD and MEALRELAY_DEMO_PASSWORD (your own choices)
docker compose up --build
```

Open http://localhost:8080 and sign in as `demo.admin@example.org` (other demo accounts and a 10-minute walkthrough:
[docs/demo-script.md](docs/demo-script.md)). Stop with `docker compose down`; add `--volumes` to start over.
Details, a production setup and hosting notes: [docs/deployment.md](docs/deployment.md).

### Without Docker

#### Prerequisites

- **JDK 21 or newer.** Check `JAVA_HOME`; an older JDK fails with `release version 21 not supported`.
- **PostgreSQL** with an empty database (default name `mealrelay`). Flyway creates every table on first start.
- For tests: a second, disposable database (default `mealrelay_test`).
- No Maven install needed; use `mvnw` / `mvnw.cmd`.

#### Configure

Secrets are never committed. Copy the example file and edit it:

```
copy .env.example .env      # Windows
cp .env.example .env        # macOS / Linux
```

`.env` is git-ignored and read automatically when the app starts from the project root. Real environment variables
work too. `DB_USERNAME`, `DB_PASSWORD`, `TEST_DB_USERNAME` and `TEST_DB_PASSWORD` have no defaults on purpose.

#### Run

```
./mvnw spring-boot:run          # macOS / Linux / Git Bash
mvnw.cmd spring-boot:run        # Windows
```

Open http://localhost:8080/. A liveness check is at http://localhost:8080/health (it does not test the database).

#### First administrator (development only)

ADMIN accounts can never be created through the public registration page. For a local admin, set `DEV_ADMIN_EMAIL` and
`DEV_ADMIN_PASSWORD` (your own choice, at least 8 characters) in `.env`. The `dev` profile creates that admin on startup
if the address is unused and marks it e-mail-verified. Nothing is hardcoded and the password is never logged. A
production procedure is in [docs/deployment.md](docs/deployment.md#the-first-administrator).

#### Try the whole flow

Register a donor, a recipient and a volunteer, then sign in as the admin and verify the recipient organization. In
`dev` the confirmation e-mails (with their links) are printed in the console, so new accounts can be confirmed without
a mail server.

## Configuration

| Setting | Purpose |
| --- | --- |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Database connection |
| `APP_TIME_ZONE` | Zone in which people type and read times (default UTC; times are stored in UTC) |
| `SESSION_COOKIE_SECURE` | `true` by default; the `dev` profile turns it off for plain `http://localhost` |
| `MEALRELAY_MAIL_MODE` | `smtp` or `log`. `log` prints messages and links to the console and is refused outside the dev and test profiles |
| `SPRING_MAIL_*`, `MEALRELAY_MAIL_FROM` | SMTP server and sender (the name before `<` is the display name; the address must be one your server may send as) |
| `MEALRELAY_PUBLIC_BASE_URL` | Address people use; all e-mail links are built from it, never from the request |
| `MEALRELAY_PICKUPS_PUBLIC_BASE_URL` | Address a phone can reach, for the delivery QR code |
| `MEALRELAY_MFA_KEY` | Base64 of 32 random bytes; encrypts authenticator secrets. Without it two-factor sign-in is off |
| `MEALRELAY_ADMIN_EMAIL`, `MEALRELAY_ADMIN_PASSWORD` | `prod` only: create the first administrator once, then remove the password |
| `MEALRELAY_DEMO_PASSWORD` | `demo` only: password of the fictional demo accounts |

Every variable is listed in [.env.example](.env.example). Profiles: `dev` (default, local development), `demo` (sample data, Docker Compose), `prod` (real deployment) and `test`
(a separate disposable database); see [docs/deployment.md](docs/deployment.md).

## Testing and quality

```
./mvnw verify
```

- **869 automated tests**, run against a real PostgreSQL (not an in-memory database) so constraints, partial unique
  indexes and column types behave as in production.
- Real-thread **concurrency tests** for reservations and pickups.
- **Security tests** that discover every route automatically and check anonymous, wrong-role and wrong-owner access.
- JaCoCo coverage about **96 % of instructions**, 87 % of branches (report in `target/site/jacoco`).
- Set `TEST_DB_USERNAME` / `TEST_DB_PASSWORD` (and `TEST_DB_URL` if needed) first. Testcontainers is not used because
  no container engine was available on the development machine.

Full report and findings: [docs/security-and-testing.md](docs/security-and-testing.md).

## Security

- **Authentication:** BCrypt passwords; e-mail verification; password reset with one-time, hashed, expiring tokens;
  optional TOTP two-factor sign-in with recovery codes; resetting a password signs out every other session.
- **Authorization in layers:** URL rules plus `@PreAuthorize` and ownership checks in services; the database is
  re-checked for the acting user's role and status.
- **Web protections:** CSRF on every form, session fixation protection, `HttpOnly` and `SameSite` cookies, a strict
  Content-Security-Policy with no inline scripts or styles, and a same-origin referrer policy.
- **Delivery QR code:** 256-bit random token, stored only as a hash, single use, 30-minute expiry, and kept in the URL
  fragment so it never reaches server or proxy logs. The QR image is drawn on the server.
- **Privacy:** exact pickup addresses are shown only to the reserving organization and assigned volunteer; live location
  is visible only to the receiving organization and only while the food is on the way.
- **Dependencies:** scanned; two advisories on `spring-webmvc` remain (fixed only in Spring Framework 7, in features
  this application does not use).

Details: [docs/account-security.md](docs/account-security.md).

## API overview

MealRelay is a server-rendered web application: the pages are the interface, and nearly every route returns HTML or
redirects. There is no public JSON API. Every `POST` needs a CSRF token and, except for sign-in and registration, a
signed-in user of the right role.

| Area | Routes (prefix) | Who | What |
| --- | --- | --- | --- |
| Public | `/`, `/register`, `/login`, `/forgot-password`, `/reset-password`, `/verify-email`, `/health` | anyone | Landing page, sign-up, sign-in, account recovery, liveness check |
| Sign-in step two | `/login/mfa` | half-signed-in user | Authenticator or recovery code |
| Account | `/dashboard`, `/account/security`, `/notifications`, `/activity`, `/complaints` | any signed-in user | Role redirect, two-factor settings, notification center, personal history, complaints |
| Donor | `/donor/home`, `/donor/donations[/new\|/{id}]` and `publish`, `cancel`, release | donor | Create, edit, publish and cancel listings |
| Recipient | `/recipient/home`, `/recipient/donations[/{id}]`, `/recipient/reservations[/{id}]`, `/recipient/profile`, `/recipient/scan`, `/recipient/handover`, `/recipient/pickups/{id}/track` | verified recipient | Matching, reserving, self-collection, delivery confirmation, tracking |
| Volunteer | `/volunteer/home`, `/volunteer/tasks`, `/volunteer/assignments[/{id}]` and `accept`, `picked-up`, `handover-code`, `cancel`, `fail`, `location` | volunteer | Pickup board and the delivery lifecycle |
| Admin | `/admin/home`, `/admin/organizations`, `/admin/users`, `/admin/complaints`, `/admin/deliveries`, `/admin/audit` | administrator | Verification, suspension, review, analytics, audit |

The few JSON responses are `GET /health`, `GET /recipient/pickups/{id}/track/position` (the volunteer's latest position
and estimate, polled by the tracking page) and the volunteer's `POST .../location` calls. Access rules for every route
are checked by automatic tests; see [docs/security-and-testing.md](docs/security-and-testing.md).

## Documentation

| Topic | File |
| --- | --- |
| Domain model, constraints, indexes | [docs/domain-model.md](docs/domain-model.md) |
| Donation lifecycle and validation | [docs/donation-lifecycle.md](docs/donation-lifecycle.md) |
| Matching and scoring | [docs/matching.md](docs/matching.md) |
| Reservations and concurrency | [docs/reservations.md](docs/reservations.md) |
| Pickup, delivery and the QR handover | [docs/pickups.md](docs/pickups.md) |
| Notifications, reminders and expiry | [docs/notifications.md](docs/notifications.md) |
| Analytics and administration | [docs/analytics.md](docs/analytics.md) |
| Live tracking | [docs/tracking.md](docs/tracking.md) |
| Account security | [docs/account-security.md](docs/account-security.md) |
| Running, deploying and hosting | [docs/deployment.md](docs/deployment.md) |
| Demonstration script | [docs/demo-script.md](docs/demo-script.md) |
| Security review and test report | [docs/security-and-testing.md](docs/security-and-testing.md) |
| Phase-by-phase plan | [MealRelay_Phase_Wise_Development_Plan.md](MealRelay_Phase_Wise_Development_Plan.md) |

Database changes: add a new `src/main/resources/db/migration/V<n>__description.sql`; never edit an applied migration.

## Roadmap

Phases 0 to 10 are **done**: setup, domain model, authentication and verification, donation management, matching,
reservations and concurrency, pickup and delivery, notifications and expiry, analytics and administration, live
tracking (8.5), hardening, account security (9.5), and the portfolio release (Docker, CI, demo data, deployment guide).

Still open and not code: a hosted deployment, and the real-world validation in the plan (talking to donors and
recipient organizations and running a small pilot). No adoption or impact numbers exist, and none are claimed.

## Known limitations

Honest list of what is **not** done or **not** verified. The per-phase detail is in the `docs/` files above.

**Not built yet**
- Not deployed to a hosting platform, and the GitHub Actions workflow has not yet been seen running on GitHub (it was
  written from commands run by hand; see [docs/deployment.md](docs/deployment.md#5-what-was-verified)).
- No limit on wrong passwords at sign-in and no CAPTCHA (wrong two-factor codes are limited).
- No e-mail change, no "change password" page for signed-in users, no admin page to reset someone's two-factor
  sign-in, and nothing forces two-factor sign-in, not even for administrators.
- Notifications are in-app only; e-mail is used just for account messages (verification, password reset). No SMS or push.
- No admin pages for pickups or reservations, and no account deletion.

**Behaviour to know about**
- Distances in recommendations are straight-line, from addresses looked up on OpenStreetMap Nominatim; if an address is
  not found the distance factor is neutral.
- Live tracking works only while the volunteer keeps the page open with the screen on, and the arrival time is an
  estimate without traffic. Map tiles and routing use public OpenStreetMap services meant for light use.
- Food already on the road never expires and has no transit-time limit.
- Losing the phone **and** all recovery codes means no self-service way back in; losing `MEALRELAY_MFA_KEY` makes saved
  authenticators unusable.
- Registering with an existing e-mail reveals that it is registered (login errors are generic).
- Bootstrap is loaded from a CDN, so styling needs internet access.

**Not tested**
- E-mail delivery beyond a manual send through one Gmail account (no automated SMTP test, spam-filter behaviour unknown), real phones (camera QR scanning, GPS, the `#` fragment link in several
  browsers), a penetration test, load testing, Testcontainers, two real servers running the background jobs together
  (tested with threads on one machine).

# MealRelay — Phase-Wise Java Full-Stack Development Plan

## Project goal

MealRelay is a food-surplus rescue platform that helps food donors coordinate with verified recipient organizations and volunteers so suitable surplus food can be collected and distributed safely before its pickup deadline.

The project should solve a real coordination problem, not just provide donation CRUD screens. Its core workflow is:

1. A donor publishes a surplus-food listing with quantity, preparation time, storage requirements, pickup location and deadline.
2. MealRelay identifies eligible recipient organizations and ranks suitable donations.
3. A verified recipient reserves a donation.
4. A volunteer or agreed transport partner accepts the pickup.
5. Collection and delivery are confirmed and recorded.
6. The platform tracks outcomes, failed pickups and verified impact.

**Important:** Food safety and local regulatory requirements must be considered. The platform must not assume that all surplus food is safe to redistribute. Donors must provide accurate handling details, and unsuitable donations must be rejectable.

---

## Technology stack

### Backend
- Java 21
- Spring Boot 3.x, using a compatible stable release
- Spring MVC
- Spring Data JPA
- Hibernate
- Jakarta Bean Validation
- Spring Security
- Maven

### Frontend — no React
- Thymeleaf
- HTML5
- CSS3
- JavaScript
- Bootstrap 5

### Database and persistence
- PostgreSQL
- Flyway database migrations
- Spring Data JPA / Hibernate

### Testing and quality
- JUnit 5
- Mockito
- Spring Boot Test
- Spring Security Test
- Testcontainers for integration tests against PostgreSQL
- Maven verification and dependency vulnerability checks

### Delivery and tooling
- Git and GitHub
- Docker and Docker Compose
- GitHub Actions for CI
- Chart.js for analytics charts, when needed
- A QR-code library for handover confirmation, when implemented

### Architecture decisions
- Build a **modular monolith**, not microservices, initially.
- Use server-rendered Thymeleaf pages. Use JavaScript for small interactive features.
- Keep business logic in service classes, not controllers or templates.
- Use constructor injection.
- Use DTOs and server-side validation for submitted data.
- Use Flyway migrations rather than relying on automatic production schema creation.
- Externalize configuration and secrets. Never commit real credentials.
- Do not add Kafka, RabbitMQ, AI/ML or external maps unless there is a clear, implemented need.

---

## How to use this plan with Claude Code

1. Open the MealRelay repository in Claude Code.
2. Give Claude Code the **Master Instruction** below.
3. Then provide only the prompt for the current phase.
4. Review the changed files and run the stated tests.
5. Do not start the next phase until the current phase meets its acceptance criteria.
6. Commit each completed phase to Git so you can return to a known working state.

## Master Instruction — use throughout the project

You are helping me build MealRelay, a Java full-stack food surplus rescue platform.

Mandatory development rules:

1. Inspect the repository, README, build configuration and relevant files before making changes.
2. Follow the existing architecture and naming conventions.
3. Implement only the phase I explicitly request. Do not implement future phases prematurely.
4. Do not rewrite working code unnecessarily or overwrite user work without explaining the reason.
5. Explain important design decisions in simple English.
6. Keep business logic in service classes, not controllers or Thymeleaf templates.
7. Validate all user input on the server.
8. Enforce authentication, authorization and ownership checks on the server.
9. Use transactions and database constraints for critical operations.
10. Add automated tests for important business rules and failure cases.
11. Never hardcode credentials, weaken security to make tests pass, or silently ignore failures.
12. Do not invent test results. Run the relevant commands and report actual results.
13. If a dependency or API is uncertain, inspect project configuration and reliable documentation rather than guessing.
14. Preserve a working build at the end of each phase.
15. Do not mark a phase complete if required tests or acceptance criteria are failing.

At the end of every task, report:
- Files created or modified.
- Features implemented.
- Commands executed and actual results.
- Tests passed and failed.
- Known bugs or incomplete work.
- Manual verification steps.
- Acceptance criteria completed and not completed.
- Database migration or configuration changes required.
- The exact command(s) to run the application.

Do not claim that an external service, deployment or integration works unless it has actually been configured and verified.

---

# Phase 0 — Project Setup and Requirements

## Goal
Establish a working project skeleton, architecture and development setup before implementing business workflows.

## Tech stack
Java 21, Spring Boot 3.x, Maven, Git, Thymeleaf, Bootstrap 5, PostgreSQL configuration.

## Claude Code prompt

You are implementing Phase 0 of MealRelay.

1. Inspect the repository first. If it is empty, initialize a Spring Boot Maven project.
2. Configure Java 21 and a compatible Spring Boot 3.x version.
3. Add only the dependencies needed for the initial skeleton: Spring Web, Thymeleaf, validation, Spring Data JPA, PostgreSQL driver and Spring Boot testing. Add other dependencies when their phases begin.
4. Establish packages for configuration, controllers, services, repositories, entities, DTOs, exceptions and security, without creating unnecessary empty classes.
5. Create a basic Thymeleaf landing page using Bootstrap 5.
6. Add a simple health-check endpoint.
7. Create a README, .gitignore and .env.example. Do not commit secrets.
8. Configure development and test profiles.
9. Document the proposed architecture and domain model at a high level.
10. Build the project and fix compilation errors.

Do not implement authentication, donations or other future workflows yet.

## Deliverables / outcomes
- [ ] Project builds successfully with Maven.
- [ ] Application starts locally.
- [ ] Thymeleaf landing page renders.
- [ ] Health-check endpoint responds successfully.
- [ ] README contains project scope, architecture overview and setup instructions.
- [ ] .gitignore and .env.example exist.
- [ ] No secrets are committed.

---

# Phase 1 — Database and Domain Model

## Goal
Design a reliable relational model before implementing workflows.

## Tech stack
PostgreSQL, Spring Data JPA, Hibernate, Flyway, Jakarta Validation.

## Claude Code prompt

Implement Phase 1 of MealRelay: database and domain model only.

Create and document entities for:
- User
- Organization
- FoodDonation
- DonationReservation
- PickupAssignment
- DeliveryConfirmation
- Notification
- AuditLog

Requirements:

1. Define primary keys, foreign keys, relationships and appropriate indexes.
2. Support DONOR, RECIPIENT, VOLUNTEER and ADMIN roles.
3. Separate login identity from organization profile where appropriate.
4. Model donation quantity and unit, food category, preparation time, pickup location, storage requirements, safe pickup deadline and listing status.
5. Define explicit enums for donation, reservation, assignment and delivery states.
6. Store timestamps consistently. Use suitable decimal types for quantities where exact decimal arithmetic is needed.
7. Create Flyway migrations for schema changes. Do not rely on Hibernate silently creating production tables.
8. Add validation and database constraints for required fields and valid values.
9. Avoid storing unnecessary personal information.
10. Add basic repository persistence tests and document entity relationships.
11. Build and test the application.

Do not implement authentication or donation workflows yet.

## Deliverables / outcomes
- [ ] ER diagram or documented entity relationship diagram.
- [ ] Flyway migrations create the required tables.
- [ ] Application connects to PostgreSQL.
- [ ] Repositories can save and retrieve entities.
- [ ] Constraints and indexes are documented.
- [ ] Persistence tests pass.

---

# Phase 2 — Authentication, Roles and Organization Verification

## Goal
Secure the application and establish role-specific user journeys.

## Tech stack
Spring Security, Thymeleaf, Bootstrap 5, BCrypt password hashing, Spring Data JPA, Bean Validation.

## Claude Code prompt

Implement Phase 2 of MealRelay: authentication, authorization and onboarding.

1. Build registration, login and logout pages using Thymeleaf and Bootstrap.
2. Hash passwords using Spring Security's BCrypt password encoder.
3. Support DONOR, RECIPIENT, VOLUNTEER and ADMIN roles.
4. Enforce authorization on protected routes and sensitive service operations.
5. Never allow users to choose ADMIN during public registration.
6. Add server-side registration validation, clear error messages and safe logout.
7. Create an administrator-controlled process to verify recipient organizations.
8. Prevent unverified recipient organizations from accepting donations.
9. Configure secure session handling and CSRF protection for browser form submissions.
10. Add tests for login, registration, access denial and role boundaries.
11. Never store passwords in plaintext or log credentials.
12. Provide a development-only admin bootstrap mechanism without hardcoded production credentials.

Do not implement donation workflows yet.

## Deliverables / outcomes
- [ ] Users can register, log in and log out.
- [ ] Passwords are hashed.
- [ ] Protected pages require authentication.
- [ ] Role-specific navigation is shown.
- [ ] ADMIN cannot be self-assigned through public registration.
- [ ] Recipient verification is enforced by the backend.
- [ ] Authentication and authorization tests pass.

---

# Phase 3 — Food Donation Management

## Goal
Allow donors to create and manage surplus-food listings.

## Tech stack
Spring MVC, Thymeleaf, Bootstrap, Spring Data JPA, Jakarta Validation, PostgreSQL.

## Claude Code prompt

Implement Phase 3 of MealRelay: the donor donation workflow.

1. Create a donor dashboard.
2. Allow authorized donors to create, edit and publish food donations.
3. Capture food category, quantity, unit, preparation time, pickup location, storage requirements and pickup deadline.
4. Validate all input on the server.
5. Reject invalid quantities and deadlines in the past.
6. Implement explicit donation states such as DRAFT, AVAILABLE, RESERVED, PICKED_UP, COMPLETED, EXPIRED and CANCELLED, adapting the state model where needed.
7. Only the owning donor or an authorized administrator may modify a listing.
8. Prevent unsafe edits after reservation or handover.
9. Show available, reserved, completed, expired and cancelled donations in suitable views.
10. Add pagination, filtering and sorting.
11. Keep business logic in services.
12. Add tests for ownership, validation and allowed state transitions.

## Deliverables / outcomes
- [ ] Donors can create, edit, publish and cancel eligible listings.
- [ ] Donation data persists in PostgreSQL.
- [ ] Server-side validation works.
- [ ] Invalid state transitions are rejected.
- [ ] Users cannot edit another donor's listing.
- [ ] Filters and pagination work.
- [ ] Service tests pass.

---

# Phase 4 — Recipient Discovery and Explainable Matching

## Goal
Help recipients discover appropriate donations without manually searching through every listing.

## Tech stack
Java, Spring Boot, PostgreSQL, Spring Data JPA, Thymeleaf, Bootstrap.

## Claude Code prompt

Implement Phase 4 of MealRelay: recipient discovery and donation matching.

1. Create a recipient dashboard showing eligible available donations.
2. Rank donations using configurable criteria:
   - Distance or travel feasibility.
   - Quantity available versus recipient capacity or requested quantity.
   - Pickup deadline and urgency.
   - Food category and storage requirements.
3. Explain why a donation appears in recommendations.
4. Exclude expired, cancelled, unavailable and otherwise ineligible donations.
5. Require recipient verification before reservation.
6. Add filters for category, quantity, deadline and distance where location data supports it.
7. Start with a documented, deterministic scoring algorithm. Do not claim to use AI or machine learning.
8. Abstract location calculations so a real distance calculation can be added later.
9. Add tests for ranking, eligibility and boundary cases.
10. Matching results must not reserve food; reservation is implemented in Phase 5.

## Deliverables / outcomes
- [ ] Recipient dashboard shows eligible donations.
- [ ] Recommendations are consistently ranked.
- [ ] Users can filter results.
- [ ] Ineligible recipients and expired listings are excluded.
- [ ] Each recommendation has an explanation.
- [ ] Matching tests pass.

---

# Phase 5 — Reservations and Concurrency Safety

## Goal
Prevent two recipients from claiming the same donation and preserve data consistency under concurrent requests.

## Tech stack
Spring transactions, PostgreSQL, Spring Data JPA, JUnit 5, Testcontainers, Mockito.

## Claude Code prompt

Implement Phase 5 of MealRelay: safe donation reservations.

1. Allow verified recipients to reserve eligible available donations.
2. Create reservations within an appropriate database transaction.
3. Prevent multiple recipients from successfully claiming the same exclusive donation.
4. Use suitable row-level locking or an atomic conditional database update, with database constraints where appropriate.
5. Revalidate donation status and deadline inside the reservation operation. Do not trust status shown by the browser.
6. Implement reservation cancellation and release rules.
7. Record reservation history and the authenticated actor.
8. Protect against accidental duplicate submissions.
9. Display a clear message when a donation has already been reserved.
10. Write integration tests against real PostgreSQL using Testcontainers or an equivalent setup.
11. Add a concurrent test where multiple recipients try to claim one donation and verify that at most one succeeds.
12. Explain the transaction and concurrency strategy in the README.
13. Do not rely only on Java synchronized blocks or disabled UI buttons.

## Deliverables / outcomes
- [ ] Verified recipients can reserve eligible donations.
- [ ] At most one recipient successfully claims an exclusive donation.
- [ ] Concurrent reservation tests pass against PostgreSQL.
- [ ] Expired or invalid reservations are rejected.
- [ ] Cancellation follows documented rules.
- [ ] Reservation history is auditable.
- [ ] Integration tests pass.

---

# Phase 6 — Volunteer Pickup and Delivery

## Goal
Coordinate collection, handover and delivery.

## Tech stack
Spring Boot, Spring Security, Thymeleaf, PostgreSQL, JavaScript, QR-code library.

## Claude Code prompt

Implement Phase 6 of MealRelay: pickup assignments and delivery confirmation.

1. Allow eligible volunteers to view available pickup tasks and accept assignments.
2. Support a volunteer or explicitly configured transport arrangement for each pickup.
3. Prevent two volunteers from claiming the same exclusive assignment.
4. Implement a controlled lifecycle for assignments and deliveries, including ASSIGNED, PICKED_UP, DELIVERED, FAILED and CANCELLED where appropriate.
5. Record timestamps and authenticated actors for every transition.
6. Implement QR-based handover confirmation using a secure, unpredictable, short-lived or single-use token.
7. Do not encode sensitive personal information in QR codes.
8. Enforce valid state transitions on the server.
9. Handle volunteer cancellation and reassignment.
10. Keep donor, recipient and volunteer views consistent.
11. Test authorization, assignment conflicts, token reuse and invalid transitions.

Do not integrate GPS tracking or external maps in this phase.

## Deliverables / outcomes
- [ ] Volunteers can accept eligible assignments.
- [ ] Duplicate assignment claims are prevented.
- [ ] Pickup and delivery statuses update correctly.
- [ ] QR handover confirmation works securely.
- [ ] Failed pickups can be reassigned.
- [ ] State changes are authorized and audited.
- [ ] Relevant tests pass.

---

# Phase 7 — Notifications and Automatic Expiry

## Goal
Keep participants informed and process deadlines without relying on manual checks.

## Tech stack
Spring Boot scheduling, PostgreSQL, Thymeleaf, JavaScript; optional Spring Mail integration.

## Claude Code prompt

Implement Phase 7 of MealRelay: notifications and expiry processing.

1. Create an in-app notification center.
2. Notify relevant participants when donations are reserved, cancelled, assigned, picked up or delivered.
3. Add reminders for upcoming reservation and pickup deadlines.
4. Implement scheduled expiry processing for listings that have passed their permitted pickup deadline.
5. Never invalidate a donation that has already been handed over successfully.
6. Make scheduled processing safe to repeat and safe across application restarts.
7. Handle competing updates using transactions and appropriate conditional updates or locking.
8. Track notification status and delivery attempts.
9. Retry transient notification failures safely.
10. Add deterministic tests using a controllable clock or equivalent.
11. Start with in-app notifications. Email may be added behind a configurable interface.
12. Do not add Kafka or RabbitMQ unless a demonstrated requirement justifies it.

## Deliverables / outcomes
- [ ] Notifications appear for important events.
- [ ] Deadline reminders work.
- [ ] Overdue eligible listings expire automatically.
- [ ] Completed deliveries remain completed.
- [ ] Scheduled processing can safely rerun.
- [ ] Notification failure handling is tested.

---

# Phase 8 — Impact Analytics and Administration

## Goal
Measure outcomes accurately and provide responsible administration tools.

## Tech stack
Spring Boot, PostgreSQL aggregate queries, Thymeleaf, Bootstrap, Chart.js.

## Claude Code prompt

Implement Phase 8 of MealRelay: administration and impact analytics.

1. Create an admin dashboard showing donation counts, completed deliveries, failed pickups and pending organization verifications.
2. Add date-range, participant, status and location filters where supported.
3. Calculate completed quantities from actual delivery confirmations, not just listing quantities.
4. Report portions or measured quantities directly unless a documented conversion method exists for meals.
5. Prevent duplicate counting of donations.
6. Add organization verification, account suspension and complaint review workflows.
7. Record administrative actions in an audit log.
8. Create donor and recipient dashboards showing their own historical activity.
9. Use pagination and efficient aggregate queries.
10. Add tests for metric accuracy, authorization and duplicate counting.
11. Clearly distinguish donated, reserved, collected and delivered quantities.
12. Never label estimates as verified impact.

## Deliverables / outcomes
- [ ] Admin dashboard metrics are accurate.
- [ ] Organization verification and suspension work.
- [ ] Admin actions are audited.
- [ ] Donors and recipients see their own history.
- [ ] Reports support useful filters.
- [ ] Impact calculations avoid duplicate and unconfirmed deliveries.

---

# Phase 9 — Testing, Security and Production Hardening

## Goal
Prove that the application works beyond the happy path and review its security.

## Tech stack
JUnit 5, Mockito, Spring Boot Test, Testcontainers, Spring Security Test, Maven, dependency vulnerability scanning.

## Claude Code prompt

Perform Phase 9: a systematic quality and security review of the complete MealRelay application.

1. Run the complete test suite and identify untested critical business logic.
2. Add unit and integration tests for donation, reservation, matching, pickup and delivery workflows.
3. Verify role-based authorization, ownership checks and CSRF protection.
4. Test invalid input, expired listings, concurrent reservations and failed pickup recovery.
5. Verify QR tokens cannot be reused or guessed easily.
6. Review insecure direct object references, mass assignment, SQL injection, stored cross-site scripting and sensitive information leakage.
7. Verify passwords and secrets are never logged.
8. Review transaction boundaries, database constraints and error handling.
9. Check pagination, indexes and common query performance.
10. Run dependency vulnerability checks and resolve high-risk findings where feasible.
11. Produce a test report and document remaining limitations.
12. Do not claim security certification or perfect security. Report what was tested and what remains unverified.

## Deliverables / outcomes
- [ ] Complete test suite passes.
- [ ] Critical business rules have automated tests.
- [ ] Authorization and ownership checks are verified.
- [ ] PostgreSQL concurrency tests pass.
- [ ] Dependency scan results are reviewed.
- [ ] Security limitations are documented.
- [ ] A clean checkout builds successfully.

---

# Phase 10 — Deployment and Portfolio Release

## Goal
Make MealRelay straightforward for recruiters and other developers to run, inspect and evaluate.

## Tech stack
Docker, Docker Compose, PostgreSQL, GitHub Actions, Maven and a suitable hosting platform.

## Claude Code prompt

Implement Phase 10: prepare MealRelay for a portfolio-quality release.

1. Create production-appropriate Docker configuration and Docker Compose for local development.
2. Configure secrets and database credentials through environment variables.
3. Ensure Flyway manages schema migrations during deployment.
4. Create a GitHub Actions workflow that builds the project and runs tests.
5. Document clean setup instructions, required environment variables and database initialization.
6. Create a high-quality README with the problem statement, architecture diagram, ER diagram, features, screenshots, API overview and testing instructions.
7. Include safe sample data or a demo-data initialization profile.
8. Provide a documented admin setup procedure without shipping default production credentials.
9. Add screenshots and a short demonstration script.
10. Deploy to an appropriate hosting platform if available and document limitations such as service sleep or restricted storage.
11. Verify deployed donor, recipient, volunteer and admin workflows.
12. Never commit credentials or expose private personal information in screenshots or demo data.

## Deliverables / outcomes
- [ ] Project runs with documented setup instructions.
- [ ] Docker Compose starts the app and database.
- [ ] CI builds and tests the application.
- [ ] README includes architecture and ER diagrams, screenshots and setup.
- [ ] Demo data is safe and reproducible.
- [ ] Deployment works if a hosting platform is available.
- [ ] Main end-to-end workflows are verified.

---

# Final Acceptance Checklist

Do not call the project complete until the applicable criteria below have been verified.

## Core functionality
- [ ] Donors can publish and manage surplus-food listings.
- [ ] Recipient organizations can be verified.
- [ ] Eligible recipients can discover and reserve donations.
- [ ] Concurrent reservation attempts cannot claim the same exclusive donation.
- [ ] Volunteers can accept pickup assignments.
- [ ] Pickup and delivery can be confirmed.
- [ ] Expired listings and failed pickups are handled safely.
- [ ] Participants receive relevant notifications.
- [ ] Admins can review organizations and monitor activity.
- [ ] Analytics use confirmed outcomes and avoid double counting.

## Engineering quality
- [ ] Clear modular architecture.
- [ ] Secure authentication and role-based authorization.
- [ ] Server-side validation and controlled state transitions.
- [ ] PostgreSQL schema managed by Flyway.
- [ ] Automated unit and integration tests.
- [ ] Concurrency tests against PostgreSQL.
- [ ] No committed secrets.
- [ ] Docker setup and CI workflow.
- [ ] Useful logs, clear error messages and documented limitations.
- [ ] README, screenshots and a reproducible demo.

## Real-world validation
- [ ] Interview at least one potential food donor.
- [ ] Interview at least one potential recipient organization.
- [ ] Understand their current process before finalizing the workflow.
- [ ] Run a small pilot only with suitable donations and safe handling practices.
- [ ] Record real metrics such as completed pickups and quantities delivered.
- [ ] Never invent adoption, impact or performance metrics.

---

# Suggested Git workflow

Use one branch or a clearly named commit per phase, for example:

- `phase-0-project-setup`
- `phase-1-domain-model`
- `phase-2-authentication`
- `phase-3-donation-management`
- `phase-4-matching`
- `phase-5-reservations`
- `phase-6-pickup-delivery`
- `phase-7-notifications`
- `phase-8-analytics-admin`
- `phase-9-hardening`
- `phase-10-release`

Run the relevant build and tests before merging each phase.

# Resume positioning

Once implemented and verified, a resume entry could be structured like this:

**MealRelay — Food Surplus Rescue and Coordination Platform**  
*Java 21, Spring Boot, Thymeleaf, Bootstrap, PostgreSQL, Spring Security, Flyway, JUnit, Docker*

- Built a full-stack platform connecting food donors, verified recipient organizations and volunteers to coordinate time-sensitive surplus-food collection.
- Implemented explainable recipient matching, transaction-safe reservations and controlled pickup/delivery workflows.
- Added role-based access control, audit logs, automated expiry processing, integration tests and containerized deployment.

Use only the bullets and features that are actually implemented. Add real pilot results or performance measurements only after collecting and verifying them.

## Final recommendation

Build the project in order. Get Phases 0–3 working before moving to matching and reservations. Phase 5's concurrency guarantee, safe pickup workflow, automated tests and real-world pilot are particularly valuable differentiators. A reliable, documented application with real evidence of usefulness is more impressive than a large project with many unfinished features.

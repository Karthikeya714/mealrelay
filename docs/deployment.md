# Running and deploying MealRelay (Phase 10)

How to start MealRelay on your machine with Docker, how to prepare a real deployment, and what to know about hosting.

## Profiles

| Profile | Use | Database | Mail | Sample data |
| --- | --- | --- | --- | --- |
| `dev` (default outside Docker) | Developing on your machine | `DB_*` | `log` by default | no; optional admin from `DEV_ADMIN_*` |
| `demo` (default in `docker-compose.yml`) | Trying or presenting the application | `DB_*` | `log` (links appear in the log) | yes, fictional |
| `prod` (default in the Docker image) | A real deployment | `DB_*`, required | `smtp`, required | never |
| `test` | Automated tests | `TEST_DB_*` | recording stub | no |

`demo` prints one-time e-mail links in the log and refuses to start together with `prod`. Never use it for real users.

## 1. Try it with Docker Compose

Needs Docker with Compose. Nothing else (no JDK, no PostgreSQL).

```
cp .env.example .env            # Windows: copy .env.example .env
```

Edit `.env` and set at least:

| Variable | Meaning |
| --- | --- |
| `DB_USERNAME`, `DB_PASSWORD` | Credentials for the database container (your choice) |
| `MEALRELAY_DEMO_PASSWORD` | Password for every demo account (your choice, at least 8 characters) |
| `APP_PORT` | Optional. Host port, default 8080 |

```
docker compose up --build
```

Open http://localhost:8080 (or your `APP_PORT`). The first start builds the image (a few minutes), creates the schema
with Flyway and creates the demo data. Accounts are listed in [demo-script.md](demo-script.md).

- Stop: `docker compose down`. Start again with your data: `docker compose up`.
- Start over with fresh demo data: `docker compose down --volumes`.
- The database is not published to the host. The demo listings have deadlines a few hours to two days ahead and
  expire on their own afterwards; start over to get fresh ones.
- Reset or verification links (demo mode prints them): `docker compose logs app`.

## 2. A real deployment

Build the image (`docker build -t mealrelay .`) or let your hosting platform build the `Dockerfile`. The image runs the
`prod` profile as a non-root user and takes all settings from environment variables. No `.env` file is copied into it.

### Required settings

| Variable | Meaning |
| --- | --- |
| `DB_URL` | JDBC address, for example `jdbc:postgresql://host:5432/mealrelay` |
| `DB_USERNAME`, `DB_PASSWORD` | Database credentials |
| `MEALRELAY_MAIL_FROM` | Sender, for example `MealRelay <you@yourdomain>`. The address must be one your mail server may send as |
| `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | Your SMTP server (STARTTLS on port 587 by default) |
| `MEALRELAY_PUBLIC_BASE_URL` | The address people use, with `https://`. Every e-mail link is built from it, never from the request |
| `MEALRELAY_MFA_KEY` | Base64 of 32 random bytes (`openssl rand -base64 32`). Encrypts authenticator secrets. Empty turns two-factor sign-in off. Losing or changing it makes saved authenticators unusable |

The application refuses to start in `prod` without the database settings, and in `smtp` mode without the mail settings.

### Optional settings

| Variable | Default | Meaning |
| --- | --- | --- |
| `PORT` | 8080 | Listen port (platforms usually set it) |
| `APP_TIME_ZONE` | UTC | Zone in which people type and read times, for example `Asia/Kolkata` |
| `MEALRELAY_PICKUPS_PUBLIC_BASE_URL` | the request address | Address a phone opens from the delivery QR code. Set it to your public address |
| `DB_POOL_SIZE` | 10 | Database connections. Hosted databases allow few; lower it if you see "too many clients" |
| `SESSION_COOKIE_SECURE` | `true` | Keep `true`. The cookie is then only sent over HTTPS |

Other tuning keys (matching weights, reservation limits, tracking and scheduling intervals) are documented next to their
feature, for example in [matching.md](matching.md) and [tracking.md](tracking.md).

### HTTPS and the proxy

Production needs HTTPS: session cookies are `Secure`, and the browser only allows the camera (delivery scanner) and
location (live tracking, "use my location") on HTTPS pages. Most platforms terminate HTTPS for you and forward
`X-Forwarded-*` headers, which the `prod` profile trusts (`server.forward-headers-strategy: framework`). That means the
application port must only be reachable through your proxy, not directly from the internet.

### The first administrator

Administrators cannot register through the website and there are no default credentials. Choose them yourself:

1. For one start, set `MEALRELAY_ADMIN_EMAIL` and `MEALRELAY_ADMIN_PASSWORD` (a strong password you choose).
2. Start the application. If no administrator exists, one is created and marked e-mail-verified. Otherwise the
   variables are ignored: leaving them set can never add a second administrator or change a password.
3. **Remove `MEALRELAY_ADMIN_PASSWORD` from the environment** and restart. Sign in and, under *Account security*,
   turn on two-factor sign-in (nothing forces it).

With neither variable set and no administrator in the database, the log says so as a warning.

### Database and upgrades

- Flyway applies the migrations in `src/main/resources/db/migration` at every start and Hibernate only checks that
  the schema matches. An empty database is enough on first start.
- There is no automatic rollback. **Back up the database before upgrading** (for example `pg_dump`). Never edit a
  migration that has already been applied; add a new `V<n>__description.sql`.
- Sessions are kept in memory: a restart signs everyone out, and one instance is the supported setup. The
  background jobs (expiry, reminders, notification delivery) are written to be safe if several instances run, but that
  was tested with threads on one machine only.

## 3. Hosting notes

I have **not** deployed MealRelay to a hosting platform: that needs your account. The Docker image and the settings
above are everything a platform needs. A typical setup on a platform that builds a `Dockerfile` (Render, Fly.io,
Railway and similar):

1. Create a PostgreSQL database. Platforms often give a `postgres://user:password@host/db` address. Convert it to
   `DB_URL=jdbc:postgresql://host:5432/db` and put the user and password in `DB_USERNAME` and `DB_PASSWORD`.
2. Create a web service from the repository (Docker). Set the required variables above, plus the one-time admin pair.
3. Set `MEALRELAY_PUBLIC_BASE_URL` to the service's `https://` address and deploy.
4. Check `https://your-address/health`, sign in as the administrator, then remove `MEALRELAY_ADMIN_PASSWORD`.

Limitations to expect on free tiers (check your platform's current terms):

- A free web service may go to sleep when idle, so the first request after a pause is slow, and the scheduled jobs do
  not run while it sleeps (donations expire and reminders go out when it wakes up).
- A free database may be small, time-limited or deleted after a period. Do not keep real data there without backups.
- Outbound SMTP is blocked on some platforms. If mail never arrives, try another SMTP port your provider offers
  (`SPRING_MAIL_PORT`) or a provider that works from your platform.
- The application stores no uploaded files, so no persistent disk is needed. Live positions and everything else are in
  the database.
- Map tiles, routing and address lookup use free public OpenStreetMap services meant for light use.

## 4. Continuous integration

`.github/workflows/ci.yml` runs on every push to `main` and every pull request:

- **Build and test:** Java 21, a throwaway PostgreSQL service, `./mvnw verify` (all tests and the coverage report;
  the reports are kept as a download for 14 days).
- **Docker:** builds the image, starts Compose with the demo profile, waits for the health check, and requests
  `/health` and `/login`.

The workflow uses only disposable credentials written in the file; it needs no repository secrets. Dependabot proposes
Maven, GitHub Actions and Docker updates weekly.

## 5. What was verified

See the end of [README.md](../README.md#testing-and-quality) for the automated tests. For this phase specifically:

- The new first-administrator rules and the demo seeding are covered by `ProductionAdminBootstrapTests` and
  `DemoDataSeederTests`.
- The Docker image build and the Compose stack were run on one Windows machine; the results are in the
  "Verification results" section below.
- The GitHub Actions workflow could not be run locally. It is written from the same commands that were run by hand,
  and its YAML parses, but it has not been seen passing until it runs on GitHub.
- No hosted deployment was made, so none of the hosting notes above were verified on a real platform.

## Verification results

Run on one Windows machine with Docker Desktop (Docker 29.7.2), image built from the `Dockerfile`:

| Check | Result |
| --- | --- |
| `docker compose up --build` on an empty database | image builds (about 600 MB), both containers become healthy, Flyway migrates, demo data is created |
| Container runs as a non-root user | yes (`uid=10001`) |
| `demo` profile, as the four roles in a real browser (headless Chrome) | wrong password refused; each role lands on its own home page; donor sees only own listings; recipient sees listings with distances and is refused `/admin/home`; volunteer accepts the reserved biryani, marks it picked up and makes a delivery code; the recipient opens the code link (token removed from the address bar) and confirms the delivery; the same code is refused a second time; the admin dashboard then counts 2 confirmed deliveries, "58 items" and "38 portions" kept separate |
| `prod` profile with the default `log` mail mode | refuses to start with the message that `log` is allowed only in dev, test and demo |
| `prod` profile with SMTP settings and `MEALRELAY_ADMIN_*` | starts healthy; the first administrator is created; no demo data exists |
| Restart with the same `MEALRELAY_ADMIN_*` still set | variables ignored, still exactly one administrator |

Found and fixed while doing this (the unit tests had not shown it, because they run inside one transaction): the first
version of the demo seeding committed step by step, crashed on a lazily loaded organization and, on the next start,
reported "already present" over half-finished data. It now runs in one transaction: complete or not at all.

Not verified: the GitHub Actions workflow (not run yet), real e-mail from a container, HTTPS behind a real proxy
(the `prod` cookie was `Secure`, which a plain-HTTP browser session cannot use, so the production sign-in over HTTPS was
not exercised), and any hosting platform.

# Account security (Phase 9.5)

Four additions: e-mail verification, password reset, two-factor sign-in with an authenticator app, and keeping the
one-time delivery token out of web addresses.

## E-mail verification

* A new account cannot sign in until its e-mail address is confirmed. After registration an e-mail with a link
  `…/verify-email#<token>` is sent; the page asks the person to press a button (so a mail scanner that merely opens
  the link does not confirm anything).
* The "address not confirmed" message is only shown after a **correct password**, so it cannot be used to find out
  which addresses have accounts. The sign-in page offers "send a new link".
* A link works once and expires after 24 hours (`mealrelay.account-security.verification-hours`). A new link replaces
  the old one. E-mails to one account are spaced at least 60 seconds apart (`resend-seconds`).
* Accounts that existed before migration V11 were marked confirmed (they could already sign in). The development admin
  created from `DEV_ADMIN_*` is confirmed automatically.

## Forgotten password

* "Forgot your password?" always answers the same, whether or not the address has an account. Only active (not
  suspended) accounts get an e-mail.
* The link `…/reset-password#<token>` works once and expires after 30 minutes (`reset-minutes`). A mistyped or too
  weak new password does not use the link up.
* A reset also **signs out every other session** of that person (a "security stamp" is checked on every request),
  confirms the e-mail address, and sends a "your password was changed" notice. It does **not** turn off two-factor
  sign-in: a stolen mailbox alone is not enough.
* Tokens are 256 random bits; only their SHA-256 hash is stored.

## Two-factor sign-in (authenticator app)

* Optional, under **Account security** in the menu, for every role. Works with any app that supports time-based
  codes (Google Authenticator, Microsoft Authenticator, Authy, …): RFC 6238, SHA-1, 6 digits, 30 seconds. Checked
  against the RFC's published test values.
* Turning it on: scan the QR code (or type the key), enter a code to prove it works, and save the **8 recovery
  codes** (shown once; stored only as hashes; each works once).
* Signing in: after the password the person is only "half signed in" and can reach nothing but the code page
  (`/login/mfa`); a right code completes the sign-in with a new session id, then goes to the page they wanted. A slow
  sign-in (10 minutes) expires.
* **Guessing:** 5 wrong codes in a row lock the second step for 15 minutes, even for a correct code. The counter is
  changed under a row lock, and a refused request still counts. A code from a time step that was already used is
  refused (no replay).
* Turning it off, or getting new recovery codes, needs the password and a current code.
* **The secret is encrypted** (AES-256-GCM, bound to the user id) before it reaches the database, with the key
  `MEALRELAY_MFA_KEY` (base64 of 32 random bytes, e.g. `openssl rand -base64 32`). Without a key two-factor sign-in
  is not offered and nothing is stored in clear. Losing or changing the key makes saved authenticators unusable.
* If a person loses the phone **and** the recovery codes, there is no self-service recovery; an administrator would
  have to clear the `mfa_*` columns of that user in the database. There is no admin page for it yet.
* Nothing forces two-factor sign-in, not even for administrators.

## The delivery QR token

See [pickups.md](pickups.md): the link is `/recipient/handover#<token>`, so the token is never sent to the server in a
request address and cannot appear in proxy access logs.

## Sending e-mail

| Setting | Meaning |
|---|---|
| `MEALRELAY_MAIL_MODE` | `smtp` (default) or `log`. `log` prints each message, links included, to the console. It is **refused outside the dev and test profiles** because the log would then hold working links |
| `SPRING_MAIL_HOST`, `_PORT`, `_USERNAME`, `_PASSWORD` | the SMTP server (standard Spring Boot settings) |
| `MEALRELAY_MAIL_FROM` | sender address (required for smtp) |
| `MEALRELAY_PUBLIC_BASE_URL` | the address people use, for example `https://mealrelay.example` (required for smtp) |

* Links are built from `MEALRELAY_PUBLIC_BASE_URL`, **never from the request**, so a forged `Host` header cannot make a
  reset link point at an attacker's site (tested). The application refuses to start in smtp mode without it.
* A message is sent only after the database change is committed, and a mail server that is down never fails the
  request (a warning without the address or link is logged; the person can ask again).
* Message bodies and addresses are not logged in smtp mode.

## Not covered

* No real SMTP server was available: sending was tested with a recording sender and an SMTP-sender unit test, not
  against a mail server, and spam-filter or deliverability questions are untested.
* The browser behaviour of `#` fragments (kept across the redirect to the sign-in page, removed from the address bar)
  was tested with HTTP requests only, not on real phones or in several browsers.
* No limit on wrong **passwords** at sign-in and no CAPTCHA yet; timing differences between "known" and "unknown"
  addresses on the forgot-password page are not removed (the answer is identical, the time may differ slightly).
* No e-mail change, no "change password" page for a signed-in person, no WebAuthn/passkeys, no SMS.

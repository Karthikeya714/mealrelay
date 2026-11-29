# Reservations and concurrency (Phase 5)

A verified recipient organization can reserve an available donation. At most one organization can hold a
donation at a time, however many people click at once. All rules below are enforced in
`ReservationService`, not in controllers, templates or JavaScript.

## Who may do what

| Action | Recipient (reserving organization) | Donor (owner) | Admin | Other users |
| --- | --- | --- | --- | --- |
| Reserve | yes, if the organization is VERIFIED | no | no | no |
| View a reservation | yes | yes | yes | 403 |
| Release (cancel) | yes, reason optional | yes, **reason required** | yes, **reason required** | 403 |
| View a donation's reservation history | no | yes | yes | 403 |

Any user of the reserving organization counts as "the recipient": a colleague can view and release it,
and a colleague asking to reserve the same donation gets the existing reservation.

## Reserving: what is checked, in order

Inside one database transaction, using only data read from the database (nothing from the browser
except the donation id):

1. The acting user is an enabled RECIPIENT whose organization is VERIFIED.
2. The organization's row is locked (`SELECT ... FOR UPDATE`), so one organization's reservations run one after the other.
3. If the organization already holds an ACTIVE reservation on this donation, that reservation is returned (a double click or retry is harmless). If another organization holds it: "already reserved".
4. The donation exists and is not a DRAFT (drafts look like missing donations), and its donor is enabled.
5. Status is AVAILABLE and the pickup deadline is still in the future.
6. It suits the recipient: the same exclusion rules as matching (needed refrigeration or freezer, travel limit, enough time to reach it before the deadline).
7. The organization holds fewer than the allowed number of active reservations (default 5, `mealrelay.reservations.max-active-per-organization`), so no organization can claim everything.
8. **The atomic claim** (below), then the reservation row is inserted, and `RESERVATION_CREATED` is written to the audit log with the actor.

Each refusal has a specific, readable message (already reserved, no longer available, deadline passed, not suitable, limit reached, changed by the donor).

## Transaction and concurrency strategy

The problem: two recipients read "available" at the same moment and both try to take the food. The
browser's idea of the status is stale the moment it is displayed, so nothing in the page can be trusted.

The defence is layered, and every layer is in the database, not in Java memory:

1. **Atomic conditional update (the main guard).** The claim is one SQL statement:

   ```sql
   UPDATE food_donations
      SET status = 'RESERVED', version = version + 1, updated_at = :now
    WHERE id = :id AND status = 'AVAILABLE' AND pickup_deadline > :now AND version = :version
   ```

   PostgreSQL locks the row while it runs. A competing transaction's identical statement waits for the
   first to commit, then re-checks the condition against the committed row (READ COMMITTED), finds the
   status is now RESERVED, and updates **0 rows**. The code treats 0 rows as "you lost" and explains why. The
   `version = :version` part also means the claim fails if the donor edited the donation after the
   suitability check, so the check always applies to the data that is reserved.
2. **Unique partial index (the backstop).** `uq_donation_reservations_one_active` allows only one
   `ACTIVE` reservation per donation. Even if the code were wrong, the database would refuse the second
   row and the whole transaction rolls back.
3. **Per-organization row lock.** Serialises one organization's reservations so its limit is exact even
   when many of its users act at once.
4. **Row lock when releasing.** Releasing locks the reservation row (`SELECT ... FOR UPDATE`), so two
   people releasing the same reservation (say the donor and the recipient) happen one after the other:
   the second finds it closed.
5. **Optimistic version column** on every row catches edits that raced with a change.

Everything runs in a single transaction: if any step fails, the claim, the reservation row and the audit
entry all roll back together. No Java `synchronized` block is involved, and the disabled button in the page is only a
convenience (`static/js/once.js`): the server answers a repeated request safely without it.

Why not only `SELECT ... FOR UPDATE` on the donation? It would also be correct. The conditional update
needs one round trip instead of two, cannot be forgotten by a later change that reads without locking,
and its failure ("0 rows") is exactly the information needed for the message.

## Releasing (cancelling) a reservation

- The reservation becomes `CANCELLED`, recording who closed it, when and why. It is never deleted.
- The donation goes back to `AVAILABLE`, or to `EXPIRED` if its pickup deadline has already passed (it is not republished after its deadline).
- Refused when the donation is no longer `RESERVED` (for example already picked up), when the food has already been collected (an open pickup in `PICKED_UP`), or when the reservation is already closed.
- A pickup that has **not** collected the food yet (`ASSIGNED`) is cancelled together with the reservation ("The reservation was released") and audited as `PICKUP_CANCELLED`; see [pickups.md](pickups.md).
- The same person repeating a release gets the same successful answer; a different person gets "already closed".
- Reason: at most 500 characters. Recipients may leave it empty (recorded as "Released by the recipient"); donors and admins must give one.
- The donor cannot cancel a reserved donation directly: they release the reservation first (with a reason), then cancel.
- Audit: `RESERVATION_CANCELLED` with the actor and the donation's status change.

## History and audit

- Every reservation is kept: `donation_reservations` holds who reserved (`reserved_by_user_id`), when, who closed it (`closed_by_user_id`), when and why. A donation's full history is shown to the donor on the donation page.
- `audit_logs` records `RESERVATION_CREATED` and `RESERVATION_CANCELLED` with the authenticated actor. Free-text reasons are kept in the reservation row, not copied into the audit log.

## What the recipient sees

- The exact pickup address, the donor's organization phone and handling notes are shown on the reservation page **while the reservation is active** (and once fulfilled). After a release the address is hidden again.
- Donations that are reserved disappear from everyone else's recommendations and detail pages.

## Known limits

- A reserved donation whose deadline passes without being collected is expired by the scheduled job (Phase 7): the donation becomes EXPIRED and the reservation is closed as EXPIRED. Until the job runs, a reservation can still be released, which also expires the donation. See [notifications.md](notifications.md).
- Reserving, releasing and every pickup step notify the other parties in the same transaction (Phase 7).
- A reservation becomes `FULFILLED` when the delivery is confirmed (Phase 6, see [pickups.md](pickups.md)).
- Concurrency tests run against the disposable PostgreSQL used by all tests, with real threads and real commits. Testcontainers was not used because no container engine is available on the development machine.

# Donation lifecycle and rules (Phase 3)

All rules below are enforced in `DonationService` and `DonationTransitions` (service package), not in
controllers or templates, and are covered by automated tests.

## States

```
            publish              reserve (Phase 5)           pick up (Phase 6)      deliver (Phase 6)
  DRAFT ------------> AVAILABLE ------------------> RESERVED ----------------> PICKED_UP --------> COMPLETED
    |                    |   ^                          |
    | cancel             |   +---- release (Phase 5) ---+
    v                    | cancel / expire (Phase 7, automatic) / reject
 CANCELLED               v
                    CANCELLED, EXPIRED, REJECTED          RESERVED --expire (Phase 7)--> EXPIRED
```

| From | May move to | Done in |
| --- | --- | --- |
| DRAFT | AVAILABLE (publish), CANCELLED | Phase 3 |
| AVAILABLE | RESERVED, CANCELLED, EXPIRED, REJECTED | cancel: Phase 3; others later |
| RESERVED | AVAILABLE (reservation released, or EXPIRED if the deadline passed), PICKED_UP, EXPIRED | release: Phase 5; others Phases 6, 7 |
| PICKED_UP | COMPLETED (delivery confirmed), EXPIRED (collected but could not be delivered) | Phase 6 |
| COMPLETED, EXPIRED, CANCELLED, REJECTED | nothing (final) | - |

Deliberate choices:

- A **reserved donation cannot be cancelled directly.** The donor (or an admin) releases the reservation first, with a reason (Phase 5, see [reservations.md](reservations.md)), so a recipient is never left holding a reservation on a cancelled listing.
- **Publishing means DRAFT only.** The table also allows RESERVED to AVAILABLE (releasing a reservation), so the publish operation checks for DRAFT explicitly. A test covers this.
- **Collected food** (PICKED_UP) can never be cancelled or put back on the shelf. It ends as COMPLETED when the receiving organization confirms the delivery, or as EXPIRED when the delivery failed (see [pickups.md](pickups.md)). COMPLETED donations are final.

## Who may do what

| Action | Owning donor | Other donor | Admin | Recipient / volunteer |
| --- | --- | --- | --- | --- |
| Create | yes | (own only) | no | no |
| View, edit, publish, cancel | yes | no (403) | yes (service level) | no (403) |
| Own list and dashboard | yes | - | no | no |

The acting user is re-read from the database on every call and must be enabled. There is no admin
page for donations yet (Phase 8); the admin permission exists and is tested in the service.

## Editing

Details can be edited only in DRAFT or AVAILABLE. After a donation is reserved or handed over, others
depend on the listed quantity, place and time, so edits are refused. Two people changing the same row
at once are caught by the optimistic-lock version.

## Validation (server side)

| Field | Rule |
| --- | --- |
| Title | required, at most 150 characters |
| Category, unit, storage requirement | required, from the fixed lists |
| Quantity | greater than zero, at most 9 digits and 3 decimal places |
| Prepared at | required, not in the future (5 minutes of clock difference tolerated) |
| Pickup deadline | required, in the future, after the preparation time |
| Address and city | required |
| Map position | not typed in: worked out from the pickup address when it is saved (see `docs/matching.md`); may be empty if the address is not found |
| Text lengths | description 1000, handling notes 1000, allergens 500, postal code 20 |

**Publishing additionally requires** handling notes and allergen information (write "None" if there
are none) and a deadline that is still in the future. A draft may omit them. This is a food-safety
decision: donors must provide accurate handling details. Local food-safety regulations still apply and
are the donors' responsibility; the platform does not judge food safety.

## Time zones

Browsers send local date-times without a zone. They are read in the zone from `APP_TIME_ZONE`
(default UTC, for example `Asia/Kolkata`), stored as UTC instants, and shown again in that zone. One
zone applies to the whole installation.

## Lists, filters, sorting, paging

`GET /donor/donations` supports: `status`, `category`, `q` (title contains, case-insensitive, `%` and
`_` match literally), `sort` (CREATED, DEADLINE, TITLE, STATUS), `dir` (asc, desc), `page`, `size`
(default 10, at most 50). Sort fields are a whitelist, unknown values are rejected with 400, and
page/size are clamped. Ties are ordered by id so pages never repeat or skip rows.

A donation that is still open (draft, available or reserved) but past its deadline is shown with a
"deadline passed" badge until the scheduled job (Phase 7, every minute by default) expires it. See
[notifications.md](notifications.md): the job expires AVAILABLE and uncollected RESERVED donations, and never touches
food that was picked up or completed.

## Audit trail

Create, update, publish and cancel each write an `audit_logs` row with the acting user.

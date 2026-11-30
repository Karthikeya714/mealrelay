# Impact analytics and administration (Phase 8)

## What the numbers mean

Quantities are always shown **per unit** (kg, litres, portions, items). They are never added across units,
and nothing is converted to "meals": no conversion is documented, so any such number would be an estimate.

| Figure | Where it comes from | What it is |
|---|---|---|
| Listed by donors | the quantity a donor typed on published donations | a claim, not a measurement |
| Reserved now | donations currently RESERVED | a promise to collect |
| Collected, on the way | donations currently PICKED_UP | in transit, not yet confirmed |
| **Delivered (confirmed by the receiving organization)** | `delivery_confirmations` with status CONFIRMED | the only confirmed outcome |

* "Listed" counts published donations (AVAILABLE, RESERVED, PICKED_UP, COMPLETED, EXPIRED, REJECTED). Drafts and
  cancelled donations are not counted.
* A donation with several confirmation rows is counted once (the latest confirmation), so a repeated scan cannot
  inflate the totals.
* A delivery confirmed with a smaller quantity than listed shows both numbers, so a shortfall stays visible.
* Failed pickup attempts are counted from closed assignments that did not complete, and also per donation.
* Dates: donations by the day they were created, deliveries by the day they were confirmed, failed pickups by the
  day they were closed, all in the application time zone (`mealrelay.time-zone`).

## Filters and paging

Date range, donation status, city, donor / recipient organization / volunteer (a name or email fragment) and the
chart unit. Filters are read from the query string; a value that cannot be understood shows a message and the
unfiltered figures. SQL is built only from fixed fragments with bound parameters. Lists are paged and the totals
are computed in the database (aggregate queries), not by loading rows.

## Pages

| Page | Who |
|---|---|
| `/admin/home` dashboard with two charts (Chart.js, vendored in `static/js/vendor`) | ADMIN |
| `/admin/deliveries` every confirmed delivery | ADMIN |
| `/admin/organizations` tabs: pending, verified, suspended, rejected, all | ADMIN |
| `/admin/users` suspend and reactivate accounts | ADMIN |
| `/admin/complaints`, `/admin/complaints/{id}` review | ADMIN |
| `/admin/audit` read-only audit log | ADMIN |
| `/activity` own donations, pickups and confirmed deliveries | DONOR, RECIPIENT, VOLUNTEER |
| `/complaints`, `/complaints/new?donationId=` report a problem | DONOR, RECIPIENT, VOLUNTEER |

## Administration rules

* Organization: PENDING to VERIFIED or REJECTED (reason required); VERIFIED to SUSPENDED (reason required, refused
  while food is on the way, active reservations are released and the donors told); SUSPENDED to VERIFIED.
  REJECTED is final.
* Accounts: administrators cannot be suspended, and nobody can suspend themself. A volunteer carrying food cannot be
  suspended; waiting pickups are cancelled. A suspended person cannot sign in, and one who is signed in is signed out
  on the next request.
* Complaints: filed only by a party to the donation (the donor, a user of the reserving organization, the volunteer
  on a pickup); one open complaint per person, donation and category, at most 10 open per person. OPEN, IN_REVIEW,
  then RESOLVED or DISMISSED (a note for the reporter is required to close).
* Every administrator decision writes an audit entry; audit entries are never edited or deleted.

## Limits

* No email notifications; in-app only.
* Pages were checked with automated tests and one HTTP run, not in a browser by a person; the charts were not
  looked at by a person.
* "Estimates" are not produced anywhere. If a conversion to meals is ever added it must be labelled as an
  estimate, never as verified impact.

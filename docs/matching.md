# Recipient discovery and matching (Phase 4)

MealRelay ranks the available donations for each verified recipient organization with a **fixed,
documented scoring rule**. It is not artificial intelligence or machine learning: nothing is trained,
nothing learns from past behaviour, and the same inputs always give the same result. Every
recommendation shows the reasons behind its score.

Matching is **read-only**. It never reserves, locks or changes any food. Reserving is Phase 5.

Code: `MatchingService` (queries, filters, sorting, paging), `MatchScorer` (the rules below),
`DistanceCalculator` (location), all under `service/`.

## Who can see donations

Only an enabled recipient whose organization is **VERIFIED** (checked in the database on every request
by `RecipientEligibilityService`). Pending, rejected and suspended organizations get a notice and no
donations; direct requests for a donation are refused with 403. Donors, volunteers and admins cannot
use these pages (403), and the service refuses them too.

## Step 1: exclusions (a donation is never shown if any applies)

| Rule | Reason shown internally |
| --- | --- |
| Status is not AVAILABLE (draft, reserved, picked up, completed, expired, cancelled, rejected) | Not available |
| Pickup deadline is now or earlier | The pickup deadline has passed |
| Needs refrigeration and the recipient has neither refrigeration nor a freezer | Needs refrigeration |
| Needs freezing and the recipient has no freezer | Needs a freezer |
| Distance is known and greater than the recipient's travel limit (its own `max travel km`, else the platform default of 25 km) | Farther than your travel limit |
| Time left is less than estimated travel time plus the handover buffer | Cannot be collected before the deadline |
| The donor's account is disabled | (filtered out) |

Estimated travel time = straight-line distance / average speed (30 km/h), rounded up to whole minutes.
The handover buffer is 30 minutes and is also required when the distance is unknown. Exactly enough
time is eligible; one minute less is not.

Ambient and hot-held food need no equipment, so they are never excluded for storage reasons.

## Step 2: scoring

Each of five factors gets a value from 0 to 1, multiplied by its weight. The weights are scaled so
the total is **0 to 100**. Default weights: distance 30, quantity 20, urgency 25, category 15, storage 10.

| Factor | Value | When it cannot be judged |
| --- | --- | --- |
| Distance | `1 - distance / travel limit`, never below 0. Nearer is better. | 0.5 (neutral) if either location is missing |
| Quantity | `smaller / larger` of the offered and requested amounts (1 = exact match). Only when the recipient typed "I need about" and the unit is the same. | 0.5 (neutral) with no request or a different unit |
| Urgency | 1 if the deadline is within 6 hours, otherwise `6 hours / time left` (12 h left = 0.5). | - |
| Food category | 1 if it is one of the recipient's preferred categories, 0 if not. | 0.5 (neutral) if the recipient has no preferences |
| Storage | 1 for every donation that reaches this step (incompatible ones were excluded). Shown for transparency, with the reason. | - |

Distance is a **straight-line estimate**, always shorter than the real road distance. It says nothing
about traffic or opening hours.

Ordering of "Best match": higher score first, then earlier deadline, then lower id, so results are
stable and pages never repeat or skip an item. "Earliest deadline" and "Nearest first" (unknown
distances last) use the same tie-breaks.

## Explanations

Every recommendation lists one line per factor with the points earned and the maximum, for example
"About 3.2 km away in a straight line (your limit is 25 km): 26.4 of 30 points". Neutral factors say
why they are neutral. The lines add up to the score within rounding.

## Filters (applied before scoring)

| Filter | Meaning |
| --- | --- |
| `category` | Only this food category |
| `minQuantity`, `maxQuantity` | Inclusive bounds in the donation's own unit |
| `deadlineWithinHours` | Pickup deadline no later than this many hours from now |
| `maxDistanceKm` | At most this far; donations with an unknown distance are left out |
| `requestedQuantity`, `requestedUnit` | Used for ranking only, never to exclude |
| `sort` | `RECOMMENDED` (default), `DEADLINE`, `DISTANCE`; anything else is rejected with 400 |
| `page`, `size` | Page is never negative; size defaults to 10 and is capped at 50 |

## Recipient profile

`/recipient/profile` lets a recipient set its address (address, city, optional postal code), farthest travel
distance, whether it has refrigeration and a freezer, preferred food categories and a contact phone. Only the
address is required; missing information makes the related factors neutral, never negative. The form cannot
change the organization's name, type or verification status, and nobody can type coordinates: any posted
`latitude`/`longitude` is ignored. Pending organizations may fill it in before they are verified. Saving is
recorded in the audit log (`RECIPIENT_PROFILE_UPDATED`).

## Address lookup

Distances need coordinates, but users only type addresses. When a recipient saves its profile, or a donor saves a
donation, the address is looked up with a `Geocoder` (`service/geo`). The implementation asks an OpenStreetMap
Nominatim server, trying the full address first, then postal code and city, then the city alone (a city-only match
puts the point at the middle of the city, so distances are rough).

- **Donor's own device position (optional):** on the donation form, "Use my current location" asks the browser for the
  donor's position (the browser shows its own permission prompt, only after the button is pressed). The position is sent
  as `deviceLatitude`/`deviceLongitude` and, when present, **replaces the address lookup** for that donation. It is
  validated on the server (both or neither, within range, at most 6 decimals, not 0,0), never pre-filled when editing, and
  dropped by the page if the donor edits the address afterwards. Editing a donation keeps its stored position while the
  address is unchanged; a changed address without a fresh capture is looked up again. It is used only for matching and is
  never shown to recipients. Browsers allow location only on https or `http://localhost`, and the site's
  `Permissions-Policy` header allows location and camera for its own pages only (microphone blocked).
- **Only when needed:** the lookup runs when the address changes or the last lookup found nothing, not on every save.
- **Never blocks saving:** if the address is not found, the server is down or slow (default timeout 4 s), the record
  is saved without a position and its distance factor is neutral. The recipient sees a warning; saving again retries.
- **Privacy:** the address is sent to the Nominatim server. It is not written to the application log. Turn lookups off
  with `MEALRELAY_GEOCODING_ENABLED=false` (addresses are still saved, but no distances are calculated), or point
  `MEALRELAY_GEOCODING_BASE_URL` at your own Nominatim server.
- **Usage policy:** the public server allows about one request per second and requires an identifying user agent. The
  client spaces requests one second apart. Set `MEALRELAY_GEOCODING_USER_AGENT` to include a real contact before
  going live, and `MEALRELAY_GEOCODING_COUNTRY_CODES` (for example `in`) to narrow results to your country.
- **Tests** never call the internet: the test profile disables lookups, the HTTP client is tested against a local
  stand-in server, and service tests use a stub.

## Privacy

Recommendations show the city, never the exact pickup address or coordinates. Individual donors
(without an organization) appear as "Individual donor". The exact address is for the reservation phase.

## Configuration

All values have defaults and can be overridden with standard Spring properties (for example in
`.env`/environment as `MEALRELAY_MATCHING_WEIGHTS_DISTANCE=40`):

| Property | Default | Meaning |
| --- | --- | --- |
| `mealrelay.matching.weights.distance` / `quantity` / `urgency` / `category` / `storage` | 30 / 20 / 25 / 15 / 10 | Relative importance (only proportions matter; not all zero, none negative) |
| `mealrelay.matching.default-max-distance-km` | 25 | Travel limit when the recipient set none |
| `mealrelay.matching.average-speed-kmh` | 30 | Speed assumed for the "can it be reached in time" check |
| `mealrelay.matching.pickup-buffer-minutes` | 30 | Time reserved for loading and handover |
| `mealrelay.matching.urgency-window-hours` | 6 | Deadlines inside this window get full urgency |
| `mealrelay.matching.max-candidates` | 500 | Most donations examined per request |

Invalid values stop the application from starting.

## Replacing the distance estimate

`DistanceCalculator` is an interface. `HaversineDistanceCalculator` is the only implementation. A
routing service can replace it by providing another bean; the scoring rules do not change.

## Limits

- Scoring happens in memory over at most `max-candidates` donations, ordered by earliest deadline. If more than that are open at once, the latest-expiring ones are not considered.
- The ranking is not personalised by history; two identical recipients see identical results.
- Donations past their deadline are never shown, and a scheduled job expires them (Phase 7, see [notifications.md](notifications.md)).

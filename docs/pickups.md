# Pickup, delivery and QR handover (Phase 6)

After an organization reserves food, someone has to collect it and bring it over. This phase covers that: a
volunteer board, the pickup and delivery steps, and a QR code that confirms the handover. All rules are enforced
in `PickupService` and `AssignmentTransitions`, not in controllers, templates or JavaScript.

## Who does what

The **carrier** is whoever moves the food: the assigned volunteer, or the recipient organization when it chooses
to collect the food itself. The **receiving organization** is the reserving recipient organization.

| Step | Volunteer pickup | Recipient collects itself |
| --- | --- | --- |
| Take the pickup | a volunteer accepts it from the board | any user of the reserving organization clicks "We will collect it ourselves" |
| Mark picked up | the volunteer | the reserving organization |
| Confirm delivery | the receiving organization, with the volunteer's QR code | the reserving organization, directly |
| Fail (before or after pickup) | the volunteer, or an admin | the reserving organization, or an admin |
| Cancel (before pickup only) | the volunteer; or the recipient, the donor or an admin with a reason | the reserving organization; or the donor or an admin with a reason |

`DONOR_DELIVERY` exists in the database but is not offered yet: no screen or service method creates it.

## The lifecycle

```
ASSIGNED --pick up--> PICKED_UP --delivery confirmed--> DELIVERED
   |                      |
   | cancel               | fail
   v                      v
CANCELLED               FAILED            (also ASSIGNED --fail--> FAILED)
```

`AssignmentTransitions` is the single source of truth. DELIVERED, FAILED and CANCELLED are final; a closed
assignment stays as history and a new one is created for a reassignment. **Cancelling is possible only before the
food is collected**: once it is on the road the only ways out are delivery or failure.

What each step does to the donation and the reservation:

| Event | Assignment | Donation | Reservation |
| --- | --- | --- | --- |
| accepted | ASSIGNED | RESERVED | ACTIVE |
| picked up | PICKED_UP | RESERVED to PICKED_UP | ACTIVE |
| delivery confirmed | DELIVERED | PICKED_UP to COMPLETED | FULFILLED |
| cancelled (before pickup) | CANCELLED | stays RESERVED | stays ACTIVE, the pickup is back on the board |
| failed (before pickup) | FAILED | stays RESERVED | stays ACTIVE, the pickup is back on the board |
| failed (after pickup) | FAILED | PICKED_UP to EXPIRED (collected but not delivered) | CANCELLED, with the reason |

Every transition records the time and the authenticated actor: the time on the assignment (`assigned_at`,
`picked_up_at`, `delivered_at`, `closed_at`), the actor who closed it (`closed_by_user_id`), the person who
confirmed the delivery and the quantity (`delivery_confirmations`), and an entry in `audit_logs`
(`PICKUP_ASSIGNED`, `PICKUP_SELF_COLLECTION`, `PICKUP_PICKED_UP`, `PICKUP_CANCELLED`, `PICKUP_FAILED`,
`HANDOVER_CODE_CREATED`, `HANDOVER_CONFIRMED`, `DELIVERY_CONFIRMED_SELF`).

## The pickup board and claiming a task

The board lists reservations that are ACTIVE, whose food is still RESERVED and before its deadline, and that have
no open assignment; the most urgent first. Volunteers see **cities only**. The exact pickup and delivery
addresses and the phone numbers appear after a volunteer accepts, and disappear when the pickup closes.

Accepting one pickup, in one transaction:

1. The volunteer's row is locked, so their own requests run in turn (the limit of active pickups, default 3, stays exact).
2. The reservation's row is locked (`SELECT ... FOR UPDATE`).
3. If the same volunteer already holds it, that assignment is returned (a double click is harmless); if someone
   else holds it, "taken by someone else".
4. The reservation and donation state and the deadline are checked again, then the assignment is inserted.
5. The partial unique index `uq_pickup_assignments_one_open` (one open assignment per reservation) is the last
   line of defence.

Two volunteers cannot both win: the second waits for the reservation lock, then finds an open assignment.
All changes lock rows in the same order (user, reservation, assignment, token) so concurrent requests cannot
deadlock, and donation status changes are single conditional `UPDATE ... WHERE status = <expected>` statements.

Releasing a reservation (Phase 5) works with this: a pickup that has **not** collected the food is cancelled
together with the reservation ("The reservation was released"); once the food is **picked up** the release is
refused.

## QR handover

When the volunteer reaches the recipient, they press "Make a delivery code". The recipient scans it with a phone
and confirms what it received.

- **What the QR code contains:** only a link, `<base>/recipient/handover/<token>`. The token is 256 random bits from
  the operating system's secure random generator (43 URL-safe characters). It carries no name, id, address or food
  detail; it is a random lookup key.
- **How it is stored:** only the SHA-256 hash is stored (`handover_tokens.token_hash`). The token is shown once to the
  volunteer and is never written to the database or the audit log in readable form.
- **Short-lived:** valid for 30 minutes by default (`mealrelay.pickups.handover-code-minutes`).
- **Single-use:** confirming marks the token used (`used_at`, `used_by_user_id`); a second attempt, even at the same
  moment, is refused. The token row is locked while it is used.
- **Replaced by a newer one:** making a new code revokes the previous one (`revoked_at`). A unique partial index
  allows only one live token per assignment.
- **Scanning does nothing by itself.** The link opens a page that shows what is being handed over; nothing changes
  until the recipient submits the form (a POST with a CSRF token). The page is for signed-in verified recipients of
  the reserving organization; anyone else gets the same neutral "not valid for your organization" message, which does
  not reveal that the code exists.
- **Quantity:** the recipient states what it actually received (more than zero, at most what was listed, up to 3
  decimal places). This confirmed quantity, not the listed one, is what impact figures use (Phase 8).
- **No outside services:** the QR image is drawn on the server (ZXing core) and embedded as a `data:` image, so the
  token is never sent to a QR-code website. The security policy allows `img-src 'self' data:`.
- **The link in the QR:** it uses `mealrelay.pickups.public-base-url` if set (for example
  `https://mealrelay.example`), otherwise the address of the volunteer's own request. Set it in production.
- **Referrer policy** is `same-origin`, so the token in the address is not sent to other websites.

### Scanning it

The recipient has two ways to read the code, and a paste fallback:

- **The in-app scanner** (`/recipient/scan`, "Scan delivery code" in the menu and on the reservation page once the
  food is on its way). It opens the device's camera, finds the QR code with the browser's `BarcodeDetector` or the
  bundled jsQR library (`static/js/vendor/jsQR.js`, Apache-2.0, served from this site), and sends the text to
  `POST /recipient/scan`. Browsers allow the camera only on **https** pages or on `http://localhost`, so on a phone
  over plain `http://<network address>` use the phone's own camera app instead.
- **The phone's camera app** scans the QR code and opens the link. For that the link must be reachable from the phone:
  set `mealrelay.pickups.public-base-url` (in `.env`: `MEALRELAY_PICKUPS_PUBLIC_BASE_URL=http://<this computer's Wi-Fi
  address>:8080`). Without it the link says `localhost`, and the volunteer's page warns about that. Both devices must be
  on the same network, and some networks (campus Wi-Fi, for example) block devices from reaching each other.
- **Paste** the link (or just the code) into the box on the scanner page.

`POST /recipient/scan` takes only the 43-character token out of whatever it is given (`HandoverTokens.extract`) and always
redirects to this site's own `/recipient/handover/<token>`, so a link to another website is never followed. Scanning
changes nothing by itself; the handover is confirmed on the next page.

If the recipient collected the food itself there is no QR code: the same organization is on both sides, so it
confirms the delivery directly in the app.

## Failure and reassignment

- A volunteer who cannot do the pickup cancels it (reason optional). It returns to the board and another volunteer can accept.
- If the pickup attempt fails before collection (nobody at the donor, for example) the volunteer marks it failed with a
  reason; the reservation stays and the pickup returns to the board.
- If the food was collected but could not be delivered, the volunteer marks it failed with a reason. The reservation is closed
  and the donation ends as EXPIRED (it cannot go back on the shelf).
- The recipient, the donor or an admin can remove a volunteer before pickup, but must give a reason.
- Repeating the same cancel or fail is harmless for the same person; another person is told it is already closed.

## Privacy

| Who | Sees |
| --- | --- |
| Volunteer (board) | city, food details, recipient organization name and city |
| Volunteer (own open pickup) | both addresses, the donor's and the recipient's phone numbers |
| Volunteer (closed pickup) | cities only |
| Donor | the pickup address, the recipient's phone and city, progress; not the recipient's address |
| Recipient | its own address, the pickup address while the pickup is open, the donor's phone while it is open |

## Settings

| Setting | Default | Meaning |
| --- | --- | --- |
| `mealrelay.pickups.max-active-per-volunteer` (`MEALRELAY_PICKUPS_MAX_ACTIVE_PER_VOLUNTEER`) | 3 | active pickups one volunteer may hold |
| `mealrelay.pickups.handover-code-minutes` (`MEALRELAY_PICKUPS_HANDOVER_CODE_MINUTES`) | 30 | how long a QR code works |
| `mealrelay.pickups.public-base-url` (`MEALRELAY_PICKUPS_PUBLIC_BASE_URL`) | empty | address recipients' phones open |

## Known limits

- No GPS tracking and no maps (the plan excludes them in this phase). Volunteers get addresses, not routes.
- Only volunteer pickups and recipient self-collection are offered; donor delivery is not.
- The recipient cannot reject a delivery (disputes) in the app; it can only confirm a smaller quantity. The
  `REJECTED` and `DISPUTED` delivery statuses exist in the database for later.
- A volunteer is any enabled VOLUNTEER account; there is no vetting, vehicle or availability profile yet.
- Pickup events notify the other parties and reserved food past its deadline expires automatically (Phase 7, see [notifications.md](notifications.md)), but food that is already on the road never expires and has no transit time limit: nothing warns when a delivery takes very long.
- No admin pages for pickups; admins can cancel or fail one in the service layer only (Phase 8).
- The in-app scanner was tested by decoding the server's real QR image with the same library it uses, and by automated tests of
  the pages and the scan endpoint, but **not** with a physical camera or in a browser by a person.

## Update (Phase 9.5): the code is no longer part of a request address

The QR link is now `/recipient/handover#<token>`. The part after `#` is never sent to the server by a browser, so the
one-time token is no longer in a reverse proxy's access log, the server log or a `Referer`. The landing page
(`/recipient/handover`) reads it with a small script, removes it from the address bar and sends it to the server in a
form (`POST /recipient/handover/preview`, request body). If the recipient is signed out when the camera opens the link,
the sign-in page keeps the code in that tab's session storage and the landing page picks it up after sign-in. The
in-app scanner and the paste box also post the code in a body, and the confirmation page is the answer to that post
(not a redirect to an address that holds the token). The old `/recipient/handover/<token>` address no longer exists;
pasting an old-style link still works because only the token is taken from it. The browser fragment behaviour across
the sign-in redirect was not tried on a real phone.

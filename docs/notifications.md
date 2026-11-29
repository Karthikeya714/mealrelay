# Notifications, reminders and automatic expiry (Phase 7)

This phase keeps people informed and processes deadlines without anyone checking by hand. It has four parts:
the notification center, notifications for important events, deadline reminders, and scheduled expiry.
All of it runs in the services (`NotificationService`, `ExpiryService`, `ReminderService`,
`NotificationDispatcher`), not in controllers or templates.

## The notification center

Every signed-in role has `/notifications` (the bell in the navigation bar, with a count of unread ones). It lists
the person's own notifications, newest first, with a link to the page the event is about, "Mark read" for one and
"Mark all as read". A person can only ever see and change their own: the user comes from the session, and someone
else's notification looks exactly like a missing one (404). Notifications show text only and are escaped; a link is
always a path on this site (a database rule rejects anything else).

## Who is told what

The person who caused an event is never notified about it. Messages carry the donation title and organization
names, never addresses, phone numbers, reasons typed by users, or handover tokens.

| Event | Notified |
| --- | --- |
| Donation reserved | the donor |
| Reservation released by the recipient | the donor |
| Reservation released by the donor or an admin | every user of the reserving organization |
| Release that also cancels a volunteer's pickup | that volunteer |
| Volunteer accepts a pickup | the donor and the recipient organization |
| Recipient collects it itself | the donor |
| Food picked up | the donor and the recipient organization |
| Volunteer withdraws | the donor and the recipient organization |
| Volunteer removed by the recipient, donor or admin | that volunteer |
| Pickup or delivery failed | the donor, the recipient organization and the volunteer |
| Delivery confirmed | the donor, the volunteer and the confirmer's colleagues |
| Donation expired | the donor; if it was reserved, also the recipient organization and any volunteer |
| Deadline reminder | the recipient organization and the assigned volunteer |

"Recipient organization" means every enabled user of that organization. Notifications are written **in the same
database transaction** as the event, so one exists if and only if the other happened: a refused or rolled-back
action leaves no notification behind.

## Reminders

Reserved food whose pickup deadline is within the reminder window (default one hour) and has not been collected
triggers a reminder to the recipient organization's users and to the assigned volunteer (a volunteer who has already
collected the food is not reminded). A volunteer who accepts after the first reminders still gets their own.

**Once only:** each reminder has a unique key (`reminder:<reservation>:<user>`) and is created with
`INSERT ... ON CONFLICT DO NOTHING`, so running the job every minute, twice at once, on two servers, or after a restart
never repeats a reminder.

## Automatic expiry

A scheduled job expires donations that passed their pickup deadline without being collected:

| Donation is | What happens |
| --- | --- |
| AVAILABLE and past its deadline | becomes EXPIRED |
| RESERVED and past its deadline, not picked up | becomes EXPIRED; the reservation is closed as EXPIRED ("The pickup deadline passed"); a volunteer who has not collected is released (assignment CANCELLED); everyone involved is notified |
| PICKED_UP or COMPLETED | **never touched**, however late. Food that was handed over stays handed over |
| DRAFT, CANCELLED, REJECTED, EXPIRED | not touched |

The system is the actor (`audit_logs.actor_user_id` is empty) and each expiry is audited (`DONATION_EXPIRED`,
`RESERVATION_EXPIRED`).

**Why this is safe**
- The decisive step is one conditional `UPDATE ... WHERE status IN ('AVAILABLE','RESERVED') AND pickup_deadline <= now`.
  Food that was picked up or delivered a moment earlier no longer matches, so it cannot be expired.
- Locks are taken in the same order as every pickup step (reservation, then assignment), so expiry and a volunteer's or
  recipient's action on the same donation run one after the other; whichever commits first wins and the other sees the result.
- Each donation is handled in its **own transaction**: a failure on one does not stop the others.
- Nothing is remembered in memory. The work is found in the database each run, so the job is **safe to repeat and
  safe across restarts**; after downtime it simply catches up. Two servers can run it together: the second finds nothing to do.
- Releasing a reservation after the deadline (Phase 5) still works and expires the donation, so the two paths agree.

## Delivery status, attempts and retries

Every notification has a delivery status (`PENDING`, `DELIVERED`, `FAILED`), a count of attempts, the time of the last
attempt and the time of the next one. A background step (`NotificationDispatcher`) delivers the pending ones through the
registered **channels**. In-app is the only built-in channel (`InAppChannel`): the row is the message, so it always succeeds,
and a notification is visible in the center as soon as it exists, whatever its delivery status.

- **Success:** `DELIVERED`, attempts recorded.
- **Transient failure** (a channel reports a passing problem, or throws an unexpected error): it stays `PENDING` and is tried
  again after a wait that **doubles** each time (30 s, 1 min, 2 min, ... up to one hour). After 5 attempts (configurable) it
  becomes `FAILED`.
- **Permanent failure:** `FAILED` at once.
- **Safe to repeat:** each notification is delivered in its own transaction under a row lock that skips rows another worker
  already holds (`FOR UPDATE SKIP LOCKED`), and one that is not pending or not yet due is left alone. A notification is
  never delivered twice by two workers, and one failing never blocks the others.

**Adding email (or SMS).** Implement `NotificationChannel` (`name()` and `deliver(Delivery)`, throwing `DeliveryException`
to say whether a failure is transient or permanent) and register it as a Spring bean. The dispatcher uses every channel
bean, retries transient failures and records the attempts. A retry delivers to every channel again, so a channel must be
safe to call twice for the same notification (use `Delivery.notificationId()` as the idempotency key). **No email sender is
included**, so no email is ever sent and none of that is claimed to work.

## Settings

All optional (`mealrelay.scheduling.*`, or the environment variable form, for example `MEALRELAY_SCHEDULING_INTERVAL`):

| Setting | Default | Meaning |
| --- | --- | --- |
| `enabled` | `true` | `false` turns the background jobs off (tests do) |
| `interval` | `60s` | pause between runs |
| `initial-delay` | `15s` | wait after startup before the first run |
| `batch-size` | `100` | donations or notifications handled per round |
| `reminder-lead` | `1h` | how long before the deadline reserved food gets a reminder |
| `max-delivery-attempts` | `5` | tries before a notification is marked `FAILED` |
| `retry-base-delay` / `retry-max-delay` | `30s` / `1h` | first wait, doubled each time, up to the maximum |

Durations accept `30s`, `5m`, `1h` or `PT1H`. Invalid values stop the application at startup with a clear message.

## Testing

Time is controllable: tests replace the application's `Clock` with a `MutableClock` and move it, so deadlines, expiry,
reminder windows and retry delays are checked without waiting. Tests cover each event and who is told, reminder windows
and once-only behaviour, expiry rules (including food that was picked up or completed), repeat runs, delivery success,
transient and permanent failure, backoff, giving up, and the notification center's authorization. Concurrency tests use
real threads and commits: several expiry runs at once expire each donation exactly once, several dispatchers deliver each
notification exactly once, and an expiry racing a release leaves one consistent outcome.

## Known limits

- In-app only. There is no email, SMS or push channel (the interface for one exists).
- A notification is not sent to volunteers when a new pickup appears on the board; they use the board.
- Notifications are never deleted automatically; there is no retention rule yet.
- The reminder is sent once, at the first run inside the window; there is no second, closer reminder.
- Expiry and reminders are as punctual as the scheduler interval (default one minute).
- Notification text is English only, and times use the single installation time zone (`APP_TIME_ZONE`).
- A person is not told when a donation they were never part of (for example a listing nobody reserved) is cancelled by its donor.
- There is no admin page for notifications or for failed deliveries (Phase 8).

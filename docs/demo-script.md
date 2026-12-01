# Demonstration script (about 10 minutes)

A walk through the whole food-rescue flow with the demo data. Start the application first
(`docker compose up --build`, see [deployment.md](deployment.md)). All accounts are fictional and share the password you
set in `MEALRELAY_DEMO_PASSWORD`.

| Role | Email | Organization |
| --- | --- | --- |
| Administrator | `demo.admin@example.org` | |
| Donor | `green.table@example.org` | Green Table Restaurant |
| Donor | `sunrise.bakery@example.org` | Sunrise Bakery |
| Recipient | `hope.kitchen@example.org` | Hope Community Kitchen (verified) |
| Recipient | `city.shelter@example.org` | City Shelter Trust (verified) |
| Volunteer | `ravi.volunteer@example.org` | |

Use separate browser profiles or private windows so each role can stay signed in. The data already contains one
**confirmed delivery** (bread, delivered to the shelter), one **reservation waiting for a volunteer** (the biryani, held
by the kitchen) and two **available** listings.

## 1. The donor's side (2 min)

1. Sign in as **Meera** (`green.table@example.org`). The dashboard counts listings per status.
2. Open **New donation** and look at what a donor must give: quantity and unit, preparation time, storage, handling
   notes, allergens, pickup deadline. Save it as a draft, then **Publish**: publishing is refused without handling and
   allergen information.

## 2. The recipient finds and reserves food (2 min)

1. Sign in as **Daniel** (`city.shelter@example.org`). *Recipient home* shows ranked matches, each with a 0 to 100
   score. Open **Why is this recommended?**: the reasons are listed (distance, quantity, urgency, category, storage).
2. Open a donation and **Reserve this donation**. The exact pickup address appears only now.
3. Say that no other organization can claim it. Sign in as **Sana** in another window and try to reserve the same
   listing: she is told it is already reserved.

## 3. The volunteer delivers it (3 min)

1. Sign in as **Ravi** (`ravi.volunteer@example.org`). The **Pickup board** shows cities only (privacy).
2. **Accept** the biryani pickup (reserved by Hope Community Kitchen). Both addresses are now visible.
3. Press **I have picked up the food**. Optionally press **Start sharing** to share your live location (the browser asks
   for permission).
4. As **Sana**, open the reservation and **Track the delivery**: a map with the volunteer's position and an arrival
   estimate (road-based when the routing service answers, otherwise labelled as a rough estimate).
5. As Ravi press **Make a delivery code**. As Sana scan it (**Scan delivery code**) or paste the link, enter the quantity
   really received, and confirm. The code works once and expires after 30 minutes.

## 4. The administrator's view (2 min)

1. Sign in as **the administrator**. The dashboard shows only **confirmed** deliveries, per unit, and never adds
   different units together. Open **See every confirmed delivery**.
2. **Verify organizations**: new recipient organizations wait here as pending; only verified ones can reserve.
3. **Audit log**: who did what and when, including the reservation and the delivery you just made.
4. **Accounts** and **Complaints**: suspend an account, review a complaint a participant raised from a donation page.

## 5. Account security (1 min)

1. Under **Account security** turn on two-factor sign-in with an authenticator app, and save the recovery codes.
2. Sign out and sign in again: the second step asks for the code.
3. **Forgot your password?** in demo mode prints the reset link in the application log
   (`docker compose logs app`); a real deployment sends it by e-mail.

## What to point out

- One winner, even under concurrent requests (the concurrency tests use real threads against PostgreSQL).
- Every state change is validated on the server and recorded in the audit log.
- Impact numbers come only from confirmed deliveries; nothing is estimated and presented as verified.
- Limitations are listed honestly in the [README](../README.md#known-limitations).

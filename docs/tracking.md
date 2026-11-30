# Live tracking of a delivery (Phase 8.5)

A volunteer who is carrying food can share their position, and the receiving organization sees it on a map with an
estimated arrival time.

## Rules

| | |
|---|---|
| Who can send a position | the volunteer holding that pickup, only while the food is **on the way** (PICKED_UP), only after pressing **Start sharing** |
| Who can see it | people of the **receiving organization**, only while the food is on the way. A pickup that is not theirs answers 404, like a missing one. Donors and administrators do not see positions |
| What is kept | the **latest position only** (one row per pickup, `volunteer_locations`), no history |
| When it is deleted | when the volunteer presses Stop, when the delivery is confirmed, fails or is cancelled, and after `retention-minutes` (default 120) if a device simply stops sending |
| Logging | positions are never written to the log |
| Sending rate | the page sends at most every 10 s; the server stores at most one position per `min-update-seconds` (default 5) per pickup |

The browser asks the volunteer for location permission only when **Start sharing** is pressed. A web page cannot send
a position from the background, so the volunteer must keep the page open and the screen on. If sharing stops, the
recipient sees "last seen ... ago" and **no arrival time** (after `live-seconds`, default 120).

## The arrival time

* **Road estimate** (`ROAD`): the driving route from the volunteer's last position to the organization's map position,
  from an [OSRM](https://project-osrm.org) server, without traffic. The two coordinates are sent to that server (the
  public demo server by default; it is for light use, so self-host one for real traffic).
* **Rough estimate** (`ROUGH`): if the routing server cannot be reached or routing is off, the straight-line distance
  times `detour-factor` (1.4) at `fallback-speed-kmh` (25). It is labelled "Rough estimate".
* A route is reused for `eta-cache-seconds` (30) per pickup, so a page polling every 10 s does not flood the server.
* No arrival time if the organization has no map position (its address could not be located) or the position is old.
* Estimates are not promises.

## Settings (`mealrelay.tracking.*`)

`routing-enabled` (true), `routing-base-url`, `user-agent`, `routing-timeout-seconds` (4), `min-update-seconds` (5),
`live-seconds` (120), `retention-minutes` (120), `eta-cache-seconds` (30), `fallback-speed-kmh` (25),
`detour-factor` (1.4). Set `routing-enabled: false` to never call a routing server.

## Map tiles

The map uses OpenStreetMap tiles through Leaflet (vendored in `static/js/vendor` and `static/css/vendor`). The
content security policy allows images only from this site, `data:` and `https://*.tile.openstreetmap.org`. The tile
servers see the recipient's IP address and the map area; the page sends the site origin as referrer, as the tile usage
policy asks. The public tile servers are for light use; use a tile provider for production.

## Not covered

* No tracking before the pickup (while the volunteer drives to the donor) and none for recipient self-collection.
* Checked with automated tests, a fake routing server and one real call to the public OSRM server for the answer format.
  The position sending and the map were **not** tried with a phone that is moving, and not looked at in a browser.
* No notification such as "volunteer is nearly there".

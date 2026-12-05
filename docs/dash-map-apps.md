# Waze NMAX and Google Maps NMAX on the dash

How NmaxConnect gets a live map and navigation data from the two patched apps and draws them on the dash. The apps are installed by the in-app patcher (`core/patcher`). The dash link itself is in `docs/bike-protocol.md`.

| | Waze NMAX | Google Maps NMAX |
|---|---|---|
| Package | `com.lampp.wazenmax` | `app.morphe.android.apps.maps.nmaxconnect` |
| Made from | Waze from the Play Store (5.27.0.1) | Google Maps from the Play Store (26.45), with MicroG-RE inside |
| Bind action | `com.lampp.nmaxconnect.waze.action.BIND` | `com.lampp.nmaxconnect.gmaps.action.BIND` |
| AIDL | `IWazeDash`, `IWazeDashListener` | `IGmapsDash`, `IGmapsNavListener` |
| App-side client | `core/wazemod/WazeNmaxClient` | `core/gmaps/GmapsModClient` |
| Frame source | `core/map/WazeDashRenderer` | `core/map/GmapsDashRenderer` |

The AIDL files are in `app/src/main/aidl/com/lampp/nmaxconnect/`. The patches are in [nmax-patches](https://github.com/lamphung-phuc/nmax-patches). The manifest `<queries>` lists both packages and both bind actions.

## Dash map choice

`DashMapSource` is `OSM`, `WAZE`, `GMAPS` or `AUTO` (Settings → Map). `DashStreamer.run` picks the renderer:

- **OSM:** our own MapLibre map (`DashMapRenderer`).
- **WAZE / GMAPS:** the patched app's map. If the app is not installed or not bound, the dash falls back to OSM.
- **AUTO:** the app that is navigating; when neither is, the last one that did, and OSM until either navigates (`DashApps.kt`). A place picked on the dash goes to the app used last.
  - Waze NMAX's navigating state comes from its service; Google Maps NMAX's from its patch (`GmapsModClient.navigating()`, no surface needed, true through a reroute), with Maps' navigation notification only as the fallback for a patch without the data API. A stop counts after 10 s.
  - The app that started most recently gets the dash. While the other one still navigates, `BikeLinkService` posts "<app> is still navigating" (tap opens it); it goes when that app stops or the link service ends. Its "End that trip" action (`EndOtherTripReceiver`) calls that app's `stopNavigation()` through the binding Auto already holds.
  - Our own navigation runs under AUTO too (Navigate tab → "Navigate here with OpenStreetMap"): the dash shows the OSM map with our route. If Waze NMAX or Google Maps NMAX starts navigating meanwhile, it takes the dash and our trip ends (`MapBikeBridge.endMapWhenDashAppNavigates`).
  - Maps' patch has one listener slot: `GmapsModClient` clears it only when neither the dash session nor `navigating()` uses it.

Trips that start on the phone follow the same app (`core/map/DashAppTrips`): a place picked on the dash, a shared place, a map link (`geo:`, Google Maps links, short links resolved first) or a trip shortcut goes to the dash app (under AUTO the last one, then whichever is installed) as `google.navigation:q=…&mode=l` or `waze://?ll=…&navigate=yes` (`?q=…` for a place name). A trip shortcut's stops are dropped. With OSM, or no patched app installed, our own map takes it.

## Binding

1. The client finds the host with `queryIntentServices` on the bind action and accepts only its own package name.
2. The patched app's service checks the caller: only package `com.lampp.nmaxconnect` may bind.
3. There is no consent screen.
4. `getApiVersion()` is transaction 1 in both interfaces.

### `IWazeDash`

| Code | Method |
|---|---|
| 1 | `getApiVersion()` |
| 2 | `getSnapshot()`: the latest navigation `Bundle` |
| 3, 4 | `registerListener` / `unregisterListener` (`IWazeDashListener.onUpdate(Bundle)`, one-way) |
| 5 | `attachDashSurface(surface, width, height, densityDpi)` |
| 6 | `detachDashSurface()` |
| 7 | `isDashShown()` |
| 8 | `report(type)`: drop a Waze report where the rider is |
| 9 | `zoom(zoomIn)` |
| 10 | `stopNavigation()` (API 4): ends Waze's trip (`NativeManager.stopNavigationNTV` on the main thread) |

### `IGmapsDash`

| Code | Method |
|---|---|
| 1 | `getApiVersion()` |
| 2 | `attachDashSurface(surface, width, height, densityDpi)` |
| 3 | `detachDashSurface()` |
| 4 | `setNavListener(IGmapsNavListener)` (`onNav(Bundle)`, one-way) |
| 5 | `isMapOnDash()` |
| 6 | `zoom(zoomIn)` |
| 7 | `stopNavigation()` (API 5): fires the one action ("Exit navigation") of Maps' own `category=navigation` notification |

## Frames

1. The app creates an `ImageReader` at the dash size and passes its `Surface` to `attachDashSurface`.
2. The patched app draws its map into that surface instead of the phone's. It keeps drawing with the phone screen off.
3. Each image is cut to the dash frame, gets the dash cards drawn over it (`DashHud`), and is encoded as JPEG quality 70.
4. `DashStreamer` sends the JPEG ACK-paced, one frame in flight (`docs/bike-protocol.md` §4.3).
5. The cards and the preview are the same as for the OSM map. Waze NMAX wears its own layout (`AppSettings.wazeLayout`); Google Maps NMAX and the OSM map share the standard one (`dashLayout`). Map type and Map details only drive the OSM map. Waze draws its own map pins; the scale of the pin is reduced for the dash density.

The map moves to the dash only while the app is navigating and the rider has not taken it back to the phone:

- **Waze NMAX:** `isDashShown()`.
- **Google Maps NMAX:** `isMapOnDash()`. Maps shows a cast button while the dash is attached and Maps navigates. The rider taps it to keep the map on the phone. The app polls `isMapOnDash()` about once a second.

Until then the dash shows a card: the app's logo, "map is on your phone" or "appears when you start navigating".

## Navigation data

Both apps push a `Bundle` with the same keys, parsed by `WazeSnapshot.of(bundle)` (`core/wazenmax/WazeSnapshot.kt`). Waze pushes when its data changes; the Maps hook runs about once a second while Maps guides.

| Key | Meaning |
|---|---|
| `navigating` | A route is being followed. Stays true through reroutes. |
| `turn`, `then_turn` | Next turn and the one after, as Waze turn codes (`WazeArrows`) |
| `turn_distance_m` | Metres to the next turn |
| `next_street` | Street of the next instruction |
| `current_street` | Street the rider is on |
| `eta_clock`, `eta_minutes`, `remaining_m` | Arrival time, minutes left, metres left |
| `speed`, `speed_limit`, `overspeed` | Rider speed, Waze's limit (0 = unknown), over-limit flag |
| `lanes[]` | Lane arrows: `directions` and `recommended` bitmasks |
| `alerts[]` | Up to 3, nearest first: `type`, `distance_m`, `value`, `icon` (a bitmap of Waze's own picture) |

`WazeCards` and the Maps path turn the snapshot into `DashCards`: turn banner, speedometer, alerts, trip card, lanes.

### Waze NMAX

- The snapshot is built by hooking Waze's JNI callbacks (turns, distances, ETA, street, alerts, position, speed). Their names survive Waze updates.
- Alert types: 3 red-light camera, 8 speed-limit change (`value` = new limit), 40 phone camera. Any other alert is 0. Police and speed-camera icon names are not mapped yet.
- When the vehicle is Motorcycle, the dash's `speed_limit` and `overspeed` use a cap: above 80 becomes 70, 71 to 80 becomes 60.
- The app also gets Waze's lane list, the average-speed zone and traffic jams on the route.

### Google Maps NMAX

- The patch reads Maps' navigation state (route, current step, metres and seconds to the step, metres and time remaining, on-route flag) and maps its enums by name to the same keys.
- While rerouting, the distances are -1 and the last snapshot stays. No update for 10 s, or a completed route, sends `navigating=false`.
- If the data API fails, the app falls back to Maps' navigation notification (`core/gmaps/GmapsNotification`), which gives worded text only.
- No speed limit or camera data.

## Dash buttons

- **Zoom:** the handlebar + and − call `zoom(in)`. Waze zooms its map through its native zoom. Maps has no callable zoom, so the patch sends a two-finger pinch to the map view; Maps keeps that zoom until the next maneuver.
- **Waze reports:** with the zoom buttons shown, pressing + or − twice drops a Waze report (police, traffic jam, accident or hazard), chosen per button in Customize dash. A single press zooms once no second press comes.
- **Home, Work and favourites** picked on the dash start navigation in the app that is on the dash.

## Patch options (Google Maps NMAX)

In Maps' own Settings → NMAX patch:

- Keep upright on the dash (default on): Maps stays in portrait while the dash has the map, so a rotation does not move the camera.
- Disable picture-in-picture (default on).

## Open items

- Waze: ride-check the limit-change alert, police and speed-camera icon names, and the motorbike cap on a road signed above 70.
- Waze: the "traffic light ahead" alert with a distance is not rebuilt. Traffic lights already show on Waze's map.
- Waze: lane left/right assumes a negative angle is left; check `WazeNmaxNav` "lane angles:" in a ride log.
- Waze: the end of a route (`navigating` false on arrival) is not checked on a ride. The destination-clear callback also fires before every reroute.
- Both: screen-off rendering on a long bike ride (Doze, battery limits).
- Maps: lanes are not in the snapshot yet.
- Maps: a dash attached while Maps is already stopped does not wake it.
- Both: every Waze and Maps update renames obfuscated code. The patches find their targets by structure and fail the build when one is missing, so each new version needs a build and a smoke test.

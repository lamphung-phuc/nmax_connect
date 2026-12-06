# Changelog

## Unreleased

### Navigate
- The Waze NMAX and Google Maps NMAX buttons on the map show the app's icon across the whole button.
- Tapping the locate button after closing a place card no longer slides your blue dot in from the place; it stays where you are while the map moves back.
- Picking the NMAX car icon in Waze NMAX (Settings → Map display → Car icon) now shows the bike on the map instead of the car picked before it. Waze NMAX needs an update from Settings → Map.
- Google Maps NMAX and Waze NMAX no longer show navigation over the lock screen, since the dash shows the map. Turn it back on in Maps (Settings → NMAX patch → Hide navigation on the lock screen) or Waze (Settings → Lock screen navigation). Both apps need an update from Settings → Map.
- The app no longer keeps a hidden log of every Navigate trip on the phone.
- The dash's bottom bar no longer shows just "Road" after it comes back to the map (from a notification, call or menu screen): the road name is sent again.

### Bike link
- Opening Google Maps NMAX or Waze NMAX with the bike on now starts NmaxConnect in the background (just its notification, no screen), when auto connect is on. Both apps need an update from Settings → Map.
- Rides now keep their route on the map when you ride with only Google Maps NMAX or Waze NMAX open: those apps pass their GPS to NmaxConnect's ride log. Both apps need an update from Settings → Map.
- On Xiaomi phones the permissions list (first start and Settings) has an Autostart row that opens MIUI's Autostart list: with it off, the bike powering on can't wake NmaxConnect.

### Dash
- The dash preview on the Dash tab stays in view while you scroll, and the pencil at its corner opens Customize dash. Tachometer and Map now sit under the preview: Tachometer shows Map only and the gauge styles as pictures, two per row, and Map shows your layouts and the templates. The gauge stays on when you pick a layout, and Customize dash shows it, with the cards moved inside its map window. Layout pictures show only the cards and map. The Standard template is gone from the Google Maps NMAX and OpenStreetMap side.
- The Dash tab's template pictures no longer show the Waze map when Google Maps NMAX or OpenStreetMap is picked.
- The City Ride and Classic templates leave the arrival time off the trip card, since the dash's bottom bar already shows it.
- Waze NMAX now keeps a dash layout of its own, apart from Google Maps NMAX and OpenStreetMap, so switching apps no longer carries the other app's cards over or shows your layout as "Unsaved". With Dash map on Auto, a Waze NMAX | Google Maps NMAX switch on the Dash tab picks which layout to customize, and the map type and map details options only show when the layout is used on the OpenStreetMap map.
- The Dash tab has Map and Tachometer tabs. Tachometer puts an RPM gauge along the dash's left side and top, the map and turn card in the middle, and air temperature, engine temperature and battery on the right.

### Dash map
- Installing or updating Waze NMAX and Google Maps NMAX from Settings → Map now downloads the apps already patched, so it takes only as long as the download, shown as one progress bar; NmaxConnect itself is smaller. Because these apps are signed with a new key, the first update asks you to uninstall the old app once; its settings start fresh.
- When the bike powers back on during a ride (after a stop), the dash keeps the phone's GPS, so the Google Maps NMAX speed no longer sticks at "--" and the OpenStreetMap map keeps moving.
- Google Maps NMAX now gives the dash its own GPS speed, so the speed shows even when NmaxConnect was not opened before the ride. Its navigation arrow is smaller, about the size of the OpenStreetMap arrow, on the dash and the phone. Waze NMAX keeps the car icon you picked (Arrow by default) when your vehicle is Motorcycle, instead of always showing the motorbike. Update both apps from Settings → Map.
- The "still navigating" notification now has End that trip, which ends the other app's navigation without opening it (Waze NMAX and Google Maps NMAX need an update from Settings → Map).
- When a newer Waze NMAX or Google Maps NMAX is ready, the app itself says so and opens NmaxConnect's Settings to update it (both apps need an update from Settings → Map first).
- NmaxConnect checks for its own updates each time you open it, and still finds them when GitHub is busy.
- With Dash map on Auto, the Navigate tab now offers "Navigate here with OpenStreetMap" for a trip on NmaxConnect's own map; if Waze NMAX or Google Maps NMAX starts navigating, it takes the dash and that trip ends.
- With Dash map on Auto, Google Maps NMAX now takes the dash without dash notification access, and a long Maps reroute no longer hands the dash to Waze NMAX for a moment. When both apps navigate, a notification says which one is still guiding in the background; tap it to open that app and end its trip. If Waze NMAX closes mid-trip, the dash no longer stays on it. Navigate help explains how Auto picks the app.

### Map
- With Dash map on Auto, places you share, map links and trip shortcuts now open in Waze NMAX or Google Maps NMAX (a shortcut's stops are left out), and the Navigate tab shows our own map when neither app is installed. "Switch to OpenStreetMap" now asks first.
- With no signal, picking a destination now shows a route from the downloaded country (a car route off the expressways) instead of nothing.
- Map settings and offline maps now open from the gear at the right end of the Navigate tab's search bar (Settings keeps only Dash map), with the offline map of your area at the top (it replaces "Download an area"), and the Maps and navigation settings pages share the look and font of the rest of Settings, with far less text.
- During guidance the map and arrow no longer swing into a turn you have not taken: they wait until your GPS heading shows you turned, and if you ride straight past the turn the arrow leaves the route line instead of sticking to the corner.
- When you arrive, the Navigate tab now shows only the arrival card, not the route planner and old route choices from before the trip.
- Tapping Navigate connects to the bike again if the app gave up waiting while you planned the route, and the link stays up for the whole trip, so you no longer go back to Home to connect.
- The phone does less work on each GPS fix while it drives the dash map and the Navigate tab.
- The Navigate tab now speaks and shows Vietnamese on a Vietnamese phone: menus, route sheet, turn banners and spoken directions ("Sau 200 mét, rẽ trái vào …").
- No speed limit is shown from the app's own map any more, on the dash card or in the Navigate tab's speed box: the limits were estimates and could be wrong. With Waze NMAX the dash still shows Waze's own limit. Your saved dash layouts keep everything else.
- A place shared to the app before the phone has a location now finds its route as soon as the first fix arrives, instead of staying on "Finding the best route…".
- After you tap Start, a short animation covers the map: a bobbing motorbike kicking up dust while light grey houses, trees and mountains roll past one at a time until navigation is ready, so the route list no longer flashes before the drive.
- New setting, Navigate on the dash only: while the bike is linked, a drive's map shows only on the dash and the phone shows the riding animation, with Show map and End navigation buttons.
- Navigation now ends when you are within 10 m of your saved pin, even when the route stops short of it (a home down an alley), but not from across the road while the route still has a U-turn ahead.
- Picking Home or Work on the dash while a trip is running now switches to the new place instead of keeping the old trip.
- Picking a place on the dash with the phone locked in your pocket, or with the app closed, now opens the Navigate tab behind the lock screen and starts full guidance there, with the same routes, voice and rerouting as a trip started on the phone.
- Only one Home and one Work: setting a new one no longer leaves bookmark pins behind. Home and Work show on the map as a house and a suitcase, sized like Google's place icons, their bookmark icon shows as saved, and Unsave clears them.
- During navigation, an alternative route disappears once you pass the point where it splits from yours, like Google Maps, even when its road runs right beside yours.
- New routes after a wrong turn come faster: the app starts finding one as soon as you begin to leave the route.
- A new route on the motorbike no longer sends you round the block when the way home is a plain turn just ahead, or when going on costs much more than turning around.
- During navigation the map zooms in as you near a turn, or a spot where another route branches off, even at speed.
- While you navigate, the dash stays on its plain map screen: the route, the next turn and bike stats are drawn on the map, and the handlebar zoom buttons keep working.
- The dash no longer shows Connection Error when it opens the map right as the app connects.
- The dash's zoom buttons no longer stop working until you leave the map screen.
- The turn and bike stats panel on the dash moved to the right side, clear of the + and - buttons.
- The dash shows the next turn like the app's navigation banner and your GPS speed. Customize dash lets you tap a card to move it, resize it from its corner, and lay out bike stats in a row, a column or a 2x2 grid.
- The dash's turn card shows the turn after next when it comes close (Then), and a new Trip card shows time left, distance left and arrival time. Bike stats columns no longer leave a wide gap.
- Dash layouts: pick Standard, Minimal, Large turn or Ride stats on the Dash tab, or save your own from Customize dash and rename or delete it later. All dash cards now share one look: the same corners, spacing and text sizes.
- Customize dash has a Map & cards item: map type (Auto, Light, Dark, Satellite), traffic, transit, terrain and 3D buildings, card colours from the app's theme (the turn card wears its main colour), and where the dash's zoom buttons sit (left, middle, or off).
- A new Traffic card for the dash, drawn like Google Maps' trip bar: the part you rode in grey, the road ahead in blue, jams in orange and red, and an arrow where you are. Switch it on in Customize dash and pick a horizontal or vertical bar.
- The turn card's Then tab can be hidden, or moved to the card's bottom left, in Customize dash.
- The Trip card can show or hide time left, distance left and arrival time, each on its own, in Customize dash.
- Dash layouts are now split into My layouts and Templates. Edit a saved layout and Save updates it; a template is never changed, only saved as a new layout. Saving takes you back to the Dash tab.
- Dash previews open at once, even offline: the light and dark maps in Customize dash are pictures built into the app, layout thumbnails are kept as pictures, and a ride's map on its page is a picture too (the live map is only in Share).
- Card size in Customize dash: drag the slider freely (it pulls onto the dots at every 50%) or type any size from 50% to 250%. Sizing a card or dragging a card or your arrow is smooth, the +/- stay on top, and the preview no longer fades on every change. The corner handle on the preview is gone.
- The navigation notification's progress bar now looks the same: grey behind you, blue ahead, jams in orange and red.
- The dash preview now matches the real screen: its status bar, road bar and zoom buttons are measured from a photo of the bike.
- The route on the dash is thicker and drawn in Google Maps' dark-mode cyan with a dark edge, so it stands out from the traffic colours.
- The dash preview shows the real map (light, dark or satellite, with traffic and the other map details) on Đào Tấn, the way the dash draws it.
- Bike stats now show on the dash when you are not navigating too, and Turns can be switched off on its own.
- The dash map now runs smoother, with smaller frames over Bluetooth.
- The route list now zooms to fit every route between the search card and the info sheet, using the space above the sheet and leaving none under the card.
- Editing stops now keeps the whole trip in view above the Stops sheet.
- The dash's Traffic card no longer jumps back to the start after a reroute: what you already rode stays grey, and the bar covers the whole trip.
- Stops along the way now search the whole route, show only places close to it, and keep the route in view.
- Search this area now keeps the map exactly where it is. The list stays folded and shows a spinner until the results arrive.
- Closing a search for stops along the way now always returns to your trip, even after Search this area.
- While you navigate, other routes show beside yours on the phone and the dash, each marked with how much faster or slower it is. Tap one on the phone, or just ride onto it, to switch. After a reroute you see Google's other ways too, not only the first one.
- Moving the map while browsing stops along the way no longer snaps it back to the whole route.
- Home and Work now show as chips under the search bar, once set. Setting a new place replaces the old one.
- The route sheet now shows the place you are going to, even when folded down. Pick a route by tapping it on the map.
- Navigate now has the same look as the rest of the app, in your wallpaper colors, day and night. Sheets, buttons and the turn card move the same way too, and the turn card slides to the next turn.
- Penalty cameras are gone from the dash, because the camera data was not reliable enough.
- Sharing a place to the app now opens Navigate every time, not only the first time.
- Motorbike routes now come from Google Maps' own motorcycle mode, with live traffic, and appear in seconds. The list shows only Google's routes, including ones on expressways with motorbike lanes.
- Routes on a divided road now take the nearest U-turn a motorbike can use, instead of looping through alleys or riding on to the next junction.
- Routes now show Google's live traffic in yellow and red, on the phone and on the dash, and keep it after a reroute. Short jams now show too, not only the long ones.
- Navigate is made for the motorbike only: walking, cycling, transit and car directions are gone, and links shared from Google Maps always open motorbike directions.
- Voice guidance is now simply On or Off. The Alerts only choice is gone: it had nothing left to chime.
- The dash map takes less work from the phone while you ride, so the app stays smoother with the dash on.
- Fixed a possible crash when auto connect, or a trip picked on the dash, started while the app was in the background.
- Navigate is now part of the app: its own first-run prompts, page intros and About page are gone. Its credits are in Settings.
- The dash map now shows the traffic layer from Navigate, with road closures and roadworks, when traffic is on. Those icons also stay small when you zoom in on the phone.
- The map is now OpenStreetMap on the phone and the dash, with Vietnamese road names. Save your offline map again.
- The Navigate tab is now Vela, with its search, places and guidance. Its settings are under Settings > Map > Maps and navigation.
- Maps and navigation no longer downloads remote settings at launch, and plate cameras are gone from the map and the route list.
- Maps and navigation is lighter: Street View, drawing, Google My Maps links, Android Auto and on-device voices are gone. Spoken directions use the phone's voice, and the mic uses the phone's voice input.
- Directions are motorbike only. The route list now combines open motorbike routing, cycling routes and Google's driving routes with traffic, keeps only ways a motorbike can ride, and puts the best one first.
- Trips in Vela now stay in step with the dash: start or stop on either one. Home, Work and favourites saved in Vela show on the dash.
- Maps and navigation is simpler and closer to Google Maps: a few settings, no welcome screens, Google places on the map and Vietnamese names.
- The map layers button is simpler: choose Light, Dark or Satellite. Place icons always come from Google.
- The light map now matches Google Maps more closely: paler land, thin pale streets, darker main highways.
- Ride log maps now look the same as the Navigate map, day and night.
- The dash map now has the same look as the app, day and night.
- The place card now looks and moves like Google Maps: the name stays on top as you scroll, big photos sit under the buttons, and the buttons stay at the bottom. Save works in one tap.
- The dash now follows the app's navigation exactly: the same turn, street, distance, time left and Then card as the Navigate tab, one route for both after a wrong turn, and Home, Work or a favourite picked on the dash starts navigation in the app even with the screen off.
- With the dash's zoom buttons in the middle or Off, the dash's bottom bar shows your arrival time instead of --:-- while you navigate.
- A U-turn coming up on your route is no longer swapped for a different route when the app reroutes just before it.
- New dash map choice in Settings: Waze NMAX (our build of Waze) draws the dash map once you start navigating in it (until then its map stays on the phone and the dash shows the Waze NMAX logo), with Waze-style cards for speed limit, alerts and lanes. While it is chosen, the Navigate tab shows a button to open Waze NMAX and one to switch back to OpenStreetMap.
- With Waze NMAX on the dash, the dash's bottom bar now shows the arrival time and the road you are on.
- The road name in the dash's bottom bar keeps its Vietnamese accents (Đường Trần Phú, not Duong Tran Phu).
- With Waze NMAX on the dash, the cards look like Waze: a black turn banner with the street in blue, a dark round speedometer with the speed limit sign on it (pick the dial's corner in the dash editor), and the arrival time on top of the trip card.
- Waze NMAX's road names and pins on the dash are no longer tiny, and with Google Maps NMAX as the dash map the Navigate tab shows its icon, a button to open it and one to switch back to OpenStreetMap, like Waze NMAX.
- With Waze NMAX or Google Maps NMAX on the dash, the dash no longer asks you to open NmaxConnect for location: those apps use their own. Their waiting screens are now black with the app's logo, and the text sits above the dash's bottom bar instead of under it, with the cast button to tap shown as its icon.
- Waze NMAX and Google Maps NMAX now open on their NMAX Connect logo, on a light or dark screen to match the app's theme.

### Dash map
- Dash map has a new Auto choice: the dash shows whichever of Waze NMAX and Google Maps NMAX you navigate in, and a place picked on the dash goes to the one you used last.
- Waze NMAX is now made from the official Waze from the Play Store (the newest Waze, with no Waze Mod needed); traffic lights still show on the map, but the "traffic light ahead" alert with its distance is gone for now.
- With Google Maps NMAX, the dash's traffic bar now shows your trip with Google's slow traffic and jams ahead, on any Android version.
- With Waze NMAX on the dash, left and right turn arrows are no longer swapped, and a U-turn shows the U-turn arrow instead of a roundabout. With Google Maps NMAX, the dash shows the same turn arrow as Google Maps, and with Waze NMAX the same turn icons as Waze, for the next turn too.
- With Google Maps NMAX or Waze NMAX on the dash, picking Home, Work or a favourite on the dash now starts that app's navigation there, instead of crashing the app.
- Choosing Waze NMAX or Google Maps NMAX for the dash map now asks to pair the bike if it is not paired. Without pairing, Android stops a dash pick from opening that app while the phone is in your pocket.
- With Waze NMAX on the dash, the alerts card shows Waze's own icon for each alert (cameras, police, hazards), the same picture Waze shows (without repeating the new limit Waze's speed-drop sign already shows), and the Dash tab's previews and templates show Waze's icons too.
- With Waze NMAX on the dash and its zoom buttons shown, pressing + or − twice on the handlebar drops a Waze report where you are (police, traffic jam, accident or hazard, picked per button under Customize dash, Map & cards); the report's Waze icon shows beside its button. Needs a Waze NMAX rebuilt from this version.
- A Waze report from the dash buttons now lands where you are, instead of Waze showing "Can't find your position on the map" when you next open the phone. Needs Waze NMAX rebuilt again.
- With Waze NMAX on the dash, the handlebar + and − now zoom Waze's map. A button with a Waze report zooms once no second press comes. Needs Waze NMAX rebuilt again.
- With Google Maps NMAX on the dash, the handlebar + and − now zoom the map while you navigate. Needs Google Maps NMAX rebuilt from this version.
- With Google Maps NMAX or Waze NMAX on the dash, the dash no longer shows Connection Error now and then during a ride when the map switches between the map and a message card.
- Auto is now the default dash map, and it shows the OpenStreetMap map until Waze NMAX or Google Maps NMAX navigates. Picking a dash map no longer asks to pair the bike.

### Settings
- Settings has a new Patched apps page that downloads, patches and installs Waze NMAX, Google Maps NMAX and MicroG-RE on the phone, with no Morphe Manager; the Navigate tab links to it when the dash app is missing.
- Settings' Map section now lists Auto, Google Maps NMAX, Waze NMAX and OpenStreetMap to pick one; Google Maps NMAX and Waze NMAX show Install or Update right there with a progress bar split into the install steps, and the separate Patched apps page is gone. The "Navigate on the dash only" switch is gone: while the dash is linked the drive's map is always on the dash only.
- Auto connect turns on only after you allow the bike's pairing (one system dialog), and starts off.
- Installing Waze NMAX or Google Maps NMAX shows a percentage while it downloads and patches, Cancel stops it for good, and the downloaded and patched files are deleted afterwards.
- Google Maps NMAX now has MicroG-RE built in, so there is no separate MicroG-RE app to install. If you used the MicroG-RE app before, sign in to Google again in Maps.
- Credits moved into About as their own page.
- NmaxConnect checks for updates once a day and shows a dot on the Settings tab when NmaxConnect, Waze NMAX or Google Maps NMAX has one. Update in the what's-new dialog downloads and installs NmaxConnect inside the app, no browser needed.
- New Waze NMAX and Google Maps NMAX builds show Update in Settings → Map as soon as they're out, without waiting for a new NmaxConnect.
- The welcome screen describes the app as it is now, and Permissions has a new Install apps entry for installing Waze NMAX, Google Maps NMAX and updates.

### App
- VietMap is gone. For now the dash weather shows no place name, the dash gas-station list is empty, and ride maps show the GPS track as recorded (not snapped to roads).
- Shorter text across the app, in English and Vietnamese: settings, help tips, dash options and messages say what matters and stop there.

## 1.6.15 — 2026-11-01

### Navigation
- A new route after a wrong turn keeps you going the way you ride instead of telling you to turn round.
- Cameras on the route: a camera button on the Navigate map shows or hides them, the distance to the next camera,
  markers on the dash map. Every camera counts the same; there's no AI / monitor split.
- While you pick a route, the map shows only the cameras on the route you've selected.
- Cameras in 18 more provinces (Hải Phòng, Thanh Hóa, Hưng Yên, Bắc Ninh and others) and many more in Hà Nội.
- The dash shows an estimated speed limit while guiding.
- The other routes stay on the map, greyed, while you ride one.
- Guidance left on while the bike is parked, or while the route server is busy, no longer keeps asking for a
  new route every few seconds.

### Dash map
- New dash templates, City Ride, Standard and Classic, each with its own zoom buttons: one set for the OSM and Google Maps dash, one for the Waze dash. My layouts are kept apart the same way, so a name used on one dash is free on the other. The Waze dash editor no longer offers the traffic card (Waze gives no traffic), and the speed and speed limit chips sit side by side.
- On the Google Maps dash the map now puts your arrow where you placed it in Customize dash: anywhere across, and as high as about two thirds down the screen (Google Maps keeps its arrow that close to the bottom).
- Customize dash shows each card's choices as small pictures of the card (Then tab off/left/right, traffic bar direction, bike stats layout, speed dial corner) instead of a row of buttons; tap the one you want.
- In Customize dash, a card you drag snaps to the dash's edges and centre, and to other cards (lined up with their edges or centre, or beside them with a small gap), with a guide line and a tick; the size slider stops where the card's edge meets another card.
- Google Maps can drive the dash: a patched Google Maps (installed beside the normal one) draws its map on the dash, and its turns, distances, streets and arrival time fill the dash cards, also with the phone screen off.
- Patched Google Maps keeps its map on the phone while you plan a trip and moves it to the dash only once it navigates. During navigation a round cast button on its map moves the map between the phone and the dash; while the dash has it, the phone shows a cast icon and "Map is on the dash" instead of a blank map, and the dash says when the map is on the phone.
- Patched Google Maps stays in portrait while it navigates on the dash, so turning the phone no longer shifts the dash map, and it no longer shrinks to a small top-down window when you leave it mid-trip. Both are switches on a new NMAX patch page, the last item of Google Maps' own Settings, and both start on.
- Waze NMAX's map pins (home, work, destination) are smaller on the dash, and the "Open the app" words sit right under the logo.
- With Navigate on the dash only, a Hide map button on the Navigate map hands the map back to the dash after Show map.
- Waze NMAX gets a button on its map to move the map between the dash and the phone; while it is on the phone the dash says so.
- Waze NMAX's dash button is now the same round cast button as Google Maps; while the dash has the map the phone shows "Map is on the dash" and ignores swipes, so the dash map can't be moved by accident, and Waze stays upright. Both patched apps have new white NMAX Connect icons, and Google Maps also ignores swipes on its blank map.
- When the bike connects with the phone locked, the dash asks you to open the app instead of showing a frozen map; once the app is opened the map follows you even after you lock the phone again.
- Swiping the app away while it is still looking for the bike now stops it, so the "Connecting to your bike" notification goes away. While the dash is connected or a trip is running, the link stays on.
- The dash never shows the world map any more: until the phone has a GPS position it shows the NmaxConnect logo with "Waiting for GPS…" (or "Open the app…" without location access), and switches to the map at the first fix or when a trip starts.
- With Turns off, the top of the stats column shows the NmaxConnect logo instead of an empty space.
- While guiding, your position stays on the road and the map turns with it, and it zooms in as a turn gets near.
- No more blinking around 50 km/h; the map is capped at 15 frames a second.
- The current road name comes from the road under you.
- Switches to hide the speed limit sign and the cameras on the dash; the preview now looks like the real dash at night.
- With the dash's camera switch on, starting a route turns cameras back on even if you hid them on the Navigate map.

### Bike
- With Auto connect on, the app connects as soon as you turn the bike on, even when the app is closed, and shows the usual connection notification.
- Opening the app or tapping Connect while the bike is already linked no longer drops the link and shows a connection error on the dash. After you tap Disconnect, the bike stays disconnected until it has been off for 2 minutes or you connect again.
- When the bike connects with the app closed, the dash shows the NmaxConnect logo and "Open the app to start navigating" instead of a world map; once you open the app it switches to your dash layout at your location. Taps on Connect while the app is still trying to reach the bike start a fresh attempt again.
- Turning Auto connect on now asks once to pair the bike with the phone, like earbuds or a watch, so the app can start in the background more reliably.
- Turning the bike off and back on within a minute or so no longer leaves the app unconnected until you walk away from the bike.
- Service reminders on the dash: once per ride, a "[!] SERVICE" message for each part you've logged that is due
  within 10% of its interval or overdue.
- Service history: tap a part to see every change you've logged, with the date and the km since the one before.
- Riding log: every ride with the bike connected is saved with its distance, time and average and top speed, from
  the bike's ODO (or the phone's GPS). The last ride shows at the bottom of Home; the Bike tab lists them all.
  Each new ride shows its path on a map. Swipe a ride to the left (or tap its small red bin) and tap Delete to remove it (with Undo); a small red bin at the end of each ride hints at the swipe, add photos to it, and share it
  as an image with your numbers over its map or a photo: pick one of seven styles from previews, the shape (9:16, 4:5 or
  1:1), and pinch and drag the picture into place. Save it to your photos or share it straight away.
- Each ride's map now shows on Home's last ride, on the newest ride in the Bike tab, and on every ride in All rides.
  The map is drawn once and kept as a picture, so these lists stay smooth.
- Home is more compact: the dash and control unit status sit in the bike card above Connect, so your last ride fits
  on screen without scrolling.
- The odometer is now part of Maintenance (the first row in the list, the first tile in the grid) instead of its own
  section.
- Ride maps load from the saved map of your area instead of waiting on the network (open Settings once to
  add the missing zoom levels to an area you already saved).

### App
- Navigate's search bar is slimmer, with room above the map, and its help button lines up with the other tabs'.
- Swiping back from an inner screen slides back like the back arrow instead of shrinking the page.
- Bike and Settings open straight on your saved values instead of flickering from defaults.
- On the Dash tab the dash preview stays on top while you scroll its switches.
- All rides lists the rides as one group, like the riding log on the Bike tab.
- In the Maintenance list, swipe a part to the left (or tap its small reset icon) and tap Reset to log a change.
- All maintenance, at the end of Maintenance, lists every change you've logged for every part, newest first; tap one to open its part.
- All rides shows 10 rides at a time, with Load more for the rest.
- A logged service change is deleted the same way as a ride: swipe it to the left (or tap its small red bin) and tap Delete.
- With a Reset or Delete button open, a tap anywhere else only closes it.
- The Bike tab's grid view has shorter tiles: the name and km left sit next to the icon, and there's no bar.
  Tap the small reset icon at a tile's end and Reset grows over the whole tile; tap it to log a change.

## 1.6.14 — 2026-10-24

### Map
- A new map look, in light and dark, with places to eat and drink.
- The map loads through the app's own server, so the app ships no map key; the map cache is cleared once on update
  (save the offline map again in Settings).

### Dash
- Zalo and Messenger calls ring on the dash.
- Fuel economy shows in L/100km.

### Navigation
- No more searching for a new route while you're parked.

### App
- Smaller and faster (R8 on); more reliable maps and search.
- Settings → Contact the author.

## 1.6.13 — 2026-10-20

### First start
- The welcome logo is centred.
- Permissions are split into **Required** (Nearby devices, Location) and **Optional** (notifications, calls and notifications on the dash). Grant asks only for the required ones; the optional ones can be allowed right after or later in Settings.

### Help
- Tips are now mostly pictures: numbered markers on the illustration match short numbered captions, and a pulsing ring shows what to tap.
- Done on the last page of a tip goes back to that screen's tips instead of closing help.
- The Dash help drops the "what the bike will show" tip; the preview on the tab already shows it.

### Navigate
- The header is just the search bar with the **?** button beside it, like the other tabs.
- Home, Work and saved places float as chips at the top of the map.

### Settings
- Bike name and Auto connect sit indented under the bike they belong to.
- About → **Support the author** shows a MoMo/VietQR code you can scan or save to Photos.
- About → **Zalo support group** (coming soon).

### Small fixes
- Short screens (Dash, Home) no longer collapse their title and leave an empty band above the tab bar when swiped.
- Tapping a km field in the Bike tab selects its value, so typing replaces it.

## 1.6.12 — 2026-10-19

### Navigate
- Navigating without the dash connected now shows the map on the phone and follows you. "Map is on the dash" only shows when the dash is connected.

### First start
- The app opens on a splash screen with the NMAX Connect logo (light and dark) instead of a blank screen; no white flash in dark mode.
- Smaller logo on the welcome screen.
- Onboarding asks only for Bluetooth, location and notifications. Calls and notifications on the dash stay optional.
- After choosing a bike, the app connects right away and turns on Auto connect.

### Your bike
- The bike is shown by its ID (e.g. 00060301011415) instead of its Bluetooth name.
- Settings → Bike → Bike name gives it your own name; Home shows the name with the ID under it.
- Choose bike on Home opens the bike picker directly.

### Bike tab
- "No ODO yet" says the km come from the control unit once it connects.
- A hint under the list says tapping a row sets its interval or last change; TalkBack reads rows as editable.
- "Last changed at" can't be above the current ODO.

### Look and feel
- Switching tabs fades the old screen out before the new one fades in, so two screens no longer show at once.
- Settings has the ? help button like the other tabs.

### Vietnamese
- The dash is "màn hình xe" everywhere, including the tab, so it isn't mistaken for the phone screen.
- Home's connection list is headed "Trạng thái kết nối".

## 1.6.11 — 2026-10-19

### Help
- A help button (?) on Home, Bike, Navigate (in the search bar), Dash and the debug screen opens tips for that screen, in the style of Google's Quick Share: a list of tips, each opening a short walkthrough you can swipe through.
- Settings → Help lists the tips for every screen in one place.
- Tips are illustrated with the app's own cards and sample values, and are in English and Vietnamese.

### Vietnamese
- The bike's TFT is now called "màn hình" everywhere (was "đồng hồ").

## 1.6.10 — 2026-10-19

### Look and feel
- New look matching Google's own apps: a toned-down background with white cards, rounded Google Sans Flex text, and title and label sizes measured from Google's Quick Share.
- Sharp vector logo on the welcome screen; the welcome content sits in the middle of the screen.

### Onboarding
- Grant asks for each permission in the order the list shows, including Calls on the dash and Notifications on the dash (calls now come first).
- Permission texts say what each permission does; "Optional" is gone.

### Navigate
- The fastest route is listed first and picked by default.
- The map frames all route options between the From/To fields and the route list, and stays still while a swap reloads routes.
- Swapping From and To slides the two places past each other and turns the swap button; a spinner shows while routes load.
- The destination is a red pin on the map and in the To field.
- Place cards slide straight up when opened and down when closed; the search bar is as light as the From/To fields.
- "Map is on the dash" sits in the middle of the map while navigating.

### Home and Dash
- Removed the "On the dash" section from Home and the "On the dash" header from the Dash tab; the Dash tab uses the cast icon.

### Settings
- New Language (System / English / Tiếng Việt, Android 13+) and Theme (System / Light / Dark) options.
- The Map section shows only the offline map of your area.

## 1.6.9 — 2026-10-18

### Bike
- New Bike tab: a maintenance tracker with a progress bar per item, one-tap reset with undo, and a settings dialog for each item's interval.
- The Bike tab now sits between Home and Navigate.

### Settings
- Auto connect now disconnects after 1 minute without the bike instead of quitting the app.

## 1.6.8 — 2026-10-18

### Settings
- New "Auto connect" switch under Bike: the app connects to the bike when it opens, and quits after 1 minute without a dash connection to save battery.

## 1.6.7 — 2026-10-18

### Settings
- Removed the "Google Maps (coming soon)" option. Google Maps Platform billing is blocked for Vietnamese accounts, so VietMap is the only map. Sharing a place from the Google Maps app still works.

## 1.6.6 — 2026-10-18

### Dash
- Go home / Go to work on the dash menu now work when Home/Work are saved; before, the dash said the location was not set.

### Known limits
- Changing Home/Work while the bike is connected may only reach the dash on the next connect.

## 1.6.5 — 2026-10-18

Fixes from a whole-repo audit (A1–A15).

### Bike link
- If the dash stops answering map frames while still connected, the app now reconnects by itself instead of leaving the map frozen.
- The control unit (CCU) is found with the phone screen off, so it reconnects with the phone in a pocket.
- Disconnecting while the CCU was still connecting no longer leaves a Bluetooth connection open; before, a few of those could stop the CCU from connecting until Bluetooth was turned off and on.
- No more rare crash when the dash stream stops (bike disconnects, dash model changes) while the map is moving.
- Android 10–11: the app now asks for precise location, which the CCU scan needs there; with approximate location the scan silently found nothing.

### Navigate
- One bad traffic answer from VietMap no longer crashes the map; that coloured segment is skipped.
- Rerouting waits at most 1.5 s for the main-road route, then takes the motorbike route, so reroutes stay fast on weak signal.
- Shared Google Maps links only follow redirects on Google's own sites.

### Dash
- Switching off every bike stat no longer leaves an empty dark column over the dash map.
- The dash volume buttons and the call volume shown on the dash now always use the same stream.

### Known limits
- The screen-off CCU scan looks for the CCU by its broadcast name; not yet tried on the bike. If the CCU stops being found when its saved address fails, that's the first suspect.
- Android 10–11 with approximate location: the dash (TFT) link is now blocked too, though only the CCU needs precise location.
- Same signing/R8 shortcuts as 1.0.0: the APK is signed with the debug key of the build machine.

## 1.6.4 — 2026-10-18

### Navigate
- Routes prefer main roads. The app now takes the bigger-road route instead of threading through small hẻm/ngõ to save a few seconds, which suits bigger bikes like the XMAX 300. It shows as the first route, with ETAs at motorbike speed; the usual motorbike routes are still listed below it. Before using a main-road route, the app checks it's open to motorbikes (no expressways or banned elevated roads); if the check fails, you get the usual motorbike route. Start from a place card picks the main-road route when there is one.
- The Home and Work icons on a place card now work like the bookmark: tap them again to remove that place as Home or Work.

### Known limits
- Short flyovers (under 100 m) aren't checked for motorbike bans, so one could slip into a main-road route.
- Main roads can be busier, and planning a route takes a moment longer and uses more VietMap calls (3–6 instead of 1).
- Same signing/R8 shortcuts as 1.0.0: the APK is signed with the debug key of the build machine.

## 1.6.3 — 2026-10-18

### Navigate
- The map opens drawn: it's prepared while you're on Home, so the Navigate tab shows your area in ~0.3 s instead of ~1 s, and it opens where you last were instead of over the whole country.
- No more squashed, tilted-looking map for a moment when the tab opens.

### Home
- The Connect button no longer flashes "Choose bike" when the app starts.
- Connections (Dash and control unit status) moved here from the Dash tab, above "On the dash".

### Dash
- Only what the dash shows: the preview plus the Turns and Bike stats switches. The phone's speed and bike data sections are gone (bike stats still show on the dash while navigating).
- The Bike stats switch no longer flicks off and on at start; if you turned it off, it stays off.

### Settings
- Offline map of my area sits under VietMap, with its bin lined up with VietMap's check.
- Permissions are folded into one "N of M allowed" row; tap it to see each one. Granted ones show a check instead of a switch, since a tap opens Android's settings rather than toggling.
- The offline map and bike rows no longer flash "download" / "99%" / "No bike chosen" when the screen opens.

### Known limits
- The map is prepared at every app start, even if you never open Navigate (one map style request, and a short pause just after launch).
- Same signing/R8 shortcuts as 1.0.0: the APK is signed with the debug key of the build machine.

## 1.6.2 — 2026-10-18

### Dash map
- Switching the dash to another screen (Music, …) and back no longer reloads the map: it stays ready in the background and follows your position, so the map shows at once instead of after ~5 s.
- No more empty first picture when the map starts; the map style is cached for a day.

### Navigate
- Faster rerouting: a wrong turn is noticed in ~2–3 s (you're moving, more than 12 m off the route and heading away from it), instead of after 30 m + 3 s. Riding onto one of the preview's other routes switches to it instantly, without a new request. Reroutes may follow each other after 3 → 6 → 10 s instead of a fixed 10 s (at most 6 a minute).
- The new turn reaches the dash as soon as the new route arrives; the dash route line turns grey while rerouting.
- The map along your route is saved on the phone when guidance starts and after each reroute, so the dash map keeps drawing where there's no signal.
- Off the route with no signal: the banner says so and you keep the old route; it retries every 2–10 s and reroutes soon after the signal returns.

### Settings
- Offline map of my area (Settings → Map): save a 30 × 30 km square around you for riding without signal; shows progress, then size; tap to re-centre, bin to delete.
- Map section is above Permissions; the Developer section is only in debug builds.

### Known limits
- None of this is tested on the bike yet. The wrong-turn thresholds (12 m, 50°) are first guesses.
- Saving the area costs about 35 VietMap requests; the first route save also downloads the map fonts once (a few MB).
- Same signing/R8 shortcuts as 1.0.0: the APK is signed with the debug key of the build machine.

## 1.6.1 — 2026-10-17

### Navigate
- Share a place from Google Maps (Share → NmaxConnect), or open any `geo:` link with the app: it switches to Navigate and opens the place card. Dropped pins and links with coordinates use Google's exact point (both maps use the same GPS coordinates in Vietnam).
- Named places (Google sends no coordinates for them) are matched on VietMap by name and street, and only accepted in the city Google gave; otherwise the search opens with the name filled in.
- Places addressed by a Plus Code (e.g. "RH6J+F7M Camping Đồi Bù") open at Google's exact pin.

### Map
- Map tiles are now cached on the phone (up to 256 MB): places already seen load without downloading again, also after restarting the app.

### Known limits
- Two branches of a chain on the same street can still be confused; the card shows the match before Start.
- Same signing/R8 shortcuts as 1.0.0: the APK is signed with the debug key of the build machine.

## 1.6.0 — 2026-10-17

### Bike
- Destination menu on the dash, like Garmin StreetCross: Home and Work (shown when saved in the app), Favourites (the app's bookmarked places, nearest first, with distance and direction) and Gas stations within 5 km (VietMap). Picking one routes there and starts guidance; Stop route on the dash ends it.

### Navigate
- Set as Home / Set as Work are now icons next to the bookmark on the place card; they fill in when the place already is Home or Work.

### Known limits
- Dash menu not yet tested on a bike. Opening the gas-station list costs about 11 VietMap requests.
- Same signing/R8 shortcuts as 1.0.0: the APK is signed with the debug key of the build machine.

## 1.5.4 — 2026-10-17

### Navigate
- Start button on the place card, next to Directions: routes and starts guiding right away on the fastest route, with a spinner while the route loads.
- While guiding, the map is shown on the dash only; the phone shows a "Map is on the dash" message instead of rendering its own map, to keep it cooler and save battery.
- The map is always top-down: no tilted camera left over after a trip ends.

### Known limits
- Same signing/R8 shortcuts as 1.0.0: the APK is signed with the debug key of the build machine.

## 1.5.3 — 2026-10-17

### Bike
- Dash weather and notifications work again: the fuel-economy CAN subscription no longer holds up the CCU link, which made the dash's weather request and early notifications get dropped on CCUs that don't answer it.

### Known limits
- Same signing/R8 shortcuts as 1.0.0: the APK is signed with the debug key of the build machine.

## 1.5.2 — 2026-10-17

### App
- Material 3 motion throughout: tabs fade through, Settings → Debug and onboarding steps slide forward and back (with predictive back), and the bottom bar slides away on Debug.
- Navigate: the search, directions and turn-banner header and the bottom panel animate between states; each new turn slides into the banner; the my-location button and the choose-on-map pin animate in.
- Link status chips, route options and the bookmark button animate their colors; cards and lists resize smoothly as rows come and go.
- Live numbers (speed, turn distance, trip time) use fixed-width digits so they don't jitter.
- Unselected tabs use outlined icons.
- On Android 11 and older, every theme color is now defined (some fell back to purple, e.g. Snackbar actions).

### Development
- detekt and ktlint (`./gradlew detekt ktlintCheck`) with baselines for existing findings, plus a pre-commit hook in `.githooks/`.

### Known limits
- Same signing/R8 shortcuts as 1.0.0: the APK is signed with the debug key of the build machine.

## 1.5.1 — 2026-10-17

### App
- Welcome screen shows the app logo instead of the bike icon.
- Onboarding permissions also list notifications and calls on the dash (optional; tap a row to grant).
- Settings has a Permissions section with a switch for every permission: nearby devices, location, notifications, notifications on the dash, calls on the dash. Off opens Android settings (apps cannot revoke their own permissions); a permission Android no longer asks for opens the app's settings page.
- Navigate no longer flashes the "location needed" card when location is already granted.
- First release with the APK attached on GitHub.

### Known limits
- Same signing/R8 shortcuts as 1.0.0: the APK is signed with the debug key of the build machine.

## 1.5.0 — 2026-10-17

### App
- New app icon (NMAX CONNECT logo, also as the Android 13+ themed icon).
- Connection and navigation notifications use the app's "N" mark instead of stock Android icons.
- README with the current features and screenshots.

### Known limits
- Same signing/R8 shortcuts as 1.0.0.

## 1.4.0 — 2026-10-17

### Dash
- New **Dash** tab (replaces Bike, gauge icon): a preview of the dash screen as it looks on the bike, then what the map stream shows.
- **Turns** switch: next turn in a left panel on the map (big centred arrow, distance and street).
- **Bike stats** switch (shown while navigating): air temperature, engine temperature, battery and instant fuel economy, each with its own switch and a coloured icon; the turn moves to a compact block on top of the panel.
- The panel sits under the dash's zoom buttons and above its ETA bar; the map and position puck centre in the area to its right.
- Instant fuel economy (km/L) from the CCU's injection data, also on the Dash tab's bike data.

### Known limits
- Same signing/R8 shortcuts as 1.0.0. Panel layout measured from photos of one dash; fuel economy not yet checked on a ride ("--" until the bike moves).

## 1.3.0 — 2026-10-17

### Dash
- Incoming SIM calls on the dash: caller name (from contacts) or number, missed calls, and the call start/end, so the dash shows its call screen.
- Answer, reject and hang up from the dash's call buttons (reject/hang up need Android 9+).
- Dash volume buttons: during a SIM call they change the call volume; during a Zalo/Messenger/other app call, media ± now changes the call volume too (it used to change the music nobody hears). Mic mute now works.

### App
- Settings → Dash → **Calls on the dash**: asks for phone, call log, contacts and answer-call access (optional; without it calls aren't announced).

### Known limits
- Same signing/R8 shortcuts as 1.0.0. App calls (Zalo, Messenger…) don't get the dash's call screen, only the notification.

## 1.2.0 — 2026-10-17

### Navigate (redesigned, Google Maps style)
- Interactive VietMap on the Navigate tab: GPS puck, day/night style, follow camera with tilt while guiding, my-location button. The map stays loaded across tab switches.
- Search page: Your location / Choose on map, Home / Work / favorites strip, recent places, live suggestions.
- Directions: From / To boxes (From defaults to your location), pick any start point (search, saved, or a pin on the map), swap From and To.
- Up to 3 route options (Route v4 alternatives) with time, distance, main roads, "Fastest" and traffic hints; live congestion colors on the chosen route; pick a route from the list or by tapping its line.
- Long-press the map to drop a pin (named by Reverse v4).
- Favorites: bookmark a place from its card; favorites appear as chips under the search bar.
- Guiding: turn banner on top, trip bar (time left, ETA, stop) at the bottom.

### Fixes
- Back no longer jumps to the Home tab from Navigate, Bike or Settings; back from route options returns to the map.
- Added the missing VietMap turf library (the location puck crashed without it).

### Known limits
- Same signing/R8 shortcuts as 1.0.0. Turn-by-turn starts only from your current location (custom starts are preview only).

## 1.1.0 — 2026-10-16

### Dash
- Map frames: zoom with the dash's zoom buttons, a next-turn panel while guiding, a position puck, and the passed part of the route greyed out.
- Dash volume buttons change the phone's call/media volume (mic mute not yet).

### App
- Notifications: **Disconnect** on the connection notification quits the app; **Stop navigation** on the navigation notification ends the trip.
- Search results are sorted nearest first.
- Bike pickers (onboarding and Settings) list only Yamaha control units (`YCCU_…`/`YSCCU_…`); the Settings picker scrolls.
- Onboarding asks for location (required) next to Bluetooth; notifications are marked optional.

### Fixes
- Disconnect while connecting now stops right away instead of staying on "Connecting".

### Known limits
- Same as 1.0.0: debug-key signing, no R8. Phone services and the new dash features are not yet tested on the bike.

## 1.0.0 — 2026-10-16

First release of NmaxConnect: navigation and phone features for the Yamaha NMAX dash, without Y-Connect.

### Dash (TFT) link
- Connects to the Garmin-StreetCross-capable TFT over Bluetooth (handshake, auto-reconnect).
- Streams a live VietMap map to the dash: track-up GPS camera, speed-based zoom, day/night style by the sun, scale label.
- Destination search (VietMap through the Cloudflare proxy), Home/Work/recents, motorcycle routing with turn-by-turn on the dash (turn icon, distance, street, ETA) and automatic rerouting.

### Control unit (CCU) link
- Connects to the bike's CCU like Y-Connect (SPP bootstrap, BLE, bonding, authentication) and keeps itself alive alongside the dash link.
- Bike tab: odometer, battery voltage, engine and air temperature, engine speed, and both connection states; speed falls back to the CCU when the dash link is down.
- On the dash: phone notifications from chat apps, the song playing with next/previous/play/pause from the dash buttons, phone battery/volume/signal/heat/headset status, and weather (Open-Meteo, with the place name from VietMap).
- Answers the bike's clock and language requests.

### App
- Onboarding (permissions, choose bike), Home / Navigate / Bike / Settings tabs, English and Vietnamese.
- Settings → Dash → Notifications on the dash (notification access, also used for music).

### Known limits
- Signed with the debug key: fine for your own phone; a future public release needs a real key and a reinstall.
- Release build ships without R8 shrinking (partial optimization crashed at launch); APK ~53 MB.
- Notifications, music, phone status and weather are not yet tested on the bike.
- Not built yet: incoming-call screen, dash volume buttons, fuel consumption.
- Open-Meteo's free tier is for non-commercial use.

> **Credits.** NmaxConnect is based on two apps:
> - [SDMV DashConnect](https://play.google.com/store/apps/details?id=com.sdmv.qjnavigation) by SDMV (Google Play)
> - [NConnect](https://github.com/dmina97-cpu/nconnect-releases) by Phạm Minh Nam (GitHub)

<p align="center"><img src="docs/screenshots/logo.png" alt="NMAX Connect" width="320"></p>

# NmaxConnect

An Android app that brings navigation and phone features to the TFT dash of Yamaha bikes (NMAX, XMAX), without Y-Connect. It talks to the dash and the bike's control unit (CCU) over Bluetooth and streams a live map with turn-by-turn guidance to the dash.

Website: https://lamphung-phuc.github.io/nmax_connect/

<p>
  <img src="docs/screenshots/home.png" alt="Home" width="180">
  <img src="docs/screenshots/navigate.png" alt="Navigate" width="180">
  <img src="docs/screenshots/dash.png" alt="Dash" width="180">
  <img src="docs/screenshots/settings.png" alt="Settings" width="180">
</p>

## Install

1. Download the APK from [Releases](https://github.com/lamphung-phuc/nmax_connect/releases) and open it on an Android 8.0+ phone.
2. Allow **Nearby devices** and **Location**. Notifications and calls on the dash are optional.
3. On the bike, choose to connect a phone, then pair it in Android **Bluetooth** settings.
4. Close Y-Connect, StreetCross and similar apps (the bike talks to one app at a time), then tap **Connect**.

## Features

### Home
- One-tap **Connect**, with the state of each link (dash and control unit). **Auto connect** connects when the app opens.
- Your bike shown by its ID or your own nickname; the connection notification has a **Disconnect** action.

### Navigate
<img src="docs/screenshots/search.png" alt="Search" width="180" align="right">

- Interactive map (MapLibre with OpenFreeMap): GPS puck, day/night style, follow camera with tilt while guiding.
- Place search with live suggestions sorted nearest first, Home / Work / saved places as chips on the map, recent places, long-press to drop a pin.
- Share a place from Google Maps to open it in the app.
- Motorbike routes from Google's two-wheeler mode with live congestion colors; other routes stay on the map while guiding.
- Turn-by-turn guidance on the phone and on the dash, with automatic rerouting.

<br clear="right">

### Dash
- Live map streamed to the dash: track-up camera, speed-based zoom, zoom with the dash buttons, passed route greyed out.
- **Dash map** (Settings → Map): Auto, Waze NMAX, Google Maps NMAX or OpenStreetMap. Auto shows OpenStreetMap until Waze NMAX or Google Maps NMAX starts navigating, then shows that app. Details: [docs/dash-map-apps.md](docs/dash-map-apps.md).
- **Waze NMAX** is stock Waze patched on the phone. **Google Maps NMAX** is Google Maps patched with MicroG-RE inside. Their map, turns and alerts go to the dash, and the handlebar + and − zoom them.
- **Turns** panel: next turn arrow, distance and street.
- **Bike stats** panel while navigating: air and engine temperature, battery voltage, instant fuel economy (km/L), each switchable.
- Pick a destination from the dash menu: Home, Work, favourites, or gas stations within 5 km.
- Preview of exactly what the dash shows.

### Bike (control unit)
- Connects like Y-Connect (SPP bootstrap, BLE, bonding, authentication) alongside the dash link.
- Bike data: odometer, battery, engine/air temperature, engine speed, fuel economy.
- **Bike** tab: maintenance reminders by km for engine oil, gear oil, air filter, CVT belt and spark plug, from the odometer.
- Phone on the dash: chat notifications, the song playing with next/previous/play/pause, phone battery/volume/signal/headset status, and weather.
- **Calls on the dash**: caller name or number, missed calls, answer / reject / hang up from the handlebar, call volume and mic mute.
- Answers the bike's clock and language requests.

### App
- Offline map of your area (30 × 30 km) for riding without signal.
- Help (**?**) on every screen with illustrated tips.
- Tap **Settings → Version** to check for an update: shows what's new and downloads the APK from the latest release.
- **In-app patcher**: Settings → Map installs and updates Waze NMAX and Google Maps NMAX. It downloads the app from APKMirror, patches, signs and installs it on the phone. Details: [docs/in-app-patcher.md](docs/in-app-patcher.md).
- English and Vietnamese, Material 3 with light/dark theme.

## Build

Requirements: JDK 17+, Android SDK (compile/target 37, min 26).

```sh
./gradlew assembleDebug       # or assembleRelease (signed with the debug key for now)
./gradlew testDebugUnitTest   # unit tests
./gradlew detekt ktlintCheck  # lint (also the pre-commit hook: git config core.hooksPath .githooks)
```

## Repository

| Path | What |
|---|---|
| `app/` | The Android app (Kotlin, Jetpack Compose, Material 3, Hilt, Coroutines/Flow) |
| `app/.../core/protocol/` | TFT and CCU protocol codecs (pure Kotlin, unit-tested) |
| `app/.../core/bike/` | Bluetooth links to the dash and the control unit |
| `app/.../core/patcher/` | The in-app patcher that builds and installs Waze NMAX and Google Maps NMAX (patches from [nmax-patches](https://github.com/lamphung-phuc/nmax-patches)) |
| `site/` | Landing page, deployed to GitHub Pages |
| `docs/` | Bike protocol spec, dash map apps, and the protocol notes from Garmin StreetCross and Yamaha Y-Connect |

More: [CHANGELOG](CHANGELOG.md) · [Bike protocol](docs/bike-protocol.md) · [Dash map apps](docs/dash-map-apps.md)

## License

GNU GPL v3 ([LICENSE](LICENSE)) with attribution terms in [NOTICE](NOTICE): you may use, change and share this code,
but works based on it must stay open source under the GPL, keep the NOTICE, and credit
"NmaxConnect by Lam Phung" in their About or Credits screen. Using this code in a closed-source app, or without credit,
is not allowed. The map screen is derived from [Vela](https://github.com/PimpinPumpkin/Vela) (GPL-3.0).

Not affiliated with Yamaha. Maps © OpenStreetMap contributors, OpenFreeMap.

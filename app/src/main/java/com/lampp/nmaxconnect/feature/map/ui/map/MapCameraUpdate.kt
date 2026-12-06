package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import androidx.compose.runtime.State
import androidx.compose.ui.unit.Density
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng as MLLatLng
import org.maplibre.android.geometry.LatLngBounds as MLLatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.VectorSource

internal fun MapCanvasState.updateMapView(
    mapView: MapView,
    map: MapLibreMap,
    density: Density,
    compassTopPx: Int,
    navMode: Boolean,
    compassRightPx: Int,
    context: Context,
    routePolyline: List<LatLng>,
    routeCum: DoubleArray,
    myLocation: LatLng?,
    myBearing: Float?,
    compassHeading: Float?,
    driveFollowing: Boolean,
    myAccuracyM: Float?,
    mySpeedRaw: Float?,
    styleUri: String,
    darkTheme: Boolean,
    amoled: Boolean,
    satelliteOn: Boolean,
    basemapArchive: String?,
    ambientCoversView: Boolean,
    routeColor: String,
    routeTrafficSpans: List<Triple<Float, Float, Int>>,
    alternates: List<Pair<Int, List<LatLng>>>,
    altColor: String,
    markers: List<MapMarker>,
    ambientPois: List<MapMarker>,
    trafficControls: List<com.lampp.nmaxconnect.feature.map.core.data.TrafficControl>,
    transitStops: List<com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapStop>,
    locationStale: Boolean,
    previewTarget: LatLng?,
    parkingSpot: LatLng?,
    savedPins: List<SavedPin>,
    poisEnabled: Boolean,
    navLabelExclude: List<String>,
    trafficOn: Boolean,
    transitOn: Boolean,
    accentMetro: Boolean,
    accentTrains: Boolean,
    topographyOn: Boolean,
    cameraBottomInsetPx: Int,
    cameraLeftInsetPx: Int,
    frameMarkers: Boolean,
    holdMarkerFit: Boolean,
    recenterTick: Int,
    cameraTarget: LatLng?,
    navFollowing: Boolean,
    mySpeed: Float?,
    navNorthUpOn: Boolean,
    holdRouteFit: Boolean,
    cameraTopInsetPx: Int,
    holdViewMinHits: Int,
    fitLeadCount: Int,
    cameraTargetZoom: Double?,
) {
    // Keep the compass clear of the status bar (insets are ready post-layout). Its center sits
    // MAP_BUTTON_CENTER_DP from the edge like the other map buttons (#778), in a drive too:
    // the compass view is 48 dp whatever image it shows (the 56 dp drive image is scaled into
    // it), so both margins are measured from the stock image, never from the drive's.
    if (compassStock[0] == null) compassStock[0] = map.uiSettings.compassImage
    val browseRight = with(density) { MAP_BUTTON_CENTER_DP.roundToPx() } - (compassStock[0]?.intrinsicWidth ?: 0) / 2
    map.uiSettings.setCompassMargins(0, compassTopPx, if (navMode) compassRightPx else browseRight.coerceAtLeast(0), 0)
    // In a drive the compass wears the nav buttons' dress; browsing keeps the map's own.
    val wantNavCompass = navMode
    if (compassIsNav[0] != wantNavCompass) {
        compassIsNav[0] = wantNavCompass
        runCatching {
            if (wantNavCompass) map.uiSettings.setCompassImage(android.graphics.drawable.BitmapDrawable(context.resources, navCompassBitmap(context.resources.displayMetrics.density)))
            else compassStock[0]?.let { map.uiSettings.setCompassImage(it) }
        }
    }
    map.uiSettings.isCompassEnabled = true
    map.uiSettings.setAllGesturesEnabled(true)
    // Browse keeps Google's fade-when-north; NAV shows the compass the whole drive - a
    // stationary route start is often still north-up, which faded it out right when the
    // user looked for it (user 2026-07-14; Google pins it during nav too).
    map.uiSettings.setCompassFadeFacingNorth(!navMode && browseUserTilt[0].isNaN())

    // Fraction of the route already driven (for the traversed-gray gradient) —
    // 0 unless we're navigating and on the line.
    // Hold the last fraction while the puck is re-engaging: a route swap (the heal that follows
    // a degraded re-check, a reroute) drops `engaged` for a moment, and falling to 0 redrew the
    // WHOLE line as un-driven for a frame or two - the periodic blue flash (user 2026-09-17).
    // A fraction may only be held for the SAME line: a reroute builds a fresh route from where
    // we are, where 0 is the truth, and inheriting the old fraction would gray most of it out.
    val progressKey = routePolyline.lastOrNull()?.let { "${routePolyline.size}:${it.lat},${it.lng}" }
    if (progressKey != lastProgressKey) {
        lastProgressKey = progressKey
        lastRouteProgress[0] = 0f
    }
    val routeProgress = when {
        // Split the traversed-gray at the puck's DRAWN position (progressM — exactly where
        // the arrow is rendered), not the target it's easing toward (targetM). Using targetM
        // left the gray/color boundary a few meters off the arrow, so the transition peeked
        // out instead of sitting under the puck ("gradient not completely under the arrow").
        navMode && navPuck.engaged && routeCum.isNotEmpty() && routeCum.last() > 0.0 ->
            (navPuck.progressM / routeCum.last()).toFloat().coerceIn(0f, 1f)
        navMode && myLocation != null && routePolyline.size >= 2 ->
            maxOf(progressAlong(routePolyline, myLocation), lastRouteProgress[0])
        navMode -> lastRouteProgress[0]
        else -> 0f
    }.also { lastRouteProgress[0] = if (navMode) it else 0f }
    // Nav puck map-matching, OsmAnd-style (modeled on its RoutingHelper): snap the fix
    // onto the route for a steady on-road puck + heading, but once engaged ONLY ever search
    // a bounded look-ahead FORWARD of our current progress — never behind, never the whole
    // route — so the camera can't be yanked onto a parallel or earlier leg where the route
    // runs near itself (the "pans to a random spot along the route" bug). Off-route / not
    // navigating → raw.
    val snap = if (navMode && myLocation != null && routePolyline.size >= 2) {
        if (navPuck.engaged) {
            // Bounded forward look-ahead, scaled with speed so a multi-second GPS gap still
            // catches up; a small back-tolerance absorbs standstill jitter. Strictly ahead,
            // so a self-approaching route can't pull us onto the other pass. The perpendicular
            // tolerance also scales with speed (22 m parked → ~35 m at highway speed): OSRM
            // geometry can sit half a road-width off the driven lane on wide/divided roads,
            // and at 70 mph a run of misses froze the puck mid-drive for 6-8 s ("glitching
            // out"). The heading gate is SKIPPED when stopped — myBearing holds its pre-stop
            // value through a light, and a stale bearing vetoing valid snaps right after a
            // turn was another way the puck wedged.
            // Size the look-ahead from the speed AT the last accepted fix, not the live
            // (decaying) model — during a 5-8 s outage the decay would otherwise SHRINK the
            // window exactly when the resume fix needs it big, costing a disengage cycle.
            val aheadSpeed = maxOf(navPuck.speed, navPuck.speedAtAccept)
            val ahead = (aheadSpeed * 8.0).coerceIn(150.0, 600.0)
            // A vehicle sits a lane off the centerline at speed, so the tolerance is 22 m plus
            // speed. The heading gate needs a real course: GPS bearing is noise below 1 m/s.
            snapToRouteWindowed(
                myLocation,
                if (navPuck.kalman.speed < 1.0) null else myBearing,
                routePolyline, routeCum, navPuck.targetM - 25.0, navPuck.targetM + ahead,
                maxM = puckSnapTolerance(aheadSpeed),
            )
        } else {
            // Not yet engaged (nav start, or the ticker just re-keyed on a reroute): one
            // global acquisition to find where we are on this route, then forward-only.
            snapToRouteWindowed(myLocation, myBearing, routePolyline, routeCum, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY)
        }
    } else null
    val displayLoc = snap?.first ?: myLocation
    // Browse cone points the device-facing compass (sensor) when we have it — a stopped
    // phone has no GPS course, so this is the only honest "which way am I facing". Nav is
    // unaffected: there `snap.second` (the road heading) wins, and off-route falls to myBearing.
    // Off-route/no-course fallback while NAVIGATING: use the engaged puck's own route-derived
    // heading (the ticker seeds displayBearing from the road segment) so the ARROW still renders.
    // This is the replay fix: recorded traces often carry no per-fix bearing (no doppler at low
    // speed / older devices), so `myBearing` is null and, with no snap, displayBearing went null —
    // which hid the arrow and left only the dot. The puck always has a route bearing when engaged.
    val displayBearing = snap?.second ?: (if (!navMode) compassHeading else null) ?: myBearing
        ?: (if (navMode && navPuck.engaged) navPuck.displayBearing.takeIf { !it.isNaN() } else null)
    // While the free-drive ticker owns the source, hand applyData the SMOOTHED beam so a
    // compass-driven recomposition can't repaint the raw (jittery) angle between frames.
    val meBearing = if (!navMode && driveFollowing && !browseBeam[0].isNaN()) browseBeam[0] else displayBearing
    // Same guard for the POSITION (user drive 2026-07-14: camera smooth, dot jolting once a
    // second): the ticker draws the puck at the EASED follow point, but each fix's
    // recomposition ran this paint with the RAW fix - the dot teleported forward and the
    // ticker's next frame pulled it back. Paint the eased point while the ticker owns it.
    val mePaint = if (!navMode && driveFollowing && !browseCam[0].isNaN()) LatLng(browseCam[0], browseCam[1]) else displayLoc
    // Feed this fix to the puck motion model (the frame ticker above does the gliding).
    // Gated on the fix being NEW (identity — the ViewModel makes a fresh LatLng per fix and
    // recompositions re-pass the same instance): this block runs in a recomposing scope, and
    // kalman.update / the position-filter step / targetAtMs=now / missCount++ are NOT
    // idempotent — an
    // unrelated recomposition (stale-flag flip, mute toggle) would re-inject a stale GPS
    // speed at high gain (undoing the accelerometer's braking) and re-open the blind
    // reckoning window; the miss branch would count phantom misses toward disengage.
    val newFix = myLocation != null && myLocation !== navPuck.lastFixLoc
    if (navMode && newFix && snap != null) {
        navPuck.lastFixLoc = myLocation
        val m = snap.third
        val now = android.os.SystemClock.elapsedRealtime()
        var accepted = false
        var reanchor = false // a genuine discontinuity — reseed the filter rather than average it in
        if (!navPuck.engaged) {
            navPuck.progressM = m; navPuck.targetM = m; navPuck.engaged = true
            navPuck.smoothWin = Double.NaN // re-seed the boxcar window from the first real speed
            navPuck.fwdRejects = 0
            navPuck.holdReckon = false
            navPuck.headingMisses = 0
            reanchor = true
            accepted = true
        } else {
            // Monotonic forward only: ease in a plausible advance (speed × elapsed × 2.5 +
            // 60 m absorbs a real GPS gap), reject anything else and let dead reckoning hold.
            // Elapsed measured in TRACE time (replays deliver fixes speedup× faster than the
            // wall clock but the ground covered per fix is a full trace-second of travel).
            val dtFix = ((now - navPuck.targetAtMs) / 1000.0)
                .coerceIn(0.0, 10.0)
            val maxStep = navPuck.speed.coerceAtLeast(1.0) * dtFix * 2.5 + 60.0
            val fwd = m - navPuck.targetM
            when {
                // Parked-jitter gate: at ~zero modeled speed a small forward hop is GPS
                // noise, not travel — don't ratchet targetM. The old code accepted EVERY
                // forward wobble at a red light, so the puck crept ahead, and on pull-away
                // the real position sat BEHIND the crept target → every fix rejected as
                // backward → the puck froze until the car re-drove the phantom meters
                // ("progression halts as if I'm not moving"). Thresholds sized for the
                // slowest real traveler: a stroll is ~0.9-1.4 m/s (must flow fix-by-fix),
                // parked doppler noise reads < ~0.4; queue-creep below even that still gets
                // in once it accumulates past the 8 m noise floor.
                fwd in 0.0..maxStep && (navPuck.kalman.speed > 0.5 || fwd > 8.0) -> {
                    navPuck.targetM = m
                    accepted = true
                }
                // An over-cap forward jump that PERSISTS is the new reality (a long fix gap
                // at speed) — accept on the 2nd consecutive one instead of deadlocking:
                // maxStep is computed from the (near-zero, post-stop) modeled speed, so a
                // genuine catch-up could exceed it every time while snaps kept succeeding,
                // freezing targetM for 10+ s mid-drive.
                fwd > maxStep -> {
                    navPuck.fwdRejects += 1
                    if (navPuck.fwdRejects >= 2) {
                        navPuck.targetM = m
                        // A persistent over-cap jump is a genuine discontinuity (a long fix
                        // gap at speed), not noise to be averaged down — snap the position
                        // filter to it, or the bounded correction would spend many seconds
                        // walking the puck across a gap it should simply be on the far side of.
                        reanchor = true
                        accepted = true
                    }
                }
                // Backward / parked-gated: hold — dead reckoning + monotonic draw cover it.
                // ALSO break the over-cap streak: fwdRejects means CONSECUTIVE over-cap
                // fixes; without this reset, two isolated multipath spikes minutes apart at
                // a red light (hundreds of gated jitter fixes in between) would count as
                // "persistent" and drive the puck ~100 m through the light.
                else -> navPuck.fwdRejects = 0
            }
            if (accepted) navPuck.fwdRejects = 0
        }
        navPuck.missCount = 0
        navPuck.headingMisses = 0
        // GPS course below 2 m/s is noise: no cap then.
        navPuck.agreedM = if (myBearing != null && navPuck.kalman.speed >= 2.0) {
            com.lampp.nmaxconnect.feature.map.core.nav.CourseHorizon.agreedUntilM(routePolyline, routeCum, navPuck.targetM, myBearing.toDouble())
        } else Double.POSITIVE_INFINITY
        if (accepted) {
            navPuck.holdReckon = false
            navPuck.targetAtMs = now // anchor for dead reckoning
            // (a REJECTED fix must NOT re-open the blind window: at a standstill that
            // re-armed the creep every second; the old anchor stays until a fix is accepted)
            // ALONG-ROUTE POSITION FILTER, measurement step (issue #251). `targetM` above is
            // still the raw accepted fix — the plausibility gate and the snap window are built
            // on it and keep their hard-won behavior. What the puck DRAWS now comes from
            // `alongM`, which takes this fix as a measurement weighted by the fix's own
            // reported accuracy against the estimate's grown variance. A clean 4 m fix pulls
            // most of the way; a 25 m urban-canyon one barely moves it, which is exactly the
            // fix that used to throw the puck a car-length down the road and back.
            if (reanchor) navPuck.along.reseed(m, myAccuracyM)
            else navPuck.along.update(m, myAccuracyM)
        }
        // The fix's OWN (spike-filtered) measurement is the Kalman MEASUREMENT; the
        // accelerometer steers between fixes (predict step in the frame ticker). Feeding the
        // held state speed here — the old code — re-injected the stale braking speed at
        // near-unity gain through every stop: the stuck-mph/creeping-puck bug. A doppler-less
        // fix simply doesn't measure (predict + decay carry the model).
        mySpeedRaw?.let { navPuck.kalman.update(it.toDouble()) }
        navPuck.speed = navPuck.kalman.speed
        if (accepted) navPuck.speedAtAccept = navPuck.speed
    } else if (navMode && newFix && navPuck.engaged) {
        navPuck.lastFixLoc = myLocation
        // Nothing ahead on the route within tolerance: a GPS spike, or we've drifted off it.
        // HOLD — stay engaged so the ticker keeps dead-reckoning forward along the route —
        // rather than the old global re-snap that teleported the camera onto a random leg.
        // Leave targetM / targetAtMs untouched so the dead-reckoning clock keeps running from
        // the last good fix. A short run of misses disengages to re-acquire (3, not the old 6
        // — at 1 Hz that's still 3 s of frozen puck, and NavEngine's off-route detection
        // (45 m × 4 hits) drives the actual reroute in the meantime).
        navPuck.missCount += 1
        // WHICH kind of miss? Re-run the snap without the heading gate: if the fix is within
        // reach of the line but its course is 55°+ against it while moving, the driver has
        // turned off the route. That is not a spike to dead-reckon through: the arrow
        // used to glide straight on along the old line for 3 s and then freeze at the
        // corner while the car was already down the side street (real drive 2026-09-07,
        // "kept going on the correct route for too long"). Freeze the reckoning now and
        // drop to the raw fix on the 2nd such miss; a distance miss keeps the 3-miss
        // tolerance a canopy spike needs.
        val missSpeed = maxOf(navPuck.speed, navPuck.speedAtAccept)
        val nearLine = if (myBearing != null && navPuck.kalman.speed >= 2.0) {
            snapToRouteWindowed(
                myLocation, null, routePolyline, routeCum,
                navPuck.targetM - 25.0, navPuck.targetM + (missSpeed * 8.0).coerceIn(150.0, 600.0),
                maxM = puckSnapTolerance(missSpeed), rejectPastCorner = false,
            )
        } else null
        val headingMiss = nearLine != null
        if (headingMiss) {
            navPuck.headingMisses += 1
            navPuck.holdReckon = true
            // Already a lane and more off the line while heading away (issue #745, a video:
            // the arrow turned with the route for five seconds while the car went straight
            // past the junction at 48 km/h): the driver is past the turn, not rounding a
            // corner the projection has yet to catch up with, where the car stays within a
            // lane of the line. Drop to the raw fix on this miss, not the second.
            // At least the fix's own accuracy: under city noise a corner's lagging projection
            // puts an on-route fix a lane off for a tick, and the arrow would jump to it.
            if (myLocation.distanceTo(nearLine.first) >= maxOf(PUCK_LEAVE_NOW_M, (myAccuracyM ?: 0f).toDouble())) navPuck.engaged = false
        } else {
            navPuck.headingMisses = 0
        }
        if (navPuck.missCount >= 3 || navPuck.headingMisses >= 2) navPuck.engaged = false
        navPuck.raw = myLocation
        navPuck.rawBearing = myBearing
    } else if (!navMode || !navPuck.engaged) {
        navPuck.engaged = false
        navPuck.raw = myLocation
        navPuck.rawBearing = myBearing
    }
    // Palette in the key so a Settings color-set switch reloads the style, same as a theme flip.
    // The puck style rides the key too: the symbol image is registered once per style load
    // (issue #344), so a size/color change reloads to re-register it.
    // The offline basemap rides the key: entering or leaving an installed region reloads the
    // style with its tile source pointed at the local archive (or back at OpenFreeMap).
    val styleKey = "$styleUri|dark=$darkTheme|amoled=$amoled|pal=${com.lampp.nmaxconnect.feature.map.ui.MapColors.current()}|sat=$satelliteOn|base=${basemapArchive ?: ""}"
    if (appliedStyleKey != styleKey) {
        appliedStyleKey = styleKey
        // An installed offline basemap wins over every style source: the remote Liberty URL
        // cannot load with no signal, and the swap needs the JSON in hand anyway. The MapFonts
        // patch (Roboto glyphs) is used when it exists, else the bundled Liberty asset.
        val look = com.lampp.nmaxconnect.feature.map.ui.MapLook.style.value
        val offline = basemapArchive?.let {
            // The chosen look's patched cache; a look never cached yet falls back to the
            // bundled Liberty asset, the one style that is always on the phone.
            val patched = MapFonts.effective(look.uri)
            val fromPatch = if (patched.startsWith("file://")) runCatching {
                java.io.File(patched.removePrefix("file://")).readText()
            }.getOrNull() else null
            MapFonts.offlineStyle(look, fromPatch) {
                runCatching { context.assets.open("styles/liberty-roboto.json").bufferedReader().use { r -> r.readText() } }.getOrNull()
            }
        }
        // The Liberty-only passes follow the style that loads, not the look alone: offline,
        // the Liberty asset stands in for a look with no cache and is painted as the Map look.
        val painted = offline?.painted ?: look.painted
        val builder = if (offline != null) {
            Style.Builder().fromJson(withLocalBasemap(context, offline.json, basemapArchive))
        } else if (styleUri.startsWith("asset://")) {
            // Bundled style JSON (Liberty re-pointed at Roboto glyphs). Its
            // tile/sprite/glyph URLs are absolute, so it still loads keyless.
            val json = context.assets.open(styleUri.removePrefix("asset://"))
                .bufferedReader().use { it.readText() }
            Style.Builder().fromJson(withLocalBasemap(context, json, basemapArchive))
        } else if (styleUri.startsWith("file://")) {
            // MapFonts' patched Liberty (live style re-pointed at the Roboto
            // glyph host). Read + fromJson rather than trusting native file://
            // handling; a vanished/empty file falls back to the plain URL.
            val f = java.io.File(styleUri.removePrefix("file://"))
            val json = runCatching { f.readText() }.getOrNull()
            if (json.isNullOrBlank()) Style.Builder().fromUri(look.uri)
            else Style.Builder().fromJson(withLocalBasemap(context, json, basemapArchive))
        } else {
            Style.Builder().fromUri(styleUri)
        }
        // The moment setStyle is called the OLD Style object is dead: any access (even
        // .layers) throws "Calling getLayers when a newer style is loading". The manual
        // light/dark flip crashed exactly here - the overlay effects are keyed on darkTheme
        // too, so they re-ran in the load window against the stale reference. Null the ref
        // FIRST so every effect bails until the new style lands in the callback.
        styleRef = null
        map.setStyle(builder) { style ->
            styleRef = style
            if (basemapArchive != null) {
                // The local source goes in AFTER the style has loaded and the layers using it
                // are re-attached, the order the places archives use; a source declared in the
                // JSON or handed to Style.Builder never got past the z0 tile (device 2026-09-14).
                runCatching { style.addSource(VectorSource(LOCAL_BASEMAP_SRC, basemapArchive)) }
                    .onFailure { android.util.Log.w("MapBasemap", "local source add failed", it) }
                runCatching {
                    style.layers.forEachIndexed { i, l ->
                        if (l.id in localBasemapLayerIds) { style.removeLayer(l); style.addLayerAt(l, i) }
                    }
                }.onFailure { android.util.Log.w("MapBasemap", "re-attach failed", it) }
            }
            ensureLayers(style, painted)
            lastAppliedMarkers = null // fresh style = empty sources; force applyData to repopulate
            lastOsmPoiVis = null; lastPreviewTransitHidden = null
            lastPoiFuelOnly = null
            lastNavLabelKey = null
            lastControlsVis = null
            parkingApplied = false
            lastAppliedSavedPins = null
            lastAppliedAmbient = null
            lastAppliedControls = null
            lastAppliedTransitStops = null
            lastTransitBusHidden = null
            origPoiTransitFilter = null
            lastAppliedRouteLine = null
            lastAppliedAlternates = null
            lastAppliedAltColor = null
            lastAppliedMe = null
            lastAppliedMeBearing = null
            lastAppliedPreview = null
            previewApplied = false
            lastRouteMode = -1
            lastBrowseGradKey = null
            lastMeLayerKey = null
            puckOverlayHidLayer[0] = false // fresh style re-created the symbol puck; the ticker re-hides it (puckOverlayOwnsArrow keeps applyData from showing it meanwhile)
            lastEnsureKey[0] = -1 // fresh style dropped the overlay layers - re-ensure on next pass
            lastGradM[0] = -1e9 // force the nav split to re-render on the fresh style
            splitReset[0] = true
            PoiIcons.satellite = satelliteOn
            PoiIcons.addTo(context, style)
            // The Map look takes the palette; another OpenFreeMap look keeps its own and
            // takes only the look-independent passes.
            when {
                painted -> applyMapTheme(StyleHost(style), darkTheme, amoled)
                else -> applyLookTheme(StyleHost(style), darkTheme)
            }
            if (satelliteOn) applySatelliteLabels(style)
            emphasizeShields(context, style)
            applyData(map, style, context, darkTheme, ambientCoversView, routePolyline, routeColor, routeTrafficSpans, alternates, altColor, markers, ambientPois, trafficControls, transitStops, mePaint, meBearing, myAccuracyM, locationStale, previewTarget, routeProgress, navMode, parkingSpot, savedPins, poisEnabled)
            ensureSatellite(style, satelliteOn)
            ensureNavRoadLabels(style, navMode, darkTheme, context.resources.displayMetrics.density, navLabelExclude)
            // The traffic raster is Google's tile server, and
            // not during a drive: the route line carries the traffic, and in the tilted
            // drive view the raster's tiles load at a different zoom for every distance and
            // expire as you go, so the colored bands along a highway grew, shrank and
            // blinked (issue 733).
            ensureTraffic(style, trafficOn && !navMode)
            ensureTransit(style, transitOn, accentMetro, accentTrains)
            ensureTopography(style, topographyOn)
        }
    } else {
        styleRef?.let {
            applyData(map, it, context, darkTheme, ambientCoversView, routePolyline, routeColor, routeTrafficSpans, alternates, altColor, markers, ambientPois, trafficControls, transitStops, mePaint, meBearing, myAccuracyM, locationStale, previewTarget, routeProgress, navMode, parkingSpot, savedPins, poisEnabled)
            // AUDIT FIX 3e (2026-07-15): the ensure* helpers are idempotent but each call
            // probes the style over JNI (getLayer/getSource) - per recomposition, that's
            // four probe sets during every camera flight for nothing. They only need to run
            // when their toggle actually flips; the style-reload branch above still calls
            // them unconditionally on a fresh style.
            val ensureKey = (if (satelliteOn) 1 else 0) or (if (trafficOn) 2 else 0) or
                (if (transitOn) 4 else 0) or (if (topographyOn) 8 else 0) or
                (if (navMode) 16 else 0) or (if (darkTheme) 32 else 0) or
                (if (accentMetro) 64 else 0) or (if (accentTrains) 128 else 0)
            if (ensureKey != lastEnsureKey[0]) {
                lastEnsureKey[0] = ensureKey
                ensureNavRoadLabels(it, navMode, darkTheme, context.resources.displayMetrics.density, navLabelExclude)
                ensureSatellite(it, satelliteOn)
                ensureTraffic(it, trafficOn && !navMode)
                ensureTransit(it, transitOn, accentMetro, accentTrains)
                ensureTopography(it, topographyOn)
            }
        }
    }

    if (previewTarget == null) lastPreviewTarget = null
    // Shift the map's optical center up by the bottom-sheet height so the
    // focused pin sits in the *visible* strip above the place sheet instead of
    // being hidden behind it. Padding is the map's single source of truth, so
    // every camera move below respects it. Reset to 0 when no sheet is up.
    // Bottom (portrait sheet) and left (landscape side panel) fold into ONE key so a change
    // on either axis re-applies padding; appearance on either axis re-frames.
    val insetKey = cameraBottomInsetPx * 31 + cameraLeftInsetPx
    if (insetKey != lastInsetPx) {
        // Only re-frame when the sheet APPEARS or grows (lift the pin above it). When it
        // shrinks to 0 (sheet closed) we must NOT null lastCameraTarget — doing so let the
        // else-branch below re-center on the now-stale cameraTarget at a zoomed-out level,
        // yanking the map back to the tapped place and zooming out after you'd panned away.
        val grew = insetKey > lastInsetPx
        lastInsetPx = insetKey
        map.setPadding(cameraLeftInsetPx, 0, 0, cameraBottomInsetPx)
        // Not while a route is up: the route fit re-frames for the new inset itself, and a
        // nulled target made the NEXT frame fly to the selected place, canceling that fit
        // (the chooser's "Compare routes" swap landed zoomed in on the destination, 2026-09-17).
        if (grew && !(routePolyline.size >= 2 && !navMode)) lastCameraTarget = null // re-frame the current target against the new inset
    }
    // While the results sheet is closed forget the last marker fit, so pulling the list back
    // up frames the cluster again even after a manual pan away - EXCEPT while a place sheet
    // is open (holdMarkerFit): closing a result back to the list must not re-frame the whole
    // cluster under the user (the "zooms me out when I exit the POI" report, 2026-07-18).
    if (!frameMarkers && !holdMarkerFit) lastFittedMarkersKey = null
    when {
        // A recenter TAP always wins — even if we're already on the target (the
        // `target != lastCameraTarget` guard below used to swallow it after a manual pan) or a
        // route/markers would otherwise hold the camera. Force a move to the user, once per tap.
        recenterTick != lastRecenterTick -> {
            lastRecenterTick = recenterTick
            val t = myLocation ?: cameraTarget
            if (t != null) {
                lastCameraTarget = t
                // A vague fix (approximate permission / weak network) zooms out to FIT the
                // accuracy circle: at street zoom a 2 km halo covers the whole screen as an
                // invisible uniform wash - the blob only reads when its edge is on screen.
                val acc = myAccuracyM
                val zoom = when {
                    acc != null && acc > 100f -> {
                        // MapLibre's zoom scale is DENSITY-INDEPENDENT (m per dp, 512-tile
                        // constant), not physical pixels. The first cut used physical px +
                        // the 256-tile constant and landed ~2.5 levels too CLOSE on a 2.75x
                        // phone - the 2 km circle overflowed the screen as the same invisible
                        // uniform wash the fit exists to avoid.
                        val density = mapView.resources.displayMetrics.density
                        val screenDp = (mapView.width / density).coerceAtLeast(1f)
                        val mpd = (acc.toDouble() * 2 / 0.7) / screenDp
                        (Math.log((78271.517 * Math.cos(Math.toRadians(t.lat))) / mpd) / Math.log(2.0)).coerceIn(3.0, 15.0)
                    }
                    cameraBottomInsetPx > 0 || cameraLeftInsetPx > 0 -> com.lampp.nmaxconnect.feature.map.core.config.CalibrationStore.latest.tune("browseZoomFocus", 16.5)
                    // 15.5 (~1000ft), matching the launch-center and search flies - the tap
                    // used to land at 15.0 while every other path used 15.5, so a follow-up
                    // camera move visibly changed zoom (part of the locate rubber-band).
                    // All three browse zooms are fleet-tunable through calibration.json
                    // ("browseZoom" / "browseZoomWide" / "browseZoomFocus").
                    else -> com.lampp.nmaxconnect.feature.map.core.config.CalibrationStore.latest.tune("browseZoom", 15.5)
                }
                if (driveFollowing && !navMode) {
                    // The free-drive ticker owns the camera and its per-frame moveCamera
                    // CANCELS an animateCamera mid-flight - the zoom landed wherever the
                    // animation was when interrupted, a different level every tap (user
                    // 2026-07-15: "doesn't bring me back to the standard zoom consistently").
                    // Hand the ticker a zoom GOAL instead; it eases position and zoom together.
                    browseZoomGoal[0] = zoom
                } else {
                    flightDepth[0]++
                    map.animateCamera(CameraUpdateFactory.newLatLngZoom(MLLatLng(t.lat, t.lng), zoom), 500, flightCb())
                }
            }
        }
        // Previewing a step takes over the camera (and holds, suppressing
        // nav-follow) so you can look ahead at where you'd turn.
        previewTarget != null -> {
            lastNavTarget = null // so nav-follow re-centers cleanly when the preview ends
            // The live overview refits every few seconds and took the camera straight back.
            overviewLive[0] = false
            if (previewTarget != lastPreviewTarget) {
                lastPreviewTarget = previewTarget
                // JUMP, don't fly (2026-07-21, real-drive "lag when swiping through turns"):
                // animateCamera interpolates the camera THROUGH every intermediate viewport
                // for the whole flight, and at nav zoom + tilt each of those frames loads and
                // places tiles along the way - swiping several steps queued 700 ms flights
                // and the map fell behind the finger on a mid-range phone. A straight
                // moveCamera renders exactly ONE new viewport per swipe (Google's step
                // preview jumps too). The tilt/bearing reset to a flat top-down preview
                // rides the same single move.
                map.moveCamera(
                    CameraUpdateFactory.newCameraPosition(
                        org.maplibre.android.camera.CameraPosition.Builder()
                            .target(MLLatLng(previewTarget.lat, previewTarget.lng))
                            .zoom(16.5)
                            .tilt(0.0)
                            .bearing(0.0)
                            .build(),
                    ),
                )
            }
        }

        navMode && myLocation != null && navFollowing -> {
            // The per-frame follow-camera now runs in the motion ticker above (continuous
            // glide — that's what fixes the "stiff" throttled-ease feel). Here we only handle
            // the PRE-ENGAGE / off-route case (puck not snapped to the route yet): a throttled
            // eased re-point to the raw fix until the ticker takes over. Keeping this case
            // matched even when engaged stops a mid-nav reroute from falling through to the
            // fit-route case and zooming the whole route out.
            if (!navPuck.engaged) {
                val loc = displayLoc ?: myLocation
                val brg = lastNavBearing ?: displayBearing ?: 0f
                val moved = lastNavTarget?.let { it.distanceTo(loc) > 4.0 } ?: true
                val turned = lastNavBearing?.let { kotlin.math.abs(((brg - it + 540f) % 360f) - 180f) > 2f } ?: true
                if ((moved || turned) && !scaling[0] && !twoDown[0]) {
                    lastNavTarget = loc
                    lastNavBearing = brg
                    val rawSp = (mySpeed ?: 0f).coerceIn(0f, 30f)
                    navZoomSpeed[0] += (rawSp - navZoomSpeed[0]) * 0.3f
                    val speedZoom = NavFraming.zoom(18.5 - (navZoomSpeed[0] / 30f) * (18.5 - 15.8), navPuck.framer.zoomOffset) // even closer default (user 2026-07-15, was 18.0-15.5); speed still zooms out
                    val zoom = (if (!navUserZoom[0].isNaN()) navUserZoom[0] else speedZoom).let { z -> if (!navUserZoom[0].isNaN()) z else NavFraming.nearTurn(z, NavTurnTarget.aheadM(loc, brg.toDouble()), rawSp.toDouble()) }
                    val preTilt = NavFraming.tiltAt(zoom, 55.0) // flatter when that zoom is far out
                    val now = android.os.SystemClock.uptimeMillis()
                    if (navStartCutMs[0] == 0L) {
                        // Google's start: cut straight to the car at street zoom, flat, then
                        // tilt in slowly. Flying from the overview down to the nav zoom loaded
                        // and placed a fresh tile set at every zoom it passed through (4a: 6-10
                        // fps for three seconds); a cut loads one viewport, and the slow tilt
                        // lets the horizon's tiles arrive a few at a time.
                        navStartCutMs[0] = now
                        navStartTilting[0] = !navNorthUpOn
                        navTiltEase[0] = 0.0
                        cutReveal()
                        map.moveCamera(
                            CameraUpdateFactory.newCameraPosition(
                                CameraPosition.Builder()
                                    .target(MLLatLng(loc.lat, loc.lng))
                                    .zoom(zoom)
                                    .tilt(0.0)
                                    .bearing(if (navNorthUpOn) 0.0 else brg.toDouble())
                                    .padding(0.0, map.height * navPuck.framer.pad, 0.0, 0.0)
                                    .build(),
                            ),
                        )
                    } else {
                        preEngageAnimUntil[0] = now + 600 // the ticker's parked tilt waits for this flight
                        map.animateCamera(
                            CameraUpdateFactory.newCameraPosition(
                                CameraPosition.Builder()
                                    .target(MLLatLng(loc.lat, loc.lng))
                                    .zoom(zoom)
                                    // Still tilting in from the cut: the same ease the ticker runs.
                                    .tilt(
                                        if (navNorthUpOn) 0.0 else if (navStartTilting[0])
                                            preTilt * (1.0 - kotlin.math.exp(-(now - navStartCutMs[0]) / 1000.0 / NAV_START_TILT_TAU_S))
                                        else preTilt
                                    )
                                    .bearing(if (navNorthUpOn) 0.0 else brg.toDouble())
                                    .padding(0.0, map.height * navPuck.framer.pad, 0.0, 0.0)
                                    .build(),
                            ),
                            550,
                        )
                    }
                }
            }
        }

        // Keyed on the insets too, not just the geometry: minimizing the chooser shrinks the
        // bottom inset, and re-running the fit then re-frames the route CLOSER over the freed
        // map (user 2026-07-14); the top-card measurement landing a frame late corrects the
        // same way instead of leaving a fit that ignored it.
        // AUDIT FIX 2 (2026-07-15): this branch stays MATCHED during nav but its body is a
        // no-op swallow - once the nav camera detached (Overview tap, a mid-drive pan), the
        // nav follow branch above stopped matching and evaluation fell through HERE, whose
        // key always mismatches in nav (the chooser insets are gone), so the next ~1 Hz
        // recomposition fired an uninvited 800 ms whole-route flight: mid-drive pans got
        // yanked to a route overview, reroutes-while-detached teleported the view, and the
        // Overview tap raced its own dedicated fit (two flights, loser canceled mid-air) -
        // the "intermittent" transition hitch. Matched-but-swallowed (not !navMode on the
        // condition) so the branches BELOW stay unreachable during nav, same pattern as the
        // nav follow branch's own pre-engage swallow.
        routePolyline.size >= 2 &&
            (navMode || (!holdRouteFit && routeFitKey(routePolyline, alternates, cameraBottomInsetPx, cameraLeftInsetPx, cameraTopInsetPx) != lastFittedRouteKey)) -> {
            if (!navMode) { // in-nav framing is owned by the follow ticker + navOverviewTick
                lastFittedRouteKey = routeFitKey(routePolyline, alternates, cameraBottomInsetPx, cameraLeftInsetPx, cameraTopInsetPx)
                val builder = MLLatLngBounds.Builder()
                routePolyline.forEach { builder.include(MLLatLng(it.lat, it.lng)) }
                // Every route on offer, not just the selected one: the others ran under the
                // endpoints card, where they can be neither seen nor tapped.
                alternates.forEach { (_, line) -> line.forEach { builder.include(MLLatLng(it.lat, it.lng)) } }
                // Reserve room at the bottom for the directions panel AND at the top for the
                // endpoints card, so the route's start/end frame in the VISIBLE strip between
                // them instead of hiding behind either (user 2026-07-14).
                val fp = fitPadding(map, cameraTopInsetPx, cameraBottomInsetPx, 140)
                val pad = fp.side
                val bottom = fp.bottom
                val top = fp.top
                val bounds = builder.build()
                // A continental trip fit zooms out until nothing has context; past ~12 degrees
                // of span, frame the DESTINATION area instead - the end point is the part worth
                // seeing (user 2026-07-14), and the route line still leads off-screen toward it.
                val huge = bounds.latitudeSpan > 12.0 || bounds.longitudeSpan > 14.0
                runCatching {
                    if (huge) {
                        val end = routePolyline.last()
                        flightDepth[0]++
                        map.animateCamera(
                            CameraUpdateFactory.newLatLngZoom(MLLatLng(end.lat, end.lng), 9.0), 800, flightCb(),
                        )
                        return@runCatching
                    }
                    flightDepth[0]++
                    map.animateCamera(
                        CameraUpdateFactory.newLatLngBounds(bounds, pad, top, pad, bottom), 800, flightCb(),
                    )
                }
            }
        }

        frameMarkers && markers.isNotEmpty() && markerFitKey(markers) != lastFittedMarkersKey -> {
            lastFittedMarkersKey = markerFitKey(markers)
            // Consume the pending camera target: the results-sheet inset growing nulls
            // lastCameraTarget (to re-frame a place against the sheet), and with it null the
            // else-branch below re-fires on the STALE center (the VM center only updates on
            // user gestures) — one recomposition after this frame it yanked the camera back
            // to wherever you were before the search (device-seen 2026-07-09).
            lastCameraTarget = cameraTarget
            // HOLD THE VIEW when the user searched from a close zoom and enough hits landed in
            // it (user 2026-09-15: zoomed in to a few blocks, "food" flew the map out to frame
            // every hit; Google keeps the view and lets the list carry the rest). The strip
            // above the results sheet is the visible part, so hits under the sheet do not count.
            val holdView = run {
                val vr = runCatching { map.projection.visibleRegion.latLngBounds }.getOrNull() ?: return@run false
                val spanM = com.lampp.nmaxconnect.feature.map.core.model.LatLng(vr.latitudeSouth, vr.longitudeWest)
                    .distanceTo(com.lampp.nmaxconnect.feature.map.core.model.LatLng(vr.latitudeNorth, vr.longitudeWest))
                if (spanM > HOLD_VIEW_SPAN_M) return@run false
                val visibleBottom = map.height - cameraBottomInsetPx
                val inside = markers.count { m ->
                    val pt = map.projection.toScreenLocation(MLLatLng(m.location.lat, m.location.lng))
                    pt.x >= 0f && pt.x <= map.width && pt.y >= 0f && pt.y <= visibleBottom
                }
                inside >= minOf(holdViewMinHits, markers.size)
            }
            val lead = markers.firstOrNull()
            if (!holdView && lead?.areaZoom != null) {
                // A country, a state, a city or a postal code leads the results (issue #752):
                // framed at its own zoom. The cluster fit below put a country at street level
                // in its middle, with the hotels Google pads the list with.
                flightDepth[0]++
                map.animateCamera(CameraUpdateFactory.newLatLngZoom(MLLatLng(lead.location.lat, lead.location.lng), lead.areaZoom), 700, flightCb())
            } else if (!holdView) {
                // Frame the result CLUSTER, not every last pin: a single stray hit hundreds of
                // miles away (Google pads sparse local searches with far matches) used to zoom
                // the camera out to a continental view. Median-center the pins and drop outliers
                // beyond 4x the median spread (min 40 km) before fitting (user 2026-07-09).
                // A SEARCH frames its leading results, not all sixty (2026-10-04): the list leads
                // with what is near you, and framing every hit in the metro flew the map out until
                // the near ones were dots ("it gave me options quite far away").
                val pts = markers.take(fitLeadCount.coerceAtLeast(1)).map { it.location }
                val medLat = pts.map { it.lat }.sorted()[pts.size / 2]
                val medLng = pts.map { it.lng }.sorted()[pts.size / 2]
                val med = com.lampp.nmaxconnect.feature.map.core.model.LatLng(medLat, medLng)
                val dists = pts.map { it.distanceTo(med) }.sorted()
                val cutoff = maxOf(dists[dists.size / 2] * 4, 40_000.0)
                val cluster = pts.filter { it.distanceTo(med) <= cutoff }
                if (cluster.size == 1) {
                    flightDepth[0]++
                    map.animateCamera(
                        CameraUpdateFactory.newLatLngZoom(
                            MLLatLng(cluster[0].lat, cluster[0].lng), 15.0,
                        ),
                        flightCb(),
                    )
                } else {
                    val builder = MLLatLngBounds.Builder()
                    cluster.forEach { builder.include(MLLatLng(it.lat, it.lng)) }
                    // Keep the cluster above the results sheet (peek covers the bottom half).
                    val fp = fitPadding(map, 0, cameraBottomInsetPx, 160)
                    runCatching {
                        flightDepth[0]++
                        map.animateCamera(CameraUpdateFactory.newLatLngBounds(builder.build(), fp.side, fp.top, fp.side, fp.bottom), 700, flightCb())
                    }
                }
            }
        }

        // Free-drive follow owns the camera from the per-frame ticker above; swallow the
        // generic recenter-on-fix below so a new GPS fix (which changes myLocation every
        // second) doesn't fire an animateCamera that fights the smooth glide.
        !navMode && driveFollowing && myLocation != null -> {
            lastCameraTarget = myLocation // keep the else-branch baseline current for when follow ends
        }

        else -> {
            // The live fix is only a fallback target on an EMPTY map: with results/markers up,
            // falling back to it meant merely COLLAPSING the results sheet (inset change ->
            // recomposition) flew the camera away from the results to wherever the user
            // physically is - the "minimize the list and it snaps to my location" bug (user
            // 2026-07-18). An explicit cameraTarget still always wins.
            val target = cameraTarget ?: myLocation?.takeIf { markers.isEmpty() }
            if (target != null && target != lastCameraTarget) {
                // GPS JITTER GATE (user 2026-07-18, "rubber band on the locate button"): when
                // the target is the LIVE FIX (no explicit cameraTarget), a fresh fix a few
                // meters off used to re-fly the camera right after the locate flight settled,
                // and at THIS branch's own default zoom rather than the tap's - a visible
                // snap. A fix that moved less than ~40 m is the same place: adopt it silently
                // so the guard stays current, and never fly for it.
                val prev = lastCameraTarget
                // "Search this area" names the view the camera is already on: nothing to fly to.
                // Read off the visible box, as the VM does: a bounds fit leaves padding on the
                // camera, which moves its target away from the middle of the view.
                val alreadyThere = map.projection.visibleRegion.latLngBounds.let {
                    LatLng((it.latitudeSouth + it.latitudeNorth) / 2, (it.longitudeWest + it.longitudeEast) / 2).distanceTo(target) < 5.0
                }
                if (alreadyThere || (cameraTarget == null && prev != null && target.distanceTo(prev) < 40.0)) {
                    lastCameraTarget = target
                } else {
                    lastCameraTarget = target
                    // Zoom in closer when a place sheet is up (focusing a single pin),
                    // looser for a plain recenter - unless a deep link asked for its own zoom.
                    // 15.5 (~1000ft), not 16.5: the search fly-to used to land one notch past
                    // EVERY heavy tier at once (flat buildings z16, MS overlay z16, 3D z17, and a
                    // bigger POI cap) - searching a dense city hitched on arrival while all of it
                    // loaded (user 2026-07-17, London). At 15.5 arrival is roads+labels+POIs;
                    // buildings are one pinch away. Matches the locate-me fly (also 15.5).
                    val base = cameraTargetZoom ?: if (cameraBottomInsetPx > 0) com.lampp.nmaxconnect.feature.map.core.config.CalibrationStore.latest.tune("browseZoom", 15.5) else com.lampp.nmaxconnect.feature.map.core.config.CalibrationStore.latest.tune("browseZoomWide", 14.5)
                    // Focusing a place never zooms OUT (issue #636): tapping through places at
                    // street zoom used to drop the map to 15.5 on every tap, where the places
                    // being tapped through no longer draw. Farther out than 15.5 it still flies
                    // in; a link's own zoom still wins.
                    val zoom = if (cameraTargetZoom == null && cameraBottomInsetPx > 0) maxOf(base, map.cameraPosition.zoom.coerceAtMost(19.0)) else base
                    flightDepth[0]++
                    map.animateCamera(
                        CameraUpdateFactory.newLatLngZoom(MLLatLng(target.lat, target.lng), zoom), flightCb(),
                    )
                }
            }
        }
    }
}

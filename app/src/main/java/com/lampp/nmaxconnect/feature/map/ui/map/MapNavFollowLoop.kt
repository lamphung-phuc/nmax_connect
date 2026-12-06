package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.withFrameNanos
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng as MLLatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

@Composable
@NonRestartableComposable // reads stay in MapCanvas's recompose scope, as before the move
internal fun MapCanvasState.NavFollowLoop(
    navMode: Boolean,
    routePolyline: List<LatLng>,
    myBearingHolder: State<Float?>,
    navFollowingHolder: State<Boolean>,
    puckAt: DoubleArray?,
    puckCum: DoubleArray,
    routeCum: DoubleArray,
    puckLine: List<LatLng>,
    context: Context,
    navBarTopHolder: State<Float>,
    navNorthUpHolder: State<Boolean>,
    leftInsetHolder: State<Int>,
    puckScreenCb: State<(Float, Float) -> Unit>,
    routeColorHolder: State<String>,
    routeSpansHolder: State<List<Triple<Float, Float, Int>>>,
    darkHolder: State<Boolean>,
    amoledHolder: State<Boolean>,
) {
    LaunchedEffect(navMode, routePolyline) {
        if (!navMode) {
            // AUDIT FIX 7 (2026-07-15): only tear the camera down on an ACTUAL nav exit. This
            // effect is keyed on routePolyline too (so reroutes relaunch the puck ticker), which
            // meant every route swap in the CHOOSER (picking an alternate, editing stops) re-ran
            // this branch and its moveCamera killed the route-fit flight at frame ~0 - the
            // "picking an alternate kills the fly-over" hitch. wasNavRef makes the teardown
            // one-shot per real drive.
            // Nav ended (or never ran): the ticker that owns the overlay is gone, so drop it HERE -
            // the in-ticker drops never run once the effect is canceled (the arrow stayed on the
            // browse map after ending a demo, user 2026-09-03).
            dropPuckOverlay()
            turnDeclutter.restore(styleRef) { applyOpenPlacesHidden(it) }
            if (!wasNavRef[0]) return@LaunchedEffect
            wasNavRef[0] = false
            navPuck.kalman.reset() // nav ended — don't carry a stale speed into the next trip
            navUserTilt[0] = Double.NaN // shove-set tilt is a per-drive override
            navTiltEase[0] = 55.0 // next drive starts at the default pitch, not wherever this one ended
            navTiltCeiling[0] = Double.NaN // the next drive's padding may differ
            navStartCutMs[0] = 0L
            navStartTilting[0] = false
            // Camera padding is STICKY MapLibre state: the nav view's puck-low offset (top padding,
            // set on every follow frame + the pre-engage case) would otherwise shift the browse
            // camera's center for the rest of the session. Bearing + tilt are sticky the same way.
            // ONE INSTANT move, not an animate: the 450 ms level-out used to get CANCELED
            // mid-flight by the next camera write (a browse recenter, the follow ticker seeding)
            // and left the map PARTIALLY rotated after a drive - the "still not quite north-up"
            // report (user 2026-07-14). A snap can't be interrupted; the free-drive follow's
            // live-read ease still smooths any rotation that arrives later.
            mapRef?.moveCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .bearing(0.0)
                        .tilt(0.0)
                        .padding(0.0, 0.0, 0.0, 0.0)
                        .build(),
                ),
            )
            return@LaunchedEffect
        }
        wasNavRef[0] = true
        navPuck.engaged = false
        val navWin = doubleArrayOf(Double.NaN) // route-split window end (m); relaunch = fresh route = re-anchor
        val cutStart = doubleArrayOf(Double.NaN) // cut piece [start, end] along the route (m)
        val cutEnd = doubleArrayOf(Double.NaN)
        val aheadAnchor = doubleArrayOf(Double.NaN) // where the uploaded ahead line begins (m)
        // Double-buffered pieces (see ROUTE_CUT_SRC_B): per slot, the range its geometry covers;
        // which slot is shown; which slot holds an upload not yet on screen (-1 none), its tag, and
        // how many frames its tiles have been seen.
        val cutLo = doubleArrayOf(Double.NaN, Double.NaN); val cutHi = doubleArrayOf(Double.NaN, Double.NaN)
        val winLo = doubleArrayOf(Double.NaN, Double.NaN); val winHi = doubleArrayOf(Double.NaN, Double.NaN)
        // Each copy's bounding box (south, west, north, east), for the off-screen test below.
        val cutBox = Array(2) { DoubleArray(4) { Double.NaN } }
        val winBox = Array(2) { DoubleArray(4) { Double.NaN } }
        val slotState = intArrayOf(0, -1, 0, 0, 0, -1, 0, 0, 0, 0) // cut: active, pending, gen, seen; window: same; ages
        var routeGen = 0
        // Test dial `debug.map.tune.camTurnTau` (seconds): how quickly the camera swings through a
        // turn; read once per drive.
        val camTurnTau = com.lampp.nmaxconnect.feature.map.ui.AppTune.local("camTurnTau")?.takeIf { it in 0.1..3.0 } ?: CAM_BRG_TAU_TURN
        // Test dial `debug.map.tune.puckGestureSwap 1`: swap to the map's own symbol while a
        // gesture moves the camera. Off: on a 4a the car vanished for several frames at each end
        // of a pinch, because the symbol is not on screen the frame the overlay is dropped.
        val puckGestureSwap = com.lampp.nmaxconnect.feature.map.ui.AppTune.local("puckGestureSwap")?.let { it != 0.0 } ?: false
        // Test dial `debug.map.tune.turnDeclutter 0`: never hide layers in turns or gestures (A/B).
        val turnDeclutterTune = com.lampp.nmaxconnect.feature.map.ui.AppTune.local("turnDeclutter")?.let { it != 0.0 } ?: true
        val gestureDeclutterTune = com.lampp.nmaxconnect.feature.map.ui.AppTune.local("gestureDeclutter")?.let { it != 0.0 } ?: false
        var buffersReset = true
        var lastNanos = 0L
        // STANDING STILL COSTS NOTHING (issue #605, 2026-09-25): the loop used to redraw the map at
        // 60 fps whatever happened, so a route left up in a parked car held a core at ~93% and ran
        // the phone hot (4a: 59 fps and 93% CPU while stationary). The camera write below is now
        // skipped when it would not change anything, and once the puck is stopped and nothing has
        // been written for a second the loop checks 8 times a second instead of every frame. Any
        // movement brings it straight back to full rate.
        val lastCamWrite = DoubleArray(7) { Double.NaN }
        var idleFrames = 0
        val detachedCam = DoubleArray(5) { Double.NaN } // live camera last frame, while detached
        val detachedMovedMs = longArrayOf(0L) // when the detached camera last moved (a gesture)
        // The dot's source only when it moved: a GeoJSON upload is a re-render, and before the arrow
        // engages (a parked car) this ran on every frame with the same point.
        val lastMe = DoubleArray(3) { Double.NaN }
        fun writeMe(style: Style, p: LatLng, bearing: Float): Boolean {
            if (kotlin.math.abs(p.lat - lastMe[0]) < 1e-8 && kotlin.math.abs(p.lng - lastMe[1]) < 1e-8 &&
                kotlin.math.abs(bearing - lastMe[2]) < 0.1
            ) return false
            lastMe[0] = p.lat; lastMe[1] = p.lng; lastMe[2] = bearing.toDouble()
            setMeSource(style, p, bearing)
            return true
        }
        while (true) {
            if (idleFrames > 60 && navPuck.speed < 0.3) kotlinx.coroutines.delay(NAV_IDLE_TICK_MS)
            val now = withFrameNanos { it }
            // Two frame deltas: dtRaw (true wall-clock, for the PHYSICS — a janky 150 ms frame
            // must integrate 150 ms of travel, else the puck loses distance and lurches at each
            // fix) and dt (clamped, for the EASING filters only, where a huge step just means
            // "snap most of the way" and 0.1 s keeps them stable).
            val dtRaw = if (lastNanos == 0L) 0.0 else ((now - lastNanos) / 1e9)
            val dt = dtRaw.toFloat().coerceIn(0f, 0.1f)
            lastNanos = now
            val style = styleRef ?: continue
            val dtT = dtRaw
            // EASE-ONLY time step, capped at ~4 smooth frames (issue #251, video-diagnosed): a
            // main-thread hitch (the 400 m road-label pass lands near junctions) delivered one
            // frame with dtE up to 0.3 s, and the exponential eases then moved 45-70% of their
            // remaining error in that SINGLE visible frame - the puck is drawn at its own point,
            // so the whole map lurched sideways under a rock-steady puck (the reporter's clip:
            // steady forward glide, 10-16 px lateral yanks in bursts at the intersection). The
            // INTEGRATION steps (Kalman predict, dead-reckoning) keep real dtT - physics must
            // not lose time - but the cosmetic eases below (progress, bearing, camera, zoom,
            // tilt, padding) use this capped step, so a hitch's catch-up spreads over the next
            // few frames instead of hitting the glass at once.
            val dtEase = dt.coerceAtMost(0.065f)
            if (navPuck.engaged && routePolyline.size >= 2) {
                // Kalman-predict the speed each frame: fold the MEASURED forward acceleration
                // into the modeled speed, so braking kills the prediction NOW — not at the next
                // GPS fix. The old last-fix-speed × elapsed reckoning glided at full speed for up
                // to a second after you hit the brakes, and monotonic progress could never walk
                // it back (the "puck sits ahead of me when I stop" weirdness). The projection
                // bearing is the VEHICLE's course (myBearing), not the drawn puck's route bearing
                // — when the puck has overshot around a corner those diverge, and projecting onto
                // the puck's own bearing attenuates (90°) or even INVERTS (U-turn) the braking
                // signal exactly when it matters most.
                val vehBrg = myBearingHolder.value?.toDouble()
                    ?: (if (navPuck.displayBearing.isNaN()) null else navPuck.displayBearing.toDouble())
                val fwd = if (vehBrg == null) 0.0
                else com.lampp.nmaxconnect.feature.map.core.location.forwardAccel(
                    worldAccel[0].toDouble(), worldAccel[1].toDouble(), vehBrg,
                )
                // Clamp the predict step (an app-pause gap shouldn't integrate minutes of stale
                // accel); the GPS fix after the gap re-measures anyway.
                MapPerf.uiFrame((dtT * 1000).toInt(), parked = idleFrames > 60)
                mapRef?.cameraPosition?.let { cp -> MapPerf.zoom = cp.zoom; MapPerf.tilt = cp.tilt }
                MapPerf.following = navFollowingHolder.value
                MapPerf.symbolsHidden = turnDeclutter.active
                navPuck.kalman.predict(fwd, dtT.coerceAtMost(0.5))
                navPuck.speed = navPuck.kalman.speed
                // Dead-reckon by INTEGRATING the live modeled speed — over THIS frame's part of
                // the blind window since the fix (TRACE time; the window caps how far a dropped
                // GPS signal can run the puck away down the route).
                // Blind window = 3 s (was 2): some chipsets deliver fixes 2.5-3.5 s apart under
                // canopy, and a 2 s cap made the puck glide-stall-lurch every cycle at exactly
                // that cadence. 3 s still bounds a dropped-signal runaway to ~100 m at highway
                // speed, and the decay below shaves the model right after it.
                // A heading miss (see the fix block) pins the reckoning clock past its cap: the
                // car turned off this line, so gliding the arrow further along it is fiction.
                val sinceFix = if (navPuck.holdReckon) DEAD_RECKON_S + 1.0
                else (android.os.SystemClock.elapsedRealtime() - navPuck.targetAtMs) / 1000.0
                // Past the dead-reckon window with no accepted fix = a measurement outage: decay
                // the modeled speed toward 0 (there's no evidence we're still moving) so the
                // zoom/look-ahead don't ride a stale speed forever. A resumed fix re-measures.
                if (sinceFix > DEAD_RECKON_S) navPuck.kalman.decay(dtT.coerceAtMost(0.5))
                // ALONG-ROUTE POSITION FILTER, predict step (issue #251). The puck's SPEED has
                // been Kalman-filtered since June; its POSITION never was — `targetM` took the
                // snapped fix RAW, so every meter of along-route GPS noise was a meter the puck
                // actually had to travel, once a second, for the whole drive. Here the estimate
                // dead-reckons forward at the modeled speed and its variance grows with time;
                // the fix folds in at the ingest site below as a MEASUREMENT weighted against
                // that variance, rather than replacing the estimate outright. The reckoning is
                // bounded by the same blind window as before, so a dropped signal still can't
                // run the puck away down the route.
                val tEnd = sinceFix.coerceIn(0.0, DEAD_RECKON_S)
                val tStart = (sinceFix - dtT).coerceIn(0.0, DEAD_RECKON_S)
                navPuck.along.predict(
                    if (tEnd > tStart) navPuck.kalman.speed * (tEnd - tStart) else 0.0,
                    dtT,
                )
                // FRONT-TO-BACK SMOOTHNESS (issue #251). The puck used to ease toward the predicted
                // position and then get clamped monotonic. Both halves are individually reasonable
                // and together they surge and stall at exactly the fix cadence: every fix reset the
                // reckoning, so the target JUMPED by however much it had over- or under-shot. An
                // overshoot put the target BEHIND the puck, the ease pulled backward, and the
                // monotonic clamp FROZE the puck until the reckoning caught up. A few meters of
                // ordinary GPS noise did that once a second, forever.
                //
                // Corrected in the RATE domain instead: the puck always advances at the modeled
                // speed, and the estimate error enters as a BOUNDED nudge to that rate. It cannot
                // stall (the floor is 0 only when the model says stopped), it cannot lurch (the
                // nudge is capped as a fraction of speed), and it is still monotonic.
                val err = navPuck.along.alongM - navPuck.progressM
                // 1.5x + 2, up from 0.5x + 1 (2026-09-06, from a shared real drive): cutting a
                // corner makes the along-route measurement jump ~30 m in one fix (the route's
                // corner is longer than the path the car took), and at city speed the old cap
                // needed 7 s to drain it - the arrow "kept going straight" after the car had
                // turned. Replayed against that trip: the jump drains to 7 m in 2.5 s now, and the
                // per-fix speed step on ordinary driving is unchanged (p50 0.27 m/s both ways).
                // The Kalman gain was NOT the limiter (raising Q changed nothing); this cap was.
                val maxCatchUp = navPuck.speed * 1.5 + 2.0 // m/s of extra closing speed
                val maxHoldBack = navPuck.speed * 0.25 + 0.5 // ...and of braking, so it never reverses
                val corr = (err / PUCK_CORRECT_TIME_S).coerceIn(-maxHoldBack, maxCatchUp)
                // Never reckon past where the line stops matching the rider's GPS course: that is a
                // turn the rider hasn't made yet (or won't). A fix on the next leg moves the cap on.
                val capM = maxOf(navPuck.agreedM, navPuck.progressM)
                navPuck.progressM = minOf(navPuck.progressM + ((navPuck.speed + corr) * dtT.coerceAtMost(0.5)).coerceAtLeast(0.0), capM)
                val puckM = puckAt?.let { com.lampp.nmaxconnect.feature.map.core.nav.RouteSmoothing.mapAlong(it, puckCum, navPuck.progressM) }
                    ?: (navPuck.progressM * (if (routeCum.isNotEmpty() && routeCum.last() > 0.0 && puckCum.isNotEmpty()) puckCum.last() / routeCum.last() else 1.0))
                val (_, segBrg) = pointAtMeters(puckLine, puckCum, puckM)
                // Lateral de-jitter: drawn straight off the polyline, the puck traced every
                // lane-level micro-kink of the dense OSM geometry - side-to-side wiggle "like a
                // record needle" (user 2026-07-16, STILL visible 2026-07-24: the old 3-point
                // average only cut each kink to a third, and in heading-up nav the puck is the
                // screen anchor so every leftover millimeter moves the whole map). Real boxcar
                // now: average evenly spaced samples across an along-route window that grows
                // with speed (at highway speed a kink spans more meters per second of travel),
                // so wiggle shorter than the window CANCELS instead of shrinking. Pure geometry
                // smoothing, no temporal lag; corners round by a couple of meters at speed,
                // which is what Google's puck does too.
                // ...but the window WIDTH must not follow the LIVE speed (issue #251). On a curve
                // the averaged point sits inside the arc by about win^2/(6R), so the width IS a
                // lateral position, and `navPuck.speed` is the Kalman speed, which the per-frame
                // accelerometer predict ripples. The width now eases with a long time constant: it
                // still tracks town-vs-motorway, which is all it was ever for, but per-fix speed
                // wobble cannot reach it. Rule: a fast-moving smoother is not a smoother.
                val winTarget = (navPuck.speed * 0.7).coerceIn(5.0, 14.0)
                navPuck.smoothWin = if (navPuck.smoothWin.isNaN()) winTarget
                else navPuck.smoothWin + (winTarget - navPuck.smoothWin) * (1f - kotlin.math.exp(-dtEase / PUCK_WIN_TAU_S))
                val win = navPuck.smoothWin
                var sLat = 0.0
                var sLng = 0.0
                for (k in 0 until PUCK_SMOOTH_SAMPLES) {
                    val off = -win + 2.0 * win * k / (PUCK_SMOOTH_SAMPLES - 1)
                    val (sp, _) = pointAtMeters(routePolyline, routeCum, minOf(navPuck.progressM + off, capM))
                    sLat += sp.lat
                    sLng += sp.lng
                }
                val pt = LatLng(sLat / PUCK_SMOOTH_SAMPLES, sLng / PUCK_SMOOTH_SAMPLES)
                // Heading from the window ENDS, not the local segment: the segment bearing steps
                // at every vertex and the temporal smoothing only softened the step - the chord
                // across the window barely moves on a straight road with kinked geometry. The
                // clamped ends coincide only at a degenerate route edge; fall back to the
                // segment there rather than aiming the arrow north.
                val (wA, _) = pointAtMeters(puckLine, puckCum, puckM - win)
                val capPuckM = if (capM.isInfinite()) capM else puckAt?.let {
                    com.lampp.nmaxconnect.feature.map.core.nav.RouteSmoothing.mapAlong(it, puckCum, capM)
                } ?: capM
                val (wB, _) = pointAtMeters(puckLine, puckCum, minOf(puckM + win, maxOf(capPuckM, puckM)))
                val chordBrg = if (kotlin.math.abs(wA.lat - wB.lat) + kotlin.math.abs(wA.lng - wB.lng) < 1e-7) segBrg
                else bearingDeg(wA, wB)
                // 0.3 (was 0.2): with the camera's own bearing damping this is two-stage
                // filtering - the polyline's vertex-level bearing steps stop reaching the glass.
                navPuck.displayBearing = if (navPuck.displayBearing.isNaN()) chordBrg
                else smoothBearing(navPuck.displayBearing, chordBrg, dtEase, 0.3f)
                navPuck.drawn = pt // the camera follows this smoothed point, not the raw fix
                // While the Compose overlay draws the puck the symbol layer is hidden, so the
                // per-frame source upload is pure waste (review 2026-09-06); dropPuckOverlay
                // re-feeds it once before the symbol comes back.
                if (!puckOverlayHidLayer[0] && writeMe(style, pt, navPuck.displayBearing)) idleFrames = 0
                // Drive the follow-camera HERE, per frame (60 fps) with a continuous ease, instead
                // of the recomposition-driven block below (which re-pointed only ~1-3×/s in
                // throttled 550 ms eases — the "stiff" feel). Ease the camera toward the smooth
                // puck each frame (~0.12 s) so it glides; seed from the live camera on (re)attach
                // for a smooth hand-off from the pre-engage framing / a Re-center. Skipped while
                // panning (detached) or pinching (the user's fingers win).
                val cam = mapRef
                if (cam != null && navFollowingHolder.value && !scaling[0] && !shoving[0] && !twoDown[0]) {
                    val sp = navPuck.speed.toFloat().coerceIn(0f, 30f)
                    navZoomSpeed[0] += (sp - navZoomSpeed[0]) * (1f - kotlin.math.exp(-dtEase / 0.6f))
                    // FRAMING (SPEC 4.7): the arrow's height and the zoom's pull-back follow the map
                    // the chrome leaves visible. Change-gated inside: a new frame only when the
                    // measured chrome moved a dp or more and held still.
                    navPuck.framer.track(android.os.SystemClock.uptimeMillis(), context, cam.width.toInt(), cam.height.toInt(), navBarTopHolder.value, navNorthUpHolder.value)
                    val navPad = navPuck.framer.pad
                    // Tilt: north-up = flat; else a shove-set override wins over the 55 default.
                    val tiltWanted = when {
                        navNorthUpHolder.value -> 0.0
                        !navUserTilt[0].isNaN() -> navUserTilt[0]
                        else -> 55.0
                    }
                    val speedZoom = NavFraming.zoom(18.5 - (navZoomSpeed[0] / 30f) * (18.5 - 15.8), navPuck.framer.zoomOffset) // even closer default (user 2026-07-15, was 18.0-15.5); speed still zooms out
                    // MapLibre holds the pitch under a ceiling set by the top padding (SPEC 4.7, Tilt):
                    // the camera then sits below the eased target. The turn framing takes the tilt
                    // the camera really holds, or it zooms in for ground the rows never reach.
                    val liveTilt = cam.cameraPosition.tilt
                    if (navTiltEase[0] - liveTilt > 0.3) navTiltCeiling[0] = liveTilt
                    // Near the next turn or an alternate's fork the camera comes in, whatever the speed (NavFraming.nearTurn).
                    val tgtZoom = if (!navUserZoom[0].isNaN()) navUserZoom[0] else NavFraming.nearTurn(
                        speedZoom,
                        NavTurnTarget.aheadM(pt, navPuck.displayBearing.toDouble()), navPuck.speed,
                    )
                    if (camState[0].isNaN()) { // (re)seed from the live camera for a smooth hand-off
                        val cp = cam.cameraPosition
                        camState[0] = cp.target?.latitude ?: pt.lat
                        camState[1] = cp.target?.longitude ?: pt.lng
                        camState[2] = cp.bearing
                        camState[3] = if (cp.zoom > 1.0) cp.zoom else tgtZoom
                        // AUDIT FIX 1 (2026-07-15): seed tilt AND the puck-low padding from the
                        // live camera too. Position/zoom/bearing were seeded but tilt snapped to
                        // its eased remainder and the 0.45x top padding landed whole on frame ONE -
                        // re-attaching from the flat, unpadded overview slammed 55 degrees of tilt
                        // plus a 22%-of-screen center jump in a single frame (the overview->follow
                        // jolt). Both now ease in with the same k as everything else.
                        navTiltEase[0] = cp.tilt
                        navPadEase[0] = (cp.padding?.getOrNull(1) ?: 0.0) / cam.height.toDouble().coerceAtLeast(1.0)
                        if (navStartCutMs[0] != 0L && cp.zoom < tgtZoom - CUT_BACK_ZOOM_GAP) {
                            // Back to the car from far out (the overview, a wide pan): the same cut as
                            // the start, flat then tilting in, instead of flying down through every
                            // zoom level in between.
                            navStartCutMs[0] = android.os.SystemClock.uptimeMillis()
                            navStartTilting[0] = !navNorthUpHolder.value
                            camState[0] = pt.lat; camState[1] = pt.lng
                            camState[2] = if (navNorthUpHolder.value) 0.0 else navPuck.displayBearing.toDouble()
                            camState[3] = tgtZoom
                            navTiltEase[0] = 0.0
                            navPadEase[0] = navPad
                            cutReveal()
                        }
                        if (navStartCutMs[0] == 0L) {
                            // Engaged before the pre-engage camera ran: make the same start cut here.
                            navStartCutMs[0] = android.os.SystemClock.uptimeMillis()
                            navStartTilting[0] = !navNorthUpHolder.value
                            camState[0] = pt.lat; camState[1] = pt.lng
                            camState[2] = if (navNorthUpHolder.value) 0.0 else navPuck.displayBearing.toDouble()
                            camState[3] = tgtZoom
                            navTiltEase[0] = 0.0
                            navPadEase[0] = navPad
                            cutReveal()
                        }
                    }
                    // SPLIT time constants (user 2026-07-16, "moving through a thick liquid"):
                    // one fast 0.12 s k drove everything, so every road kink became camera
                    // rotation within a third of a second - the "squirrely" feel. Google's
                    // grammar is a crisp puck under a HEAVY camera: position stays fairly tight
                    // (the puck is drawn at its own point, so camera lag reads as glide, not
                    // error), while bearing and zoom get much heavier damping - turns sweep
                    // around over ~a second and the zoom breathes instead of twitching.
                    val kPos = (1f - kotlin.math.exp(-dtEase / 0.25f)).toDouble()
                    val kBrg = (1f - kotlin.math.exp(-dtEase / 0.55f)).toDouble()
                    val kZoom = (1f - kotlin.math.exp(-dtEase / 0.5f)).toDouble()
                    camState[0] += (pt.lat - camState[0]) * kPos
                    camState[1] += (pt.lng - camState[1]) * kPos
                    // Back on the car: the cross-street bubbles hidden for the free camera return.
                    if (detachedBubblesHidden.isNotEmpty()) {
                        runCatching { detachedBubblesHidden.forEach { id -> style.getLayer(id)?.setProperties(PropertyFactory.visibility(Property.VISIBLE)) } }
                        detachedBubblesHidden.clear()
                    }
                    // Compass toggle (user 2026-07-15): north-up keeps the follow (position, zoom,
                    // puck-low framing) but eases bearing to 0 and the tilt flat; the puck arrow
                    // then rotates on the north-up map instead of the map rotating under it.
                    val brgTgt = if (navNorthUpHolder.value) 0.0 else (navPuck.displayBearing.toDouble() + 360.0) % 360.0
                    val db = ((brgTgt - camState[2] + 540.0) % 360.0) - 180.0 // shortest arc
                    // CAMERA BEARING IS ADAPTIVELY DAMPED (issue #251, the "crinkly roads" residual).
                    // A road digitized from imagery wiggles even where it is physically straight, and
                    // the bearing drawn off that geometry swings 2-7 degrees - measured, and several
                    // times bigger than anything the earlier fixes addressed. The camera is anchored
                    // to the puck, so that rotation swings the WHOLE MAP under a steady arrow.
                    //
                    // A flat heavier damping would fix the wiggle and make real turns sluggish, so the
                    // time constant follows the SIZE of the error instead. That discriminator works
                    // here precisely where the crinkle-vs-curve one failed: geometry noise is a couple
                    // of degrees and a turn is tens, an order of magnitude apart, whereas a real bend
                    // and a crinkle both read ~3-4 degrees and could not be told apart at all.
                    // Small error -> tau 1.6 s (keeps ~24% of the wiggle, vs 59% before); a genuine
                    // turn -> tau 0.35 s, which is actually QUICKER around a corner than the old flat
                    // 0.55. Tilt keeps its own constant - it is not part of this problem.
                    val brgTau = (
                        CAM_BRG_TAU_STILL +
                            (camTurnTau - CAM_BRG_TAU_STILL) *
                            (kotlin.math.abs(db) / CAM_BRG_TURN_DEG).coerceAtMost(1.0)
                        ).toFloat()
                    val kBrgAdaptive = (1f - kotlin.math.exp(-dtEase / brgTau)).toDouble()
                    camState[2] = (camState[2] + db * kBrgAdaptive + 360.0) % 360.0
                    // TURN DECLUTTER (user 2026-10-02): while the camera swings, only street names
                    // stay; the rest returns once it is calm (TurnDeclutter, SPEC 4.7b).
                    val swingDeg = kotlin.math.abs(db)
                    turnDeclutter.update(
                        style,
                        turnDeclutterTune &&
                            swingDeg >= (if (turnDeclutter.active) TurnDeclutter.CALM_DEG else TurnDeclutter.START_DEG),
                        android.os.SystemClock.uptimeMillis(),
                    ) { applyOpenPlacesHidden(it) }
                    camState[3] += (tgtZoom - camState[3]) * kZoom
                    // Zoomed out by hand or to a far turn, the camera lies flatter (navTiltCap).
                    val tiltTgt = NavFraming.tiltAt(tgtZoom, tiltWanted)
                    // The drive's opening tilt eases in slowly after the start cut; everything else
                    // (the compass toggle, a shove) keeps the bearing's constant.
                    val tiltTau = if (navStartTilting[0]) NAV_START_TILT_TAU_S.toFloat() else 0.55f
                    navTiltEase[0] += (tiltTgt - navTiltEase[0]) * (1f - kotlin.math.exp(-dtEase / tiltTau)).toDouble()
                    if (navStartTilting[0] && kotlin.math.abs(tiltTgt - navTiltEase[0]) < 0.5) navStartTilting[0] = false
                    navPadEase[0] += (navPad - navPadEase[0]) * kPos
                    if (kotlin.math.abs(navPad - navPadEase[0]) < 0.002) navPadEase[0] = navPad // terminate exactly
                    val camNow =
                        doubleArrayOf(camState[0], camState[1], camState[2], camState[3], navTiltEase[0], navPadEase[0], leftInsetHolder.value.toDouble())
                    val camTol = doubleArrayOf(1e-7, 1e-7, 0.01, 0.0005, 0.01, 0.0005, 0.5)
                    val camSettled = camNow.indices.all { k -> kotlin.math.abs(camNow[k] - lastCamWrite[k]).let { d -> !d.isNaN() && d < camTol[k] } }
                    if (camSettled) idleFrames++ else { idleFrames = 0; camNow.copyInto(lastCamWrite) }
                    if (!camSettled) cam.moveCamera(
                        CameraUpdateFactory.newCameraPosition(
                            CameraPosition.Builder()
                                .target(MLLatLng(camState[0], camState[1]))
                                .bearing(camState[2])
                                .zoom(camState[3])
                                .tilt(navTiltEase[0])
                                // Puck LOW on the screen, Google-style: a top padding of ~0.45x
                                // the view height renders the target at ~72% down, so the road
                                // AHEAD owns the view instead of splitting it with what's behind
                                // (user 2026-07-14). Less when large chrome under the arrow needs
                                // the room (navPad, NavFraming). Eased in on (re)attach - see the seed above.
                                // Padding is sticky camera state - the nav teardown below resets
                                // it for the browse map. The LEFT inset is the landscape nav
                                // column (issue #297): this per-frame write replaces the whole
                                // padding, so without it here the setPadding call in the inset
                                // effect was undone on the first frame and the puck sat on the
                                // column's seam (review 2026-09-12).
                                .padding(leftInsetHolder.value.toDouble(), cam.height * navPadEase[0], 0.0, 0.0)
                                .build(),
                        ),
                    )
                    // SCREEN-SPACE PUCK (issue #251, "the puck itself moves", 2026-09-03). The
                    // arrow is a GeoJSON symbol: its per-frame source update goes through
                    // MapLibre's async workers while the camera move above is synchronous, so
                    // the symbol lands on time or a frame late at random and the arrow jitters
                    // by a frame of travel against a calm map (measured on a straight highway:
                    // the white glyph moved 1-2 px on 95% of frames). In follow mode the puck is
                    // therefore a Compose overlay at the projection of the SAME point through the
                    // camera state just set, so the two cannot disagree by a frame. Same look:
                    // rotated by the bearing relative to the camera, squashed by the tilt.
                    val scr = cam.projection.toScreenLocation(MLLatLng(pt.lat, pt.lng))
                    showPuckOverlay(style, scr.x, scr.y, navPuck.displayBearing - camState[2], navTiltEase[0])
                    // Where the arrow sits on screen, for the road label pinned under it (issue
                    // #288). Reported only while FOLLOWING (the camera parks the arrow, so this
                    // fires on the rare real move) and from the same projection the overlay uses,
                    // so the label can never trail the arrow by a frame. Reporting from a detached
                    // camera recomposed the whole screen at 60 Hz while the arrow crossed it
                    // (review 2026-09-06).
                    if (lastPuckScreen[0].isNaN() ||
                        kotlin.math.abs(scr.x - lastPuckScreen[0]) > 2f ||
                        kotlin.math.abs(scr.y - lastPuckScreen[1]) > 2f
                    ) {
                        lastPuckScreen[0] = scr.x
                        lastPuckScreen[1] = scr.y
                        puckScreenCb.value(scr.x, scr.y)
                    }
                } else {
                    camState[0] = Double.NaN // reset → re-attach eases in from the live camera
                    // CROSS-STREET BUBBLES ARE FOR THE FOLLOWING CAMERA (user 2026-10-06). They tell
                    // the driver what is coming up along the route; under a hand they are one more
                    // set of symbols to place on every frame the tilted view turns or zooms (4a,
                    // spin and zoom together over a drive: 40 fps with them, 46 without). Hidden
                    // once when the camera leaves the car, shown again when it returns; the turn
                    // and exit callouts stay. Dial `navBubblesDetached` 1 keeps them.
                    if (detachedBubblesHidden.isEmpty() && !overviewLive[0]) {
                        if (!com.lampp.nmaxconnect.feature.map.ui.AppTune.on("navBubblesDetached", false))
                            runCatching {
                                for (id in arrayOf(NAV_ROADLABEL_LAYER, NAV_ROADLABEL_MINOR_LAYER, NAV_ROADLABEL_FADE_LAYER)) {
                                    val l = style.getLayer(id) ?: continue
                                    if (l.visibility.value == Property.NONE) continue
                                    l.setProperties(PropertyFactory.visibility(Property.NONE))
                                    detachedBubblesHidden += id
                                }
                            }
                        // Asked once per detach, whatever it found (the dial and three lookups are not per-frame work).
                        if (detachedBubblesHidden.isEmpty()) detachedBubblesHidden += ""
                    }
                    // DETACHED (a pan, a rotate, a pinch, the overview): the overlay stays, projected
                    // through the camera the gesture just set. Handing the puck back to the map
                    // symbol here made it flat (the 3D icons too) and brought back the async-upload
                    // jitter the overlay exists to fix (user 2026-09-29).
                    val live = cam?.cameraPosition
                    if (cam != null && live != null) {
                        // A parked car slows this loop to NAV_IDLE_TICK_MS; a moving camera (the
                        // user's pan or rotate) must keep it at frame rate or the overlay trails.
                        val t = live.target
                        // (A first frame has nothing to compare with and counts as moved: every
                        // comparison with the NaN the array starts as is false, so this was never
                        // true and the loop idled at 8 Hz under a moving map.)
                        val camMoved = t == null || detachedCam[0].isNaN() || kotlin.math.abs(t.latitude - detachedCam[0]) > 1e-7 ||
                            kotlin.math.abs(t.longitude - detachedCam[1]) > 1e-7 ||
                            kotlin.math.abs(live.zoom - detachedCam[2]) > 1e-4 ||
                            kotlin.math.abs(live.bearing - detachedCam[3]) > 0.01 || kotlin.math.abs(live.tilt - detachedCam[4]) > 0.01
                        val nowMs = android.os.SystemClock.uptimeMillis()
                        if (camMoved) {
                            idleFrames = 0
                            detachedCam[0] = t?.latitude ?: 0.0; detachedCam[1] = t?.longitude ?: 0.0
                            detachedCam[2] = live.zoom; detachedCam[3] = live.bearing; detachedCam[4] = live.tilt
                            detachedMovedMs[0] = nowMs
                        } else idleFrames++
                        // A pan, pinch or rotate does NOT drop the labels the way a turn of the
                        // follow camera does. A hand moves the map in short strokes with rests
                        // between, so the labels were hidden and restored once per stroke, and
                        // each flip re-lays out every tile: on a 4a turning the map in one-second
                        // strokes through a city, 51 fps with freezes of 435 to 742 ms with the
                        // hiding, 55 fps and no gap over 86 ms without (2026-10-05). Passing "not
                        // moving" also restores a set hidden by a turn the gesture interrupted.
                        // Test dial `debug.map.tune.gestureDeclutter 1` brings the hiding back.
                        turnDeclutter.update(
                            style,
                            gestureDeclutterTune && turnDeclutterTune && !overviewLive[0] &&
                                nowMs - detachedMovedMs[0] < DETACHED_MOVING_MS,
                            nowMs,
                        ) { applyOpenPlacesHidden(it) }
                        // WHILE THE CAMERA MOVES under a pan, pinch or rotate the puck is the map's own
                        // symbol (the flat image of the same shape): it renders in the map's frame, so it
                        // moves in lockstep. The overlay is drawn by the app window, which can land a
                        // frame apart from the map's surface, and the ship visibly swam against the map
                        // while the user panned (2026-10-02). The 3D overlay returns once the camera has
                        // been still for PUCK_GESTURE_SETTLE_MS.
                        if (puckGestureSwap && nowMs - detachedMovedMs[0] < PUCK_GESTURE_SETTLE_MS) {
                            dropPuckOverlay()
                            idleFrames = 0
                        } else {
                            val scr = cam.projection.toScreenLocation(MLLatLng(pt.lat, pt.lng))
                            showPuckOverlay(style, scr.x, scr.y, navPuck.displayBearing - live.bearing, live.tilt)
                        }
                    } else dropPuckOverlay()
                }
                // Keep the driven/ahead cut EXACTLY under the arrow WITHOUT moving geometry for it.
                // The cut moves every frame, but any geometry re-upload for it - even at the old
                // 150 ms throttle - dropped a map frame at a fixed 6.7 Hz for the whole drive
                // (Perfetto 2026-09-03: over-budget renders spaced 133-167 ms, 46 in 8 s; a whole-map
                // vibration that read as puck jitter, issue #251). A per-frame line source is worse
                // still (a LineString re-tiles on every worker thread; only a POINT source is cheap).
                // So the geometry is three static-ish pieces and the per-frame change is PAINT only:
                //  * ROUTE_LAYER: the full line, traversed-gray (uploaded once per route);
                //  * ROUTE_AHEAD_LAYER: the leading window, from `aheadAnchor` to `navWin` (AUDIT
                //    FIX 9: a window, not the whole route, so the far tail on ROUTE_TAIL_LAYER only
                //    refreshes every few km). Its gradient goes gray up to just past the cut piece's
                //    start, color beyond, updated when the piece slides (every ~300 m);
                //  * ROUTE_CUT_LAYER: a NAV_CUT_M piece drawn over the ahead line from just behind
                //    the arrow, sliding forward every NAV_CUT_M - NAV_CUT_SLACK_M meters. Its
                //    line-gradient is the actual cut - gray before the arrow's fraction, the traffic
                //    spans' colors after - and THAT is what changes per frame. MapLibre bakes a
                //    gradient into 256 texels, which over the whole route smeared the cut into a
                //    routeLength/256-meter ramp (the zoomed-in "gradient" once reported); over 400 m
                //    a texel is 1.6 m, a few px, under the arrow.
                val piecesPending = slotState[1] >= 0 || slotState[5] >= 0
                if (routeCum.isNotEmpty() && routeCum.last() > 0.0 && (
                        piecesPending || buffersReset ||
                            kotlin.math.abs(navPuck.progressM - lastGradM[0]) > (mPerPxHolder[0] * 0.5).coerceIn(0.25, 3.0)
                        )
                ) {
                    lastGradM[0] = navPuck.progressM
                    if (splitReset[0]) {
                        splitReset[0] = false
                        navWin[0] = Double.NaN
                        cutStart[0] = Double.NaN
                        buffersReset = true
                    }
                    val cutLayerOf = { s: Int -> if (s == 0) ROUTE_CUT_LAYER else ROUTE_CUT_LAYER_B }
                    val cutSrcOf = { s: Int -> if (s == 0) ROUTE_CUT_SRC else ROUTE_CUT_SRC_B }
                    val aheadLayerOf = { s: Int -> if (s == 0) ROUTE_AHEAD_LAYER else ROUTE_AHEAD_LAYER_B }
                    val aheadSrcOf = { s: Int -> if (s == 0) ROUTE_AHEAD_SRC else ROUTE_AHEAD_SRC_B }
                    val tailLayerOf = { s: Int -> if (s == 0) ROUTE_TAIL_LAYER else ROUTE_TAIL_LAYER_B }
                    val tailSrcOf = { s: Int -> if (s == 0) ROUTE_TAIL_SRC else ROUTE_TAIL_SRC_B }
                    if (buffersReset) {
                        // A fresh route or a style reload: copy A of the ahead line keeps whatever
                        // applyData seeded it with (the whole new route) until the first window
                        // swap; everything else starts hidden and every range unknown.
                        buffersReset = false
                        slotState[0] = 0; slotState[1] = -1; slotState[4] = 0; slotState[5] = -1
                        cutLo.fill(Double.NaN); cutHi.fill(Double.NaN); winLo.fill(Double.NaN); winHi.fill(Double.NaN)
                        for (id in arrayOf(ROUTE_CUT_LAYER, ROUTE_CUT_LAYER_B, ROUTE_AHEAD_LAYER_B, ROUTE_TAIL_LAYER_B)) {
                            style.routeSet(id, PropertyFactory.visibility(Property.NONE))
                        }
                    }
                    val gInt = runCatching { android.graphics.Color.parseColor(routeColorHolder.value) }
                        .getOrDefault(ROUTE_FREEFLOW)
                    val total = routeCum.last()
                    val prog = navPuck.progressM.coerceIn(0.0, total)
                    val spans = routeSpansHolder.value
                    fun remap(lo: Double, hi: Double): List<Triple<Float, Float, Int>> {
                        val g0 = (lo / total).toFloat()
                        val g1 = (hi / total).toFloat()
                        if (g1 - g0 <= 0.001f) return emptyList()
                        return spans.mapNotNull { (sp, e, lvl) ->
                            val s2 = ((sp - g0) / (g1 - g0)).coerceIn(0f, 1f)
                            val e2 = ((e - g0) / (g1 - g0)).coerceIn(0f, 1f)
                            if (e2 <= s2) null else Triple(s2, e2, lvl)
                        }
                    }
                    fun lineFrom(lo: Double, hi: Double, gen: Int, box: DoubleArray? = null): FeatureCollection {
                        box?.fill(Double.NaN)
                        if (hi - lo < 1.0) return FeatureCollection.fromFeatures(emptyList<Feature>())
                        val i0 = indexAtMeters(routeCum, lo)
                        val (p0, _) = pointAtMeters(routePolyline, routeCum, lo)
                        val wholeRest = hi >= total - 1.0
                        val i1 = if (wholeRest) routePolyline.size else indexAtMeters(routeCum, hi)
                        val pts = ArrayList<Point>(maxOf(i1 - i0, 0) + 2)
                        pts.add(Point.fromLngLat(p0.lng, p0.lat))
                        for (i in i0 until i1) pts.add(Point.fromLngLat(routePolyline[i].lng, routePolyline[i].lat))
                        if (!wholeRest) {
                            val (p1, _) = pointAtMeters(routePolyline, routeCum, hi)
                            pts.add(Point.fromLngLat(p1.lng, p1.lat))
                        }
                        if (box != null) {
                            box[0] = pts.minOf { it.latitude() }; box[1] = pts.minOf { it.longitude() }
                            box[2] = pts.maxOf { it.latitude() }; box[3] = pts.maxOf { it.longitude() }
                        }
                        val f = Feature.fromGeometry(LineString.fromLngLats(pts))
                        f.addNumberProperty(ROUTE_GEN_PROP, gen)
                        return FeatureCollection.fromFeature(f)
                    }

                    // True once the source's tiles hold the upload tagged `gen`, i.e. the next frame
                    // draws the new geometry.
                    fun tilesHold(src: String, gen: Int): Boolean = runCatching {
                        style.getSourceAs<GeoJsonSource>(src)?.querySourceFeatures(Expression.eq(Expression.get(ROUTE_GEN_PROP), Expression.literal(gen)))
                            ?.isNotEmpty() == true
                    }.getOrDefault(false)
                    // Whether a copy's box touches the view. A piece off screen (the map panned
                    // away from the car) is never seen by the tiles query, and that query is a
                    // blocking round trip to the render thread: an unseen piece cost 40 of them,
                    // one per frame, on every slide, under the thread that moves the user's pan
                    // (4a 2026-10-03: 3 to 45 ms each). Nothing off screen can flash, so such a copy
                    // swaps at once. One visible-region read per frame at most, and only while a
                    // copy is pending or the camera is detached.
                    var visibleNow: org.maplibre.android.geometry.LatLngBounds? = null
                    fun onScreen(box: DoubleArray): Boolean {
                        if (box[0].isNaN()) return true
                        val b = visibleNow ?: (mapRef?.projection?.visibleRegion?.latLngBounds ?: return true).also { visibleNow = it }
                        return box[2] >= b.latitudeSouth && box[0] <= b.latitudeNorth && box[3] >= b.longitudeWest && box[1] <= b.longitudeEast
                    }
                    // 1. Show a pending copy whose geometry is in (one frame after its tiles are
                    // seen), hiding the old copy in the same frame. Paint changes land together.
                    var cutSwapped = false
                    if (slotState[1] >= 0) {
                        val ps = slotState[1]
                        // Zoomed far out the piece is under ROUTE_PENDING_MIN_DP long and may be
                        // in no tile (below about z6 it never is): waiting would cost the query
                        // on all ROUTE_PENDING_MAX_PASSES frames of every slide. mPerPxHolder is
                        // meters per dp.
                        val blind = cutHi[ps] - cutLo[ps] < maxOf(1.0, mPerPxHolder[0] * ROUTE_PENDING_MIN_DP) || !onScreen(cutBox[ps])
                        if (!blind && tilesHold(cutSrcOf(ps), slotState[2])) slotState[3]++
                        // ROUTE_PENDING_MAX_PASSES is the backstop for a copy on screen whose tiles
                        // never report, so nothing stays stale.
                        if (blind || slotState[3] >= 2 || ++slotState[8] >= ROUTE_PENDING_MAX_PASSES) {
                            style.routeSet(cutLayerOf(ps), PropertyFactory.visibility(Property.VISIBLE), PropertyFactory.lineOpacity(1f))
                            style.routeSet(cutLayerOf(1 - ps), PropertyFactory.visibility(Property.NONE))
                            slotState[0] = ps; slotState[1] = -1
                            cutSwapped = true
                        }
                    }
                    var winSwapped = false
                    if (slotState[5] >= 0) {
                        val ps = slotState[5]
                        val blind = winHi[ps] - winLo[ps] < 1.0 || !onScreen(winBox[ps])
                        // Only the window is waited on: the far tail starts 3 km ahead, usually
                        // off screen, where its tiles never load.
                        if (!blind && tilesHold(aheadSrcOf(ps), slotState[6])) slotState[7]++
                        if (blind || slotState[7] >= 2 || ++slotState[9] >= ROUTE_PENDING_MAX_PASSES) {
                            style.routeSet(aheadLayerOf(ps), PropertyFactory.visibility(Property.VISIBLE), PropertyFactory.lineOpacity(1f))
                            style.routeSet(
                                tailLayerOf(ps),
                                PropertyFactory.visibility(if (winHi[ps] >= total - 1.0) Property.NONE else Property.VISIBLE),
                                PropertyFactory.lineOpacity(1f),
                            )
                            style.routeSet(aheadLayerOf(1 - ps), PropertyFactory.visibility(Property.NONE))
                            style.routeSet(tailLayerOf(1 - ps), PropertyFactory.visibility(Property.NONE))
                            slotState[4] = ps; slotState[5] = -1
                            winSwapped = true
                        }
                    }
                    // 2. Uploads go to the hidden copy, drawn near-transparent until step 1 shows it.
                    // The cut piece slides when the arrow nears its end (or a reroute/reset left it
                    // off the route). It starts a little BEHIND the arrow so the arrow's fraction is
                    // never at the piece's very edge. A piece that already reaches the route's end
                    // has nowhere to slide to: without that test the last NAV_CUT_SLACK_M of every
                    // drive re-uploaded it on EVERY frame (the same for the window over its last
                    // NAV_WINDOW_SLACK_M), the per-frame line upload SPEC 4.7 forbids, and the final
                    // half kilometer ran at 33-52 fps on a 4a (2026-10-03).
                    val slide = cutStart[0].isNaN() || (prog > cutEnd[0] - NAV_CUT_SLACK_M && cutEnd[0] < total - 0.5) ||
                        prog < cutStart[0] || cutEnd[0] > total + 1.0
                    if (slide) {
                        cutStart[0] = (prog - NAV_CUT_BACK_M).coerceAtLeast(0.0)
                        cutEnd[0] = (cutStart[0] + NAV_CUT_M).coerceAtMost(total)
                        val ps = 1 - slotState[0]
                        routeGen++
                        cutLo[ps] = cutStart[0]; cutHi[ps] = cutEnd[0]
                        style.getSourceAs<GeoJsonSource>(cutSrcOf(ps))?.setGeoJson(lineFrom(cutStart[0], cutEnd[0], routeGen, cutBox[ps]))
                        style.routeSet(cutLayerOf(ps), PropertyFactory.visibility(Property.VISIBLE), PropertyFactory.lineOpacity(ROUTE_PENDING_OPACITY))
                        slotState[1] = ps; slotState[2] = routeGen; slotState[3] = 0; slotState[8] = 0
                    }
                    // The leading window re-anchors when the arrow nears its seam with the tail; the
                    // ahead line is uploaded from the cut piece's start (the gray behind it is the
                    // full line's).
                    val repaint = paintReset[0]
                    paintReset[0] = false
                    var winUploaded = false
                    if (navWin[0].isNaN() || (prog > navWin[0] - NAV_WINDOW_SLACK_M && navWin[0] < total - 0.5) || navWin[0] > total) {
                        navWin[0] = (prog + NAV_WINDOW_M).coerceAtMost(total)
                        val tw = navWin[0]
                        val tailDone = tw >= total - 1.0
                        aheadAnchor[0] = cutStart[0]
                        val ps = 1 - slotState[4]
                        routeGen++
                        winLo[ps] = aheadAnchor[0]; winHi[ps] = tw
                        style.getSourceAs<GeoJsonSource>(aheadSrcOf(ps))?.setGeoJson(lineFrom(aheadAnchor[0], tw, routeGen, winBox[ps]))
                        style.getSourceAs<GeoJsonSource>(tailSrcOf(ps))?.setGeoJson(
                            if (tailDone) FeatureCollection.fromFeatures(emptyList<Feature>()) else lineFrom(tw, total, routeGen),
                        )
                        style.routeSet(aheadLayerOf(ps), PropertyFactory.visibility(Property.VISIBLE), PropertyFactory.lineOpacity(ROUTE_PENDING_OPACITY))
                        style.routeSet(
                            tailLayerOf(ps),
                            PropertyFactory.visibility(if (tailDone) Property.NONE else Property.VISIBLE),
                            PropertyFactory.lineOpacity(ROUTE_PENDING_OPACITY),
                        )
                        slotState[5] = ps; slotState[6] = routeGen; slotState[7] = 0; slotState[9] = 0
                        winUploaded = true
                    }
                    // Driven color: fully transparent (the full gray line beneath is hidden too, so
                    // only the road ahead is drawn).
                    val driven = android.graphics.Color.TRANSPARENT
                    // 3. Window paint, per copy, against that copy's own range and the SHOWN cut
                    // piece: the ahead line is clear up to a texel before the shown piece's END
                    // (the piece alone decides what is drawn there).
                    if (repaint || cutSwapped || winSwapped || winUploaded) {
                        val ac = slotState[0]
                        for (s in intArrayOf(slotState[4], slotState[5])) {
                            if (s < 0 || winLo[s].isNaN()) continue
                            val a0 = winLo[s]
                            val a1 = winHi[s]
                            val pa = if (a1 - a0 <= 1.0 || cutLo[ac].isNaN()) 0f
                            else ((cutHi[ac] - a0) / (a1 - a0) - 1.5 / 256.0).toFloat().coerceIn(0f, 0.999f)
                            style.routeSet(
                                aheadLayerOf(s),
                                PropertyFactory.lineGradient(routeGradient(pa, gInt, remap(a0, a1), driven, spans.isNotEmpty())),
                                outline = routeOutlineGradient(pa, darkHolder.value),
                            )
                            if (a1 < total - 1.0) style.routeSet(
                                tailLayerOf(s),
                                PropertyFactory.lineGradient(routeGradient(0f, gInt, remap(a1, total), routeHasSpans = spans.isNotEmpty())),
                                outline = routeOutlineGradient(0f, darkHolder.value),
                            )
                        }
                    }
                    // The full traversed-gray line beneath follows the trail setting once a window of
                    // its own is on screen (before that, it is the route the driver can see).
                    if ((repaint || winSwapped) && !winLo[slotState[4]].isNaN()) {
                        val traversed = android.graphics.Color.parseColor(
                            when {
                                amoledHolder.value -> TRAVERSED_AMOLED
                                darkHolder.value -> TRAVERSED_DARK
                                else -> TRAVERSED_LIGHT
                            },
                        )
                        style.routeSet(
                            ROUTE_LAYER,
                            PropertyFactory.visibility(Property.NONE),
                            PropertyFactory.lineGradient(routeGradient(0f, traversed, emptyList())),
                            // The driven trail carries no outline: only the road ahead is outlined.
                            outline = routeOutlineGradient(1f, darkHolder.value),
                        )
                    }
                    // Per frame: only PAINT moves, and only on the 400 m cut piece, whose 256
                    // gradient texels are 1.6 m each. Trail ON it paints gray up to the arrow;
                    // trail OFF it paints nothing up to the arrow, over an ahead line that is
                    // itself clear under the whole piece (see `pa` above). The cut used to ride
                    // the AHEAD line's gradient with the trail off, whose texel is the 3 km
                    // window / 256 = 12 m: the line vanished in 12 m chunks with a dithered
                    // edge a texel ahead of the arrow (real drive 2026-09-07). The pending copy
                    // gets its own paint too, so it is right the frame it is shown.
                    for (s in intArrayOf(slotState[0], slotState[1])) {
                        if (s < 0 || cutLo[s].isNaN()) continue
                        // A piece the user has panned off screen is not repainted per frame; the
                        // next frame it is back in view paints it (progress keeps moving).
                        if (!navFollowingHolder.value && !onScreen(cutBox[s])) continue
                        val c0 = cutLo[s]
                        val c1 = cutHi[s]
                        val pc = if (c1 - c0 <= 1.0) 0f else ((prog - c0) / (c1 - c0)).toFloat().coerceIn(0.0001f, 0.9999f)
                        style.routeSet(
                            cutLayerOf(s),
                            PropertyFactory.lineGradient(routeGradient(pc, gInt, remap(c0, c1), driven, spans.isNotEmpty())),
                            outline = routeOutlineGradient(pc, darkHolder.value),
                        )
                    }
                }
            } else {
                // NOT ENGAGED (issue #633): a phone parked in a driveway or a lot is farther than the
                // snap tolerance from the route, so the puck engages only once the car reaches the
                // road. Until then: the drive's opening tilt still eases in on its own clock (the
                // start cut lands flat, and a parked car sends no fixes that would re-point the
                // camera), and the chosen icon draws at the raw fix through the same overlay the
                // engaged puck uses, so the 3D models do not fall back to the flat symbol.
                val cam = mapRef
                val nowMs = android.os.SystemClock.uptimeMillis()
                if (cam != null && navFollowingHolder.value && navStartTilting[0] && !scaling[0] && !shoving[0] && !twoDown[0] &&
                    nowMs >= preEngageAnimUntil[0]
                ) {
                    val want = if (navNorthUpHolder.value) 0.0
                    else 55.0 * (1.0 - kotlin.math.exp(-(nowMs - navStartCutMs[0]) / 1000.0 / NAV_START_TILT_TAU_S))
                    if (kotlin.math.abs(cam.cameraPosition.tilt - want) > 0.05) {
                        cam.moveCamera(CameraUpdateFactory.tiltTo(want))
                        idleFrames = 0
                    }
                }
                val raw = navPuck.raw
                if (cam != null && raw != null) {
                    val live = cam.cameraPosition
                    val scr = cam.projection.toScreenLocation(MLLatLng(raw.lat, raw.lng))
                    val brg = (navPuck.rawBearing?.toDouble() ?: live.bearing)
                    val moved = kotlin.math.abs(scr.x - lastPuckScreen[0]) > 0.5f || kotlin.math.abs(scr.y - lastPuckScreen[1]) > 0.5f
                    showPuckOverlay(style, scr.x, scr.y, brg - live.bearing, live.tilt)
                    lastPuckScreen[0] = scr.x; lastPuckScreen[1] = scr.y
                    if (moved) idleFrames = 0 else idleFrames++
                } else {
                    dropPuckOverlay()
                    val moved = raw?.let { writeMe(style, it, navPuck.rawBearing ?: 0f) } == true
                    if (moved) idleFrames = 0 else idleFrames++
                }
            }
        }
    }
}

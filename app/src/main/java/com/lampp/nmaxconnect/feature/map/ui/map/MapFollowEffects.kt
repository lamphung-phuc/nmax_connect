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
import org.maplibre.android.geometry.LatLngBounds as MLLatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory

@Composable
@NonRestartableComposable // reads stay in MapCanvas's recompose scope, as before the move
internal fun MapCanvasState.FollowEffects(
    navMode: Boolean,
    driveFollowing: Boolean,
    myLocationHolder: State<LatLng?>,
    myBearingHolder: State<Float?>,
    compassHeadingHolder: State<Float?>,
    mySpeedHolder: State<Float?>,
    myFixRawHolder: State<LatLng?>,
    navOverviewTick: Int,
    routePolyline: List<LatLng>,
    routeCum: DoubleArray,
    context: Context,
    leftInsetHolder: State<Int>,
    navModeHolder: State<Boolean>,
    myLocation: LatLng?,
    markers: List<MapMarker>,
    darkTheme: Boolean,
) {
    // Free-drive follow (no route open, driveFollowing on): a per-frame ticker that does for
    // browsing what the nav ticker does for navigating - it OWNS the location source so the
    // heading beam eases smoothly (killing the per-recomposition compass jitter) and glides the
    // camera onto the live fix north-up (the user's own zoom, no tilt/rotation). Keyed on
    // driveFollowing so it only spins while the user is actually being followed; a pan drops the
    // flag and this relaunches into the reset branch, handing the source back to applyData.
    LaunchedEffect(navMode, driveFollowing) {
        if (navMode || !driveFollowing) {
            browseBeam[0] = Float.NaN // applyData paints the raw fix again once we're not following
            browseCam[0] = Double.NaN
            lastBrowse[0] = Double.NaN
            browseDrive[1] = 0.0; browseDrive[2] = Double.NaN; browseDrive[3] = 0.0
            browseZoomGoal[0] = Double.NaN
            if (navMode) browseUserTilt[0] = Double.NaN // a pan or a sheet keeps the angle, like Google's
            browseEst.reset()
            browseEngaged[0] = false
            browseCatchUp[0] = false
            browseFlying[0] = false // whatever canceled the follow also canceled the flight (onCancel), but never leak
            return@LaunchedEffect
        }
        var lastNanos = 0L
        // IDLE PACING (2026-09-29): this loop ran every frame for as long as the bare map was
        // open with follow on (the default), settled or not: Perfetto on the 4a showed ~59
        // animation frames a second and ~9% of a core on the main thread with nothing on screen
        // changing. After BROWSE_IDLE_FRAMES frames with nothing to move it waits
        // BROWSE_IDLE_TICK_MS between checks; the first frame that moves anything resets it.
        var idleFrames = 0
        while (true) {
            if (idleFrames > BROWSE_IDLE_FRAMES) kotlinx.coroutines.delay(BROWSE_IDLE_TICK_MS)
            val now = withFrameNanos { it }
            idleFrames++
            val dt = (if (lastNanos == 0L) 0.0 else ((now - lastNanos) / 1e9)).toFloat().coerceIn(0f, 0.1f)
            lastNanos = now
            val style = styleRef ?: continue
            val loc = myLocationHolder.value ?: continue
            // Ease the beam toward the freshest heading (compass when stopped, GPS course when
            // moving). Hold the last angle when neither is available so the cone doesn't snap to 0.
            // While DRIVING the GPS course leads - a car body wrecks the magnetometer, and the
            // heading-up camera below keys off course, so the puck and the map must agree.
            val tgt = if (browseDrive[1] > 0.5) myBearingHolder.value ?: compassHeadingHolder.value
            else compassHeadingHolder.value ?: myBearingHolder.value
            if (tgt != null) browseBeam[0] = if (browseBeam[0].isNaN()) tgt else smoothBearing(browseBeam[0], tgt, dt, 0.15f)
            val beam = if (browseBeam[0].isNaN()) 0f else browseBeam[0]
            // The follow target is a continuously integrated ESTIMATE (FollowEstimator): a new fix
            // is a partial correction, not a new anchor, and the speed keeps integrating along the
            // course every frame. The old dead-reckon re-anchored on each fix, and since the fix it
            // anchored to is the VM's parked-hold low-passed position (lagging at city speed), every
            // re-anchor stepped the target back: the camera surged and stalled once a second (user
            // 2026-09-16). While moving the estimator eats the RAW accepted fix, which has no lag;
            // slow or stopped it follows the smoothed one so a parked car's noise stays held.
            if (browseFixRef[0] !== loc) {
                browseFixRef[0] = loc
                val nowMs = android.os.SystemClock.elapsedRealtime()
                val spd = (mySpeedHolder.value ?: 0f).toDouble()
                val crs = myBearingHolder.value?.toDouble()
                val raw = myFixRawHolder.value
                val fx = if (spd > 1.5 && raw != null) raw else loc
                browseEst.onFix(fx.lat, fx.lng, spd, crs, nowMs)
                browseFix[3] = spd
                browseFix[4] = crs ?: Double.NaN
            }
            browseEst.step(dt.toDouble(), android.os.SystemClock.elapsedRealtime())
            val tgtLat = if (browseEst.lat.isNaN()) loc.lat else browseEst.lat
            val tgtLng = if (browseEst.lng.isNaN()) loc.lng else browseEst.lng
            // Ease the camera toward the (reckoned) target (paused during pinch and tilt gestures).
            val cam = mapRef
            var camLat = tgtLat; var camLng = tgtLng
            var lookLat = tgtLat; var lookLng = tgtLng // camera aim point (ahead of the puck while driving)
            var attSettling = false // true while bearing/tilt are still easing (to course-up or north-up)
            if (cam != null && !scaling[0] && !shoving[0] && !twoDown[0] && !browseFlying[0]) {
                if (browseCam[0].isNaN()) {
                    val cp = cam.cameraPosition
                    // First follow-engagement. If the camera is zoomed OUT past street level - a cold
                    // launch, a crash relaunch, or a locate tap from a far view - FLY to the fix at
                    // street zoom (AUDIT FIX 4, 2026-07-15: this used to be an instant moveCamera
                    // teleport that also canceled the launch flight). One owned animateCamera; the
                    // ticker parks (browseFlying) until it lands. The flag clears in BOTH onFinish
                    // and onCancel - a leaked flag would kill follow for the session, and a missing
                    // cancel path would resurrect the "came back zoomed to the whole US" bug this
                    // snap was added for. browseCam stays NaN through the flight, so the next frame
                    // reseeds from the LANDED camera - if the fix moved mid-flight, the ease just
                    // glides the difference. A normal street camera is still preserved (else branch).
                    if (cp.zoom < 14.0 && !browseEngaged[0]) {
                        browseEngaged[0] = true
                        browseFlying[0] = true
                        flightDepth[0]++
                        cam.animateCamera(
                            CameraUpdateFactory.newLatLngZoom(MLLatLng(loc.lat, loc.lng), 15.5),
                            650,
                            object : MapLibreMap.CancelableCallback {
                                override fun onFinish() { browseFlying[0] = false; if (flightDepth[0] > 0) flightDepth[0]-- }
                                override fun onCancel() { browseFlying[0] = false; if (flightDepth[0] > 0) flightDepth[0]-- }
                            },
                        )
                        continue
                    } else {
                        browseEngaged[0] = true
                        browseCam[0] = cp.target?.latitude ?: loc.lat
                        browseCam[1] = cp.target?.longitude ?: loc.lng
                        browseCatchUp[0] = true
                    }
                }
                // tau 0.22 s (was 0.16): a slightly longer time-constant keeps the camera CHASING
                // between the ~1 Hz fixes instead of coasting to each one and stopping, so the follow
                // reads as a continuous glide (closer to the nav feel) rather than a per-second ease.
                val k = (1f - kotlin.math.exp(-dt / 0.22f)).toDouble()
                // A target past FOLLOW_JUMP_M (a stale last-known spot replaced by a fresh fix, a
                // relaunch far from where the app last was) is a jump, not motion: easing across it
                // dragged the map through every tile in between.
                val farLat = (tgtLat - browseCam[0]) * 111_320.0
                val farLng = (tgtLng - browseCam[1]) * 111_320.0 * kotlin.math.cos(Math.toRadians(tgtLat))
                val far2 = farLat * farLat + farLng * farLng
                // Caught up once the gap is the follow's own lag (~0.22 s of travel) plus GPS noise.
                val caughtUpM = FOLLOW_STILL_DEADBAND_M + browseFix[3] * 0.3
                if (browseCatchUp[0] && far2 < caughtUpM * caughtUpM) browseCatchUp[0] = false
                if (far2 > FOLLOW_JUMP_M * FOLLOW_JUMP_M) {
                    browseCam[0] = tgtLat; browseCam[1] = tgtLng
                } else if (browseFix[3] < 0.5 && far2 < FOLLOW_STILL_DEADBAND_M * FOLLOW_STILL_DEADBAND_M) {
                    // Standing still: a fix's meter of noise is not motion. Easing after it reset
                    // the idle count every second, so the loop never slowed down with real GPS
                    // (it was measured idle with a simulated, noiseless location).
                } else {
                    browseCam[0] += (tgtLat - browseCam[0]) * k
                    browseCam[1] += (tgtLng - browseCam[1]) * k
                }
                camLat = browseCam[0]; camLng = browseCam[1]
                lookLat = camLat; lookLng = camLng
                val cp = cam.cameraPosition
                // DRIVING mode latches on at driving speed (smoothed, so one noisy fix can't
                // flip it) and only the follow ending releases it - a red light HOLDS the
                // heading-up attitude rather than levelling out (user 2026-07-15: the free-drive
                // camera must track the heading like navigation; the earlier north-up ask turned
                // out to be about the puck moving SIDEWAYS, and course-up is what Google does).
                browseDrive[0] += (browseFix[3] - browseDrive[0]) * (1.0 - kotlin.math.exp(-dt / 1.0))
                if (browseDrive[1] < 0.5 && browseDrive[0] > 2.5 && !browseFix[4].isNaN()) browseDrive[1] = 1.0
                val headingUp = browseDrive[1] > 0.5
                val tiltGoal = if (!browseUserTilt[0].isNaN()) browseUserTilt[0]
                else if (headingUp) 55.0 else 0.0
                if (headingUp) {
                    // Heading-up, nav-style: ease the live camera toward the course (updated only
                    // while the course is trustworthy - above walking speed), tilt toward nav's 55,
                    // and aim the camera a speed-scaled distance AHEAD of the puck so the road
                    // ahead owns the view. Nav gets that framing from sticky camera padding; a
                    // projected aim point does the same job with nothing to un-stick when the
                    // follow drops.
                    if (browseFix[3] > 2.0 && !browseFix[4].isNaN()) browseDrive[2] = browseFix[4]
                    val crs = if (browseDrive[2].isNaN()) cp.bearing else browseDrive[2]
                    val db = ((crs - cp.bearing + 540.0) % 360.0) - 180.0
                    // The course and the speed only change once per ~1 Hz fix. Eased at the 0.22 s
                    // position constant, each fix's small course and speed noise became a quick
                    // rotate / quick aim shift followed by a pause: the "jump, pause, jump, pause"
                    // the user still saw on free drives (2026-09-16). Same cure as the nav camera:
                    // the bearing's time constant follows the SIZE of its error (slow for noise,
                    // quick for a real turn), and the speed-scaled look-ahead eases slowly, since it
                    // only needs to track town versus highway.
                    val brgTau = (
                        CAM_BRG_TAU_STILL + (CAM_BRG_TAU_TURN - CAM_BRG_TAU_STILL) *
                            (kotlin.math.abs(db) / CAM_BRG_TURN_DEG).coerceAtMost(1.0)
                        ).toFloat()
                    val kBrg = (1f - kotlin.math.exp(-dt / brgTau)).toDouble()
                    browseAtt[0] = (cp.bearing + db * kBrg + 360.0) % 360.0
                    browseAtt[1] = cp.tilt + (tiltGoal - cp.tilt) * k
                    val kLook = (1f - kotlin.math.exp(-dt / FREE_LOOKAHEAD_TAU_S)).toDouble()
                    browseDrive[3] += ((browseDrive[0] * 5.0).coerceAtMost(250.0) - browseDrive[3]) * kLook
                    val lr = Math.toRadians(crs)
                    lookLat = camLat + browseDrive[3] * kotlin.math.cos(lr) / 111_320.0
                    lookLng = camLng + browseDrive[3] * kotlin.math.sin(lr) /
                        (111_320.0 * kotlin.math.cos(Math.toRadians(camLat)).coerceAtLeast(0.1))
                    // Settling while any of the three still moves visibly. It was simply true here,
                    // so a car parked after a drive with no route kept the loop (and the map) at
                    // 60 fps for as long as the app stayed open.
                    val lookGoal = (browseDrive[0] * 5.0).coerceAtMost(250.0)
                    attSettling = kotlin.math.abs(db) > 0.15 || kotlin.math.abs(tiltGoal - cp.tilt) > 0.15 ||
                        kotlin.math.abs(lookGoal - browseDrive[3]) > 0.3
                } else {
                    // North-up with automatic flat tilt or the user-selected tilt, against the live camera every
                    // frame, not a one-shot shadow: the first cut copied bearing/tilt once when
                    // follow engaged and eased that copy, so any rotation arriving from OUTSIDE the
                    // ticker afterwards (a camera animation, a restored rotated camera - anything
                    // that isn't a follow-dropping gesture) was invisible to it and the map stayed
                    // rotated (user drive 2026-07-14). Reading the real values each frame
                    // self-corrects no matter where the rotation came from; the built-in compass
                    // shows while it settles and fades at north. A manual rotate is a gesture,
                    // which drops follow, so fingers still win.
                    val realBrg = ((cp.bearing + 540.0) % 360.0) - 180.0 // signed, eases to 0
                    attSettling = kotlin.math.abs(realBrg) > 0.15 || kotlin.math.abs(tiltGoal - cp.tilt) > 0.15
                    browseAtt[0] = realBrg * (1.0 - k)
                    browseAtt[1] = cp.tilt + (tiltGoal - cp.tilt) * k
                }
            } else {
                browseCam[0] = Double.NaN // released (pinch) → re-seed from the live camera on re-attach
            }
            // Skip the native calls when nothing moved enough to see (a settled follow at a red
            // light shouldn't re-upload the point + re-drive the camera 60×/s). ~1e-6 deg is well
            // under a pixel at street zoom; 0.4 deg of heading is invisible on the cone.
            val moved = lastBrowse[0].isNaN() || attSettling ||
                kotlin.math.abs(camLat - lastBrowse[0]) > 1e-6 ||
                kotlin.math.abs(camLng - lastBrowse[1]) > 1e-6 ||
                kotlin.math.abs(beam - lastBrowse[2]) > 0.4
            // The locate tap's standard zoom rides the ticker (an animateCamera would be canceled
            // by the ticker's own writes a frame later): ease toward the goal, retire it on arrival.
            var zoomEase = Double.NaN
            if (cam != null && !scaling[0] && !shoving[0] && !twoDown[0] && !browseFlying[0] && !browseZoomGoal[0].isNaN()) {
                val z = cam.cameraPosition.zoom
                if (kotlin.math.abs(browseZoomGoal[0] - z) < 0.02) browseZoomGoal[0] = Double.NaN
                else zoomEase = z + (browseZoomGoal[0] - z) * (1f - kotlin.math.exp(-dt / 0.22f)).toDouble()
            }
            if (moved || !zoomEase.isNaN() || browseFlying[0]) idleFrames = 0
            if (moved || !zoomEase.isNaN()) {
                // Draw the puck at the EASED follow position (camLat/camLng), not the raw fix: at the
                // raw fix the dot teleported forward on the map each 1 Hz fix while the camera eased to
                // catch up (the visible hop). At the eased position the dot stays centered and glides with
                // the map - the same locked puck+camera the nav follow shows. (Falls back to the raw fix
                // while pinching, when the camera isn't easing.)
                // While the camera catches up from a pan (a locate tap after a pin), the puck stays on
                // the fix: at the camera point it slid in from the pin with the map.
                val puckAt = when {
                    cam == null || scaling[0] || shoving[0] || twoDown[0] || browseFlying[0] -> loc
                    browseCatchUp[0] -> LatLng(tgtLat, tgtLng)
                    else -> LatLng(camLat, camLng)
                }
                setMeSource(style, puckAt, beam)
                if (cam != null && !scaling[0] && !shoving[0] && !twoDown[0] && !browseFlying[0]) {
                    if (attSettling || !zoomEase.isNaN() || browseDrive[1] > 0.5) {
                        // Easing attitude (course-up while driving, back to north-up flat
                        // otherwise): drive it alongside the aim point (zoom left unset =
                        // preserved, so a pinch level survives). While driving the aim point
                        // rides AHEAD of the puck, which puts the puck low on the screen.
                        cam.moveCamera(
                            CameraUpdateFactory.newCameraPosition(
                                CameraPosition.Builder()
                                    .target(MLLatLng(lookLat, lookLng))
                                    .bearing((browseAtt[0] + 360.0) % 360.0)
                                    .tilt(browseAtt[1].coerceAtLeast(0.0))
                                    .apply { if (!zoomEase.isNaN()) zoom(zoomEase) }
                                    .build(),
                            ),
                        )
                    } else {
                        cam.moveCamera(CameraUpdateFactory.newLatLng(MLLatLng(camLat, camLng)))
                    }
                }
                lastBrowse[0] = camLat; lastBrowse[1] = camLng; lastBrowse[2] = beam.toDouble()
            }
        }
    }

    // The in-nav ROUTE OVERVIEW (Google's fly-over): fit the road AHEAD while the drive keeps
    // navigating - the VM marked the camera detached, so the follow ticker has already stepped
    // aside and the existing Re-center button glides back into the puck-low follow. Camera only;
    // guidance, voice and the puck (which keeps moving along the overview) are untouched.
    // LIVE (issue #352): Google's overview keeps refitting to the road still ahead as you drive,
    // so the frame tightens towards the destination and the last turns are readable. Ours was a
    // one-shot fit of the whole route, origin to destination. After the first fit the effect
    // keeps refitting arrow-to-destination every few seconds until a pan, a pinch or Re-center
    // ends it (`overviewLive`, cleared by those handlers). Keyed on the polyline too, so a
    // reroute refits the NEW route; a polyline change while the overview is not live is ignored
    // (the tick is the user's request, the polyline key is not).
    LaunchedEffect(navOverviewTick, routePolyline) {
        val fresh = overviewTickSeen[0] != navOverviewTick
        overviewTickSeen[0] = navOverviewTick
        if (navOverviewTick == 0 || !navMode || routePolyline.size < 2) return@LaunchedEffect
        if (!fresh && !overviewLive[0]) return@LaunchedEffect
        val map = mapRef ?: return@LaunchedEffect
        fun fitRemaining(animMs: Int) {
            val cum = routeCum
            if (cum.size != routePolyline.size || cum.isEmpty()) return
            val fromM = navPuck.progressM.coerceIn(0.0, cum.last())
            val b = MLLatLngBounds.Builder()
            val (p0, _) = pointAtMeters(routePolyline, cum, fromM)
            b.include(MLLatLng(p0.lat, p0.lng))
            for (i in indexAtMeters(cum, fromM) until routePolyline.size) b.include(MLLatLng(routePolyline[i].lat, routePolyline[i].lng))
            b.include(MLLatLng(routePolyline.last().lat, routePolyline.last().lng))
            // What the fit keeps clear. Portrait: the turn card above, the bar below, the route bar
            // strip at the left, the button column at the right. Landscape: the turn card and the
            // bar are a column down the LEFT side, so the whole column is kept clear and the top
            // and bottom need little; at the portrait margins the start of the route sat under
            // that column (issue #682).
            val padDens = context.resources.displayMetrics.density
            val leftCol = leftInsetHolder.value
            val pad = if (leftCol > 0) intArrayOf(
                leftCol + (28 * padDens).toInt(), (map.height * 0.12).toInt(), (104 * padDens).toInt(), (map.height * 0.12).toInt(),
            ) else intArrayOf(
                (40 * padDens).toInt(), (map.height * 0.30).toInt(), (104 * padDens).toInt(), (map.height * 0.22).toInt(),
            )
            if (animMs <= 0) {
                // A fresh overview CUTS to the fit (no flight across zoom levels) under the veil.
                val dens = context.resources.displayMetrics.density
                runCatching {
                    map.moveCamera(
                        CameraUpdateFactory.newLatLngBounds(
                            b.build(), 0.0, 0.0,
                            pad[0], pad[1], pad[2], pad[3],
                        ),
                    )
                    cutReveal()
                }
                return
            }
            runCatching {
                // Fit NORTH-UP and FLAT (the bearing/tilt overload): the plain bounds fit kept the
                // follow's rotated 55-degree camera, and a tilted, rotated fit shows LESS than the
                // whole route however correct the math (user 2026-07-15: "doesn't quite show the
                // full route") - Google's overview levels out too.
                flightDepth[0]++
                // The RIGHT margin clears the nav FAB column (overview / mute / search, ~88 dp
                // wide with its margin): at a flat 70 px a destination to the south-east could sit
                // under the buttons, which Google never lets happen (issue #352 follow-up). The
                // left keeps room for the route bar strip.
                val dens = context.resources.displayMetrics.density
                map.animateCamera(
                    CameraUpdateFactory.newLatLngBounds(
                        b.build(), 0.0, 0.0,
                        pad[0], pad[1], pad[2], pad[3],
                    ),
                    animMs,
                    flightCb(),
                )
            }
        }
        // The puck-low top padding would skew a bounds fit; the follow re-applies it per frame
        // when Re-center re-attaches.
        if (fresh) map.moveCamera(CameraUpdateFactory.paddingTo(0.0, 0.0, 0.0, 0.0))
        overviewLive[0] = true
        // OVERVIEW DECLUTTER (user 2026-09-30, "still laggy when it zooms out"): the whole route on
        // screen is many tiles of places, street names and signs to place at once, none of which
        // the overview is for. They go before the cut and come back in `finally`, which runs
        // however the overview ends (Re-center, a pan, a reroute re-keying this effect). Major
        // road names and the shields stay, so the roads you drive still read.
        // The turn declutter hands its layers back first, or the overview would not see them as
        // visible and would leave them up when the declutter restores them.
        turnDeclutter.restore(styleRef) { applyOpenPlacesHidden(it) }
        // Ids and the style they were hidden on, never the layer objects: after a style reload
        // (a theme flip at dusk, the offline basemap mounting) those belong to a style that is
        // gone, and a call on one goes into freed native memory.
        val hiddenForOverview = ArrayList<String>()
        val hiddenOn = styleRef?.takeIf { it.isFullyLoaded }
        hiddenOn?.let { st ->
            for (layer in st.layers) {
                val id = layer.id
                if (OVERVIEW_HIDE_PREFIXES.any { id.startsWith(it) } && layer.visibility.value != Property.NONE) {
                    layer.setProperties(PropertyFactory.visibility(Property.NONE))
                    hiddenForOverview += id
                }
            }
        }
        try {
            fitRemaining(if (fresh) 0 else 700)
            while (overviewLive[0] && navModeHolder.value) {
                // Waits in short steps, so whatever ends the overview gets its layers back at once.
                var waited = 0
                while (waited < OVERVIEW_REFIT_MS && overviewLive[0] && navModeHolder.value) {
                    kotlinx.coroutines.delay(250)
                    waited += 250
                }
                if (!overviewLive[0] || !navModeHolder.value) break
                fitRemaining(600)
            }
        } finally {
            val st = styleRef
            if (st != null && st === hiddenOn && st.isFullyLoaded) hiddenForOverview.forEach { id ->
                runCatching { st.getLayer(id)?.setProperties(PropertyFactory.visibility(Property.VISIBLE)) }
            }
        }
    }

    // Center on the user ONCE per session, the moment the map AND the first fix are both ready. A cold
    // launch gets this for free, but a crash relaunch restores MapLibre's last (wide) camera and the
    // seeded center doesn't reliably override it (user 2026-07-12: "came back zoomed to the whole US;
    // it can take a sec for the location to resolve"). Runs in the VIEW layer, so it fires AFTER the map
    // is ready and the fix has landed - and waits for that fix however long it takes. Skipped once the
    // user has taken the wheel (a pan, or a search/route already owns the camera).
    LaunchedEffect(mapRef, myLocation, navMode) {
        if (didLaunchCenter[0]) return@LaunchedEffect
        val cam = mapRef ?: return@LaunchedEffect
        val loc = myLocation ?: return@LaunchedEffect
        // Nav owns the camera, or the user already took control → don't grab it; just retire the one-shot.
        if (navMode || gestureMove[0] || markers.isNotEmpty() || routePolyline.isNotEmpty()) {
            didLaunchCenter[0] = true
            return@LaunchedEffect
        }
        didLaunchCenter[0] = true
        runCatching {
            flightDepth[0]++
            cam.animateCamera(CameraUpdateFactory.newLatLngZoom(MLLatLng(loc.lat, loc.lng), com.lampp.nmaxconnect.feature.map.core.config.CalibrationStore.latest.tune("browseZoom", 15.5)), 650, flightCb())
        }
    }

    // Nav puck motion model (Google-style): a per-frame ticker glides the displayed
    // position forward along the route. Two pieces, both copied from how Google's puck
    // behaves: (1) **dead reckoning** — between the ~1 Hz GPS fixes, the goal keeps
    // advancing at the last known speed (predicted = lastFix + speed·timeSinceFix), so the
    // puck never stalls mid-second; a fresh fix simply re-anchors it. (2) **eased,
    // monotonic** along-route progress + **smoothed heading**, so it rides forward without
    // the per-fix teleport, never jitters backward, and rotates smoothly through bends
    // instead of snapping at every vertex. It owns the location source while navigating;
    // off-route or in browse, applyData drives the source from the raw fix instead.
    // Re-keyed on routePolyline too: a mid-nav reroute swaps the route geometry, so the
    // ticker relaunches with the fresh route + cum and re-acquires the puck onto it at the
    // next fix (engaged=false) instead of gliding along stale geometry.
    // PAINTED ROADS TEST (developer dial `debug.map.tune.paintedRoads`, user 2026-10-03): lane lines,
    // center lines, bike lanes, crosswalks, stop lines, turn arrows and medians from OpenStreetMap,
    // drawn at real scale from z16.5 (PaintedRoads, PaintedRoadsLayer). 1 = the California bake,
    // streamed; 2 = built on the phone for a ~650 m box (Overpass, or `debug.map.paintUrl`).
    LaunchedEffect(styleRef, darkTheme) {
        val style = styleRef ?: return@LaunchedEffect
        var box: DoubleArray? = null
        var marks: List<com.lampp.nmaxconnect.feature.map.core.data.PaintedRoads.Mark> = emptyList()
        var mode = 0
        while (true) {
            val dial = com.lampp.nmaxconnect.feature.map.ui.AppTune.local("paintedRoads")?.toInt() ?: 0
            if (dial != mode) { runCatching { PaintedRoadsLayer.clear(style) }; box = null; marks = emptyList(); mode = dial }
            when (dial) {
                1 -> runCatching { PaintedRoadsLayer.applyBaked(style, darkTheme) }
                2 -> {
                    val cam = mapRef?.cameraPosition
                    val t = cam?.target
                    if (cam != null && t != null && cam.zoom >= PaintedRoadsLayer.MIN_ZOOM - 0.5) {
                        val b = box
                        val h = 0.006; val w = 0.0075
                        val inside = b != null && t.latitude in (b[0] + h / 2)..(b[2] - h / 2) && t.longitude in (b[1] + w / 2)..(b[3] - w / 2)
                        if (!inside) {
                            val nb = doubleArrayOf(t.latitude - h, t.longitude - w, t.latitude + h, t.longitude + w)
                            val url = runCatching {
                                @Suppress("PrivateApi")
                                val m = Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                                (m.invoke(null, "debug.map.paintUrl") as? String).orEmpty().trim()
                            }.getOrDefault("")
                            val got = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                val http = paintedRoadsHttp // first use builds it, here on the IO thread
                                if (url.isNotEmpty()) com.lampp.nmaxconnect.feature.map.core.data.PaintedRoads.fetchFrom(http, url)
                                else runCatching { com.lampp.nmaxconnect.feature.map.core.data.PaintedRoads.fetch(http, nb[0], nb[1], nb[2], nb[3]) }.getOrNull()
                            }
                            if (got != null) {
                                marks = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                                    com.lampp.nmaxconnect.feature.map.core.data.PaintedRoads.build(got.first, got.second)
                                }
                                box = nb
                                android.util.Log.i("MapPaint", "${got.first.size} ways, ${got.second.size} nodes, ${marks.size} marks")
                            } else android.util.Log.i("MapPaint", "fetch failed")
                        }
                        runCatching { PaintedRoadsLayer.apply(style, marks, darkTheme) }
                    }
                }
            }
            kotlinx.coroutines.delay(if (dial == 0) 2000 else 1000)
        }
    }
}

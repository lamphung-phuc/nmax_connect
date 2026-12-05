package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.location.LocationProvider
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import com.lampp.nmaxconnect.feature.map.core.nav.NavSession
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.AUTO_PATCH_NET_DELAY_MS
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.NAV_STARVED_MS
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.NETWORK_FIX_QUIET_MS
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.SPEED_HOLD_MS
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.SPEED_ZERO_MS
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.STALE_LOCATION_MS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Live GPS collection, position/speed outlier filtering, simulated location and connectivity
 * observation, split out of [MapViewModel].
 */
internal class MapLocationController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val _state: MutableStateFlow<MapUiState>,
    private val locationProvider: LocationProvider,
    private val headingProvider: com.lampp.nmaxconnect.feature.map.core.location.HeadingProvider,
    private val navSession: NavSession,
    private val diag: com.lampp.nmaxconnect.feature.map.core.diag.DiagLog,
    private val http: okhttp3.OkHttpClient,
    private val host: Host,
) {
    interface Host {
        val userPannedSinceLaunch: Boolean
        val startHadPermission: Boolean
        var startAwaitsFix: Boolean
        var lastNavFedMs: Long
        val routeJobActive: Boolean
        fun recordDriveFix(here: LatLng)
        fun route()
        fun passAlert(here: LatLng, speedMps: Double?, nowMs: Long)
        fun refreshBasemapArchive()
        fun maybeAutoPatch(reason: String)
        fun showStatus(msg: String, voiceAction: Boolean = false)
        fun flashStatus(msg: String, millis: Long = 4500L)
    }

    private var locationJob: Job? = null
    private var staleTimerJob: Job? = null

    /** Decide the displayed position from a new fix. Rejects GPS OUTLIERS — a coarse NETWORK /
     *  multipath fix that leaps hundreds of meters (the "every ~8 s the dot + distance + mph jump
     *  to a crazy number" jitter) — by capping the move to what's physically plausible for the
     *  elapsed time, and HOLDS the dot at a standstill so a parked car's GPS noise doesn't make it
     *  hop (Google keeps it still). Reused by the live collector and the replay collector. */
    internal fun sanePosition(here: LatLng, prev: LatLng?, lastSpeed: Float?, dt: Double, outlierStreak: IntArray): LatLng {
        // No baseline, or the FIRST fix of a session (dt < 0) → anchor here. Without this, a
        // replay that starts away from your live position rejected EVERY fix as an "outlier" vs
        // the stale start point, so the dot never moved ("replay thinks I'm stationary").
        if (prev == null || dt < 0.0) { outlierStreak[0] = 0; return here }
        val moved = prev.distanceTo(here)
        val sp = lastSpeed ?: 0f
        // Outlier: farther than (last speed + accel headroom) × elapsed + GPS slack is implausible
        // for one step → a NETWORK/multipath leap; keep the prior position. BUT if the leap
        // PERSISTS a couple of fixes it's the new reality (a real teleport), so accept + re-anchor
        // instead of getting stuck rejecting forever against a stale point.
        val plausible = (sp + 12f) * dt + 35.0
        if (moved > plausible) {
            if (outlierStreak[0] >= 2) { outlierStreak[0] = 0; return here }
            outlierStreak[0]++
            return prev
        }
        outlierStreak[0] = 0
        // Speed-adaptive LOW-PASS on the position: heavy smoothing at low speed (so parked/idle
        // GPS jitter barely nudges the dot — Google smooths this, OsmAnd doesn't), easing to a 1:1
        // follow by ~10 m/s where real movement dominates the noise. Replaces a binary standstill
        // hold whose hard speed cliff the GPS speed-noise kept tripping (the "still jumps at idle").
        val k = (sp / 10f).coerceIn(0.12f, 1f).toDouble()
        return LatLng(prev.lat + (here.lat - prev.lat) * k, prev.lng + (here.lng - prev.lng) * k)
    }

    fun startLocation() {
        if (locationJob != null) return
        // Permission granted during the session (the locate button's ask, "Only this time"): that
        // was a request to see where the phone is, so the first fix takes the camera whatever the
        // start view.
        if (!host.startHadPermission && _state.value.startHold) host.startAwaitsFix = true
        locationJob = scope.launch {
            launch {
                delay(8_000)
                // No fix after eight seconds: say what usually helps. With no network location on,
                // that is the thing to turn on (indoors GPS may never lock, issue 699); with it on,
                // the wait is the GPS's own and PSDS shortens it.
                if (_state.value.myLocation == null) {
                    val noNetwork = !locationProvider.networkLocationOn()
                    _state.update { it.copy(showPsdsTip = true, tipNetworkLocation = noNetwork) }
                }
            }
            // Device-facing compass for the browse-mode heading cone (GPS bearing is junk at a
            // standstill). Pushed to state ONLY in browse and ONLY on a real change (>=2°), so it
            // can't spam recomposition during nav — there the heading comes from the matched road.
            // The sensor is REGISTERED only while it can be shown: not during a drive (it was on
            // for the whole drive with every reading thrown away, and the nav service kept it
            // delivering with the screen off) and not while the app is in the background.
            launch {
                var last = Float.NaN
                var lastPushMs = 0L
                kotlinx.coroutines.flow.combine(
                    _state.map { it.navigating }.distinctUntilChanged(),
                    com.lampp.nmaxconnect.feature.map.ui.AppVisibility.foreground,
                ) { nav, fg -> !nav && fg }.distinctUntilChanged().collectLatest { wanted ->
                    if (!wanted) return@collectLatest
                    last = Float.NaN
                    headingProvider.headings().collect { az ->
                        // AUDIT FIX 5 (2026-07-15): a wall-clock floor beside the 2-degree gate. A
                        // hand-held phone crosses 2 degrees many times a second, and each push
                        // recomposes the WHOLE MapScreen off this one field - 5-16 recompositions/s
                        // during exactly the pan gestures that stutter. ~5/s is invisible on the
                        // heading cone (the map ticker eases it anyway) and caps the churn.
                        val now = android.os.SystemClock.elapsedRealtime()
                        val moved = if (last.isNaN()) 999f else kotlin.math.abs(((az - last + 540f) % 360f) - 180f)
                        if (moved >= 2f && now - lastPushMs >= 200) {
                            last = az
                            lastPushMs = now
                            _state.update { it.copy(compassHeading = az) }
                        }
                    }
                }
            }
            var lastFixRtNanos = 0L
            var lastGpsMs = 0L
            var lastSpeedEvidenceMs = 0L
            // Field, not a local: the tunnel dead-reckon loop reads it to detect a quiet feed.
            host.lastNavFedMs = android.os.SystemClock.elapsedRealtime()
            var prevWasGps = false
            val posOutlierStreak = intArrayOf(0)
            var lastAccM = Float.NaN // accuracy of the last fix the dot took, and when (issue #630)
            var lastAccRtNanos = 0L
            locationProvider.updates().collect { loc ->
                val nowMs = android.os.SystemClock.elapsedRealtime()
                val isGps = loc.provider == android.location.LocationManager.GPS_PROVIDER
                // Provider gating, OsmAnd-style (useOnlyGPS): a NETWORK (BeaconDB wifi/cell) fix
                // is routinely 100-1000 m off — trusted blindly it teleported the dot onto a
                // parallel street, fired a spurious reroute, then teleported back when GPS
                // recovered ("GPS thinking I am somewhere else"). A network fix may paint the
                // DOT only when GPS has been quiet a while (cold start / garage / dead antenna —
                // a GPS-less phone still deserves a coarse position), and it NEVER steers
                // guidance: the navSession feed below is GPS-only.
                if (!isGps) {
                    if (nowMs - lastGpsMs < NETWORK_FIX_QUIET_MS && lastGpsMs > 0L) return@collect
                } else {
                    lastGpsMs = nowMs
                }
                val rawHere = LatLng(loc.latitude, loc.longitude)
                val prev = _state.value.myLocation
                // Inter-fix dt from the MONOTONIC boot clock: loc.time mixes GNSS UTC (GPS fixes)
                // with the system clock (NETWORK fixes), and an out-of-order timestamp made
                // dt<0 — which sanePosition treated as "first fix" and re-anchored to a raw
                // outlier with no gating at all (a one-fix mid-drive teleport). Mock providers
                // on old APIs can leave elapsedRealtimeNanos at 0 — fall back to loc.time then.
                val fixRtNanos = if (loc.elapsedRealtimeNanos != 0L) loc.elapsedRealtimeNanos else loc.time * 1_000_000L
                val dt = if (lastFixRtNanos > 0L) (fixRtNanos - lastFixRtNanos) / 1e9 else -1.0
                if (lastFixRtNanos > 0L && dt <= 0.0) return@collect // duplicate/reordered delivery — drop it
                // A NETWORK fix must also be better than the last fix, aged (Organic Maps'
                // isLocationBetterThanLast): the last fix's accuracy radius grows 5 m (or the speed)
                // per second, and the new one has to beat it. Before GPS locks the network feed
                // alternates a 40 m Wi-Fi fix with a 1500 m cell one, and taking every one of them
                // walked the dot around the neighborhood (issue #630). GPS fixes are always taken.
                val accM = if (loc.hasAccuracy()) loc.accuracy else if (isGps) 10f else 1000f
                if (!isGps && !lastAccM.isNaN()) {
                    val ageS = (fixRtNanos - lastAccRtNanos) / 1e9
                    val sp = ((_state.value.mySpeed ?: 0f) + (if (loc.hasSpeed()) loc.speed else 0f)) / 2.0
                    if (!com.lampp.nmaxconnect.feature.map.core.location.FixRules.betterThanLast(accM, lastAccM, ageS, sp)) return@collect
                }
                // A fix at least twice as accurate as the one showing (itself 50 m or worse) is an
                // UPGRADE, not an outlier: the first GPS lock after a coarse network position lands
                // at once instead of being held for two fixes and then crept toward at 12% a fix.
                // GPS after GPS is one only when it refines the fix showing (FixRules.isUpgrade).
                val upgrade = com.lampp.nmaxconnect.feature.map.core.location.FixRules.isUpgrade(
                    _state.value.myAccuracyM, accM, shownIsGps = prevWasGps, newIsGps = isGps,
                    movedM = prev?.distanceTo(rawHere) ?: 0.0,
                )
                // Drop outlier leaps + hold the dot when parked (see sanePosition).
                val here = if (upgrade) { posOutlierStreak[0] = 0; rawHere } else sanePosition(rawHere, prev, _state.value.mySpeed, dt, posOutlierStreak)
                lastAccM = accM
                lastAccRtNanos = fixRtNanos
                val movedM = prev?.distanceTo(here) ?: 0.0
                // A long inter-fix gap while navigating is where the dead-reckon carries the
                // puck — log it (opt-in, no-op otherwise) so a tuning trace shows where GPS
                // dropped and for how long.
                if (dt > 3.0 && _state.value.navigating) {
                    diag.record(
                        "gps",
                        String.format(java.util.Locale.US, "fix gap %.1fs while navigating", dt),
                        String.format(java.util.Locale.US, "puck dead-reckons at %.0f m/s", _state.value.mySpeed ?: 0f),
                    )
                }
                // Prefer the fix's own bearing/speed; otherwise DERIVE them from movement.
                // Derivation needs two GPS fixes and real movement past an ACCURACY-scaled noise
                // floor — deriving across a GPS→NETWORK pair minted phantom 16 mph readouts at a
                // red light from a 30 m BeaconDB hop (and re-armed the puck's creep).
                val accFloor = maxOf(3.0, (if (loc.hasAccuracy()) loc.accuracy else 10f) * 0.7).toFloat()
                val canDerive = prev != null && prevWasGps && isGps && movedM > accFloor && dt in 0.3..10.0
                // fixBearing = a course THIS fix actually measured or derived; null when stopped.
                // The dot keeps the last one, but guidance gets only a fresh one: a reroute pins
                // its departure heading, and a stale heading from before a stop is worse than none.
                // A wide fix (ACC_TRUST_M) under SLOW_MPS says nothing about direction: its course
                // wandered 20 degrees on a straight approach to a light (issue #818).
                val wide = accM > com.lampp.nmaxconnect.feature.map.core.location.Stillness.ACC_TRUST_M
                val slow = com.lampp.nmaxconnect.feature.map.core.location.Stillness.SLOW_MPS.toFloat()
                val fixBearing = when {
                    loc.hasBearing() && loc.speed > 0.5f && (!wide || loc.speed >= slow) -> loc.bearing
                    canDerive && movedM > 3.0 && (!wide || movedM / dt >= slow) -> bearingBetween(prev!!, here)
                    else -> null
                }
                val bearing = fixBearing ?: _state.value.myBearing
                // Speed EVIDENCE = this fix measured it (doppler) or real GPS movement derived it.
                // A speedless fix used to hold the previous speed FOREVER — each one re-froze a
                // stale nonzero mph through a whole stop. Hold at most SPEED_HOLD_MS; past that,
                // no evidence of motion = not moving, show 0.
                val hasEvidence = loc.hasSpeed() || canDerive
                if (hasEvidence) lastSpeedEvidenceMs = nowMs
                val rawSpeed = when {
                    loc.hasSpeed() -> loc.speed
                    canDerive -> (movedM / dt).toFloat().coerceIn(0f, 70f)
                    nowMs - lastSpeedEvidenceMs > SPEED_HOLD_MS -> 0f
                    else -> _state.value.mySpeed
                }?.let { s ->
                    // A crawl on a wide fix, or any crawl while the phone is at rest, is a parked car:
                    // 0.7 m/s on a parked car read as 1.5 mph on the tile (issue #819).
                    if (s < slow && (wide || com.lampp.nmaxconnect.feature.map.core.location.Stillness.still)) 0f else s
                }
                // Plausibility-gate the measured speed (shared with replay): symmetric and
                // accel-bounded — the old one-sided +15 m/s check let a single doppler down-glitch
                // to 0 through at 67 mph, then REJECTED every real 30 m/s fix against the held 0
                // (the speedo-latched-at-0 lockout). The gate compares against the last ACCEPTED
                // measurement and yields to a persistent change on the 2nd consecutive fix.
                val measured = if (hasEvidence && rawSpeed != null) gateMeasuredSpeed(rawSpeed, dt) else null
                val speed = when {
                    measured != null -> measured
                    hasEvidence -> _state.value.mySpeed // one-off glitch rejected: hold the shown value
                    else -> rawSpeed // held / timed-out-to-0 path from above
                }
                lastFixRtNanos = fixRtNanos
                prevWasGps = isGps
                // Feed the day/night theme a position (rounded to ~1 km inside the holder). Sunset
                // varies by hours across a country, so a theme that guesses from the clock alone is
                // wrong for most of the world most of the year.
                com.lampp.nmaxconnect.feature.map.ui.theme.AppTheme.rememberLocation(appContext, here.lat, here.lng)
                // A start view that stood in for the phone's position gives way to the first fix,
                // like the locate button, unless the map has been panned or put to use since.
                val awaited = host.startAwaitsFix
                val arrive = awaited && !host.userPannedSinceLaunch &&
                    _state.value.let { s -> !s.navigating && s.selected == null && !s.directionsOpen && s.results.isEmpty() }
                host.startAwaitsFix = false
                val firstFix = _state.value.myLocation == null
                _state.update {
                    it.copy(
                        myLocation = here, myBearing = bearing, mySpeed = speed,
                        myFixRaw = if (here === prev) it.myFixRaw else rawHere, // an outlier hold keeps the old raw too
                        // The fix's OWN accepted measurement, null when it had none (or the gate
                        // rejected it) — the puck Kalman's measurement stream must never see a
                        // held display value or a rejected glitch.
                        mySpeedRaw = measured,
                        // Drives the map's accuracy halo: a coarse-permission or network fix reports
                        // hundreds-to-thousands of meters and gets an honest circle; GPS won't.
                        myAccuracyM = if (loc.hasAccuracy()) loc.accuracy else null,
                        showPsdsTip = false, myLocationStale = false,
                        center = if (arrive) here else it.center ?: here.takeUnless { host.userPannedSinceLaunch },
                        recenterTick = if (arrive) it.recenterTick + 1 else it.recenterTick,
                        startHold = it.startHold && !awaited,
                    )
                }
                restartStaleTimer()
                // Directions opened before any fix (a shared place) returned early in route(); run it now.
                if (firstFix) _state.value.let { s -> if (s.directionsOpen && s.routes.isEmpty() && !host.routeJobActive) host.route() }
                host.passAlert(here, speed?.toDouble(), nowMs)
                // Drive turn-by-turn from here so navigation works even if the
                // foreground NavigationService can't start (Android-14 FGS-location
                // restrictions / GrapheneOS). No-op unless a session is active. GUIDANCE IS
                // GPS-ONLY, and a coarse fix (accuracy worse than ~50 m) updates the dot but
                // must not steer it — OsmAnd's ACCURACY_FOR_ROUTING does the same. When
                // guidance is starved of usable fixes for a while (urban canyon at 60-80 m
                // accuracy for minutes), SAY so — the frozen banner used to be indistinguishable
                // from working nav (the stale timer never fires while coarse fixes keep coming).
                if (isGps && (!loc.hasAccuracy() || loc.accuracy <= 50f)) {
                    navSession.onLocation(
                        here, com.lampp.nmaxconnect.feature.map.ui.Units.imperial.value, speed?.toDouble(),
                        accuracyM = if (loc.hasAccuracy()) loc.accuracy.toDouble() else null,
                        // Course for the engine's heading-vs-route off-route term and the
                        // reroute's departure heading. Fresh only: stopped = null.
                        bearingDeg = fixBearing?.toDouble(),
                    )
                    host.lastNavFedMs = nowMs
                    host.recordDriveFix(here)
                    if (_state.value.navStarved) _state.update { it.copy(navStarved = false) }
                } else if (_state.value.navigating && nowMs - host.lastNavFedMs > NAV_STARVED_MS && !_state.value.navStarved) {
                    _state.update { it.copy(navStarved = true) }
                }
            }
        }
    }

    // Speed plausibility-gate state: the baseline is the last ACCEPTED measurement — never a
    // held/zeroed display value (comparing against state.mySpeed is what created the
    // speedo-latched-at-0 lockout: the zeroer wrote 0 as the baseline and every real 30 m/s
    // doppler was then "a spike" forever).
    private var speedGateBase: Float? = null
    private var speedGateStreak = 0

    /** Gate a MEASURED speed (doppler or derived): symmetric (up AND down — a one-fix doppler
     *  glitch to 0 at 67 mph is as bogus as a hop to 157), accel-bounded (|Δv| ≤ 8 m/s² × dt +
     *  slack, matching SpeedKalman.MAX_ACCEL), and self-healing — the 2nd consecutive
     *  out-of-band fix is the new reality (hard brake, replay jump) and is accepted. Returns the
     *  accepted measurement, or null when this fix's value is rejected (hold the display,
     *  don't feed the Kalman). Shared by the live and replay collectors. */
    internal fun gateMeasuredSpeed(raw: Float, dt: Double): Float? {
        val base = speedGateBase
        val bound = (8.0 * dt.coerceIn(0.5, 3.0) + 5.0).toFloat()
        return if (base != null && dt > 0.0 && dt <= 3.0 && kotlin.math.abs(raw - base) > bound && speedGateStreak == 0) {
            speedGateStreak = 1
            null
        } else {
            speedGateStreak = 0
            speedGateBase = raw
            raw
        }
    }

    /** Great-circle bearing (deg, 0 = N) from [a] to [b] — used to synthesize a heading
     *  when a GPS fix doesn't carry one. */
    private fun bearingBetween(a: LatLng, b: LatLng): Float {
        val dLng = Math.toRadians(b.lng - a.lng)
        val la1 = Math.toRadians(a.lat)
        val la2 = Math.toRadians(b.lat)
        val y = Math.sin(dLng) * Math.cos(la2)
        val x = Math.cos(la1) * Math.sin(la2) - Math.sin(la1) * Math.cos(la2) * Math.cos(dLng)
        return ((Math.toDegrees(Math.atan2(y, x)) + 360.0) % 360.0).toFloat()
    }

    /** Gray the location dot if no live fix arrives for a while (Google-style) — the
     *  seeded last-known position starts stale and turns blue on the first real fix. */
    fun restartStaleTimer() {
        staleTimerJob?.cancel()
        staleTimerJob = scope.launch {
            // With a 0 m distance filter, "no fixes at all for a few seconds" means the GPS went
            // quiet (engine throttled / signal lost while parked) — not that we're moving. Zero
            // the speedometer instead of freezing it at the last (braking) speed; the puck's
            // dead-reckoning already stops at 2 s, so this keeps the readout consistent with it.
            delay(SPEED_ZERO_MS)
            _state.update { if ((it.mySpeed ?: 0f) != 0f) it.copy(mySpeed = 0f, mySpeedRaw = null) else it }
            delay(STALE_LOCATION_MS - SPEED_ZERO_MS)
            _state.update { it.copy(myLocationStale = true) }
        }
    }

    /** Track connectivity so the UI can show a quiet offline indicator (no more banner). Seeds now and
     *  updates on every network change; fails safe to "online" so a quirk never falsely grays the app. */
    private var offlineLatchJob: Job? = null

    fun cancelOfflineLatch() {
        offlineLatchJob?.cancel()
    }

    private var lastValidated: Boolean? = null

    /** The default network the system last handed the callback. getActiveNetwork() answers null
     *  while the app's network access is BLOCKED (backgrounding, doze, app standby) even though the
     *  phone is online, which latched "offline" and stuck there (user 2026-10-03). */
    @Volatile private var lastDefaultNetwork: android.net.Network? = null
    private var refreshConnectivity: (() -> Unit)? = null

    fun observeConnectivity() {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return
        fun refresh() {
            // Constrained-link check rides the same callback (it already fires on capability
            // changes, which is exactly when a handset falls back to satellite).
            val constrained = com.lampp.nmaxconnect.feature.map.ui.ConstrainedNetwork.isConstrained(cm)
            if (constrained != _state.value.lowData) {
                com.lampp.nmaxconnect.feature.map.core.data.LowDataMode.enabled = constrained
                _state.update { it.copy(lowData = constrained) }
            }
            // The SYSTEM's view decides whether to start counting toward offline; Map's own traffic
            // (NetHealth) decides whether the count ends there. Asking isOnline() here, which says yes
            // on recent traffic, meant a real dropout never started the count at all.
            val off = !systemOnline()
            // A network that starts or stops reaching the internet re-decides the map picture
            // (refreshBasemapArchive treats an unvalidated network as offline).
            val validated = isValidated()
            if (validated != lastValidated) {
                lastValidated = validated
                host.refreshBasemapArchive()
                if (validated) scope.launch { delay(AUTO_PATCH_NET_DELAY_MS); host.maybeAutoPatch("network") }
            }
            if (!off) {
                // Online applies IMMEDIATELY (and cancels a pending offline latch).
                offlineLatchJob?.cancel()
                val was = _state.value.offline
                _state.update { if (it.offline) it.copy(offline = false) else it }
                // Coming back online re-decides a shallow installed basemap (see refreshBasemapArchive).
                if (was) host.refreshBasemapArchive()
            } else if (offlineLatchJob?.isActive != true) {
                // DEBOUNCE the offline latch (user 2026-07-18, "thinks it's offline too often"):
                // a WiFi-to-cellular handoff or a doze wake routinely passes through a moment
                // with no active network, and latching instantly flashed the indicator and gated
                // fetches on a device that is actually online. Only call it offline if it is
                // STILL offline ~3 s later.
                offlineLatchJob = scope.launch {
                    // Held off while Map's own traffic says online; re-checked when that runs out.
                    delay(maxOf(3_000L, com.lampp.nmaxconnect.feature.map.core.net.NetHealth.freshForMs()))
                    // Map's own traffic outranks the system's word: a response in the last 20 s
                    // means the internet is there, whatever getActiveNetwork() says.
                    val stillOff = !systemOnline() && !com.lampp.nmaxconnect.feature.map.core.net.NetHealth.recentlyOnline()
                    if (stillOff) diag.record("net", "offline: system has no network and nothing answered for ${com.lampp.nmaxconnect.feature.map.core.net.NetHealth.FRESH_MS / 1000} s")
                    val changed = _state.value.offline != stillOff
                    _state.update { if (it.offline != stillOff) it.copy(offline = stillOff) else it }
                    if (changed) host.refreshBasemapArchive()
                }
            }
        }
        refresh()
        refreshConnectivity = { refresh() }
        // Any response Map gets clears a latched offline flag at once.
        com.lampp.nmaxconnect.feature.map.core.net.NetHealth.onResponse = {
            // A response IS the internet: clear the flag even if the system still says no network.
            if (_state.value.offline) scope.launch {
                offlineLatchJob?.cancel()
                _state.update { if (it.offline) it.copy(offline = false) else it }
                host.refreshBasemapArchive()
                refresh()
            }
        }
        // Coming back to the app re-checks: the network may have been blocked while we were away,
        // and unblocking does not always arrive as a callback this app hears.
        (appContext as? android.app.Application)?.registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: android.app.Activity) { refresh() }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {}
            override fun onActivityStarted(a: android.app.Activity) {}
            override fun onActivityPaused(a: android.app.Activity) {}
            override fun onActivityStopped(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
        // Diagnostics breadcrumbs for the link itself (issue #397, 2026-09-15: an export showed
        // both routers empty for four minutes and nothing said whether the phone had a network).
        // No pinging: the system's own default-network callback already says which transport is
        // up and whether it VALIDATED (reached the internet). Recorded only when the summary
        // changes, so a moving car logs handoffs and dropouts, not signal-strength ticks.
        var lastNet = ""
        fun note(event: String, caps: android.net.NetworkCapabilities?) {
            val summary = if (caps == null) "none" else buildString {
                if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) append("wifi ")
                if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)) append("cellular ")
                if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)) append("ethernet ")
                if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) append("vpn ")
                append(if (caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) "validated" else "not validated")
                if (!caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) append(" metered")
            }
            val line = "$event: $summary"
            if (line != lastNet) { lastNet = line; diag.record("net", line); com.lampp.nmaxconnect.feature.map.diag.TripNote.add("net: $line") }
        }
        runCatching {
            cm.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    lastDefaultNetwork = network; note("available", runCatching { cm.getNetworkCapabilities(network) }.getOrNull()); refresh()
                }
                override fun onLost(network: android.net.Network) {
                    if (lastDefaultNetwork == network) lastDefaultNetwork = null; note("lost", null); refresh()
                }
                override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) {
                    lastDefaultNetwork = network; note("link", caps); refresh()
                }

                // Blocked and unblocked (doze, standby, background limits): the network did not change,
                // only whether this app may use it. Unhandled, an unblock never cleared "offline".
                override fun onBlockedStatusChanged(network: android.net.Network, blocked: Boolean) {
                    note(if (blocked) "blocked" else "unblocked", runCatching { cm.getNetworkCapabilities(network) }.getOrNull()); refresh()
                }
            })
        }
    }

    /** Is there a usable internet connection right now? Used to skip the Google scrape when offline (it
     *  would only hang to the socket timeout). Fails OPEN - if the check itself errors, assume online so a
     *  quirk can never block search. */

    /** No usable connection right now: the latched offline flag, or the system saying so. Every
     *  Google-side fetch for a place (listing, reviews, photos, details, boards) checks this first,
     *  so an offline tap shows what is on the phone and never a spinner waiting on a host that
     *  cannot answer (user 2026-09-14). */
    fun offlineNow(): Boolean = _state.value.offline || !isOnline()

    /** The default network has actually reached the internet (Android's VALIDATED). A head unit on
     *  a car Wi-Fi or a hotspot with no data has INTERNET capability without it. */
    fun isValidated(): Boolean = runCatching {
        val cm = appContext.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(true)

    /** Test dial `debug.map.tune.offline 1` (adb only) answers no, so the offline search and
     *  geocoder can be run on a phone that is online, without touching its network settings. */
    fun isOnline(): Boolean = !com.lampp.nmaxconnect.feature.map.ui.AppTune.localOn("offline") &&
        (com.lampp.nmaxconnect.feature.map.core.net.NetHealth.recentlyOnline() || systemOnline())

    /** What Android says about the network, nothing else. */
    private fun systemOnline(): Boolean = runCatching {
        val cm = appContext.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        // activeNetwork is null while this app's access is blocked; the callback's network is the
        // phone's real default, and its capabilities still answer.
        val net = cm.activeNetwork ?: lastDefaultNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    /** The offline globe was tapped (user 2026-10-03): ask Android to re-check the network, try one
     *  small request to Map's own config host, and clear the flag if anything answers. */
    fun recheckConnectivity() {
        scope.launch {
            runCatching {
                val cm = appContext.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
                (cm.activeNetwork ?: lastDefaultNetwork)?.let { cm.reportNetworkConnectivity(it, false) }
            }
            host.showStatus(appContext.getString(R.string.mapvm_rechecking_connection))
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    http.newBuilder().callTimeout(6, java.util.concurrent.TimeUnit.SECONDS).build()
                        .newCall(okhttp3.Request.Builder().url("https://www.google.com/generate_204").head().build()).execute().use { true }
                }.getOrDefault(false)
            }
            refreshConnectivity?.invoke()
            host.flashStatus(appContext.getString(if (ok) R.string.mapvm_back_online else R.string.mapvm_still_offline))
        }
    }

    /** A dropped/absent connection (DNS, no route, timeout) as opposed to a real Google/parse failure —
     *  so search can show the friendly "download an area" offline guidance instead of a raw host error. */
    fun isConnectivityError(e: Throwable?): Boolean {
        var t = e
        while (t != null) {
            if (t is java.net.UnknownHostException || t is java.net.ConnectException ||
                t is java.net.SocketTimeoutException || t is java.net.NoRouteToHostException ||
                t is javax.net.ssl.SSLException
            ) return true
            t = t.cause
        }
        return false
    }
}

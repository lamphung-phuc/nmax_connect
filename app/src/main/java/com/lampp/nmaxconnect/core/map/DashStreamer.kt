package com.lampp.nmaxconnect.core.map

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.bike.BikeLinkRepository
import com.lampp.nmaxconnect.core.bike.BikeLinkState
import com.lampp.nmaxconnect.core.bike.ccu.CcuLinkRepository
import com.lampp.nmaxconnect.core.bike.ccu.CcuLinkState
import com.lampp.nmaxconnect.core.bike.ccu.CcuStatus
import com.lampp.nmaxconnect.core.bike.ccu.DashNotificationListener
import com.lampp.nmaxconnect.core.bike.tft.TftLinkState
import com.lampp.nmaxconnect.core.bike.tft.TftSession
import com.lampp.nmaxconnect.core.di.DefaultDispatcher
import com.lampp.nmaxconnect.core.gmaps.GmapsModClient
import com.lampp.nmaxconnect.core.gmaps.toSnapshot
import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.location.LocationSource
import com.lampp.nmaxconnect.core.navigation.Congestion
import com.lampp.nmaxconnect.core.navigation.Fix
import com.lampp.nmaxconnect.core.navigation.Maneuver
import com.lampp.nmaxconnect.core.navigation.NavProgress
import com.lampp.nmaxconnect.core.navigation.NavState
import com.lampp.nmaxconnect.core.navigation.Navigator
import com.lampp.nmaxconnect.core.navigation.Route
import com.lampp.nmaxconnect.core.navigation.TurnIcons
import com.lampp.nmaxconnect.core.navigation.dashDistance
import com.lampp.nmaxconnect.core.navigation.haversine
import com.lampp.nmaxconnect.core.navigation.roadUnderRider
import com.lampp.nmaxconnect.core.protocol.tft.DayNight
import com.lampp.nmaxconnect.core.protocol.tft.DisplayModel
import com.lampp.nmaxconnect.core.protocol.tft.ImageType
import com.lampp.nmaxconnect.core.protocol.tft.TftEvent
import com.lampp.nmaxconnect.core.protocol.tft.TftMessages
import com.lampp.nmaxconnect.core.settings.AppSettings
import com.lampp.nmaxconnect.core.settings.AppSettingsRepository
import com.lampp.nmaxconnect.core.settings.DashCardDesign
import com.lampp.nmaxconnect.core.settings.DashLayout
import com.lampp.nmaxconnect.core.settings.DashLook
import com.lampp.nmaxconnect.core.settings.DashMapSource
import com.lampp.nmaxconnect.core.settings.DashReport
import com.lampp.nmaxconnect.core.settings.DashSpot
import com.lampp.nmaxconnect.core.settings.DashZoomButtons
import com.lampp.nmaxconnect.core.settings.forDash
import com.lampp.nmaxconnect.core.wazenmax.WazeArrows
import com.lampp.nmaxconnect.core.wazenmax.WazeNmaxClient
import com.lampp.nmaxconnect.core.wazenmax.WazeSnapshot
import com.lampp.nmaxconnect.core.wazenmax.toCards
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.ui.map.RouteBubblePoints
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Production map stream: while the bike link is up, renders the map at the dash size with a track-up camera
 * on GPS and the active route line; while the dash asks for video (55 NAVI_IMAGE) it sends ACK-paced JPEG frames.
 * The renderer stays warm across dash screen switches (56 → 55), so coming back to the map shows it at once.
 * Runs inside [com.lampp.nmaxconnect.core.bike.BikeLinkService]'s main-thread scope.
 */
@Singleton
class DashStreamer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bikeLink: BikeLinkRepository,
    private val navigator: Navigator,
    private val location: LocationSource,
    private val ccu: CcuLinkRepository,
    private val settings: AppSettingsRepository,
    private val wazeNmax: WazeNmaxClient,
    private val gmapsMod: GmapsModClient,
    private val dashApps: DashApps,
    private val osmCast: OsmDashCast,
    @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
) {
    private val paused = MutableStateFlow(false)

    /** Bearing the dash map is turned to (track-up), degrees; the dash POI menu arrows use it too. */
    @Volatile var heading = 0.0
        private set

    /** Dash zoom buttons (51/52): steps added to the speed auto-zoom; kept across streams. */
    private val zoomOffset = MutableStateFlow(0.0)

    /** The debug screen streams its own sources meanwhile. */
    fun pause(on: Boolean) {
        paused.value = on
    }

    /** [located] false: no GPS for this run (started in the background), so the dash asks the rider to open the app. */
    suspend fun run(located: Boolean = true) {
        combine(bikeLink.state, paused, dashApps.target) { link, p, target ->
            // otherNavigating is only for BikeLinkService's notice: it must not restart the dash session
            (link as? BikeLinkState.Ready)?.takeIf { !p }?.display to target.copy(otherNavigating = false)
        }
            .distinctUntilChanged()
            .collectLatest { (display, target) ->
                if (display == null) return@collectLatest
                // Auto with neither app navigating: our own OpenStreetMap; the navigating one gets the dash straight away
                val source = if (target.auto && !target.navigating) DashMapSource.OSM else target.source
                if (target.auto && source != DashMapSource.OSM) {
                    val waze = source == DashMapSource.WAZE
                    val run: suspend (DashSpot) -> Unit =
                        if (waze) { puck -> runWaze(display, puck) } else { puck -> runGmaps(display, puck) }
                    settings.settings.map { it.layout(waze).forDash().puck }.distinctUntilChanged().collectLatest { run(it) }
                    return@collectLatest
                }
                // No Waze NMAX installed: the OSM map stays
                if (source == DashMapSource.WAZE && wazeNmax.host() != null) {
                    // Waze keeps its map on the phone until it navigates (attaching takes the map off the phone screen)
                    val waiting by lazy { dashWazeWaitingCard(context, display) }
                    wazeNmax.navigating().collectLatest { navigating ->
                        if (!navigating) return@collectLatest showOpenAppCard(waiting)
                        // Waze's surface size follows the rider's arrow spot, so a moved arrow starts a new session
                        settings.settings.map { it.wazeLayout.forDash().puck }.distinctUntilChanged()
                            .collectLatest { runWaze(display, it) }
                    }
                    return@collectLatest
                }
                // Not installed yet (the Maps-side patch ships separately): the OSM map stays.
                if (source == DashMapSource.GMAPS && gmapsMod.host() != null) {
                    // Maps' surface size follows the rider's arrow spot too
                    settings.settings.map { it.dashLayout.forDash().puck }.distinctUntilChanged()
                        .collectLatest { runGmaps(display, it) }
                    return@collectLatest
                }
                // Only our own map needs our location; Waze and Maps use theirs
                if (!located || !location.hasPermission()) return@collectLatest showOpenAppCard(dashOpenAppCard(context, display))
                runOsm(display)
            }
    }

    private suspend fun runOsm(display: DisplayModel) {
        // No position yet and no trip: the map would sit on the world view, so the card waits for the first fix.
        val start = location.current() ?: coroutineScope {
            val card = launch { showOpenAppCard(dashOpenAppCard(context, display, R.string.dash_waiting_gps)) }
            firstFixOrTrip().also { card.cancel() }
        }
        val overlay = DashOverlay(night = start?.let { isNight(it.lat, it.lng, System.currentTimeMillis()) } ?: false)
        val renderer = DashMapRenderer(context, display, overlay.night)
        try {
            coroutineScope {
                val prefs = settings.settings.stateIn(this)
                val streaming = bikeLink.state.map { (it as? BikeLinkState.Ready)?.streaming == true }.stateIn(this)
                launch { followGps(renderer, start, overlay, streaming) }
                launch { drawRoute(renderer) }
                launch { drawStats(renderer, prefs) }
                launch { followZoomButtons(overlay) }
                launch { followRoad(renderer, streaming) }
                // a trip's end gives the next one the dash again
                launch { navigator.state.filter { it !is NavState.Active }.collect { osmCast.set(false) } }
                // the rider took the map back to the phone (the Navigate tab's cast button): a card instead of a stale frame
                val onPhoneCard by lazy { dashOsmOnPhoneCard(context, display) }
                combine(streaming, osmCast.onPhone, ::Pair).collectLatest { (on, phone) ->
                    if (phone) showOpenAppCard(onPhoneCard) else if (on) pump(renderer, prefs) { it.dashLayout }
                }
            }
        } finally {
            renderer.close()
        }
    }

    /**
     * Waze NMAX draws the map into the renderer's surface; only the cards (turn, trip, speed from Waze's snapshot, stats
     * from the bike) go over it. No GPS, route or road work here. If Waze ends the session (access revoked) the last
     * frame stays up.
     */
    private suspend fun runWaze(display: DisplayModel, puck: DashSpot) {
        val dpi = context.resources.displayMetrics.densityDpi
        val renderer = WazeDashRenderer(display, dpi / DASH_DENSITY_DPI.toFloat(), puck)
        val onDash = MutableStateFlow(true)
        val onPhoneCard by lazy { dashWazeOnPhoneCard(context, display) }
        val waze = WazeArrows(context, WazeNmaxClient.DASH_HOST) // Waze's own pictures: turns, report icons
        val tachLabels = DashTachometer.Labels.of(context)
        try {
            coroutineScope {
                val prefs = settings.settings.stateIn(this)
                val streaming = bikeLink.state.map { (it as? BikeLinkState.Ready)?.streaming == true }.stateIn(this)
                launch { followWazeButtons(prefs) }
                launch {
                    combine(prefs, ccu.status, ccu.vehicle) { p, status, vehicle ->
                        p to vehicle?.takeIf { (status as? CcuStatus.Linked)?.state is CcuLinkState.Ready }
                    }.collect { (p, live) ->
                        // shortcut: light-map palette, Waze's day/night is unknown; upgrade if the snapshot grows a night flag
                        val palette = DashPalette.of(context, p.wazeLayout.look.cardStyle, false, DashCardDesign.WAZE)
                        val reports = p.wazeLayout.look.reportIcons(waze::drawable)
                        renderer.updateCards {
                            it.copy(
                                layout = p.wazeLayout,
                                stats = live,
                                palette = palette,
                                reportIcons = reports,
                                tachLabels = tachLabels,
                            )
                        }
                    }
                }
                launch {
                    val then = context.getString(R.string.dash_then)
                    val snapshots = wazeNmax.session(renderer.surface, renderer.surfaceWidth, renderer.surfaceHeight, dpi)
                    followWazeBar(
                        snapshots.onEach { s ->
                            onDash.value = s.onDash
                            val drawn = s.copy(turnArrow = waze.of(s.turn), thenArrow = waze.of(s.thenTurn))
                            renderer.updateCards { drawn.toCards(it, then, ::minutesText) }
                        },
                        streaming,
                        prefs,
                        { it.wazeLayout },
                    )
                    Log.w(TAG, "Waze NMAX session ended")
                }
                // the rider took the map back to the phone (Waze's Dash/Phone button): a card instead of a stale frame
                combine(streaming, onDash, ::Pair).collectLatest { (on, dash) ->
                    if (!dash) showOpenAppCard(onPhoneCard) else if (on) pump(renderer, prefs) { it.wazeLayout }
                }
            }
        } finally {
            renderer.close()
        }
    }

    /**
     * Our patched Google Maps draws the map into the renderer's surface; the dash cards go over it, filled from Maps'
     * own nav state through the patch (turn, trip, road; its notification on an older patch) and GPS (speed).
     * No route or road work here. Maps gives the dash its map only while it navigates; until then, or while the rider
     * has it back on the phone (Maps' Show map button), the dash shows a card saying so.
     */
    private suspend fun runGmaps(display: DisplayModel, puck: DashSpot) {
        val dpi = context.resources.displayMetrics.densityDpi
        val renderer = GmapsDashRenderer(display, dpi / DASH_DENSITY_DPI.toFloat(), puck)
        val waiting by lazy { dashGmapsCard(context, display, R.string.dash_gmaps_waiting) }
        val onPhone by lazy { dashGmapsCard(context, display, R.string.dash_gmaps_on_phone) }
        val navigating = MutableStateFlow(false)
        val tachLabels = DashTachometer.Labels.of(context)
        try {
            coroutineScope {
                val prefs = settings.settings.stateIn(this)
                val streaming = bikeLink.state.map { (it as? BikeLinkState.Ready)?.streaming == true }.stateIn(this)
                launch {
                    combine(prefs, ccu.status, ccu.vehicle) { p, status, vehicle ->
                        p to vehicle?.takeIf { (status as? CcuStatus.Linked)?.state is CcuLinkState.Ready }
                    }.collect { (p, live) ->
                        // shortcut: light palette; Maps' own day/night isn't surfaced yet. Upgrade when the patch reports it.
                        val palette = DashPalette.of(context, p.dashLayout.look.cardStyle, false)
                        renderer.updateCards { it.copy(layout = p.dashLayout, stats = live, palette = palette, tachLabels = tachLabels) }
                    }
                }
                launch {
                    val then = context.getString(R.string.dash_then)
                    val speeds = location.updates().map<Fix, Int?> { f -> f.speedMps?.let { (it * MPS_TO_KMH).roundToInt() } }
                        .catch { Log.w(TAG, "no location for the dash speed", it) } // no permission: no speed, Maps still draws
                        .onStart { emit(null) }
                    // Maps' own nav state (patch API 2), else its nav notification, as a Waze snapshot: same cards,
                    // same dash bottom bar (ETA, road); the turn card draws Maps' own arrow from its notification.
                    // Maps' own GPS speed (nmax-patches 1.8.0) first: ours is blind when the bike started the link
                    // service with the app closed.
                    val snapshots = combine(gmapsMod.nav, DashNotificationListener.gmapsNav, speeds) { api, note, kmh ->
                        val fromApi = api?.let { it.copy(speedKmh = it.speedKmh ?: kmh) }
                        (fromApi ?: note?.toSnapshot(LocalTime.now(), kmh) ?: WazeSnapshot(speedKmh = kmh))
                            .copy(turnArrow = note?.arrow)
                    }
                    followWazeBar(
                        snapshots.onEach { s ->
                            navigating.value = s.navigating
                            renderer.updateCards { s.toCards(it, then, ::minutesText) }
                        },
                        streaming,
                        prefs,
                        { it.dashLayout },
                    )
                }
                launch { followGmapsButtons() }
                val attached = gmapsMod.session(renderer.surface, renderer.surfaceWidth, renderer.surfaceHeight, dpi)
                combine(streaming, attached, navigating, ::Triple).collectLatest { (on, onDash, nav) ->
                    when {
                        onDash -> if (on) pump(renderer, prefs) { it.dashLayout }
                        nav -> showOpenAppCard(onPhone)
                        else -> showOpenAppCard(waiting)
                    }
                }
            }
        } finally {
            renderer.close()
        }
    }

    /** Google Maps dash: each + / − press zooms Maps' map one step; every press gets a scale label back. */
    private suspend fun followGmapsButtons() {
        bikeLink.events.collect { e ->
            if (e != TftEvent.ZoomIn && e != TftEvent.ZoomOut) return@collect
            resendLabel(" ")
            withContext(defaultDispatcher) { gmapsMod.zoom(e == TftEvent.ZoomIn) }
        }
    }

    /**
     * Waze dash: a press of the dash's + or − zooms Waze's map; a double press drops the layout's report for that
     * button instead, so a button with a report zooms only once no second press came. Every press gets a scale label
     * back (the dash ignores its buttons until one arrives).
     */
    private suspend fun followWazeButtons(prefs: StateFlow<AppSettings>) = coroutineScope {
        var waiting: Job? = null
        var waitingFor: TftEvent? = null
        bikeLink.events.collect { e ->
            if (e != TftEvent.ZoomIn && e != TftEvent.ZoomOut) return@collect
            resendLabel(" ")
            val look = prefs.value.wazeLayout.look
            val report = if (e == TftEvent.ZoomIn) look.zoomInReport else look.zoomOutReport
            val zoom = suspend { withContext(defaultDispatcher) { wazeNmax.zoom(e == TftEvent.ZoomIn) } }
            when {
                waiting?.isActive == true && waitingFor == e -> {
                    waiting?.cancel()
                    waiting = null
                    val sent = withContext(defaultDispatcher) { wazeNmax.report(report.type) }
                    Log.i(TAG, "Waze report $report ${if (sent) "sent" else "refused"}")
                }
                report == DashReport.NONE -> zoom()
                else -> {
                    waitingFor = e
                    waiting = launch {
                        delay(DOUBLE_PRESS_MS)
                        zoom()
                    }
                }
            }
        }
    }

    /**
     * Waze's arrival time and current road into the dash's own bottom bar (ETA, road name 3), with the dash's nav mode
     * on under the same rule as [com.lampp.nmaxconnect.core.navigation.NavigationRepository] (it shows the ETA only
     * then). Each is sent only when it changes; a new TFT session or map stream resends all ([DashBottomBar]). Nav
     * mode goes off when Waze stops.
     */
    private suspend fun followWazeBar(
        snapshots: Flow<WazeSnapshot>,
        streaming: Flow<Boolean>,
        prefs: StateFlow<AppSettings>,
        layout: (AppSettings) -> DashLayout,
    ) {
        var session: TftSession? = null
        var wasStreaming = false
        val bar = DashBottomBar()
        // null marks the end of the snapshots, so the never-ending streaming flow doesn't keep this running
        val untilEnd = snapshots.map<WazeSnapshot, WazeSnapshot?> { it }.onCompletion { if (it == null) emit(null) }
        try {
            combine(untilEnd, streaming, ::Pair).takeWhile { it.first != null }.collect { (snapshot, on) ->
                val s = snapshot ?: return@collect
                val restarted = on && !wasStreaming
                wasStreaming = on
                val now = bikeLink.session.value?.takeIf { it.state.value is TftLinkState.Ready } ?: return@collect
                if (now !== session || restarted) {
                    session = now
                    bar.forget()
                }
                val mode = s.navigating && layout(prefs.value).forDash().look.zoomButtons != DashZoomButtons.LEFT
                val arrival = s.etaMinutes?.takeIf { s.navigating }?.let {
                    Instant.now().plusSeconds(it * 60L).atZone(ZoneId.systemDefault()).let { t -> t.hour * 60 + t.minute }
                }
                val packets = bar.update(mode, arrival, s.currentStreet.ifBlank { null })
                if (packets.isEmpty()) return@collect
                try {
                    now.send(*packets.toTypedArray())
                } catch (e: IOException) {
                    bar.forget() // unsure what arrived: resend all next time
                    Log.w(TAG, "Waze bottom bar send failed", e)
                }
            }
        } finally {
            if (bar.navModeOn) {
                withContext(NonCancellable) {
                    try {
                        session?.send(TftMessages.navigationStatus(false))
                    } catch (e: IOException) {
                        Log.w(TAG, "nav mode off send failed", e)
                    }
                }
            }
        }
    }

    /** The first GPS fix, or null once a trip starts (its route gives the map something to show). Never without permission. */
    private suspend fun firstFixOrTrip(): GeoPoint? = merge(
        location.updates().map { it.point }.catch { Log.w(TAG, "no location for the dash", it); awaitCancellation() },
        navigator.state.filter { it is NavState.Active }.map { null },
    ).first()

    /** Day/night (31) and scale label (14) last sent in this stream; a new stream resends both. */
    private class DashOverlay(var night: Boolean, var sentNight: Boolean? = null, var label: String? = null)

    /**
     * The dash waits for a scale label (14) after every 51/52 and ignores its zoom buttons until one arrives, so every
     * press gets one: at the zoom limit the last label again, otherwise [syncOverlay] sends the new one even if its text
     * didn't change.
     */
    private suspend fun followZoomButtons(overlay: DashOverlay) {
        bikeLink.events.collect { e ->
            val step = when (e) {
                TftEvent.ZoomIn -> 1.0
                TftEvent.ZoomOut -> -1.0
                else -> return@collect
            }
            val next = (zoomOffset.value + step).coerceIn(MIN_ZOOM_OFFSET, MAX_ZOOM_OFFSET)
            if (next == zoomOffset.value) {
                overlay.label?.let { resendLabel(it) }
            } else {
                overlay.label = null
                zoomOffset.value = next
            }
        }
    }

    private suspend fun resendLabel(label: String) {
        try {
            bikeLink.session.value?.send(TftMessages.mapScaleLabel(label))
        } catch (e: IOException) {
            Log.w(TAG, "scale label send failed", e)
        }
    }

    /**
     * Camera on each fix, guidance update, zoom press or stream start; before the first fix it sits on [start]. While
     * guiding on the line it rides the snapped point and the road's direction, so the puck stays on the road and
     * doesn't swing with GPS noise, and it zooms in as a turn nears. While the dash shows another screen the camera
     * still follows (so the map around the rider is already drawn) but jumps instead of easing: an ease renders every
     * frame for a second, a jump renders once.
     */
    private suspend fun followGps(
        renderer: DashMapRenderer,
        start: GeoPoint?,
        overlay: DashOverlay,
        streaming: Flow<Boolean>,
    ) {
        val fixes = location.updates().map<Fix, Fix?> { it }.onStart { emit(null) }
        val onLine = navigator.state.map { s ->
            (s as? NavState.Active)?.takeIf { !it.rerouting }?.progress?.takeIf { !it.offRoute && it.offsetMeters <= SNAP_MAX_M }
        }.distinctUntilChanged()
        var hadFix = false
        try {
            combine(fixes, onLine, zoomOffset, streaming, ::CameraInput).collect { c ->
                val fix = c.fix
                val p = c.onLine
                val on = c.streaming
                // GPS bearing is noise when stopped; keep the last one
                (p?.roadBearing ?: fix?.bearing?.toDouble())?.let { heading = it }
                val at = p?.snapped ?: fix?.point ?: start
                val zoom = cameraZoom(fix, p) + c.zoomOffset
                val ease = if (hadFix && on) CAMERA_EASE_MS else 0 // the first fix jumps off a possibly stale last-known spot
                if (at != null) renderer.moveCamera(DashCamera(at.lat, at.lng, heading, zoom, TILT), durationMs = ease)
                hadFix = hadFix || fix != null
                val kmh = fix?.speedMps?.let { (it * MPS_TO_KMH).roundToInt() }
                renderer.updateCards { it.copy(speedKmh = kmh) }
                if (!on) {
                    overlay.sentNight = null // a new stream needs msg 31 + 14 again
                    overlay.label = null
                }
                syncOverlay(renderer, overlay, at, zoom, on)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "no location permission; map stays at the last known position", e)
        }
    }

    private fun cameraZoom(fix: Fix?, onLine: NavProgress?): Double {
        val turn = onLine?.takeIf { it.next?.sign != Maneuver.SIGN_CONTINUE }?.let { zoomForTurn(it.distanceToNextMeters) }
        return maxOf(zoomForSpeed(fix?.speedMps ?: 0f), turn ?: 0.0)
    }

    private data class CameraInput(val fix: Fix?, val onLine: NavProgress?, val zoomOffset: Double, val streaming: Boolean)

    /** Switches the map style at sunset/sunrise and keeps the dash's theme and scale text in step. */
    private suspend fun syncOverlay(
        renderer: DashMapRenderer,
        overlay: DashOverlay,
        at: GeoPoint?,
        zoom: Double,
        streaming: Boolean,
    ) {
        if (at != null) {
            val night = isNight(at.lat, at.lng, System.currentTimeMillis())
            if (night != overlay.night) {
                overlay.night = night
                renderer.setDark(night)
            }
        }
        if (!streaming) return
        val label = scaleLabel(zoom, at?.lat ?: VIETNAM_MID_LAT)
        val packets = buildList {
            if (overlay.sentNight != overlay.night) add(TftMessages.dayNight(if (overlay.night) DayNight.NIGHT else DayNight.DAY))
            if (label != overlay.label) add(TftMessages.mapScaleLabel(label))
        }
        val session = bikeLink.session.value
        if (session == null || packets.isEmpty()) return
        try {
            session.send(*packets.toTypedArray())
            overlay.sentNight = overlay.night
            overlay.label = label
        } catch (e: IOException) {
            Log.w(TAG, "overlay send failed", e)
        }
    }

    /**
     * While guiding, the road under the rider from the map tiles ([roadUnderRider]): its name is the dash's current
     * road (3), falling back to the route's own label, sent only when it changes or a map stream starts (the dash then
     * shows its "Road" placeholder). The dash's own sign (17) stays 0: no maintained source gives the limit of the road.
     */
    private suspend fun followRoad(renderer: DashMapRenderer, streaming: Flow<Boolean>) {
        var session: TftSession? = null
        var road: String? = null
        var wasStreaming = false
        var lookedUpAt: GeoPoint? = null
        var lookedUp: String? = null
        combine(navigator.state, streaming, ::Pair).collect { (state, on) ->
            if (on && !wasStreaming) road = null
            wasStreaming = on
            val now = bikeLink.session.value?.takeIf { it.state.value is TftLinkState.Ready } ?: return@collect
            val active = state as? NavState.Active ?: return@collect
            val at = active.progress?.snapped ?: return@collect
            // the tile query walks every loaded tile; a few metres on, the road is the same one
            if (lookedUpAt?.let { haversine(it, at) < ROAD_LOOKUP_M } != true) {
                lookedUp = roadHere(renderer, active)
                lookedUpAt = at
            }
            val roadName = lookedUp ?: return@collect
            if (now === session && roadName == road) return@collect
            try {
                now.send(TftMessages.currentRoadName(roadName))
                if (roadName != road) Log.i(TAG, "road \"$roadName\"")
                session = now
                road = roadName
            } catch (e: IOException) {
                Log.w(TAG, "road name send failed", e)
            }
        }
    }

    /** Road name where the rider is; null before the first fix. */
    private fun roadHere(renderer: DashMapRenderer, active: NavState.Active): String? {
        val p = active.progress ?: return null
        val along = active.route.geometryLength - p.remainingMeters
        return roadUnderRider(renderer.roadsAt(p.snapped), active.route.bearingAt(along))?.name ?: p.current.street
    }

    /** Route line (passed part grey while guiding, all grey while rerouting, jams ahead in traffic colors) and the next turn if wanted. */
    private suspend fun drawRoute(renderer: DashMapRenderer) {
        navigator.state.collect { state ->
            val active = state as? NavState.Active
            val route = active?.route
            val progress = active?.progress
            // all grey while rerouting, so the rider sees the app noticed the wrong turn
            val rerouting = active?.rerouting == true
            val passed = if (rerouting) 1.0 else progress?.let { route?.passedFraction(it) } ?: 0.0
            renderer.setRoute(route?.geometry, passed, if (rerouting) emptyList() else route?.let(::jams).orEmpty())
            renderer.setAlternates(if (rerouting) emptyList() else alternates(route, active?.alternatives.orEmpty()))
            val bar = progress?.let { route?.trafficBar(it.remainingMeters, active?.riddenBefore ?: 0.0) }
            val turn = progress?.let { guidance(renderer, it, route) }
            renderer.updateCards { c -> c.copy(turn = turn, trip = progress?.let(::trip), traffic = bar) }
        }
    }

    /**
     * The rider's card layout (which cards, where, how big) and the bike stats, guiding or not; blank stats ("--")
     * unless the CCU link is up, so nothing stale shows.
     */
    private suspend fun drawStats(renderer: DashMapRenderer, prefs: StateFlow<AppSettings>) {
        combine(prefs, ccu.status, ccu.vehicle) { p, status, vehicle ->
            val live = vehicle?.takeIf { (status as? CcuStatus.Linked)?.state is CcuLinkState.Ready }
            p to live
        }.collect { (p, live) ->
            val dash = p.dashLayout.forDash()
            // without buttons there are no presses to undo a zoom step the rider added before
            if (dash.look.zoomButtons == DashZoomButtons.OFF) zoomOffset.value = 0.0
            renderer.setLook(p.dashLayout.look)
            renderer.setPuck(dash.puck)
            renderer.updateCards { it.copy(layout = p.dashLayout, stats = live) }
        }
    }

    /** The route's jams as fractions of its line, as the renderer's gradient takes them. */
    private fun jams(route: Route): List<DashJam> {
        val length = route.geometryLength.takeIf { it > 0 } ?: return emptyList()
        val at = { i: Int -> route.cumulative[i.coerceIn(0, route.geometry.lastIndex)] / length }
        return route.traffic.filter { it.level != Congestion.LOW }.map { DashJam(at(it.first), at(it.last), it.level) }
    }

    private fun Route.passedFraction(p: NavProgress): Double =
        if (geometryLength > 0) ((geometryLength - p.remainingMeters) / geometryLength).coerceIn(0.0, 1.0) else 0.0

    /** The next turn, and the one after it when it comes within [THEN_MAX_M] (Google's "Then"), not a plain "continue". */
    private fun guidance(renderer: DashMapRenderer, p: NavProgress, route: Route?): DashGuidance {
        val target = p.next ?: p.current
        val icon = if (p.arrived) TurnIcons.ARRIVE else TurnIcons.forManeuver(target)
        val i = route?.maneuvers?.indexOf(target) ?: -1
        val after = if (p.fromMap) p.then else route?.maneuvers?.getOrNull(i + 1)?.takeIf {
            i >= 0 && !p.arrived && p.next != null && it.sign != Maneuver.SIGN_CONTINUE && it.atMeters - target.atMeters <= THEN_MAX_M
        }
        return DashGuidance(
            icon,
            dashDistanceText(p.distanceToNextMeters),
            target.street.ifBlank { route?.let { streetAfter(renderer, it, target) }.orEmpty() },
            thenIcon = after?.let(TurnIcons::forManeuver),
            thenLabel = context.getString(R.string.dash_then),
        )
    }

    /** Google's steps name no street: read the one the route enters, just past the turn, from the map tiles. */
    private fun streetAfter(renderer: DashMapRenderer, route: Route, turn: Maneuver): String? {
        if (streetsAfter.first !== route) streetsAfter = route to HashMap()
        val known = streetsAfter.second
        known[turn]?.let { return it }
        val along = turn.atMeters + STREET_PROBE_M
        val i = route.cumulative.indexOfFirst { it >= along }
        val name = if (i < 0) null else roadUnderRider(renderer.roadsAt(route.geometry[i]), route.bearingAt(along))?.name
        if (name != null) known[turn] = name
        return name
    }

    /** Names read past each turn of the current route; a miss (tiles not drawn yet) is asked again next fix. */
    private var streetsAfter: Pair<Route?, HashMap<Maneuver, String>> = null to HashMap()

    /** Where each alternate's label goes (on its own stretch, away from the route), per set of routes. */
    private var altSpots: Pair<List<Route>, List<GeoPoint?>> = emptyList<Route>() to emptyList()

    /** The trip's other routes with their time against [route] ("+3 min"), placed where each runs apart from it. */
    private fun alternates(route: Route?, alts: List<NavState.Alternative>): List<DashAlternate> {
        if (route == null || alts.isEmpty()) return emptyList()
        val routes = listOf(route) + alts.map { it.route }
        if (routes != altSpots.first) {
            val spots = RouteBubblePoints.of(routes.map { r -> r.geometry.map { LatLng(it.lat, it.lng) } }).drop(1)
            altSpots = routes to spots.map { p -> p?.let { GeoPoint(it.lat, it.lng) } }
        }
        return alts.mapIndexed { i, a -> DashAlternate(a.route.geometry, altLabel(a.deltaSeconds), altSpots.second.getOrNull(i)) }
    }

    private fun altLabel(deltaSeconds: Double): String {
        val minutes = (abs(deltaSeconds) / SECONDS_PER_MINUTE).roundToInt()
        return when {
            minutes == 0 -> context.getString(R.string.nav_alt_same_time)
            deltaSeconds > 0 -> "+" + context.getString(R.string.dash_trip_min, minutes)
            else -> "−" + context.getString(R.string.dash_trip_min, minutes)
        }
    }

    /** Time left ("9 min", "1 h 5 min"), distance left and the arrival clock. */
    private fun trip(p: NavProgress): DashTrip {
        val time = minutesText(ceil(p.remainingTimeMs / MS_PER_MINUTE).toInt())
        val arrival = Instant.ofEpochMilli(System.currentTimeMillis() + p.remainingTimeMs).atZone(ZoneId.systemDefault())
        return DashTrip(time, dashDistanceText(p.remainingMeters), CLOCK.format(arrival))
    }

    private fun minutesText(minutes: Int): String = if (minutes < MINUTES_PER_HOUR) {
        context.getString(R.string.dash_trip_min, minutes)
    } else {
        context.getString(R.string.dash_trip_h_min, minutes / MINUTES_PER_HOUR, minutes % MINUTES_PER_HOUR)
    }

    /** Junction view (1): no +/- on the dash and no zoom presses, nothing here to zoom. Resent once a second. */
    private suspend fun showOpenAppCard(jpeg: ByteArray) {
        while (true) {
            val sent = try {
                bikeLink.session.value?.sendFrame(jpeg, ImageType.JUNCTION_VIEW) == true
            } catch (e: IOException) {
                Log.w(TAG, "open-app card not ACKed", e)
                false
            }
            delay(if (sent) RESEND_MS else IDLE_MS)
        }
    }

    /**
     * [IN_FLIGHT] frames in flight (ACK-paced), the next frame encoded while this one goes out, 16 sent after each
     * (bike test 2026-12-05); an unchanged map is resent only once a second.
     */
    private suspend fun pump(
        renderer: DashFrameSource,
        prefs: StateFlow<AppSettings>,
        layout: (AppSettings) -> DashLayout,
    ) = coroutineScope {
        var last: ByteArray? = null
        var lastSentAt = 0L
        // frames.value read first: a frame composed during the encode wakes the wait below
        val capture = { async(defaultDispatcher) { renderer.frames.value to renderer.captureJpeg() } }
        var next: Deferred<Pair<Long, ByteArray?>>? = null
        while (true) {
            val (seen, jpeg) = (next ?: capture()).await()
            next = null
            val session = bikeLink.session.value
            val now = System.currentTimeMillis()
            if (jpeg == null || session == null || (jpeg === last && now - lastSentAt < RESEND_MS)) {
                val resendIn = if (jpeg === last) RESEND_MS - (now - lastSentAt) else RESEND_MS
                withTimeoutOrNull(resendIn) { renderer.frames.first { it != seen } }
                continue
            }
            // Full map (3) always: the dash draws its +/- on the left and sends the handlebar zoom (51/52). Junction
            // view (1) hides the +/- but sends no zoom at all; 0 is the dash's own navigation layout; 4 shows a spinner
            // (bike tests 2026-11-08).
            next = capture()
            val sentAt = System.nanoTime()
            val accepted = try {
                session.sendFrame(jpeg, layout(prefs.value).forDash().look.zoomButtons.imageType, IN_FLIGHT).also { ok ->
                    // 16: the round trip in 100 ms steps, as Garmin sends it; rounded up so it's never 0
                    val roundTripMs = (System.nanoTime() - sentAt) / 1_000_000
                    if (ok) session.send(TftMessages.throughputTimeout(((roundTripMs + 99) / 100).toInt()))
                }
            } catch (e: IOException) {
                Log.w(TAG, "frame not ACKed", e) // the link loop reconnects if the socket is really dead
                false
            }
            if (accepted) {
                last = jpeg
                lastSentAt = now
            } else {
                delay(IDLE_MS)
            }
        }
    }

    companion object {
        private const val TAG = "DashStreamer"
        private const val DASH_DENSITY_DPI = 160 // as the OSM renderer's mdpi
        private const val TILT = 45.0
        private const val CAMERA_EASE_MS = 1_000
        private const val RESEND_MS = 1_000L
        private const val IN_FLIGHT = 2 // the second frame goes out while the dash decodes the first
        private const val IDLE_MS = 200L
        private const val VIETNAM_MID_LAT = 16.0 // scale before the first fix

        /** Two presses of the same button this close make a double press (handlebar button, then the BT hop). */
        private const val DOUBLE_PRESS_MS = 600L
        private const val MIN_ZOOM_OFFSET = -4.0
        private const val MAX_ZOOM_OFFSET = 2.0
        private const val SNAP_MAX_M = 20.0
        private const val ROAD_LOOKUP_M = 15.0
        private const val MPS_TO_KMH = 3.6f
        private const val STREET_PROBE_M = 30.0 // past the junction, so the crossing road doesn't win
        private const val THEN_MAX_M = 500.0 // the app's banner shows "Then" within the same distance
        private const val MS_PER_MINUTE = 60_000.0
        private const val SECONDS_PER_MINUTE = 60.0
        private const val MINUTES_PER_HOUR = 60
        private val CLOCK = DateTimeFormatter.ofPattern("HH:mm") // farther off the line, the raw fix is the truer position

        /**
         * Auto zoom (docs/bike-protocol.md §5): 17 slow, 15.5 at 30, 15 from 50 km/h. Never below 15: vector tiles
         * stop at z15, so 15–17 all draw the same tiles, but under 15 the map swaps to z14 and redraws its roads and
         * labels; riding around 50 km/h flipped it back and forth, which the rider saw as the dash blinking.
         */
        fun zoomForSpeed(mps: Float): Double {
            val kmh = mps * 3.6
            val stops = listOf(10.0 to 17.0, 30.0 to 15.5, 50.0 to 15.0)
            if (kmh <= stops.first().first) return stops.first().second
            if (kmh >= stops.last().first) return stops.last().second
            val (lo, hi) = stops.zipWithNext().first { (_, b) -> kmh <= b.first }
            return lo.second + (hi.second - lo.second) * (kmh - lo.first) / (hi.first - lo.first)
        }

        /** Zoom while a turn nears: 15 from 300 m out up to 16.5 at 100 m, so the junction fills the dash. */
        fun zoomForTurn(distanceMeters: Double): Double {
            val t = ((TURN_ZOOM_FAR_M - distanceMeters) / (TURN_ZOOM_FAR_M - TURN_ZOOM_NEAR_M)).coerceIn(0.0, 1.0)
            return 15.0 + 1.5 * t
        }

        private const val TURN_ZOOM_FAR_M = 300.0
        private const val TURN_ZOOM_NEAR_M = 100.0
    }
}

/** "120 m" below a kilometre, then "3.5 km". */
internal fun dashDistanceText(meters: Double): String {
    val (value, unit) = dashDistance(meters)
    return if (unit == "m") "${value.toInt()} m" else "$value km"
}

/** Waze's icons for [DashLook]'s double-press reports; null when neither button drops one. */
internal fun DashLook.reportIcons(icon: (String) -> Bitmap?): DashReportIcons? =
    if (zoomInReport == DashReport.NONE && zoomOutReport == DashReport.NONE) {
        null
    } else {
        DashReportIcons(zoomInReport.icon?.let(icon), zoomOutReport.icon?.let(icon))
    }

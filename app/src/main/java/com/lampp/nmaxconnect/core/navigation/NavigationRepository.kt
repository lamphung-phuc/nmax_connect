package com.lampp.nmaxconnect.core.navigation

import android.util.Log
import com.lampp.nmaxconnect.core.bike.BikeLinkRepository
import com.lampp.nmaxconnect.core.bike.tft.TftLinkState
import com.lampp.nmaxconnect.core.bike.tft.TftSession
import com.lampp.nmaxconnect.core.di.ApplicationScope
import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.location.LocationSource
import com.lampp.nmaxconnect.core.map.OfflineMaps
import com.lampp.nmaxconnect.core.places.SavedPlace
import com.lampp.nmaxconnect.core.settings.AppSettingsRepository
import com.lampp.nmaxconnect.core.settings.DashZoomButtons
import com.lampp.nmaxconnect.core.settings.forDash
import com.lampp.nmaxconnect.feature.map.core.model.Route as MapRoute
import com.lampp.nmaxconnect.feature.map.core.nav.NavSession
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

sealed interface NavState {
    data object Idle : NavState

    /**
     * [alternatives]: Map's other routes for the trip, drawn beside it; riding onto one switches to it.
     * [riddenBefore]: metres ridden on earlier routes of this trip, so a reroute keeps the trip bar's progress.
     */
    data class Active(
        val destination: SavedPlace,
        val route: Route,
        val progress: NavProgress?,
        val rerouting: Boolean,
        val alternatives: List<Alternative> = emptyList(),
        val riddenBefore: Double = 0.0,
    ) : NavState

    /** A route beside the trip's; [deltaSeconds] = its time left minus the trip's (negative = faster). */
    data class Alternative(val route: Route, val deltaSeconds: Double)

    data class Arrived(val destination: SavedPlace) : NavState
}

/** What screens need from navigation; lets ViewModel tests use a fake. */
interface Navigator {
    val state: StateFlow<NavState>

    /** Guides the dash along [route], a trip planned elsewhere (Map); replaces any running trip. */
    fun follow(destination: SavedPlace, route: Route)
    fun stop()
}

/**
 * The dash's side of Map's trip ([MapBikeBridge] hands each route over): snaps GPS on it with [NavigationEngine], shows
 * Map's guidance ([mapGuidance]) and pushes it to the dash whenever a TFT session is authenticated. Map reroutes;
 * Map's NavigationService keeps the process and GPS alive with the screen off.
 */
@Singleton
class NavigationRepository @Inject constructor(
    private val location: LocationSource,
    private val bikeLink: BikeLinkRepository,
    private val offlineMaps: OfflineMaps,
    private val mapNav: NavSession,
    settings: AppSettingsRepository,
    @ApplicationScope private val scope: CoroutineScope,
) : Navigator {
    private val _state = MutableStateFlow<NavState>(NavState.Idle)
    override val state: StateFlow<NavState> = _state.asStateFlow()

    private var job: Job? = null
    private val dash = DashNavMapper()
    private var dashSession: TftSession? = null

    /** Taken up by the running trip at its next fix. */
    @Volatile private var adopted: Pair<SavedPlace, Route>? = null

    /** Map's alternates as the dash's routes, converted once per set. */
    private var bikeAlternates: Pair<List<MapRoute>, List<Route>> = emptyList<MapRoute>() to emptyList()

    /** Zoom buttons Off (image type 1): the dash can be in its own navigation mode, so its bottom bar shows our ETA. */
    @Volatile private var dashNavMode = false

    init {
        scope.launch { settings.settings.collect { dashNavMode = it.dashLayout.forDash().look.zoomButtons != DashZoomButtons.LEFT } }
    }

    override fun follow(destination: SavedPlace, route: Route) {
        offlineMaps.prefetch(route.geometry)
        if (_state.value is NavState.Active && job?.isActive == true) {
            adopted = destination to route
        } else {
            job?.cancel()
            job = scope.launch {
                try {
                    adopted = null
                    followMap(destination, NavigationEngine(route), RiddenBefore())
                } catch (e: SecurityException) {
                    Log.w(TAG, "location permission lost", e)
                    _state.value = NavState.Idle
                }
            }
        }
    }

    override fun stop() {
        job?.cancel()
        sendToDash(dash.stop())
        _state.value = NavState.Idle
    }

    /** The dash shows Map's guidance and leaves rerouting to it, so the dash and the phone agree; Map's reroutes come through [adopted]. */
    private suspend fun followMap(planned: SavedPlace, start: NavigationEngine, ridden: RiddenBefore) {
        var destination = planned
        var engine = start
        var arrived = false
        _state.value = NavState.Active(destination, engine.route, progress = null, rerouting = false, riddenBefore = ridden.meters)
        location.updates().takeWhile { !arrived }.collect { fix ->
            adopted?.let { (place, route) ->
                adopted = null
                engine = ridden.adopt(engine, NavigationEngine(route), fix, destination.point, place.point)
                destination = place
            }
            arrived = showMapGuidance(destination, engine, fix, ridden.meters)
        }
    }

    /** Map's guidance on [engine]'s snap of [fix] (Map reroutes, not us); true once arrived. */
    private fun showMapGuidance(destination: SavedPlace, engine: NavigationEngine, fix: Fix, riddenBefore: Double): Boolean {
        val own = engine.update(fix)
        val progress = mapGuidance(own, engine.route, mapNav.state.value, fix.speedMps) ?: own.copy(offRoute = false)
        pushToDash(progress)
        _state.value = if (progress.arrived) {
            NavState.Arrived(destination)
        } else {
            NavState.Active(
                destination,
                engine.route,
                progress,
                progress.offRoute,
                alternatives = mapAlternatives(),
                riddenBefore = riddenBefore,
            )
        }
        return progress.arrived
    }

    private fun mapAlternatives(): List<NavState.Alternative> {
        val alts = mapNav.state.value.alternates
        val routes = alts.map { it.route }
        if (routes != bikeAlternates.first) bikeAlternates = routes to routes.map { it.toBikeRoute() }
        return bikeAlternates.second.mapIndexed { i, r -> NavState.Alternative(r, alts[i].deltaSeconds) }
    }

    /** Only an authenticated session gets packets; a new session gets the full state again. */
    private fun pushToDash(progress: NavProgress) {
        val session = bikeLink.session.value?.takeIf { it.state.value is TftLinkState.Ready }
        if (session !== dashSession) {
            dash.reset()
            dashSession = session
        }
        sendToDash(session?.let { dash.update(progress, System.currentTimeMillis(), dashNavMode) }.orEmpty())
    }

    private fun sendToDash(packets: List<ByteArray>) {
        val session = dashSession ?: return
        if (packets.isEmpty()) return
        scope.launch {
            runCatching { session.send(*packets.toTypedArray()) }.onFailure { Log.w(TAG, "dash send failed", it) }
        }
    }

    private companion object {
        const val TAG = "Navigation"
    }
}

/** Metres ridden on earlier routes of this trip, so a reroute keeps the trip bar's progress. */
private class RiddenBefore {
    var meters = 0.0
        private set

    /** Leaves [old] at [at] for [new], banking what was ridden on it. */
    fun swap(old: NavigationEngine, new: NavigationEngine, at: NavProgress): NavigationEngine {
        meters += (old.route.geometryLength - at.remainingMeters).coerceAtLeast(0.0)
        return new
    }

    /** A route from Map: the same trip if it ends where the old one did (Map's reroute), else a new one. */
    fun adopt(old: NavigationEngine, new: NavigationEngine, fix: Fix, oldEnd: GeoPoint, newEnd: GeoPoint): NavigationEngine {
        if (haversine(oldEnd, newEnd) >= SAME_DESTINATION_METERS) meters = 0.0 else swap(old, new, old.update(fix))
        return new
    }

    private companion object {
        const val SAME_DESTINATION_METERS = 100.0 // a Map reroute ends where the old route did, give or take a snap
    }
}

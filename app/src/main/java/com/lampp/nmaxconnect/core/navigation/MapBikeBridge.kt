package com.lampp.nmaxconnect.core.navigation

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.lampp.nmaxconnect.MainActivity
import com.lampp.nmaxconnect.core.di.ApplicationScope
import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.map.DashApps
import com.lampp.nmaxconnect.core.map.DashTarget
import com.lampp.nmaxconnect.core.places.PlacesRepository
import com.lampp.nmaxconnect.core.places.SavedPlace
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.ManeuverType
import com.lampp.nmaxconnect.feature.map.core.model.Place
import com.lampp.nmaxconnect.feature.map.core.model.Route as MapRoute
import com.lampp.nmaxconnect.feature.map.core.model.SavedPlace as MapPlace
import com.lampp.nmaxconnect.feature.map.core.model.ShortcutKind
import com.lampp.nmaxconnect.feature.map.core.nav.NavSession
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps Map (the phone's navigation) and [Navigator] (the dash's) on one trip. Map's Motorbike or Drive route is the
 * trip; a trip picked on the dash with the app's screen gone opens the app ([openAppFor]), which plans it there. The
 * companion pairing lets that start run from the background, the phone locked included (probed 2026-11-22).
 * Saved places are Map's; [PlacesRepository] keeps the dash's copy.
 */
@Singleton
class MapBikeBridge @Inject constructor(
    private val session: NavSession,
    private val navigator: Navigator,
    private val places: PlacesRepository,
    private val dashApps: DashApps,
    @ApplicationContext private val context: Context,
    @ApplicationScope private val scope: CoroutineScope,
) {
    @Volatile private var followingMap = false

    @Volatile private var stopOnPhone: (() -> Unit)? = null

    @Volatile private var startOnPhone: ((Place) -> Unit)? = null

    /** The app's screen is started (visible, or about to be): only then may a trip start without opening it. */
    @Volatile private var onScreen = false

    fun run() {
        scope.launch { followMap() }
        scope.launch { endMapWithDash() }
        scope.launch { endMapWhenDashAppNavigates() }
    }

    /** From the Activity: the rest needs the view model it holds. */
    fun attach(vm: MapViewModel, owner: LifecycleOwner) {
        owner.lifecycleScope.launch {
            stopOnPhone = vm::stopNav
            startOnPhone = vm::startNavTo
            try {
                awaitCancellation()
            } finally {
                stopOnPhone = null
                startOnPhone = null
            }
        }
        owner.lifecycleScope.launch { mirrorPlaces(vm) }
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                onScreen = true
                try {
                    showDashTrips(vm)
                } finally {
                    onScreen = false
                }
            }
        }
    }

    /**
     * A trip picked on the dash (Home, Work, a favourite) runs on the Navigate tab, screen on or off, so the dash shows
     * the phone's guidance. Off screen (locked, another app, swiped away) the app is opened for it: Android lets Map's
     * location service start only from a visible app, and refused it to a trip started behind the lock screen
     * (2026-11-22). False if Android refused the opening.
     */
    fun startFromDash(place: SavedPlace): Boolean {
        val start = startOnPhone?.takeIf { onScreen } ?: return openAppFor(place)
        start(place.toMapPlace())
        return true
    }

    /** From [MainActivity] (a fresh start or a new intent): the dash trip [openAppFor] asked for, if [intent] is one. */
    fun takeDashTrip(intent: Intent?, vm: MapViewModel) {
        if (intent?.action != ACTION_DASH_TRIP) return
        val place = SavedPlace(
            intent.getStringExtra(EXTRA_NAME).orEmpty(),
            intent.getStringExtra(EXTRA_ADDRESS).orEmpty(),
            GeoPoint(intent.getDoubleExtra(EXTRA_LAT, 0.0), intent.getDoubleExtra(EXTRA_LNG, 0.0)),
        )
        intent.action = null // taken: a later configuration change must not start it again
        vm.startNavTo(place.toMapPlace())
    }

    private fun openAppFor(place: SavedPlace): Boolean {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(ACTION_DASH_TRIP)
            .putExtra(EXTRA_NAME, place.name)
            .putExtra(EXTRA_ADDRESS, place.address)
            .putExtra(EXTRA_LAT, place.point.lat)
            .putExtra(EXTRA_LNG, place.point.lng)
            // A new activity, not onNewIntent to a stopped one: only a fresh start lets Map's location service start
            // behind the lock screen (2026-11-22).
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return runCatching { context.startActivity(intent) }
            .onFailure { Log.w(TAG, "could not open the app for a dash trip", it) }
            .isSuccess
    }

    private suspend fun followMap() {
        session.state
            // the dash engine needs a line and turns: a route without them crashed it (dash Home on Google Maps)
            .map { s ->
                val r = s.route
                s.takeIf { it.navigating && session.mode.motorized && r != null && r.polyline.size >= 2 && r.maneuvers.isNotEmpty() }
            }
            .distinctUntilChanged { a, b -> a?.route?.polyline === b?.route?.polyline }
            .collect { s ->
                val route = s?.route
                if (route != null) {
                    followingMap = true
                    val end = route.polyline.last()
                    navigator.follow(SavedPlace(s.destinationLabel, s.destinationAddress, GeoPoint(end.lat, end.lng)), route.toBikeRoute())
                } else if (followingMap) {
                    followingMap = false
                    navigator.stop()
                }
            }
    }

    /** The dash stopped the trip, or picked another: Map's drive ends too. */
    private suspend fun endMapWithDash() {
        var active = false
        navigator.state.collect { s ->
            val left = active && s is NavState.Idle
            if (left && session.state.value.navigating) {
                followingMap = false
                stopOnPhone?.invoke() ?: session.stop()
            }
            active = s is NavState.Active
        }
    }

    /**
     * Under Auto a patched app that starts navigating takes the dash, so our trip would run unseen with a second voice:
     * it ends (owner's call, 2026-11-22). Watched only while our trip runs, so the patched apps are not bound otherwise.
     * Our trip starts from the Navigate tab, which already holds [DashApps.target], so its first value is current.
     */
    private suspend fun endMapWhenDashAppNavigates() {
        session.state.map { it.navigating }.distinctUntilChanged().collectLatest { ours ->
            if (!ours) return@collectLatest
            var before: DashTarget? = null
            dashApps.target.collect { now ->
                if (dashAppTookOver(before, now)) {
                    Log.i(TAG, "${now.source} started navigating: ending our trip")
                    // followMap then stops the dash's copy too; left running, showDashTrips restarted it on screen start
                    stopOnPhone?.invoke() ?: session.stop()
                }
                before = now
            }
        }
    }

    private suspend fun showDashTrips(vm: MapViewModel) {
        navigator.state.map { (it as? NavState.Active)?.destination }.distinctUntilChanged().collect { d ->
            if (d != null && !session.state.value.navigating) vm.startNavTo(d.toMapPlace())
        }
    }

    private suspend fun mirrorPlaces(vm: MapViewModel) {
        if (places.claimMapHandover()) copySavedPlacesToMap(vm)
        vm.state.map { Triple(it.home, it.work, it.saved) }.distinctUntilChanged().collect { (home, work, saved) ->
            places.setHome(home?.toAppPlace())
            places.setWork(work?.toAppPlace())
            places.setFavorites(saved.map { it.toAppPlace() })
        }
    }

    private suspend fun copySavedPlacesToMap(vm: MapViewModel) {
        val old = places.places.first()
        val map = vm.state.value
        old.home?.takeIf { map.home == null }?.let { vm.pinSavedAs(it.toMapSaved(), ShortcutKind.HOME) }
        old.work?.takeIf { map.work == null }?.let { vm.pinSavedAs(it.toMapSaved(), ShortcutKind.WORK) }
        old.favorites.map { it.toMapSaved() }.filter { f -> map.saved.none { it.id == f.id } }.forEach(vm::removeSaved) // a toggle
    }
}

private const val TAG = "MapBikeBridge"
private const val ACTION_DASH_TRIP = "com.lampp.nmaxconnect.action.DASH_TRIP"
private const val EXTRA_NAME = "name"
private const val EXTRA_ADDRESS = "address"
private const val EXTRA_LAT = "lat"
private const val EXTRA_LNG = "lng"

/** Under Auto, a patched app went from idle to navigating between [before] and [now]; the first value only sets the start. */
internal fun dashAppTookOver(before: DashTarget?, now: DashTarget): Boolean =
    before != null && now.auto && now.navigating && !before.navigating

private fun MapPlace.toAppPlace() = SavedPlace(name, address.orEmpty(), GeoPoint(lat, lng))

private fun SavedPlace.toMapPlace() =
    Place(id = "pin:${point.lat},${point.lng}", name = name, location = LatLng(point.lat, point.lng), address = address.ifBlank { null })

private fun SavedPlace.toMapSaved() = MapPlace.of(toMapPlace())

/** Map's route as the dash's engine and [TurnIcons] read it. Only the last ARRIVE ends the trip: the others are stops. */
internal fun MapRoute.toBikeRoute(): Route {
    val steps = maneuvers
    val route = Route.of(
        geometry = polyline.map { GeoPoint(it.lat, it.lng) },
        distanceMeters = distanceMeters,
        timeMs = ((durationInTrafficSeconds ?: durationSeconds) * MS_PER_S).toLong(),
        instructions = steps.mapIndexed { i, m ->
            val sign = if (m.type == ManeuverType.ARRIVE && i != steps.lastIndex) Maneuver.SIGN_CONTINUE else m.type.sign()
            RawInstruction(sign, m.instruction, (m.road ?: m.ref).orEmpty(), m.distanceMeters, (m.durationSeconds * MS_PER_S).toLong())
        },
    )
    return route.withTraffic(trafficSpans.map { route.trafficSpan(it.level, it.startMeters, it.lengthMeters, distanceMeters) })
}

private fun ManeuverType.sign(): Int = when (this) {
    ManeuverType.ARRIVE -> Maneuver.SIGN_FINISH
    ManeuverType.SLIGHT_RIGHT, ManeuverType.KEEP_RIGHT, ManeuverType.FORK_RIGHT, ManeuverType.RAMP_RIGHT -> 1
    ManeuverType.TURN_RIGHT -> 2
    ManeuverType.SHARP_RIGHT -> 3
    ManeuverType.SLIGHT_LEFT, ManeuverType.KEEP_LEFT, ManeuverType.FORK_LEFT, ManeuverType.RAMP_LEFT -> -1
    ManeuverType.TURN_LEFT -> -2
    ManeuverType.SHARP_LEFT -> -3
    ManeuverType.UTURN -> Maneuver.SIGN_U_TURN
    ManeuverType.ROUNDABOUT -> Maneuver.SIGN_ROUNDABOUT
    else -> Maneuver.SIGN_CONTINUE
}

private const val MS_PER_S = 1000

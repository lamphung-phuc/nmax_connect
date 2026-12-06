package com.lampp.nmaxconnect.core.map

import com.lampp.nmaxconnect.core.bike.ccu.DashNotificationListener
import com.lampp.nmaxconnect.core.di.ApplicationScope
import com.lampp.nmaxconnect.core.gmaps.GmapsModClient
import com.lampp.nmaxconnect.core.settings.AppSettingsRepository
import com.lampp.nmaxconnect.core.settings.DashMapSource
import com.lampp.nmaxconnect.core.wazenmax.WazeNmaxClient
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.transformLatest

/**
 * The dash map's app: [source] draws it. Under AUTO ([auto]) it is the patched app that navigates, or the last one
 * that did while [navigating] is false (the dash then shows our OSM map until either navigates); [otherNavigating] is
 * true while the other patched app still navigates too. OSM under AUTO: neither app is installed.
 */
data class DashTarget(
    val source: DashMapSource,
    val auto: Boolean = false,
    val navigating: Boolean = false,
    val otherNavigating: Boolean = false,
)

/** AUTO's state: [app] is on the dash; [waze] and [gmaps] say who navigates. */
internal data class AutoPick(val app: DashMapSource, val waze: Boolean = false, val gmaps: Boolean = false) {
    val navigating get() = if (app == DashMapSource.WAZE) waze else gmaps
    val otherNavigating get() = if (app == DashMapSource.WAZE) gmaps else waze

    /** The app that just started navigating takes the dash; when the one on it stops, the other one if it navigates. */
    fun next(waze: Boolean, gmaps: Boolean): AutoPick {
        val wazeStarted = waze && !this.waze
        val gmapsStarted = gmaps && !this.gmaps
        val stays = AutoPick(app, waze, gmaps)
        val picked = when {
            wazeStarted && gmapsStarted -> app
            wazeStarted -> DashMapSource.WAZE
            gmapsStarted -> DashMapSource.GMAPS
            !stays.navigating && waze -> DashMapSource.WAZE
            !stays.navigating && gmaps -> DashMapSource.GMAPS
            else -> app
        }
        return AutoPick(picked, waze, gmaps)
    }
}

/** Maps' patch data API wins when bound; the notification is only the fallback while unbound or on older patches. */
internal fun gmapsNavigating(api: Boolean?, notified: Boolean): Boolean = api ?: notified

/**
 * Follows the Dash map setting; under AUTO, watches Waze NMAX and Google Maps NMAX through their dash services
 * (falling back to Maps' nav notification when its patch has no data API).
 */
@Singleton
class DashApps @Inject constructor(
    private val settings: AppSettingsRepository,
    private val wazeNmax: WazeNmaxClient,
    private val gmapsMod: GmapsModClient,
    @ApplicationScope scope: CoroutineScope,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    val target: Flow<DashTarget> = settings.settings.map { it.dashMapSource }.distinctUntilChanged()
        .flatMapLatest { if (it == DashMapSource.AUTO) auto() else flowOf(DashTarget(it)) }
        .shareIn(scope, SharingStarted.WhileSubscribed(STOP_MS), replay = 1)

    private fun auto(): Flow<DashTarget> = flow {
        val waze = wazeNmax.host() != null
        val gmaps = gmapsMod.host() != null
        if (!waze && !gmaps) return@flow emit(DashTarget(DashMapSource.OSM, auto = true))
        val last = settings.settings.first().lastDashApp
        val start = AutoPick(if (!waze) DashMapSource.GMAPS else if (!gmaps) DashMapSource.WAZE else last)
        val wazeNav = if (waze) wazeNmax.navigating().settled() else flowOf(false)
        // Maps' nav notification is only the fallback when the patch has no data API (or is not yet bound)
        val gmapsNav = if (gmaps) {
            combine(
                gmapsMod.navigating(),
                DashNotificationListener.gmapsNav.map { it != null },
                ::gmapsNavigating,
            ).settled()
        } else {
            flowOf(false)
        }
        val picks = combine(wazeNav, gmapsNav, ::Pair).scan(start) { p, (w, g) -> p.next(w, g) }
            .map { DashTarget(it.app, auto = true, navigating = it.navigating, otherNavigating = it.otherNavigating) }
            .distinctUntilChanged()
            .onEach { if (it.navigating) settings.setLastDashApp(it.source) }
        picks.collect(::emit)
    }

    /** A stop counts only after [STOP_GRACE_MS]: Maps drops its notification for a moment on a reroute. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun Flow<Boolean>.settled(): Flow<Boolean> = flow {
        var first = true
        distinctUntilChanged().transformLatest {
            if (!it && !first) delay(STOP_GRACE_MS)
            first = false
            emit(it)
        }.collect(::emit)
    }

    private companion object {
        const val STOP_MS = 5_000L
        const val STOP_GRACE_MS = 10_000L
    }
}

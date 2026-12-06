package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.TravelMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Drive telemetry loops (TripNote, thermal, data-source summary), split out of [MapViewModel].
 */
internal class MapTelemetry(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val _state: MutableStateFlow<MapUiState>,
    private val routeEngine: com.lampp.nmaxconnect.feature.map.core.data.RouteEngine,
    private val host: Host,
) {
    interface Host {
        val corridorControlsActive: Boolean
    }

    private var netTick = 0
    private var stillHeld = false // the at-rest sensor is held while the phone guides a drive
    private var etaTick = 0
    private var lastDataNote: String? = null

    fun start() {
        com.lampp.nmaxconnect.feature.map.diag.TripNote.sink = { n ->
            if (_state.value.navigating) {
                android.util.Log.i("MapTrip", n)
            }
        }
        // What the map was doing: a line for each bad second, a summary every ten, and each time
        // the camera leaves or rejoins the car (MapPerf). Asleep until a drive starts.
        scope.launch {
            while (true) {
                if (!_state.value.navigating) {
                    if (stillHeld) { com.lampp.nmaxconnect.feature.map.core.location.Stillness.release(); stillHeld = false } // the drive ended
                    com.lampp.nmaxconnect.feature.map.ui.map.MapPerf.reset(); _state.first { it.navigating }
                    // The drive's first note: what it ran on. No account, no place.
                    com.lampp.nmaxconnect.feature.map.diag.TripNote.add(
                        "build: NmaxConnect ${com.lampp.nmaxconnect.BuildConfig.VERSION_NAME} (${com.lampp.nmaxconnect.BuildConfig.VERSION_CODE}), Android ${android.os.Build.VERSION.RELEASE}, " +
                            "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, voice ${_state.value.selectedEngine?.packageName ?: "system"}, " +
                            "places ${com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.placesSource.value}",
                    )
                    com.lampp.nmaxconnect.feature.map.diag.TripNote.add("settings: " + com.lampp.nmaxconnect.feature.map.diag.SettingsDump.line(appContext))
                    com.lampp.nmaxconnect.feature.map.diag.TripNote.add("location: " + com.lampp.nmaxconnect.feature.map.diag.SettingsDump.location(appContext))
                    com.lampp.nmaxconnect.feature.map.core.location.Stillness.hold(appContext); stillHeld = true // the at-rest sensor, for the drive
                    com.lampp.nmaxconnect.feature.map.diag.NetCount.drain(); netTick = 0; lastDataNote = null
                }
                kotlinx.coroutines.delay(1_000)
                if (!_state.value.navigating) continue
                com.lampp.nmaxconnect.feature.map.ui.map.MapPerf.sample(android.os.SystemClock.elapsedRealtime()).forEach {
                    com.lampp.nmaxconnect.feature.map.diag.TripNote.add(it)
                }
                // What the drive is running on, said again whenever it changes: two phones on the
                // same road differ by what is downloaded, and nobody thinks to ask.
                driveDataNote().let { if (it != lastDataNote) { lastDataNote = it; com.lampp.nmaxconnect.feature.map.diag.TripNote.add(it) } }
                // And what the map fetched in the last ten seconds, when it fetched anything.
                if (++netTick >= 10) {
                    netTick = 0; com.lampp.nmaxconnect.feature.map.diag.NetCount.drain()?.let {
                        com.lampp.nmaxconnect.feature.map.diag.TripNote.add("net 10 s: $it")
                    }
                }
                // What the driver was being told about the trip, every half minute.
                if (++etaTick >= 30) {
                    etaTick = 0
                    val s = _state.value
                    com.lampp.nmaxconnect.feature.map.diag.TripNote.add(
                        "eta: ${(s.nav.remainingDuration / 60).toInt()} min and ${(s.nav.remainingDistance / 1000).toInt()} km left, step ${s.nav.stepIndex}" +
                            (s.activeRoute?.trafficRatio?.let { ", traffic x%.2f".format(java.util.Locale.US, it) } ?: ", no traffic figure") +
                            ", ${s.activeRoute?.trafficSpans?.size ?: 0} congestion stretches, source ${s.activeRoute?.source?.name}",
                    )
                }
            }
        }
        scope.launch {
            com.lampp.nmaxconnect.feature.map.ui.AppVisibility.foreground.collect {
                com.lampp.nmaxconnect.feature.map.diag.TripNote.add(if (it) "app: on screen" else "app: off screen")
            }
        }
        scope.launch {
            _state.map {
                it.navStarved
            }.distinctUntilChanged().collect {
                com.lampp.nmaxconnect.feature.map.diag.TripNote.add(if (it) "gps: no usable fix" else "gps: fixes back")
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 29) runCatching {
            (appContext.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).addThermalStatusListener { st ->
                com.lampp.nmaxconnect.feature.map.diag.TripNote.add(
                    "heat: " + listOf("normal", "light", "moderate", "severe", "critical", "emergency", "shutdown").getOrElse(st) {
                        "$st"
                    }
                )
            }
        }
    }

    /** Which of the drive's data is read from the phone and which is streamed. Counts and
     *  sources only: no region is named. */
    private fun driveDataNote(): String {
        val s = _state.value
        fun split(uris: List<String>) = uris.count { "file://" in it }.let { local -> "$local on phone, ${uris.size - local} streamed" }
        val here = s.myLocation
        val routing = here != null && limitsOnPhone(here)
        return "data: routing " + (if (routing) "on phone" else "online only") +
            ", map " + (if (s.basemapArchive != null) "on phone" else "streamed") +
            ", places " + split(s.placesOverlays) +
            ", buildings " + split(s.buildingOverlays) +
            ", addresses " + split(s.addressOverlays) +
            ", signs " + (if (host.corridorControlsActive) "route set" else "view fallback") +
            ", " + (if (s.offline) "offline" else "online")
    }

    /** Whether a downloaded region really holds the roads at [p]. By the region's own boundary,
     *  never its box: a box reaches over the neighbor (a city across the state line sat inside the
     *  box of a downloaded region that has no roads there). A grid cell is its box. */
    private fun limitsOnPhone(p: LatLng): Boolean {
        val st = _state.value
        if (st.cellsInstalled.any { p.lat in it.s..it.n && p.lng in it.w..it.e }) return true
        if (st.routingRegions.isEmpty()) return runCatching { routeEngine.covers(p, p, TravelMode.DRIVE) }.getOrDefault(false)
        return st.routingRegions.any { it.id in st.routingInstalledIds && it.covers(p.lat, p.lng) }
    }
}

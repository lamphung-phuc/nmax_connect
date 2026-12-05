package com.lampp.nmaxconnect.core.trips

import com.lampp.nmaxconnect.core.bike.ccu.CcuLinkRepository
import com.lampp.nmaxconnect.core.bike.ccu.CcuLinkState
import com.lampp.nmaxconnect.core.bike.ccu.CcuStatus
import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.location.LocationSource
import com.lampp.nmaxconnect.core.navigation.Fix
import com.lampp.nmaxconnect.core.navigation.haversine
import com.lampp.nmaxconnect.core.protocol.ccu.LocalRecord
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext

/**
 * Logs a [Trip] while the CCU link is Ready: ODO and speed from the bike, distance also from GPS.
 * Saved every [SAVE_EVERY_MS] and when the link drops, so a killed app loses at most that much.
 */
@Singleton
class TripRecorder @Inject constructor(
    private val ccu: CcuLinkRepository,
    private val trips: TripRepository,
    private val location: LocationSource,
    private val relayed: RelayedFixInbox,
) {
    suspend fun run() {
        ccu.status.map { (it as? CcuStatus.Linked)?.state is CcuLinkState.Ready }.distinctUntilChanged().collectLatest { ready ->
            if (ready) record()
        }
    }

    private suspend fun record() {
        val start = System.currentTimeMillis()
        // Same rule as the dash's service reminders: a link back within the gap is the same ride.
        var trip = trips.latest()?.takeIf { start - it.endMs < Trip.RIDE_GAP_MS } ?: Trip(start)
        val track = trips.track(trip.startMs).toMutableList() // a continued ride keeps its path
        var lastPush: Pair<Long, Int>? = null // time, speed
        var lastFix: Fix? = null
        var savedAt = start
        var ownFixAt = 0L
        fun addFix(fix: Fix) {
            if ((fix.accuracyMeters ?: 0f) > MAX_FIX_ERROR_M) return
            trip = trip.withFix(lastFix, fix)
            lastFix = fix
            track.addIfMoved(fix.point)
        }
        val gps = if (location.hasPermission()) location.updates().catch { } else emptyFlow()
        relayed.recording = true
        try {
            merge(ccu.vehicle.filterNotNull(), gps, relayed.fixes.map(::Relayed)).collect { sample ->
                val now = System.currentTimeMillis()
                when (sample) {
                    is LocalRecord -> {
                        val moved = lastPush?.takeIf { it.second > 0 }?.let { (now - it.first).coerceAtMost(MAX_PUSH_GAP_MS) } ?: 0
                        trip = trip.withBike(sample, now, moved)
                        lastPush = now to (sample.speedKmh ?: 0)
                    }
                    is Fix -> {
                        ownFixAt = now
                        addFix(sample)
                    }
                    // Two sources interleaved would zigzag the track: Maps/Waze NMAX fill in only while our GPS is silent.
                    is Relayed -> if (now - ownFixAt > OWN_GPS_SILENT_MS) addFix(sample.fix)
                }
                if (now - savedAt >= SAVE_EVERY_MS) {
                    trips.save(trip, track.toList())
                    savedAt = now
                }
            }
        } finally {
            relayed.recording = false
            withContext(NonCancellable) { trips.save(trip, track.toList()) }
        }
    }

    private class Relayed(val fix: Fix)

    private fun MutableList<GeoPoint>.addIfMoved(point: GeoPoint) {
        if (lastOrNull()?.let { haversine(it, point) >= TRACK_STEP_M } != false) add(point)
    }

    private companion object {
        const val SAVE_EVERY_MS = 30_000L
        const val OWN_GPS_SILENT_MS = 5_000L

        // The CCU pushes every 100 ms but the flow drops repeats; a longer silence isn't counted as riding.
        const val MAX_PUSH_GAP_MS = 5_000L
        const val MAX_FIX_ERROR_M = 25f

        // Enough for the map and for map matching; a 40 km ride keeps ~1,600 points.
        const val TRACK_STEP_M = 25.0
    }
}

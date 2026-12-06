package com.lampp.nmaxconnect.core.trips

import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.navigation.Fix
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * GPS fixes Maps NMAX and Waze NMAX relay through PatchStartProvider. A link started in the background gets no GPS of
 * its own, so [TripRecorder] falls back to these while it records.
 */
@Singleton
class RelayedFixInbox @Inject constructor() {
    @Volatile var recording = false

    private val flow = MutableSharedFlow<Fix>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val fixes: SharedFlow<Fix> = flow.asSharedFlow()

    /** Takes the fix only while a ride records; the answer tells the patched app whether to keep sending. */
    fun offer(fix: Fix?): Boolean {
        if (recording && fix != null) flow.tryEmit(fix)
        return recording
    }

    companion object {
        /** Null for a fix outside the globe or without a time: the extras come from another app. */
        fun fixOf(lat: Double, lng: Double, timeMs: Long, accuracy: Float?, speed: Float?, bearing: Float?): Fix? {
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0 || timeMs <= 0) return null
            return Fix(
                GeoPoint(lat, lng),
                bearing?.takeIf { it.isFinite() },
                timeMs,
                speed?.takeIf { it.isFinite() },
                accuracy?.takeIf { it.isFinite() },
            )
        }
    }
}

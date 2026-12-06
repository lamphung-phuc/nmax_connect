package com.lampp.nmaxconnect.feature.map.core.nav

import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** How far ahead the route line still runs the way the rider is actually going. The nav puck
 *  dead-reckons along the line between GPS fixes; without a limit it rounds a corner the rider
 *  never took (the arrow and the course-up map swing into "turn right", then back). The puck may
 *  only advance up to this point until a fix whose own course matches the next leg moves it on. */
object CourseHorizon {
    private const val STEP_M = 2.0
    private const val CHORD_M = 10.0 // short chord, so lane-level kinks in the line don't trip it

    /** Meters along [poly] ([cum] = its cumulative lengths) where the line, walked forward from
     *  [fromM], first bends more than [maxDeltaDeg] away from [courseDeg]; [fromM] + [maxAheadM]
     *  (or the route end) when it never does. */
    fun agreedUntilM(
        poly: List<LatLng>,
        cum: DoubleArray,
        fromM: Double,
        courseDeg: Double,
        maxAheadM: Double = 300.0,
        maxDeltaDeg: Double = 55.0,
    ): Double {
        if (poly.size < 2 || cum.size < poly.size) return Double.POSITIVE_INFINITY
        val total = cum[poly.size - 1]
        val end = minOf(fromM + maxAheadM, total)
        var m = fromM.coerceAtLeast(0.0)
        while (m < end) {
            val b = bearing(pointAt(poly, cum, m), pointAt(poly, cum, minOf(m + CHORD_M, total)))
            if (b != null && abs((b - courseDeg + 540.0) % 360.0 - 180.0) > maxDeltaDeg) return m
            m += STEP_M
        }
        return if (end >= total) total else end
    }

    private fun pointAt(p: List<LatLng>, cum: DoubleArray, m: Double): LatLng {
        val idx = java.util.Arrays.binarySearch(cum, 0, p.size, m)
        val i = (if (idx >= 0) idx else -idx - 1).coerceIn(1, p.size - 1)
        val len = cum[i] - cum[i - 1]
        val t = if (len <= 0.0) 0.0 else ((m - cum[i - 1]) / len).coerceIn(0.0, 1.0)
        val a = p[i - 1]
        val b = p[i]
        return LatLng(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t)
    }

    private fun bearing(a: LatLng, b: LatLng): Double? {
        if (a == b) return null
        val dLng = Math.toRadians(b.lng - a.lng)
        val la = Math.toRadians(a.lat)
        val lb = Math.toRadians(b.lat)
        val y = sin(dLng) * cos(lb)
        val x = cos(la) * sin(lb) - sin(la) * cos(lb) * cos(dLng)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }
}

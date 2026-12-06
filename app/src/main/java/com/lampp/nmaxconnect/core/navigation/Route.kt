package com.lampp.nmaxconnect.core.navigation

import com.lampp.nmaxconnect.core.location.GeoPoint
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** One instruction of a route. [atMeters] is where it starts along the route, from summing instruction distances. */
data class Maneuver(
    val sign: Int,
    val text: String,
    val street: String,
    val atMeters: Double,
    val lengthMeters: Double,
    val timeMs: Long,
) {
    val isFinish get() = sign == SIGN_FINISH

    val isUTurn get() = sign == SIGN_U_TURN

    companion object {
        const val SIGN_CONTINUE = 0
        const val SIGN_FINISH = 4
        const val SIGN_ROUNDABOUT = 6
        const val SIGN_U_TURN = -98
    }
}

class Route(
    val geometry: List<GeoPoint>,
    val distanceMeters: Double,
    val timeMs: Long,
    val maneuvers: List<Maneuver>,
    /** Live congestion along [geometry] (Google's, carried over by road for motorbike routes); empty when not reported. */
    val traffic: List<TrafficSpan> = emptyList(),
    /** Made for cars (Google has no motorbike routes): shown as an extra, never picked for the rider. */
    val carRoute: Boolean = false,
) {
    /** Distance from the start to each geometry vertex, metres. */
    val cumulative: DoubleArray = DoubleArray(geometry.size).also { acc ->
        for (i in 1 until geometry.size) acc[i] = acc[i - 1] + haversine(geometry[i - 1], geometry[i])
    }

    val geometryLength: Double get() = cumulative.lastOrNull() ?: 0.0

    /** Direction of travel [alongMeters] into the route (the segment there); null past the end or on a dot route. */
    fun bearingAt(alongMeters: Double): Double? {
        if (geometry.size < 2) return null
        val i = cumulative.indexOfLast { it <= alongMeters }.coerceIn(0, geometry.size - 2)
        return bearingDegrees(geometry[i], geometry[i + 1])
    }

    /** The dash's trip bar with [remainingMeters] left, after [riddenBefore] m on earlier routes: ridden part, then clear road and jams. */
    fun trafficBar(remainingMeters: Double, riddenBefore: Double = 0.0): List<BarPiece> {
        val jams = traffic.map {
            val at = { i: Int -> riddenBefore + cumulative[i.coerceAtMost(geometry.lastIndex)] }
            Jam(at(it.first), at(it.last), it.level)
        }
        return trafficBar(riddenBefore + geometryLength, riddenBefore + geometryLength - remainingMeters, jams)
    }

    /**
     * Google's congestion [code] over [lengthMeters] from [startMeters] of a [distance] m trip, on this line.
     * shortcut: widened to whole vertices, so a jam on a long straight colors all of it; split the line if that shows.
     */
    fun trafficSpan(code: Int, startMeters: Double, lengthMeters: Double, distance: Double): TrafficSpan {
        val level = congestionOf(code)
        val scale = geometryLength / distance
        val first = cumulative.indexOfLast { it <= startMeters * scale }.coerceAtLeast(0)
        val last = cumulative.indexOfFirst { it >= (startMeters + lengthMeters) * scale }.takeIf { it >= 0 } ?: cumulative.lastIndex
        return TrafficSpan(first, last, level)
    }

    fun withTraffic(spans: List<TrafficSpan>) = Route(geometry, distanceMeters, timeMs, maneuvers, spans, carRoute)

    companion object {
        /** Builds maneuvers from (sign, text, street, length m, time ms), scaled onto the geometry length. */
        fun of(
            geometry: List<GeoPoint>,
            distanceMeters: Double,
            timeMs: Long,
            instructions: List<RawInstruction>,
            traffic: List<TrafficSpan> = emptyList(),
        ): Route {
            val provisional = Route(geometry, distanceMeters, timeMs, emptyList())
            val scale = if (distanceMeters > 0) provisional.geometryLength / distanceMeters else 1.0
            // Google's steps carry no times: share the trip's time by length, or the dash ETA reads "now".
            val totalLength = instructions.sumOf { it.lengthMeters }
            val untimed = instructions.all { it.timeMs == 0L } && timeMs > 0 && totalLength > 0
            var at = 0.0
            val maneuvers = instructions.map { i ->
                val time = if (untimed) (timeMs * i.lengthMeters / totalLength).toLong() else i.timeMs
                Maneuver(i.sign, i.text, i.street, at * scale, i.lengthMeters * scale, time).also { at += i.lengthMeters }
            }
            return Route(geometry, distanceMeters, timeMs, maneuvers, traffic)
        }
    }
}

/** Geometry vertices [first]..[last] have congestion [level]. */
data class TrafficSpan(val first: Int, val last: Int, val level: Congestion)

enum class Congestion { LOW, MODERATE, HEAVY, SEVERE }

data class RawInstruction(val sign: Int, val text: String, val street: String, val lengthMeters: Double, val timeMs: Long)

private const val EARTH_RADIUS_M = 6_371_008.8

/** Projection of [p] on segment a→b in a local flat frame: (t in 0..1, distance m). Fine at route scale. */
internal fun projectOnSegment(p: GeoPoint, a: GeoPoint, b: GeoPoint): Pair<Double, Double> {
    val mPerDegLat = 111_320.0
    val mPerDegLng = 111_320.0 * cos(Math.toRadians(a.lat))
    val bx = (b.lng - a.lng) * mPerDegLng
    val by = (b.lat - a.lat) * mPerDegLat
    val px = (p.lng - a.lng) * mPerDegLng
    val py = (p.lat - a.lat) * mPerDegLat
    val len2 = bx * bx + by * by
    val t = if (len2 == 0.0) 0.0 else ((px * bx + py * by) / len2).coerceIn(0.0, 1.0)
    val dx = px - t * bx
    val dy = py - t * by
    return t to sqrt(dx * dx + dy * dy)
}

/** Compass bearing a→b, 0..360 (flat frame). */
internal fun bearingDegrees(a: GeoPoint, b: GeoPoint): Double {
    val dx = (b.lng - a.lng) * cos(Math.toRadians(a.lat))
    val dy = b.lat - a.lat
    return (Math.toDegrees(atan2(dx, dy)) + 360) % 360
}

fun haversine(a: GeoPoint, b: GeoPoint): Double {
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLng = Math.toRadians(b.lng - a.lng)
    val h = sin(dLat / 2).let { it * it } +
        cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLng / 2).let { it * it }
    return 2 * EARTH_RADIUS_M * asin(sqrt(h))
}

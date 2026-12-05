package com.lampp.nmaxconnect.core.navigation

/** What a stretch of the trip bar shows: the part already ridden, clear road, or a jam. */
enum class BarPart { PASSED, CLEAR, MODERATE, HEAVY, SEVERE }

/** A stretch of the trip bar, [from] to [to] as fractions of the whole trip (0 = start, 1 = destination). */
data class BarPiece(val from: Float, val to: Float, val part: BarPart)

/** A jam [startM] to [endM] metres into the trip. */
data class Jam(val startM: Double, val endM: Double, val level: Congestion)

/**
 * The trip as Google Maps' progress bar draws it: the ridden part, then the road ahead in clear and jam pieces, in
 * order and without overlaps. Jams already behind are part of the ridden piece; LOW counts as clear.
 */
fun trafficBar(totalM: Double, traveledM: Double, jams: List<Jam>): List<BarPiece> {
    if (totalM <= 0) return emptyList()
    val done = (traveledM / totalM).coerceIn(0.0, 1.0)
    val out = ArrayList<BarPiece>()
    if (done > 0) out += BarPiece(0f, done.toFloat(), BarPart.PASSED)
    var at = done
    for (jam in jams.filter { it.level != Congestion.LOW }.sortedBy { it.startM }) {
        val from = maxOf(jam.startM / totalM, at)
        val to = minOf(jam.endM / totalM, 1.0)
        if (to <= from) continue
        if (from > at) out += BarPiece(at.toFloat(), from.toFloat(), BarPart.CLEAR)
        out += BarPiece(from.toFloat(), to.toFloat(), jam.level.part)
        at = to
    }
    if (at < 1) out += BarPiece(at.toFloat(), 1f, BarPart.CLEAR)
    return out
}

private val Congestion.part
    get() = when (this) {
        Congestion.LOW -> BarPart.CLEAR
        Congestion.MODERATE -> BarPart.MODERATE
        Congestion.HEAVY -> BarPart.HEAVY
        Congestion.SEVERE -> BarPart.SEVERE
    }

/** Google's congestion code (1 moderate, 2 heavy, 3+ severe) as a level. */
fun congestionOf(code: Int) = when (code) {
    1 -> Congestion.MODERATE
    2 -> Congestion.HEAVY
    else -> Congestion.SEVERE
}

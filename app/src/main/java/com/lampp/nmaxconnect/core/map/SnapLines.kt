package com.lampp.nmaxconnect.core.map

import kotlin.math.abs

/** Where a dragged card's start, centre and end can snap to along one axis. */
internal class SnapLines(val starts: List<Float>, val centres: List<Float>, val ends: List<Float>)

/** A snap on one axis: move by [shift] to sit on the line at [line] (frame pixels). */
internal data class Snap(val shift: Float, val line: Float)

/** The lines a card snapped to, frame pixels, for the editor's guides: a vertical line at [x], a horizontal one at [y]. */
data class SnapGuides(val x: Float?, val y: Float?)

/** A card's size held where one of its edges meets a line, and that line. */
data class ScaleSnap(val scale: Float, val guides: SnapGuides)

/** Lines along one axis to line a card up with: the area [min]..[max]'s edges and centre, and the [others] cards' own. */
internal fun alignLines(min: Float, max: Float, others: List<ClosedFloatingPointRange<Float>>) = SnapLines(
    starts = listOf(min) + others.map { it.start },
    centres = listOf((min + max) / 2) + others.map { (it.start + it.endInclusive) / 2 },
    ends = listOf(max) + others.map { it.endInclusive },
)

/** Lines along one axis that put a card right beside each of the [others] neighbours, [gap] from its edge. */
internal fun besideLines(others: List<ClosedFloatingPointRange<Float>>, gap: Float) = SnapLines(
    starts = others.map { it.endInclusive + gap },
    centres = emptyList(),
    ends = others.map { it.start - gap },
)

/** Whether [a] and [b] overlap, or come within [reach] of it: cards side by side on the other axis. */
internal fun near(a: ClosedFloatingPointRange<Float>, b: ClosedFloatingPointRange<Float>, reach: Float) =
    a.start - reach < b.endInclusive && b.start - reach < a.endInclusive

/** The move that puts [lo]..[hi]'s start, centre or end on the nearest of [lines] within [reach]; null: none. */
internal fun snapShift(lo: Float, hi: Float, lines: SnapLines, reach: Float): Snap? {
    val c = (lo + hi) / 2
    val snaps = lines.starts.map { Snap(it - lo, it) } + lines.centres.map { Snap(it - c, it) } + lines.ends.map { Snap(it - hi, it) }
    return snaps.filter { abs(it.shift) <= reach }.minByOrNull { abs(it.shift) }
}

/** A card's edge meeting a line as it grows: the edge must move [move] frame px outward, [perScale] px per unit of scale. */
internal data class Grow(val move: Float, val perScale: Float, val line: Float)

/**
 * Where [lo]..[hi] (a card [size] px across at scale 1, growing round its centre) meets the [others] cards' edges along
 * one axis: aligned with them, or [gap] outside them. An edge pinned to the frame ([pinLo], [pinHi]) stays, so the other
 * one grows twice as fast.
 */
@Suppress("LongParameterList")
internal fun growHits(
    lo: Float,
    hi: Float,
    size: Float,
    pinLo: Boolean,
    pinHi: Boolean,
    others: List<ClosedFloatingPointRange<Float>>,
    gap: Float,
): List<Grow> = others.flatMap { o ->
    val loLines = if (pinLo) emptyList() else listOf(o.start, o.endInclusive + gap)
    val hiLines = if (pinHi) emptyList() else listOf(o.endInclusive, o.start - gap)
    loLines.map { Grow(lo - it, if (pinHi) size else size / 2, it) } + hiLines.map { Grow(it - hi, if (pinLo) size else size / 2, it) }
}

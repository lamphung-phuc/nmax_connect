package com.lampp.nmaxconnect.core.map

import com.lampp.nmaxconnect.core.settings.DashSpot
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Waze draws its arrow at a fixed spot of whatever surface it renders into (centred, [ARROW_Y] down; the patched
 * Waze's arrow offset and margins don't move it on the phone map), so the rider's arrow goes where the dash editor
 * says by giving Waze a bigger surface and cutting the dash's frame out of it.
 */
object WazeFraming {
    /** Measured 2026-11-14 on Waze 5.24.5 at 2160x1053 and 1080x1800, free drive and navigating: 0.76-0.78. */
    const val ARROW_X = 0.5f
    const val ARROW_Y = 0.77f

    /** Waze's surface ([width] x [height]) and where the [frameWidth] x [frameHeight] frame sits in it. */
    data class Crop(val width: Int, val height: Int, val left: Int, val top: Int)

    /** The smallest surface whose cut-out frame has Waze's arrow at [puck] (fractions of the frame). */
    fun crop(frameWidth: Int, frameHeight: Int, puck: DashSpot): Crop {
        val width = ceil(frameWidth * max(puck.x / ARROW_X, (1 - puck.x) / (1 - ARROW_X))).toInt()
        val height = ceil(frameHeight * max(puck.y / ARROW_Y, (1 - puck.y) / (1 - ARROW_Y))).toInt()
        val left = (ARROW_X * width - puck.x * frameWidth).roundToInt().coerceIn(0, width - frameWidth)
        val top = (ARROW_Y * height - puck.y * frameHeight).roundToInt().coerceIn(0, height - frameHeight)
        return Crop(width, height, left, top)
    }
}

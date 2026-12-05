package com.lampp.nmaxconnect.core.map

import com.lampp.nmaxconnect.core.settings.DashSpot
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Google Maps draws its navigation arrow centred across and [ARROW_BOTTOM] up from the bottom of whatever surface it
 * renders into, whatever the surface's height. So, as for Waze ([WazeFraming]), a bigger surface with the dash's frame
 * cut out of it puts the rider's arrow where the dash editor says: anywhere across, but only as high as [ARROW_BOTTOM]
 * above the frame's bottom (lower than that is fine). Sizes are in dash pixels (1 dp of Maps' surface).
 */
object GmapsFraming {
    /** Measured 2026-11-15 on the patched Maps, navigating, surfaces 480x234, 480x351, 720x234 dp: 74-81. */
    const val ARROW_BOTTOM = 79

    /** The smallest surface whose cut-out frame has Maps' arrow at [puck] (fractions of the frame), or as near as it goes. */
    fun crop(frameWidth: Int, frameHeight: Int, puck: DashSpot): WazeFraming.Crop {
        val width = ceil(frameWidth * max(puck.x, 1 - puck.x) * 2).toInt()
        val height = max(frameHeight, ceil(ARROW_BOTTOM + puck.y * frameHeight).toInt())
        val left = (width / 2f - puck.x * frameWidth).roundToInt().coerceIn(0, width - frameWidth)
        val top = (height - ARROW_BOTTOM - puck.y * frameHeight).roundToInt().coerceIn(0, height - frameHeight)
        return WazeFraming.Crop(width, height, left, top)
    }
}

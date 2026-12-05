package com.lampp.nmaxconnect.feature.trips

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.max

/**
 * How a picture fills the share card: [zoom] over "just covers the frame" (1 = no zoom) and the picture point, as
 * fractions of its size, at the frame's centre. Fractions keep the framing when the card's ratio changes.
 */
@Immutable
data class ShareCrop(val zoom: Float = 1f, val centerX: Float = 0.5f, val centerY: Float = 0.5f) {
    /** The part of an [image]-sized picture a [frame]-sized card shows, in picture pixels; never past its edges. */
    fun source(image: Size, frame: Size): Rect {
        val scale = coverScale(image, frame) * zoom
        val w = frame.width / scale
        val h = frame.height / scale
        val left = (centerX * image.width - w / 2).coerceIn(0f, image.width - w)
        val top = (centerY * image.height - h / 2).coerceIn(0f, image.height - h)
        return Rect(left, top, left + w, top + h)
    }

    /** After a gesture on the card: the picture follows the finger by [pan] (frame pixels) and scales by [zoomBy]. */
    fun transformed(pan: Offset, zoomBy: Float, image: Size, frame: Size): ShareCrop {
        val zoomed = copy(zoom = (zoom * zoomBy).coerceIn(1f, MAX_ZOOM))
        val shown = zoomed.source(image, frame)
        val scale = coverScale(image, frame) * zoomed.zoom
        val x = (shown.center.x - pan.x / scale).coerceIn(shown.width / 2, image.width - shown.width / 2)
        val y = (shown.center.y - pan.y / scale).coerceIn(shown.height / 2, image.height - shown.height / 2)
        return zoomed.copy(centerX = x / image.width, centerY = y / image.height)
    }

    companion object {
        const val MAX_ZOOM = 5f

        private fun coverScale(image: Size, frame: Size) = max(frame.width / image.width, frame.height / image.height)
    }
}

/** Fractions of a map's width (left, right) and height (top, bottom) a ride's path is framed clear of, e.g. for text. */
@Immutable
data class MapClear(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f)

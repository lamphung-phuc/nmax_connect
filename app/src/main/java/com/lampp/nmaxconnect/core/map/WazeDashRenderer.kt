package com.lampp.nmaxconnect.core.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import androidx.core.graphics.createBitmap
import com.lampp.nmaxconnect.core.protocol.tft.DisplayModel
import com.lampp.nmaxconnect.core.settings.DashSpot
import java.io.ByteArrayOutputStream
import java.io.Closeable
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The dash map when Waze NMAX draws it: Waze renders into [surface] ([crop]'s size, so its arrow can sit on [puck]),
 * the dash's frame is cut out of each image, gets the dash cards drawn over it and goes out as JPEG, like
 * [DashMapRenderer]'s. Safe from any thread.
 *
 * Waze draws its road-name bubbles and pins at the phone's density whatever dpi we ask for, so, as in
 * [GmapsDashRenderer], [surface] is [crop] times [scale] (phone dpi / the dash's 160) and each frame is shrunk back.
 */
class WazeDashRenderer(private val display: DisplayModel, scale: Float, puck: DashSpot) : DashFrameSource, Closeable {
    /** Where the dash frame sits in Waze's view (dash pixels). */
    private val crop = WazeFraming.crop(display.width, display.height, puck)
    val surfaceWidth = (crop.width * scale).roundToInt()
    val surfaceHeight = (crop.height * scale).roundToInt()
    private val thread = HandlerThread("waze-dash-capture").apply { start() }
    private val handler = Handler(thread.looper)
    private val reader = ImageReader.newInstance(surfaceWidth, surfaceHeight, PixelFormat.RGBA_8888, 2)
    private val srcRect = Rect(
        (crop.left * scale).roundToInt(),
        (crop.top * scale).roundToInt(),
        ((crop.left + display.width) * scale).roundToInt(),
        ((crop.top + display.height) * scale).roundToInt(),
    )
    private val dstRect = Rect(0, 0, display.width, display.height)
    private val shrink = Paint(Paint.FILTER_BITMAP_FLAG)
    private val hud = DashHud()
    private val lock = Any()
    private var scratch: Bitmap? = null // ImageReader rows may be wider than the surface (row stride padding)
    private val frame = createBitmap(display.width, display.height)
    private val frameCanvas = Canvas(frame)
    private val frameIds = MutableStateFlow(0L)
    private var jpegFrameId = -1L
    private var jpeg: ByteArray? = null
    private val jpegOut = ByteArrayOutputStream(64 * 1024)
    private var cards = DashCards()

    /** Where Waze draws. */
    val surface: Surface get() = reader.surface

    override val frames: StateFlow<Long> = frameIds

    init {
        reader.setOnImageAvailableListener({ r -> r.acquireLatestImage()?.use(::copyFrame) }, handler)
    }

    fun updateCards(change: (DashCards) -> DashCards) {
        synchronized(lock) {
            val next = change(cards)
            if (next == cards) return
            cards = next
        }
        handler.post { synchronized(lock) { composeFrame() } }
    }

    override fun captureJpeg(): ByteArray? = synchronized(lock) {
        val id = frameIds.value
        if (id == 0L) return null
        if (id != jpegFrameId) {
            jpegOut.reset()
            frame.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, jpegOut)
            jpeg = jpegOut.toByteArray()
            jpegFrameId = id
        }
        jpeg
    }

    private fun copyFrame(image: Image) {
        val plane = image.planes[0]
        val rowPixels = plane.rowStride / plane.pixelStride
        synchronized(lock) {
            val src = scratch?.takeIf { it.width == rowPixels } ?: createBitmap(rowPixels, surfaceHeight).also { scratch = it }
            src.copyPixelsFromBuffer(plane.buffer)
            composeFrame()
        }
    }

    /** Waze's frame + cards into [frame]; caller holds [lock]. */
    private fun composeFrame() {
        val src = scratch ?: return
        frameCanvas.drawBitmap(src, srcRect, dstRect, shrink)
        hud.drawCards(frameCanvas, cards)
        frameIds.value++
    }

    override fun close() {
        // Let an in-flight copyFrame finish first: reading an Image whose reader is closed throws on the capture thread.
        reader.setOnImageAvailableListener(null, null)
        thread.quitSafely()
        thread.join()
        reader.close()
    }

    private companion object {
        const val JPEG_QUALITY = 30 // same as DashMapRenderer: the BT link is the bottleneck
    }
}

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
 * The dash map when the patched Google Maps draws it: Maps renders into [surface], the dash cards (bike stats) are
 * drawn over each frame and it goes out as JPEG, like [WazeDashRenderer]'s. Safe from any thread.
 *
 * Maps draws at the phone's density whatever dpi we ask for, so [surface] is the dash size times [scale] (phone dpi
 * / the dash's 160) and each frame is shrunk back: the map then looks as it does on the phone, not 2-3x too big.
 */
class GmapsDashRenderer(private val display: DisplayModel, scale: Float, puck: DashSpot) : DashFrameSource, Closeable {
    /** Maps' surface size and where the dash frame sits in it (dash pixels), so its arrow sits on [puck]. */
    private val crop = GmapsFraming.crop(display.width, display.height, puck)
    private val thread = HandlerThread("gmaps-dash-capture").apply { start() }
    private val handler = Handler(thread.looper)

    val surfaceWidth = (crop.width * scale).roundToInt()
    val surfaceHeight = (crop.height * scale).roundToInt()

    // Maps's EGL config renders RGBX; an RGBA reader throws on the first frame (format mismatch).
    private val reader = ImageReader.newInstance(surfaceWidth, surfaceHeight, PixelFormat.RGBX_8888, 2)

    // the dash's frame out of Maps' bigger surface (rows may also be wider: stride padding)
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

    /** Where Maps draws. */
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
            src.setHasAlpha(false) // the X byte is not alpha
            composeFrame()
        }
    }

    /** Maps' frame, shrunk to the dash, + cards into [frame]; caller holds [lock]. */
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

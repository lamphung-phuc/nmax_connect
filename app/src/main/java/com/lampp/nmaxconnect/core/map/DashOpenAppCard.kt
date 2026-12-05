package com.lampp.nmaxconnect.core.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ImageSpan
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.protocol.tft.DisplayModel
import java.io.ByteArrayOutputStream

/**
 * The dash's frame while there is no position to draw a map around: wordmark and [message] ("Open the app to start
 * navigating" without location, "Waiting for GPS" before the first fix) instead of a map stuck on the world view.
 */
internal fun dashOpenAppCard(context: Context, display: DisplayModel, @StringRes message: Int = R.string.dash_open_app): ByteArray =
    dashCard(context, display, R.drawable.ic_wordmark, message, LOGO_WIDTH, tint = true)

/** The dash's frame while the rider has our own trip's map on the phone (the Navigate tab's cast button). */
internal fun dashOsmOnPhoneCard(context: Context, display: DisplayModel): ByteArray =
    dashCard(context, display, R.drawable.ic_wordmark, R.string.dash_osm_on_phone, LOGO_WIDTH, tint = true)

/** The dash's frame while Waze NMAX is the dash map but not navigating: its map stays on the phone until then. */
internal fun dashWazeWaitingCard(context: Context, display: DisplayModel): ByteArray =
    dashCard(context, display, R.drawable.ic_waze_nmax, R.string.dash_waze_waiting, WAZE_LOGO_WIDTH, tint = false)

/** The dash's frame while the rider has Waze NMAX's map on the phone (its Dash/Phone button). */
internal fun dashWazeOnPhoneCard(context: Context, display: DisplayModel): ByteArray =
    dashCard(context, display, R.drawable.ic_waze_nmax, R.string.dash_waze_on_phone, WAZE_LOGO_WIDTH, tint = false)

/** Google Maps NMAX's frame: [message] says why its map isn't on the dash. */
internal fun dashGmapsCard(context: Context, display: DisplayModel, @StringRes message: Int): ByteArray =
    dashCard(context, display, R.drawable.ic_gmaps_nmax, message, GMAPS_LOGO_WIDTH, tint = false)

private fun dashCard(
    context: Context,
    display: DisplayModel,
    @DrawableRes logoRes: Int,
    @StringRes textRes: Int,
    logoWidth: Float,
    tint: Boolean,
): ByteArray {
    val w = display.width
    val h = display.height
    val bitmap = createBitmap(w, h)
    val canvas = Canvas(bitmap)
    canvas.drawColor(Color.BLACK)

    val logo = requireNotNull(ContextCompat.getDrawable(context, logoRes)).mutate()
    if (tint) logo.setTint(Color.WHITE)
    val logoW = (w * logoWidth).toInt()
    val logoH = logoW * logo.intrinsicHeight / logo.intrinsicWidth
    val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = h * TEXT_SIZE
    }
    val margin = h / 10
    // U+FFFC in the string marks where the cast icon (the apps' Dash/Phone button) goes
    val words = SpannableString(context.getString(textRes)).apply {
        val at = indexOf(OBJECT_CHAR)
        if (at >= 0) {
            val size = (text.textSize * CAST_ICON_SIZE).toInt()
            val cast = requireNotNull(ContextCompat.getDrawable(context, R.drawable.ic_cast_dash)).apply { setBounds(0, 0, size, size) }
            setSpan(ImageSpan(cast, ImageSpan.ALIGN_BASELINE), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    val message = StaticLayout.Builder
        .obtain(words, 0, words.length, text, w - 2 * margin)
        .setAlignment(Layout.Alignment.ALIGN_CENTER)
        .build()
    val gap = margin / 3
    // words just above the dash's road bar, logo centred in the space above them (a square icon's padding may run off the top)
    val textTop = h - DashMockup.ROAD_BAR_H.toInt() - gap - message.height
    val top = (textTop - logoH) / 2
    logo.setBounds((w - logoW) / 2, top, (w + logoW) / 2, top + logoH)
    logo.draw(canvas)
    canvas.save()
    canvas.translate(margin.toFloat(), textTop.toFloat())
    message.draw(canvas)
    canvas.restore()

    val out = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
    bitmap.recycle()
    return out.toByteArray()
}

private const val LOGO_WIDTH = 0.6f
private const val WAZE_LOGO_WIDTH = 0.35f // square icon with adaptive-icon padding
private const val GMAPS_LOGO_WIDTH = 0.2f // its art fills 79% of the tile, Waze's 47%: this draws them the same size
private const val TEXT_SIZE = 0.08f
private const val CAST_ICON_SIZE = 1f // of the text size
private const val OBJECT_CHAR = '￼'
private const val JPEG_QUALITY = 85

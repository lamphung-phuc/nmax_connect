package com.lampp.nmaxconnect.feature.map.ui.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/** Google-style heading beam: a translucent blue cone whose apex sits at the
 *  location dot (bitmap center) and fans out toward north (0°); rotated by the
 *  device bearing + drawn beneath the dot, it reads like Google's "flashlight"
 *  direction indicator rather than a hard arrow. */
internal fun arrowBitmap(): Bitmap {
    val size = 132
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val cx = size / 2f
    val tipY = 8f
    val path = Path().apply {
        moveTo(cx, cx) // apex at center (under the dot)
        lineTo(cx - 44f, tipY)
        quadTo(cx, tipY - 8f, cx + 44f, tipY)
        close()
    }
    canvas.drawPath(
        path,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            // Issue #289: the beam was hard to see, and the reason was WHERE its opacity sat, not
            // just how much of it there was. A two-stop gradient ran from alpha 150 at the APEX to
            // 0 at the tip - but the apex is underneath the location dot, so the strongest part
            // was hidden and everything actually visible had already faded most of the way out.
            // Three stops instead, holding real opacity across the part that clears the dot and
            // only dying at the very tip, which is how Google's reads (the reporter attached
            // Google's beam as the reference).
            shader = android.graphics.LinearGradient(
                cx, cx, cx, tipY,
                intArrayOf(
                    android.graphics.Color.argb(210, 66, 133, 244),
                    android.graphics.Color.argb(165, 66, 133, 244),
                    android.graphics.Color.argb(0, 66, 133, 244),
                ),
                // 0.30 is roughly where the dot's edge is, so the mid stop is the first thing the
                // eye actually sees; the long run to the tip keeps the soft fade.
                floatArrayOf(0f, 0.30f, 1f),
                android.graphics.Shader.TileMode.CLAMP,
            )
        },
    )
    return bmp
}

/** Navigation puck: a WHITE chevron inside a filled BRIGHT-NAVY circle with a soft drop shadow
 *  and NO white ring (user 2026-07-11: bigger, drop the ring, brighter navy blue). Points up
 *  (north) so `iconRotate(bearing)` aims it down the heading. */
internal fun navPuckBitmap(): Bitmap {
    // 202 = +15% per issue #251 (2026-08-10); the earlier chain was 96 -> 112 -> 136 -> 176.
    val size = 202
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    // Drawn in the original 176-space and scaled whole, so the disc/arrow/shadow proportions the
    // user tuned in July stay byte-identical - only the rendered size grows.
    canvas.scale(size / 176f, size / 176f)
    val cx = 88f
    val cy = 88f
    val r = 65f
    // Soft drop shadow, offset slightly down (blur needs a software canvas - this is one).
    canvas.drawCircle(
        cx, cy + 5f, r,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(70, 0, 0, 0)
            maskFilter = android.graphics.BlurMaskFilter(10f, android.graphics.BlurMaskFilter.Blur.NORMAL)
        },
    )
    // The bright-navy disc - no white ring this time (user call). #1a46e5 = a vivid, deep blue.
    val blue = android.graphics.Color.parseColor("#1a46e5")
    canvas.drawCircle(
        cx, cy, r,
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = blue },
    )
    // Chevron/arrow, centered, pointing up - scaled up with the bigger disc.
    val arrow = Path().apply {
        moveTo(cx, cy - 32f) // tip
        lineTo(cx + 27f, cy + 26f) // bottom-right
        lineTo(cx, cy + 12f) // notch
        lineTo(cx - 27f, cy + 26f) // bottom-left
        close()
    }
    canvas.drawPath(
        arrow,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            style = Paint.Style.FILL
        },
    )
    return bmp
}

/** A Google-style red map pin with a white center dot, anchored at its bottom tip. */
internal fun pinBitmap(): Bitmap {
    val w = 60
    val h = 80
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val cx = w / 2f
    val headR = w * 0.38f
    val headCy = headR + 4f
    val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEA4335.toInt() }
    val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    // Tail: a triangle from the lower edge of the head down to the tip.
    val tail = Path().apply {
        moveTo(cx - headR * 0.72f, headCy + headR * 0.70f)
        lineTo(cx + headR * 0.72f, headCy + headR * 0.70f)
        lineTo(cx, h - 3f)
        close()
    }
    canvas.drawPath(tail, red)
    canvas.drawCircle(cx, headCy, headR, red)
    canvas.drawCircle(cx, headCy, headR * 0.40f, white)
    return bmp
}

/** The parking pin: same silhouette as the search pin, teal head with a bold white "P". */
internal fun parkingBitmap(): Bitmap {
    val w = 60
    val h = 80
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val cx = w / 2f
    val headR = w * 0.38f
    val headCy = headR + 4f
    val teal = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF00897B.toInt() }
    val tail = Path().apply {
        moveTo(cx - headR * 0.72f, headCy + headR * 0.70f)
        lineTo(cx + headR * 0.72f, headCy + headR * 0.70f)
        lineTo(cx, h - 3f)
        close()
    }
    canvas.drawPath(tail, teal)
    canvas.drawCircle(cx, headCy, headR, teal)
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = headR * 1.25f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    canvas.drawText("P", cx, headCy - (text.ascent() + text.descent()) / 2f, text)
    return bmp
}

/** A small traffic-light housing (white-rimmed dark rounded rect + red/amber/green dots) for the
 *  map-drawn signal layer. Sized to read as a recognizable stoplight at a ~0.55 icon scale, z16+. */
internal fun trafficLightBitmap(): Bitmap {
    val w = 30
    val h = 60
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF263238.toInt() }
    c.drawRoundRect(1f, 1f, w - 1f, h - 1f, 8f, 8f, white) // white rim for contrast on any basemap
    c.drawRoundRect(3f, 3f, w - 3f, h - 3f, 6f, 6f, body) // dark housing
    val cx = w / 2f
    val r = 6f
    c.drawCircle(cx, h * 0.26f, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE53935.toInt() })
    c.drawCircle(cx, h * 0.50f, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFB300.toInt() })
    c.drawCircle(cx, h * 0.74f, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF43A047.toInt() })
    return bmp
}

/** A small red stop-sign octagon (white rim + "STOP") for the map-drawn stop layer. */
internal fun stopSignBitmap(): Bitmap {
    val s = 46
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val cx = s / 2f
    val cy = s / 2f
    fun octagon(radius: Float) = Path().apply {
        for (k in 0 until 8) {
            val a = Math.toRadians(22.5 + k * 45)
            val x = cx + radius * Math.cos(a).toFloat()
            val y = cy + radius * Math.sin(a).toFloat()
            if (k == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    c.drawPath(octagon(cx - 1f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }) // rim
    c.drawPath(octagon(cx - 4f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD32F2F.toInt() }) // red field
    val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt(); textSize = 11f; textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    c.drawText("STOP", cx, cy + 4f, label)
    return bmp
}

/** Railway level-crossing marker: dark disc (the traffic-light housing color) with a white
 *  crossbuck X - the "tracks cross here" shorthand, deliberately monochrome so it can't be read
 *  as one of the red/amber regulatory signs. Static OSM road aid (2026-08-08). */
internal fun railCrossingBitmap(): Bitmap {
    val s = 44
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val cx = s / 2f
    c.drawCircle(cx, cx, cx - 1f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }) // rim
    c.drawCircle(cx, cx, cx - 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF263238.toInt() })
    val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt(); strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND; style = Paint.Style.STROKE
    }
    val r = cx * 0.48f
    c.drawLine(cx - r, cx - r, cx + r, cx + r, bar)
    c.drawLine(cx - r, cx + r, cx + r, cx - r, bar)
    return bmp
}

/** Speed-hump marker: white rim, amber warning field, dark bump-on-a-road glyph. Covers OSM
 *  traffic_calming bump/hump/table/cushion - the shapes a driver feels. */
internal fun speedHumpBitmap(): Bitmap {
    val s = 44
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val cx = s / 2f
    c.drawCircle(cx, cx, cx - 1f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }) // rim
    c.drawCircle(cx, cx, cx - 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFB300.toInt() }) // amber
    val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF263238.toInt() }
    // Road line with a filled bump sitting on it.
    c.drawRect(cx - 12f, cx + 5f, cx + 12f, cx + 8f, glyph)
    c.drawArc(android.graphics.RectF(cx - 8f, cx - 5f, cx + 8f, cx + 11f), 180f, 180f, true, glyph)
    return bmp
}

/** Canonical GTFS stop badge: a small blue circle with a white bus glyph, the same marker
 *  language as the ALPR badge but round + transit-blue so it reads as a stop, not a POI. */
internal fun transitStopBitmap(): Bitmap {
    val s = 40
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    val blue = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1A73E8.toInt() } // transit blue
    val cx = s / 2f
    c.drawCircle(cx, cx, cx - 1.5f, white) // rim
    c.drawCircle(cx, cx, cx - 3.5f, blue)
    // Bus glyph in white: body, windshield band, wheels.
    val body = android.graphics.RectF(12f, 11f, 28f, 26f)
    c.drawRoundRect(body, 3.5f, 3.5f, white)
    val band = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = blue.color }
    c.drawRect(14f, 15f, 26f, 20.5f, band) // window band
    c.drawCircle(15.5f, 27.5f, 2.2f, white) // wheels
    c.drawCircle(24.5f, 27.5f, 2.2f, white)
    return bmp
}

/** The compass as a nav button: the column's black circle, a red needle to north, white to south. */
internal fun navCompassBitmap(density: Float): Bitmap {
    val px = (56 * density).toInt()
    val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    val r = px / 2f
    c.drawCircle(r, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF101214.toInt() })
    val half = px * 0.11f; val len = px * 0.27f
    fun tri(tipY: Float, col: Int) = c.drawPath(
        android.graphics.Path().apply { moveTo(r, tipY); lineTo(r - half, r); lineTo(r + half, r); close() },
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col },
    )
    tri(r - len, 0xFFEA4335.toInt()); tri(r + len, 0xFFFFFFFF.toInt())
    c.drawCircle(r, r, px * 0.035f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF101214.toInt() })
    return b
}

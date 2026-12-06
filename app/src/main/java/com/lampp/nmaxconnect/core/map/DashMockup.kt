package com.lampp.nmaxconnect.core.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.PathParser
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import com.lampp.nmaxconnect.core.protocol.tft.DisplayModel
import com.lampp.nmaxconnect.core.settings.DashLook
import com.lampp.nmaxconnect.core.settings.DashMapType
import com.lampp.nmaxconnect.core.settings.DashZoomButtons
import com.lampp.nmaxconnect.ui.theme.TrafficColors
import kotlin.math.roundToInt

/**
 * Preview of the whole dash: the TFT's own chrome for the rider's zoom-buttons choice (status bar, +/- at the left or
 * moved in or none, road bar with an ETA section when the +/- aren't at the left) around the frame [DashHud] paints,
 * over the real map or a stand-in day or night one. Pixel-exact: one unit is one dash pixel, so card spots and sizes
 * in the editor are the dash's own.
 *
 * Measured on a bike photo (2026-11-08) flattened by its four screen corners: the panel is 16:9, so 480 x 272; the
 * frame fills it below the status bar (38 px over a 234 px frame); the road bar covers the frame's bottom 47 px; the
 * zoom buttons sit at x 12..48, + at y 67..98, - at y 115..145 (frame pixels).
 */
internal object DashMockup {
    const val PANEL_H = 272f
    const val ROAD_BAR_H = 47f
    private const val STATUS_DESIGN_H = 38f // the status bar items below are laid out for this height

    /**
     * Everything is drawn straight at [scale] device pixels per dash pixel (the preview's own size on screen), so
     * cards, chrome and the map stay sharp.
     */
    fun render(
        display: DisplayModel,
        cards: DashCards,
        road: String,
        /** The arrival clock the dash shows left of the road when its +/- aren't at the left edge. */
        eta: String,
        night: Boolean,
        look: DashLook = DashLook(),
        scale: Float,
        /**
         * The real map round the preview spot ([DashPreviewMap], [DashPreviewMap.EXTENT] frames across, the rider at
         * its centre); without it the sketch stands in ([sketch]) or, while it loads, bare ground.
         */
        map: Bitmap? = null,
        sketch: Boolean = true,
        mapArrow: Boolean = false,
        /** False: no rider's arrow at all (a thumbnail with a blank map). */
        arrow: Boolean = true,
    ): Bitmap {
        val out = createBitmap((display.width * scale).roundToInt(), (PANEL_H * scale).roundToInt())
        Canvas(out).withScale(scale, scale) {
            draw(this, display, cards, road, eta, night, look, map, sketch = sketch, mapArrow = mapArrow, arrow = arrow)
        }
        return out
    }

    /**
     * [render] onto any [canvas] already scaled to dash pixels (the editor draws straight to the screen, so a drag
     * redraws nothing but the frame); [hud] keeps its paints and glyphs between frames.
     */
    @Suppress("LongParameterList") // render's inputs
    fun draw(
        canvas: Canvas,
        display: DisplayModel,
        cards: DashCards,
        road: String,
        eta: String,
        night: Boolean,
        look: DashLook,
        map: Bitmap?,
        hud: DashHud = DashHud(),
        sketch: Boolean = true,
        /** [map] draws the rider's arrow itself (Waze's picture): no app arrow over it. */
        mapArrow: Boolean = false,
        arrow: Boolean = true,
    ) {
        val puck = cards.layout.puck
        val w = display.width.toFloat()
        val h = display.height.toFloat()
        val top = topH(display)
        val palette = when {
            look.mapType == DashMapType.SATELLITE -> SATELLITE
            night -> NIGHT
            else -> DAY
        }
        canvas.apply {
            drawColor(BLACK)
            drawStatusBar(this, w, top)
            withTranslation(0f, top) {
                withClip(0f, 0f, w, h) {
                    // the map slides with the rider's arrow: its centre (the rider) sits under the arrow
                    val (mapW, mapH) = if (map != null) w * DashPreviewMap.EXTENT to h * DashPreviewMap.EXTENT else w to h
                    withTranslation(puck.x * w - mapW / 2, puck.y * h - mapH / 2) {
                        drawColor(groundColor(palette, map, sketch))
                        if (map != null) {
                            drawBitmap(map, null, RectF(0f, 0f, mapW, mapH), bitmapPaint)
                        } else if (sketch) {
                            drawMap(this, palette, look, w, h)
                        }
                    }
                }
                if (arrow && (!mapArrow || map == null)) hud.drawPuck(this, puck, display.width, display.height)
                hud.drawCards(this, cards, display.width, display.height)
                if (look.zoomButtons != DashZoomButtons.OFF) {
                    withTranslation(if (look.zoomButtons == DashZoomButtons.MIDDLE) MIDDLE_SHIFT else 0f, 0f) { drawZoomButtons(this) }
                }
                drawBottomBar(this, w, display.height.toFloat(), road, eta.takeIf { look.zoomButtons != DashZoomButtons.LEFT })
            }
        }
    }

    /** The dash's status bar: the panel above the frame (38 px over a 234 px frame, 32 over a 240 px one). */
    fun topH(display: DisplayModel) = PANEL_H - display.height

    /** A point on the rendered preview, as fractions of its width and height, in frame pixels. */
    fun toFrame(display: DisplayModel, fx: Float, fy: Float) = PointF(fx * display.width, fy * PANEL_H - topH(display))

    /** A frame pixel as fractions of the rendered preview's width and height. */
    fun toPreview(display: DisplayModel, x: Float, y: Float) = PointF(x / display.width, (y + topH(display)) / PANEL_H)

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WHITE }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val zoomRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFD0D0D4.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        strokeJoin = Paint.Join.ROUND
    }
    private val road = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.SQUARE }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WHITE
        typeface = Typeface.DEFAULT_BOLD
    }
    private val mapIcon: Path = PathParser.createPathFromPathData(
        "M20.5,3l-0.16,0.03L15,5.1 9,3 3.36,4.9c-0.21,0.07 -0.36,0.25 -0.36,0.48V20.5c0,0.28 0.22,0.5 0.5,0.5" +
            "l0.16,-0.03L9,18.9l6,2.1 5.64,-1.9c0.21,-0.07 0.36,-0.25 0.36,-0.48V3.5c0,-0.28 -0.22,-0.5 -0.5,-0.5z" +
            "M15,19l-6,-2.11V5l6,2.11V19z",
    )

    /**
     * Map stand-in: blocks, a few streets, and the road ahead through the centred puck with the route on it, with the
     * rider's traffic sketched in.
     */
    private fun drawMap(c: Canvas, palette: MapPalette, look: DashLook, w: Float, h: Float) {
        c.drawColor(palette.ground)
        fill.color = palette.block
        for (b in BLOCKS) c.drawRect(b, fill)
        road.color = palette.street
        road.strokeWidth = 10f
        c.drawLine(150f, 120f, 480f, 100f, road)
        c.drawLine(380f, 240f, 480f, 150f, road)
        c.drawLine(200f, 200f, 300f, 0f, road)
        val cx = w / 2f

        // the road leans left going up and passes through the puck at mid-height, so the route can ride on it
        fun roadX(y: Float) = cx + ROAD_LEAN * (2 * y / h - 1)
        road.color = palette.mainRoad
        road.strokeWidth = 14f
        c.drawLine(roadX(h), h, roadX(0f), 0f, road)
        road.color = ROUTE_CASING
        road.strokeWidth = 13f
        c.drawLine(cx, h / 2, roadX(0f), 0f, road)
        road.color = ROUTE
        road.strokeWidth = 10f
        c.drawLine(cx, h / 2, roadX(0f), 0f, road)
        if (look.traffic) {
            // slow then jammed ahead, as Google paints the route, so the switch shows what it does
            fun routeAt(t: Float) = (cx + (roadX(0f) - cx) * t) to h / 2 * (1 - t)
            for ((span, color) in listOf(0.25f..0.55f to TrafficColors.Moderate, 0.55f..0.85f to TrafficColors.Heavy)) {
                road.color = color.toArgb()
                val (x0, y0) = routeAt(span.start)
                val (x1, y1) = routeAt(span.endInclusive)
                c.drawLine(x0, y0, x1, y1, road)
            }
        }
    }

    /** No map and no sketch: the plain ground of the real map's day tiles, so a blank map reads as the same map. */
    private fun groundColor(palette: MapPalette, map: Bitmap?, sketch: Boolean) =
        if (map == null && !sketch && palette === DAY) TILE_GROUND_DAY else palette.ground

    private class MapPalette(val ground: Int, val block: Int, val street: Int, val mainRoad: Int)

    private val BLOCKS = listOf(RectF(250f, 150f, 300f, 185f), RectF(390f, 70f, 450f, 105f), RectF(230f, 20f, 290f, 60f))

    /** Status bar items as on the bike, kept on the white rule at the bar's bottom for any [top] height. */
    private fun drawStatusBar(c: Canvas, w: Float, top: Float) = c.withTranslation(0f, top - STATUS_DESIGN_H) {
        drawStatusItems(this, w)
    }

    private fun drawStatusItems(c: Canvas, w: Float) {
        text.textSize = 32f
        c.drawText("7:56", 20f, 31f, text)
        c.withTranslation(98f, 5f) { withScale(26f / 24f, 26f / 24f) { drawPath(mapIcon, white) } }
        c.drawRoundRect(170f, 8f, 198f, 26f, 4f, 4f, white) // message bubble
        c.drawPath(Path().apply { moveTo(174f, 25f); lineTo(174f, 32f); lineTo(181f, 25f); close() }, white)
        fill.color = DARK
        for (i in 0..2) c.drawCircle(177f + i * 7f, 17f, 2f, fill)
        for (i in 0..4) c.drawRect(207f + i * 6.5f, 24f - i * 4.5f, 211.5f + i * 6.5f, 30f, white)
        c.drawRect(252f, 3f, 258f, 6f, white)
        c.drawRoundRect(248f, 6f, 262f, 31f, 2f, 2f, outline)
        c.drawRect(251f, 21f, 259f, 28f, white)
        c.drawRoundRect(278f, 8f, 306f, 30f, 3f, 3f, white)
        text.textSize = 13f
        text.color = DARK
        text.textAlign = Paint.Align.CENTER
        c.drawText("App", 292f, 24f, text)
        fill.color = 0xFF1AA7C4.toInt()
        c.drawRoundRect(440f, 6f, 468f, 32f, 4f, 4f, fill)
        text.textSize = 24f
        c.drawText("T", 454f, 28f, text)
        text.color = WHITE
        text.textAlign = Paint.Align.LEFT
        c.drawRect(0f, STATUS_DESIGN_H - 2.5f, w, STATUS_DESIGN_H, white)
    }

    /** The dash's zoom buttons: dark triangles with a light rim at the left edge, + up, − down, white signs. */
    private fun drawZoomButtons(c: Canvas) {
        val plus = Path().apply { moveTo(30f, 67f); lineTo(48f, 98f); lineTo(12f, 98f); close() }
        val minus = Path().apply { moveTo(12f, 115f); lineTo(48f, 115f); lineTo(30f, 145f); close() }
        for (p in listOf(plus, minus)) {
            fill.color = ZOOM_FILL
            c.drawPath(p, fill)
            c.drawPath(p, zoomRim)
        }
        fill.color = WHITE
        c.drawRect(23f, 86f, 37f, 89f, fill) // +, in the triangle's lower half
        c.drawRect(28.5f, 80.5f, 31.5f, 94.5f, fill)
        c.drawRect(23f, 122f, 37f, 125f, fill) // −, in the triangle's upper half
    }

    /**
     * The dark current-road bar across the bottom. With the +/- moved in (Middle) or gone (Off) the dash puts the
     * arrival clock [eta] in a section from the left edge to where Middle's +/- start; the road name centres in the rest.
     */
    private fun drawBottomBar(c: Canvas, w: Float, h: Float, roadName: String, eta: String?) {
        val barTop = h - ROAD_BAR_H
        val baseline = barTop + ROAD_BAR_H / 2 + 9f
        fill.color = ROAD_BAR
        c.drawRect(0f, barTop, w, h, fill)
        text.textSize = 26f
        text.typeface = Typeface.DEFAULT_BOLD
        val roadLeft = if (eta == null) 0f else ETA_W
        if (eta != null) {
            fill.color = ETA_FILL
            c.drawRect(0f, barTop, ETA_W, h, fill)
            c.drawText(eta, (ETA_W - text.measureText(eta)) / 2, baseline, text)
        }
        val label = "▲ $roadName"
        c.drawText(label, roadLeft + (w - roadLeft - text.measureText(label)) / 2, baseline, text)
    }

    private const val TILE_GROUND_DAY = 0xFFF2F3F5.toInt() // the light grey of the day map tiles' land
    private val DAY = MapPalette(0xFFECE8E0.toInt(), 0xFFD5D1CA.toInt(), WHITE, WHITE)
    private val NIGHT = MapPalette(0xFF2A2E35.toInt(), 0xFF353A42.toInt(), 0xFF4A505A.toInt(), 0xFF8A9099.toInt())
    private val SATELLITE = MapPalette(0xFF3E4A34.toInt(), 0xFF6B6760.toInt(), 0xFF8A8780.toInt(), 0xFFA9A69E.toInt())

    // Image type 0 puts the +/- further in, at x 137..173 (bike photo 2026-10-25), at the same height as type 3's.
    private const val MIDDLE_SHIFT = 125f
    private const val ETA_W = 12f + MIDDLE_SHIFT // the bar's ETA section ends where Middle's +/- begin
    private const val ROUTE = 0xFF6AE4FB.toInt() // same as DashMapRenderer's route
    private const val ROUTE_CASING = 0xFF1F5C80.toInt()
    private const val ROAD_LEAN = 20f
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF000000.toInt()
    private const val DARK = 0xFF2A2A2A.toInt()

    // Colours from the night photo with its ~3x exposure divided out.
    private const val ROAD_BAR = 0xFF141C26.toInt()
    private const val ZOOM_FILL = 0xFF3A3A44.toInt()
    private const val ETA_FILL = 0xFF263240.toInt()
}

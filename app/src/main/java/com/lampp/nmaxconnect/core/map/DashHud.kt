package com.lampp.nmaxconnect.core.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalPolice
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Traffic
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.core.graphics.PathParser
import androidx.core.graphics.withRotation
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import com.lampp.nmaxconnect.core.navigation.BarPart
import com.lampp.nmaxconnect.core.navigation.BarPiece
import com.lampp.nmaxconnect.core.protocol.ccu.LocalRecord
import com.lampp.nmaxconnect.core.settings.BarDirection
import com.lampp.nmaxconnect.core.settings.DashCardDesign
import com.lampp.nmaxconnect.core.settings.DashCardStyle
import com.lampp.nmaxconnect.core.settings.DashItem
import com.lampp.nmaxconnect.core.settings.DashLayout
import com.lampp.nmaxconnect.core.settings.DashSpot
import com.lampp.nmaxconnect.core.settings.DashStat
import com.lampp.nmaxconnect.core.settings.DashZoomButtons
import com.lampp.nmaxconnect.core.settings.SpeedCorner
import com.lampp.nmaxconnect.core.settings.StatLayout
import com.lampp.nmaxconnect.core.settings.TachStyle
import com.lampp.nmaxconnect.core.settings.ThenSide
import com.lampp.nmaxconnect.core.settings.TripPart
import com.lampp.nmaxconnect.core.settings.window
import com.lampp.nmaxconnect.feature.map.core.model.ManeuverType
import com.lampp.nmaxconnect.feature.map.service.NavGlyphs
import com.lampp.nmaxconnect.ui.theme.TrafficColors
import com.lampp.nmaxconnect.ui.theme.appColorSchemeOf
import kotlin.math.abs

/**
 * Next turn as drawn into the frame: TFT turn icon code (docs/bike-protocol.md §3.3), "120 m", next street, and the
 * turn right after it ([thenIcon], with its [thenLabel] "Then") when it follows closely.
 */
data class DashGuidance(
    val icon: Int,
    val distance: String,
    val street: String,
    val thenIcon: Int? = null,
    val thenLabel: String = "",
    /** The navigation app's own picture of the turn, drawn instead of [icon]'s arrow when set. */
    val arrow: Bitmap? = null,
    /** Its picture of the next turn, instead of [thenIcon]'s arrow. */
    val thenArrow: Bitmap? = null,
)

/** The rest of the trip, already worded for the rider: "9 min", "3.5 km", "22:58". */
data class DashTrip(val timeLeft: String, val distanceLeft: String, val arrival: String)

/** What an alert-rail row warns of, each with its own icon. */
enum class AlertKind {
    SPEED_CAMERA, RED_LIGHT_CAMERA, PENALTY_CAMERA, TRAFFIC_LIGHT, POLICE, LIMIT_CHANGE, BUMP, SCHOOL, AVERAGE_ZONE, OTHER,
}

/**
 * An alert-rail row: the icon, "300 m" to it (or left in an average-speed zone), and a value such as a new limit;
 * [icon] is the app's own picture (Waze's alerter icon), drawn instead of [kind]'s.
 */
data class DashAlert(val kind: AlertKind, val distance: String, val value: String? = null, val icon: Bitmap? = null) {
    // preview renders are cached by toString, and a Bitmap's own string changes every run
    override fun toString() = "DashAlert($kind, $distance, $value, ${icon?.run { "${width}x$height" }})"
}

/** A lane, left to right: its one arrow (a single bit of Waze's lane mask) and whether to ride in it. */
data class DashLane(val arrow: Int, val recommended: Boolean)

/** Everything [DashHud] draws over the map: the rider's [layout] and the live values. */
data class DashCards(
    val layout: DashLayout = DashLayout(),
    /** Null while not guiding: no turn card then. */
    val turn: DashGuidance? = null,
    /** Null while not guiding: no trip card then. */
    val trip: DashTrip? = null,
    /** Null draws "--" for every stat (the CCU isn't linked). */
    val stats: LocalRecord? = null,
    /** GPS speed; null draws "--". */
    val speedKmh: Int? = null,
    /** The trip bar (ridden, clear, jams); null while not guiding: no traffic card then. */
    val traffic: List<BarPiece>? = null,
    /** Null: no sign. */
    val speedLimitKmh: Int? = null,
    /** Over the rider's threshold: the sign turns red. */
    val overspeed: Boolean = false,
    /** Nearest first; empty: no rail. */
    val alerts: List<DashAlert> = emptyList(),
    /** Empty: no lane card. */
    val lanes: List<DashLane> = emptyList(),
    val palette: DashPalette = DashPalette.DEFAULT,
    /** Waze's icons for the layout's double-press reports, drawn beside the dash's + and −; null: none. */
    val reportIcons: DashReportIcons? = null,
    /** Labels for the tachometer stats tiles; [DashTachometer.Labels.NONE] when tachometer is off. */
    val tachLabels: DashTachometer.Labels = DashTachometer.Labels.NONE,
)

/** Waze's pictures of the reports a double press of the dash's + / − drops; null: that button drops none. */
data class DashReportIcons(val zoomIn: Bitmap?, val zoomOut: Bitmap?) {
    // preview renders are cached by toString (the look names the reports), and a Bitmap's own string changes every run
    override fun toString() = "DashReportIcons(${zoomIn != null}, ${zoomOut != null})"
}

/**
 * Card colours, from the app's theme ([of]): cards are the scheme's raised surface with its text colour, the turn
 * card is its primary with onPrimary, as the navigation banner. [positive] is Google's on-time green for that light.
 */
data class DashPalette(
    val card: Int,
    val onCard: Int,
    /** A hairline round each card, so a light card still stands off a light map. */
    val edge: Int,
    val accent: Int,
    val onAccent: Int,
    val positive: Int,
    /** Every card's corner radius, frame pixels. */
    val radius: Float = 10f,
    /** Null: the system font. */
    val font: DashFont? = null,
    /**
     * Waze's look: a round dark speedometer (red when over the limit) instead of the speed card, and the trip card
     * as Waze's bottom bar (arrival on top in the card's ink, "12 min • 3.6 km" under it).
     */
    val waze: Boolean = false,
    /** The turn card's street line; null: [onAccent]. */
    val street: Int? = null,
    /** The turn card's "Then" tab; null: [accent]. */
    val thenCard: Int? = null,
) {
    companion object {
        val DEFAULT = DashPalette(
            card = 0xF01E2433.toInt(),
            onCard = 0xFFFFFFFF.toInt(),
            edge = 0xFF44474E.toInt(),
            accent = GMAPS_TURN,
            onAccent = 0xFFFFFFFF.toInt(),
            positive = 0xFF81C995.toInt(),
            thenCard = GMAPS_THEN,
        )

        fun of(scheme: ColorScheme, dark: Boolean) = DashPalette(
            // light: the scheme's whitest surface, as Google's cards over a light map; dark: a raised surface
            card = (if (dark) scheme.surfaceContainerHigh else scheme.surfaceContainerLowest).copy(alpha = CARD_ALPHA).toArgb(),
            onCard = scheme.onSurface.toArgb(),
            edge = scheme.outlineVariant.toArgb(),
            // the turn card is Google Maps' guidance green in light and dark alike
            accent = GMAPS_TURN,
            onAccent = 0xFFFFFFFF.toInt(),
            positive = if (dark) 0xFF81C995.toInt() else 0xFF188038.toInt(),
            thenCard = GMAPS_THEN,
        )

        /**
         * Waze's own tokens (Waze 5.24 resources): cards `background_default` with `content_default` text and a
         * `hairline` edge, `safe` green, 16 dp alerter corners; the turn card is Waze's nav bar (black, white distance,
         * blue street, the "and then" strip a step lighter), always dark.
         */
        fun waze(dark: Boolean, font: DashFont?) = DashPalette(
            card = if (dark) 0xF0202124.toInt() else 0xF0FFFFFF.toInt(),
            onCard = if (dark) 0xFFE8EAED.toInt() else 0xFF202124.toInt(),
            edge = if (dark) 0xFF55595E.toInt() else 0xFFD5D7DB.toInt(),
            accent = 0xFF000000.toInt(),
            onAccent = 0xFFFFFFFF.toInt(),
            positive = if (dark) 0xFF1EE592.toInt() else 0xFF1BAB50.toInt(),
            radius = 16f,
            font = font,
            waze = true,
            street = 0xFF4DB6F7.toInt(),
            thenCard = 0xFF242526.toInt(),
        )

        /** [style]'s cards in [design] over a [darkMap]: AUTO goes dark on a dark or satellite map. */
        fun of(context: Context, style: DashCardStyle, darkMap: Boolean, design: DashCardDesign = DashCardDesign.STANDARD): DashPalette {
            val dark = when (style) {
                DashCardStyle.AUTO -> darkMap
                DashCardStyle.LIGHT -> false
                DashCardStyle.DARK -> true
            }
            return when (design) {
                DashCardDesign.STANDARD -> of(appColorSchemeOf(context, dark), dark)
                DashCardDesign.WAZE -> waze(dark, DashFont.waze(context))
            }
        }

        // Google Maps 26.45 res/values: nav_turn_card_step_background, nav_turn_card_next_step_background (no night override)
        private const val GMAPS_TURN = 0xFF00654F.toInt()
        private const val GMAPS_THEN = 0xFF00513E.toInt()
        private const val CARD_ALPHA = 0.94f // a hint of the map through the card, never enough to hurt reading
    }
}

/** The cards' two weights of one typeface. */
class DashFont(val regular: Typeface, val bold: Typeface) {
    companion object {
        private val HOSTS = listOf("com.waze", "com.chisadin.wazemod")

        @Volatile private var cached: DashFont? = null

        /**
         * Waze's Proxima Nova, read from the installed Waze (never bundled: it is Waze's licence); null when no host
         * is installed, so the cards keep the system font.
         */
        fun waze(context: Context): DashFont? = cached ?: HOSTS.firstNotNullOfOrNull { host ->
            runCatching {
                val res = context.createPackageContext(host, 0).resources
                fun font(name: String) = res.getFont(res.getIdentifier(name, "font", host))
                DashFont(font("proximanova_regular"), font("proximanova_bold"))
            }.getOrNull()
        }?.also { cached = it }
    }
}

/**
 * Paints the rider's position and the floating cards (next turn like the app's navigation banner, trip, bike stats,
 * GPS speed) onto each frame, each at its [DashSpot] and size.
 *
 * The cards are one set: the same margin, padding and corners, two-line cards [CARD_H] tall, and three text roles
 * (display for the numbers that matter, body for names and values, label for small captions). Colours are map paint,
 * not app UI (no Material theme on the dash).
 */
internal class DashHud {
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val turnPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = EDGE
    }
    private val display = text(DISPLAY, bold = true)
    private val displayCentred = text(DISPLAY, bold = true, centred = true)
    private val body = text(BODY)
    private val bodyBold = text(BODY, bold = true)
    private val bodyCentred = text(BODY, centred = true)
    private val label = text(LABEL)
    private val labelCentred = text(LABEL, centred = true)
    private val tripTime = text(DISPLAY, bold = true, centred = true)
    private val street = text(BODY)
    private val inks = listOf(display, displayCentred, body, bodyBold, bodyCentred, label, labelCentred)
    private var radius = RADIUS
    private var font: DashFont? = null
    private val boldInks by lazy { setOf(display, displayCentred, bodyBold, tripTime, signNumber) }
    private var glyphTint: PorterDuffColorFilter? = null
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val signNumber = text(DISPLAY, bold = true, centred = true)
    private val signRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SIGN_RED }
    private val signFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dialRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = DIAL_RIM
        style = Paint.Style.STROKE
        strokeWidth = DIAL_RIM_W
    }
    private val alertIcons = ALERT_ICONS.mapValues { (_, icon) ->
        icon.first.androidPath() to Paint(Paint.ANTI_ALIAS_FLAG).apply { color = icon.second }
    }
    private val laneArrow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = LANE_STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val puckFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1A73E8.toInt() }
    private val puckStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f
        strokeJoin = Paint.Join.ROUND
    }
    private val puck = Path().apply {
        moveTo(0f, -13f); lineTo(10f, 11f); lineTo(0f, 5f); lineTo(-10f, 11f); close()
    }
    private val statIcons = STAT_ICONS.mapValues { (_, icon) ->
        PathParser.createPathFromPathData(icon.path) to Paint(Paint.ANTI_ALIAS_FLAG).apply { color = icon.color }
    }
    private val glyphs = HashMap<ManeuverType, Bitmap>()
    private val jamPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barPuckRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WHITE }
    private val barArrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WHITE }
    private val barArrow = Path().apply { // Google's puck: a white arrow pointing along the bar
        moveTo(3.5f, 0f); lineTo(-2.5f, -3.5f); lineTo(-1f, 0f); lineTo(-2.5f, 3.5f); close()
    }

    /**
     * Track-up camera: the GPS position is at [spot] (the camera's focal point), heading up. [w] x [h] is the frame in
     * dash pixels, for a canvas scaled up from them (the sharp preview).
     */
    fun drawPuck(canvas: Canvas, spot: DashSpot, w: Int = canvas.width, h: Int = canvas.height) =
        canvas.withTranslation(w * spot.x, h * spot.y) {
            drawPath(puck, puckFill)
            drawPath(puck, puckStroke)
        }

    /** Each card is drawn at its default size, then scaled into its rect. */
    fun drawCards(canvas: Canvas, cards: DashCards, frameW: Int = canvas.width, frameH: Int = canvas.height) {
        val p = cards.palette
        wear(p)
        if (cards.layout.tachometer) {
            DashTachometer.draw(canvas, cards.stats, cards.tachLabels, frameW, frameH, cards.layout.tachStyle, cards.speedKmh)
        }
        if (!cards.layout.tachometer || cards.layout.tachStyle == TachStyle.STRIP) {
            cards.reportIcons?.let { drawReportIcons(canvas, cards.layout.look.zoomButtons, it) }
        }
        for ((item, r) in cardRects(frameW, frameH, cards)) {
            ink(if (item == DashItem.TURN) p.onAccent else p.onCard)
            val (w, h) = baseSize(item, cards)
            canvas.withTranslation(r.left, r.top) {
                withScale(r.width() / w, r.height() / h) { drawItem(this, item, w, h, cards) }
            }
        }
    }

    private fun drawItem(canvas: Canvas, item: DashItem, w: Float, h: Float, cards: DashCards) {
        val p = cards.palette
        when (item) {
            DashItem.TURN -> drawTurn(canvas, w, cards.turn!!, thenIcon(cards), cards.layout.turnThenSide)
            DashItem.TRIP -> drawTrip(canvas, w, cards.trip!!, cards.layout.tripParts, p.waze)
            DashItem.STATS -> drawStats(canvas, w, h, cards)
            DashItem.SPEED -> if (p.waze) drawSpeedometer(canvas, w, h, cards) else drawSpeed(canvas, w, cards.speedKmh)
            DashItem.LIMIT -> drawSpeedLimit(canvas, w, cards.speedLimitKmh!!, cards.overspeed)
            DashItem.ALERTS -> drawAlerts(canvas, w, h, cards.alerts)
            DashItem.LANES -> drawLanes(canvas, w, cards.lanes, p.onCard)
            DashItem.TRAFFIC -> if (cards.layout.trafficBar == BarDirection.VERTICAL) {
                // the horizontal bar turned a quarter left: start at the bottom, destination at the top
                canvas.withTranslation(0f, h) { withRotation(-90f) { drawTraffic(this, h, cards.traffic!!) } }
            } else {
                drawTraffic(canvas, w, cards.traffic!!)
            }
        }
    }

    /** Each report's icon on a card-coloured disc just right of its button (+ at frame y 67..98, − at 115..145). */
    private fun drawReportIcons(canvas: Canvas, buttons: DashZoomButtons, icons: DashReportIcons) {
        if (buttons == DashZoomButtons.OFF) return
        val cx = (if (buttons == DashZoomButtons.MIDDLE) ZOOM_MIDDLE_SHIFT else 0f) + REPORT_X
        for ((icon, cy) in listOf(icons.zoomIn to ZOOM_IN_Y, icons.zoomOut to ZOOM_OUT_Y)) {
            if (icon == null) continue
            canvas.drawCircle(cx, cy, REPORT_R, cardPaint)
            canvas.drawCircle(cx, cy, REPORT_R, edgePaint)
            val s = REPORT_ICON / maxOf(icon.width, icon.height)
            val hw = icon.width * s / 2
            val hh = icon.height * s / 2
            canvas.drawBitmap(icon, null, RectF(cx - hw, cy - hh, cx + hw, cy + hh), bitmapPaint.apply { colorFilter = null })
        }
    }

    private var glyphTintColor = 0

    /** Paints take [p]'s colours, corners and font. */
    private fun wear(p: DashPalette) {
        cardPaint.color = p.card
        edgePaint.color = p.edge
        turnPaint.color = p.accent
        thenPaint.color = p.thenCard ?: p.accent
        street.color = p.street ?: p.onAccent
        tripTime.color = if (p.waze) p.onCard else p.positive
        radius = p.radius
        if (p.font !== font) setFont(p.font)
        street.typeface = if (p.waze) font?.bold ?: Typeface.DEFAULT_BOLD else font?.regular ?: Typeface.DEFAULT
        if (glyphTint == null || glyphTintColor != p.onAccent) {
            glyphTint = PorterDuffColorFilter(p.onAccent, PorterDuff.Mode.SRC_IN)
            glyphTintColor = p.onAccent
        }
    }

    private fun setFont(f: DashFont?) {
        font = f
        for (paint in inks + listOf(tripTime, signNumber)) {
            val bold = paint in boldInks // a loaded font file can report a plain style, so not paint.typeface.isBold
            paint.typeface = if (bold) f?.bold ?: Typeface.DEFAULT_BOLD else f?.regular ?: Typeface.DEFAULT
        }
    }

    private fun ink(color: Int) = inks.forEach { it.color = color }

    /**
     * The navigation banner in small: glyph on the left, distance over the street. A close next turn hangs under it as
     * a "Then" tab ([then]; null when hidden or far), under the [side] corner: right by default, clear of the dash's
     * + button when the card sits top left.
     */
    private fun drawTurn(canvas: Canvas, w: Float, g: DashGuidance, then: Int?, side: ThenSide) {
        if (then != null) {
            val left = if (side == ThenSide.LEFT) 0f else w - THEN_W
            val right = left + THEN_W
            canvas.drawRoundRect(left, CARD_H - radius, right, CARD_H + THEN_H, radius, radius, thenPaint)
            canvas.drawText(g.thenLabel, left + PAD, CARD_H + THEN_H - PAD, label)
            val cy = CARD_H + THEN_H / 2
            val thenBox = RectF(right - THEN_GLYPH, cy - THEN_GLYPH / 2, right, cy + THEN_GLYPH / 2)
            if (g.thenArrow != null) {
                drawArrow(canvas, g.thenArrow, thenBox)
            } else {
                canvas.drawBitmap(glyph(then), null, thenBox, glyphPaint())
            }
        }
        // the card over the tab's top, so a lighter Waze tab only shows below it
        canvas.drawRoundRect(0f, 0f, w, CARD_H, radius, radius, turnPaint)
        val box = RectF(0f, (CARD_H - GLYPH) / 2, GLYPH, (CARD_H + GLYPH) / 2)
        if (g.arrow != null) {
            drawArrow(canvas, g.arrow, box)
        } else {
            canvas.drawBitmap(glyph(g.icon), null, box, glyphPaint())
        }
        canvas.drawText(g.distance, TURN_TEXT_X, FIRST_LINE, display)
        val name = TextUtils.ellipsize(g.street, street, w - PAD - TURN_TEXT_X, TextUtils.TruncateAt.END)
        canvas.drawText(name, 0, name.length, TURN_TEXT_X, SECOND_LINE, street)
    }

    /**
     * The app's arrow in the middle 80 % of [box] (NavGlyphs' arrow fills about 60 % of its square, Waze's about
     * 70 %). A picture with clear corners is an arrow shape and takes the card's onPrimary like ours; an opaque one is
     * drawn as it is.
     */
    private fun drawArrow(canvas: Canvas, arrow: Bitmap, box: RectF) {
        val inset = box.width() * ARROW_INSET
        box.inset(inset, inset)
        val shape = Color.alpha(arrow.getPixel(0, 0)) == 0
        canvas.drawBitmap(arrow, null, box, if (shape) glyphPaint() else bitmapPaint.apply { colorFilter = null })
    }

    /** The white NavGlyphs arrows in the turn card's onPrimary. */
    private fun glyphPaint() = bitmapPaint.apply { colorFilter = glyphTint }

    /** NavGlyphs' arrow fills about the middle 60 % of its square, so squares are drawn larger than the arrow. */
    private fun glyph(icon: Int): Bitmap {
        val type = maneuverOf(icon)
        return glyphs.getOrPut(type) { NavGlyphs.bitmap(type, GLYPH_PX, background = 0) }
    }

    /**
     * Google's trip line: time left in green, then distance left and arrival time. Of the [parts] the rider kept, the
     * first is the big line and the rest share the small one; a lone part sits in the middle of the card. [waze]:
     * Waze's bottom bar, arrival first.
     */
    private fun drawTrip(canvas: Canvas, w: Float, t: DashTrip, parts: Set<TripPart>, waze: Boolean) {
        canvas.drawRoundRect(0f, 0f, w, CARD_H, radius, radius, cardPaint)
        canvas.drawRoundRect(0f, 0f, w, CARD_H, radius, radius, edgePaint)
        val shown = parts.sortedBy { if (waze && it == TripPart.ARRIVAL) -1 else it.ordinal }
        val text = shown.map {
            when (it) {
                TripPart.TIME -> t.timeLeft
                TripPart.DISTANCE -> t.distanceLeft
                TripPart.ARRIVAL -> t.arrival
            }
        }
        val top = if (shown.first() == TripPart.TIME || waze) tripTime else displayCentred
        val rest = text.drop(1).joinToString(if (waze) " • " else " · ")
        canvas.drawText(text.first(), w / 2, if (rest.isEmpty()) LONE_LINE else FIRST_LINE, top)
        if (rest.isNotEmpty()) canvas.drawText(rest, w / 2, SECOND_LINE, bodyCentred)
    }

    private fun drawStats(canvas: Canvas, w: Float, h: Float, cards: DashCards) {
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, cardPaint)
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, edgePaint)
        val layout = cards.layout
        val cols = statColumns(layout)
        val lefts = statColumnWidths(layout).runningFold(PAD) { x, cw -> x + cw }
        layout.statItems.sorted().forEachIndexed { i, item ->
            val x = lefts[i % cols]
            val y = PAD + (i / cols) * STAT_ROW_H
            val (icon, paint) = statIcons.getValue(item)
            canvas.withTranslation(x, y + (STAT_ROW_H - STAT_ICON) / 2) {
                withScale(STAT_ICON / ICON_GRID, STAT_ICON / ICON_GRID) { drawPath(icon, paint) }
            }
            val value = cards.stats?.let { statValue(item, it, layout.statUnits) } ?: NO_VALUE
            canvas.drawText(value, x + STAT_TEXT_X, y + STAT_BASELINE, bodyBold)
        }
    }

    private fun drawSpeed(canvas: Canvas, w: Float, kmh: Int?) {
        canvas.drawRoundRect(0f, 0f, w, CARD_H, radius, radius, cardPaint)
        canvas.drawRoundRect(0f, 0f, w, CARD_H, radius, radius, edgePaint)
        canvas.drawText(kmh?.toString() ?: NO_VALUE, w / 2, FIRST_LINE, displayCentred)
        canvas.drawText(SPEED_UNIT, w / 2, SECOND_LINE, labelCentred)
    }

    /**
     * Waze's speedometer: a dark round dial with a grey rim and white figures, red when over the limit. With the limit
     * card on, the dial sits in the layout's [SpeedCorner] and the limit sign overlaps it from the opposite corner.
     */
    private fun drawSpeedometer(canvas: Canvas, w: Float, h: Float, cards: DashCards) {
        val r = CARD_H / 2
        val merged = limitOnSpeed(cards)
        val corner = cards.layout.speedCorner
        val left = corner == SpeedCorner.TOP_LEFT || corner == SpeedCorner.BOTTOM_LEFT
        val top = corner == SpeedCorner.TOP_LEFT || corner == SpeedCorner.TOP_RIGHT
        val cx = if (!merged) w / 2 else if (left) r else w - r
        val cy = if (!merged || top) r else h - r
        val over = cards.overspeed
        signFill.color = if (over) ALARMING else DIAL_FACE
        canvas.drawCircle(cx, cy, r, signFill)
        if (!over) canvas.drawCircle(cx, cy, r - DIAL_RIM_W / 2, dialRing)
        ink(WHITE)
        canvas.drawText(cards.speedKmh?.toString() ?: NO_VALUE, cx, cy - r + DIAL_NUMBER, displayCentred)
        canvas.drawText(SPEED_UNIT, cx, cy - r + DIAL_UNIT, labelCentred)
        ink(cards.palette.onCard)
        val limit = cards.speedLimitKmh ?: return
        if (!merged) return
        val badge = limitBadge(cards)
        val bx = cx + if (left) LIMIT_OFFSET else -LIMIT_OFFSET
        val by = cy + if (top) LIMIT_OFFSET else -LIMIT_OFFSET
        canvas.withTranslation(bx - badge / 2, by - badge / 2) {
            withScale(badge / SIGN, badge / SIGN) { drawSpeedLimit(this, SIGN, limit, over) }
        }
    }

    /** A round limit sign: red ring, white face, dark number; over the limit the face turns red, the number white. */
    private fun drawSpeedLimit(canvas: Canvas, w: Float, kmh: Int, over: Boolean) {
        val c = w / 2
        signFill.color = if (over) SIGN_RED else WHITE
        signNumber.color = if (over) WHITE else SIGN_INK
        canvas.drawCircle(c, c, c, signRing)
        canvas.drawCircle(c, c, c - SIGN_RING, signFill)
        canvas.drawText(kmh.toString(), c, c + DISPLAY * 0.36f, signNumber)
    }

    /** One row per alert, nearest on top: its icon, the distance, and a value (new limit, zone speed) after it. */
    private fun drawAlerts(canvas: Canvas, w: Float, h: Float, alerts: List<DashAlert>) {
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, cardPaint)
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, edgePaint)
        alerts.forEachIndexed { i, a ->
            val y = PAD + i * ALERT_ROW_H
            val top = y + (ALERT_ROW_H - ALERT_ICON) / 2
            if (a.icon != null) {
                val s = ALERT_ICON / maxOf(a.icon.width, a.icon.height)
                val iw = a.icon.width * s
                val ih = a.icon.height * s
                val left = PAD + (ALERT_ICON - iw) / 2
                val t = top + (ALERT_ICON - ih) / 2
                canvas.drawBitmap(a.icon, null, RectF(left, t, left + iw, t + ih), bitmapPaint.apply { colorFilter = null })
            } else {
                val (icon, paint) = alertIcons.getValue(a.kind)
                canvas.withTranslation(PAD, top) {
                    withScale(ALERT_ICON / ICON_GRID, ALERT_ICON / ICON_GRID) { drawPath(icon, paint) }
                }
            }
            val text = a.value?.let { "${a.distance} · $it" } ?: a.distance
            val fitted = TextUtils.ellipsize(text, bodyBold, w - 2 * PAD - ALERT_TEXT_X, TextUtils.TruncateAt.END)
            canvas.drawText(fitted, 0, fitted.length, PAD + ALERT_TEXT_X, y + ALERT_BASELINE, bodyBold)
        }
    }

    /** Waze's lane strip: an arrow per lane, the lanes to ride in full ink, the others faded. */
    private fun drawLanes(canvas: Canvas, w: Float, lanes: List<DashLane>, ink: Int) {
        canvas.drawRoundRect(0f, 0f, w, LANE_H, radius, radius, cardPaint)
        canvas.drawRoundRect(0f, 0f, w, LANE_H, radius, radius, edgePaint)
        lanes.forEachIndexed { i, lane ->
            laneArrow.color = if (lane.recommended) ink else (ink and 0x00FFFFFF) or LANE_FADED
            canvas.withTranslation(PAD + (i + 0.5f) * LANE_W, LANE_H / 2 + LANE_STEM) {
                drawLine(0f, 0f, 0f, -LANE_STEM, laneArrow)
                withTranslation(0f, -LANE_STEM) {
                    withRotation(LANE_ANGLES[lane.arrow] ?: 0f) {
                        drawLine(0f, 0f, 0f, -LANE_TIP, laneArrow)
                        drawLine(-LANE_HEAD, -LANE_TIP + LANE_HEAD, 0f, -LANE_TIP, laneArrow)
                        drawLine(LANE_HEAD, -LANE_TIP + LANE_HEAD, 0f, -LANE_TIP, laneArrow)
                    }
                }
            }
        }
    }

    /**
     * Google Maps' trip bar, [len] long, start at the left: the ridden part grey, the road ahead blue with jams in the
     * map's traffic colours, a small gap between pieces, and the blue arrow puck where the rider is.
     */
    private fun drawTraffic(canvas: Canvas, len: Float, pieces: List<BarPiece>) {
        canvas.drawRoundRect(0f, 0f, len, TRAFFIC_H, TRAFFIC_H / 2, TRAFFIC_H / 2, cardPaint)
        canvas.drawRoundRect(0f, 0f, len, TRAFFIC_H, TRAFFIC_H / 2, TRAFFIC_H / 2, edgePaint)
        val start = TRAFFIC_H / 2
        val track = len - TRAFFIC_H
        val top = (TRAFFIC_H - TRACK_H) / 2
        // clear road first, so a jam narrower than its minimum width still draws on top
        for (piece in pieces.sortedBy { it.part != BarPart.CLEAR && it.part != BarPart.PASSED }) {
            jamPaint.color = BAR_COLORS.getValue(piece.part)
            var left = start + piece.from * track + if (piece.from > 0f) BAR_GAP / 2 else 0f
            var right = start + piece.to * track - if (piece.to < 1f) BAR_GAP / 2 else 0f
            val jam = piece.part != BarPart.CLEAR && piece.part != BarPart.PASSED
            if (jam && right - left < TRACK_H) {
                val mid = (left + right) / 2
                left = mid - TRACK_H / 2
                right = mid + TRACK_H / 2
            }
            if (right > left) canvas.drawRoundRect(left, top, right, top + TRACK_H, TRACK_H / 2, TRACK_H / 2, jamPaint)
        }
        val done = pieces.firstOrNull { it.part == BarPart.PASSED }?.to ?: 0f
        canvas.withTranslation(start + done * track, TRAFFIC_H / 2) {
            drawCircle(0f, 0f, PUCK_R, barPuckRing)
            drawCircle(0f, 0f, PUCK_R - PUCK_RING, puckFill)
            drawPath(barArrow, barArrowPaint)
        }
    }

    private class StatIcon(val path: String, val color: Int)

    companion object {
        /** A card's size range against its default, for the editor's resize handle. */
        const val MIN_SCALE = 0.5f
        const val MAX_SCALE = 2.5f

        // Type scale, frame pixels (the dash shows the frame about 1:1 on a ~4" screen).
        private const val DISPLAY = 22f
        private const val BODY = 14f
        private const val LABEL = 12f

        // Shape and spacing: one margin, one padding, one corner radius for every card.

        /** Bottom of the frame hidden under the dash's road bar (DashMockup.ROAD_BAR_H, flattened bike photo). */
        private const val ETA_BAR_H = DashMockup.ROAD_BAR_H
        private const val MARGIN = 4f
        private const val PAD = 6f
        private const val RADIUS = 10f
        private const val EDGE = 1f
        private const val CARD_H = 44f // every two-line card: turn, trip, speed
        private const val FIRST_LINE = 23f // display baseline in a two-line card
        private const val SECOND_LINE = 38f // body / label baseline in a two-line card
        private const val LONE_LINE = 30f // display baseline centred in a two-line card

        private const val TURN_W = 188f // top left by default, ending above the dash's + button (y 67)
        private const val GLYPH = 44f
        private const val ARROW_INSET = 0.1f
        private const val GLYPH_PX = 176 // sharp up to the largest size in the 2x preview
        private const val TURN_TEXT_X = 42f
        private const val THEN_W = 68f
        private const val THEN_H = 20f
        private const val THEN_GLYPH = 28f
        private const val TRIP_W = 116f
        private const val SPEED_W = 52f // as tall as two stat rows
        private const val SIGN = 52f // as tall as two stat rows, so the bottom row lines up
        private const val SIGN_RING = 5f
        private const val SIGN_RED = 0xFFD93025.toInt()
        private const val SIGN_INK = 0xFF2A2A2A.toInt()
        private const val ALARMING = 0xFFFF5252.toInt() // Waze's alarming (Red500)
        private const val DIAL_FACE = 0xFF2B2D31.toInt() // Waze's dial stays dark on a light map
        private const val DIAL_RIM = 0xFF55585E.toInt()
        private const val DIAL_RIM_W = 3f
        private const val DIAL_NUMBER = 26f
        private const val LIMIT_BADGE = 24f // Waze's sign is about half the dial
        private const val LIMIT_OFFSET = 0.8f * CARD_H / 2 // sign centre from the dial's, on each axis: just past its rim
        private const val DIAL_UNIT = 37f
        private const val ALERT_W = 112f
        private const val ALERT_ROW_H = 24f
        private const val ALERT_ICON = 18f

        // the dash's own +/- (DashMockup): x 12..48, shifted 125 for Middle; centres of + and −
        private const val ZOOM_MIDDLE_SHIFT = 125f
        private const val ZOOM_IN_Y = 82.5f
        private const val ZOOM_OUT_Y = 130f
        private const val REPORT_R = 15f
        private const val REPORT_X = 48f + 4f + REPORT_R
        private const val REPORT_ICON = 22f
        private const val ALERT_TEXT_X = 24f
        private const val ALERT_BASELINE = 17f
        private const val LANE_W = 22f
        private const val LANE_H = 36f
        private const val LANE_STEM = 9f
        private const val LANE_TIP = 8f
        private const val LANE_HEAD = 4f
        private const val LANE_STROKE = 2.5f
        private const val LANE_FADED = 0x60000000

        /** Waze's lane bit -> the arrow's turn from straight up, degrees (the U-turn points back down). */
        private val LANE_ANGLES = mapOf(1 to 0f, 2 to -45f, 4 to -90f, 8 to -135f, 16 to 45f, 32 to 90f, 64 to 135f, 128 to -180f)
        private const val STAT_ROW_H = 20f
        private const val STAT_ICON = 14f
        private const val STAT_TEXT_X = 18f
        private const val STAT_BASELINE = 15f
        private const val STAT_GAP = 10f
        private const val ICON_GRID = 24f // Material icon path units
        private const val TRAFFIC_W = 160f // fits between the turn and trip cards at the top
        private const val TRAFFIC_H = 18f
        private const val TRACK_H = 6f
        private const val BAR_GAP = 3f
        private const val PUCK_R = 7.5f
        private const val PUCK_RING = 1.5f
        private val BAR_COLORS = mapOf(
            BarPart.PASSED to TrafficColors.Passed.toArgb(),
            BarPart.CLEAR to TrafficColors.Clear.toArgb(),
            BarPart.MODERATE to TrafficColors.Moderate.toArgb(),
            BarPart.HEAVY to TrafficColors.Heavy.toArgb(),
            BarPart.SEVERE to TrafficColors.Severe.toArgb(),
        )

        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val SPEED_UNIT = "km/h"
        private const val NO_VALUE = "--"
        private const val ROUNDABOUT = 14

        private fun text(size: Float, bold: Boolean = false, centred: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WHITE
            textSize = size
            if (bold) typeface = Typeface.DEFAULT_BOLD
            if (centred) textAlign = Paint.Align.CENTER
        }

        /**
         * Default spots (clamped into the frame, so 0 and 1 mean the edges): turn top left above the dash's zoom
         * buttons, trip top right, stats bottom left right of the buttons, the GPS speed on the right.
         */
        val DEFAULT_SPOTS = mapOf(
            DashItem.TURN to DashSpot(0f, 0f),
            DashItem.TRIP to DashSpot(1f, 0f),
            DashItem.STATS to DashSpot(0.33f, 1f), // right of the dash's - button (x 48, down to y 145)
            DashItem.SPEED to DashSpot(1f, 0.44f),
            DashItem.TRAFFIC to DashSpot(0.58f, 0f), // top, between the turn (ends x 192) and trip (from x 364) cards
            DashItem.LIMIT to DashSpot(1f, 1f),
            DashItem.ALERTS to DashSpot(0.8f, 0.7f), // left of the speed and the sign
            DashItem.LANES to DashSpot(0.5f, 0.22f), // under the traffic bar, right of the turn card
        )

        private val DRAW_ORDER = listOf(
            DashItem.TRAFFIC, DashItem.STATS, DashItem.LANES, DashItem.ALERTS, DashItem.SPEED, DashItem.LIMIT,
            DashItem.TRIP, DashItem.TURN,
        )

        private fun statColumns(layout: DashLayout): Int {
            val n = layout.statItems.size.coerceAtLeast(1)
            return when (layout.statLayout) {
                StatLayout.ROW -> n
                StatLayout.COLUMN -> 1
                StatLayout.GRID -> minOf(2, n)
            }
        }

        /** Values as wide as a stat gets, so a column fits its longest value and doesn't jitter as values change. */
        private val WIDEST = LocalRecord(airCelsius = 188, coolantCelsius = 188, batteryVolts = 18.8f, fuelKmPerL = 100 / 88.8f)
        private val measurePaint = text(BODY, bold = true)

        /** Each column as wide as its widest value, plus a gap before the next column. */
        private fun statColumnWidths(layout: DashLayout): List<Float> {
            val cols = statColumns(layout)
            val shown = layout.statItems.sorted()
            return (0 until cols).map { c ->
                val widest = shown.filterIndexed { i, _ -> i % cols == c }
                    .maxOf { measurePaint.measureText(statValue(it, WIDEST, layout.statUnits)) }
                STAT_TEXT_X + widest + if (c < cols - 1) STAT_GAP else 0f
            }
        }

        /** The "Then" tab's icon, or null when the rider hid it or no turn follows closely. */
        private fun thenIcon(cards: DashCards): Int? = cards.turn?.thenIcon?.takeIf { cards.layout.turnThen }

        /** Waze cards draw the limit sign on the speed card (no card of its own) while the rider shows it. */
        private fun limitOnSpeed(cards: DashCards) =
            cards.palette.waze && DashItem.LIMIT in cards.layout.shown && DashItem.SPEED in cards.layout.shown

        /** The merged sign's size: the limit card's own scale works on it. */
        private fun limitBadge(cards: DashCards) =
            LIMIT_BADGE * (cards.layout.scales[DashItem.LIMIT] ?: 1f).coerceIn(MIN_SCALE, MAX_SCALE)

        /** [item]'s size at scale 1, in frame pixels. */
        fun baseSize(item: DashItem, cards: DashCards): Pair<Float, Float> = when (item) {
            DashItem.TURN -> TURN_W to CARD_H + if (thenIcon(cards) != null) THEN_H else 0f
            DashItem.TRIP -> TRIP_W to CARD_H
            DashItem.STATS -> {
                val layout = cards.layout
                val cols = statColumns(layout)
                val rows = (layout.statItems.size + cols - 1) / cols
                2 * PAD + statColumnWidths(layout).sum() to 2 * PAD + rows * STAT_ROW_H
            }
            DashItem.SPEED -> if (limitOnSpeed(cards)) {
                // the dial and the sign hung off its far corner; the box keeps its size while no limit is known
                val side = CARD_H / 2 + maxOf(CARD_H / 2, LIMIT_OFFSET + limitBadge(cards) / 2)
                side to side
            } else {
                SPEED_W to CARD_H
            }
            DashItem.LIMIT -> SIGN to SIGN
            DashItem.ALERTS -> ALERT_W to 2 * PAD + cards.alerts.size.coerceAtLeast(1) * ALERT_ROW_H
            DashItem.LANES -> 2 * PAD + cards.lanes.size.coerceAtLeast(1) * LANE_W to LANE_H
            DashItem.TRAFFIC -> if (cards.layout.trafficBar == BarDirection.VERTICAL) TRAFFIC_H to TRAFFIC_W else TRAFFIC_W to TRAFFIC_H
        }

        private fun drawn(item: DashItem, cards: DashCards) = item in cards.layout.shown && when (item) {
            DashItem.TURN -> cards.turn != null
            DashItem.TRIP -> cards.trip != null && cards.layout.tripParts.isNotEmpty()
            DashItem.STATS -> cards.layout.statItems.isNotEmpty()
            DashItem.SPEED -> true
            // on Waze cards it rides on the speed card, unless that is hidden
            DashItem.LIMIT -> cards.speedLimitKmh != null && !(cards.palette.waze && DashItem.SPEED in cards.layout.shown)
            DashItem.ALERTS -> cards.alerts.isNotEmpty()
            DashItem.LANES -> cards.lanes.isNotEmpty()
            DashItem.TRAFFIC -> cards.traffic != null
        }

        /**
         * Where each drawn card lands in a [w]×[h] frame, in drawing order (the turn last, on top): its spot is the
         * centre, its size the default times its scale (never past the frame, keeping its shape), kept inside the
         * frame and above the dash's road bar. The editor hit-tests the same rects.
         */
        fun cardRects(w: Int, h: Int, cards: DashCards): Map<DashItem, RectF> = if (!cards.layout.tachometer) {
            fitRects(w, h, cards)
        } else {
            cards.layout.tachStyle.window?.let { win ->
                // the rider's layout in miniature inside the tachometer's map window: same places, cards shrunk alike
                val shrink = minOf(win.w / w, win.h / (h - ETA_BAR_H))
                fitRects(win.w.toInt(), (win.h + ETA_BAR_H).toInt(), cards, shrink).onEach { it.value.offset(win.x, win.y) }
            }.orEmpty()
        }

        /**
         * How a [w]×[h] frame's full-size layout maps onto the tachometer's map window, where [cardRects] draws it in
         * miniature (the cards' spots scale by [Miniature.sx] / [Miniature.sy]); [Miniature.FULL] when drawn full size.
         */
        fun miniature(w: Int, h: Int, layout: DashLayout): Miniature = layout.tachStyle.window?.takeIf { layout.tachometer }?.let {
            Miniature(it.x, it.y, it.w / w, (it.h + ETA_BAR_H) / h)
        } ?: Miniature.FULL

        private fun fitRects(w: Int, h: Int, active: DashCards, shrink: Float = 1f): Map<DashItem, RectF> = buildMap {
            for (item in DRAW_ORDER) {
                if (!drawn(item, active)) continue
                val (bw, bh) = baseSize(item, active)
                val fit = minOf((w - 2 * MARGIN) / bw, (h - ETA_BAR_H - 2 * MARGIN) / bh)
                val scale = minOf((active.layout.scales[item] ?: 1f).coerceIn(MIN_SCALE, MAX_SCALE) * shrink, fit)
                val cw = bw * scale
                val ch = bh * scale
                val spot = active.layout.spots[item] ?: DEFAULT_SPOTS.getValue(item)
                val left = (spot.x * w - cw / 2).coerceIn(MARGIN, w - MARGIN - cw)
                val top = (spot.y * h - ch / 2).coerceIn(MARGIN, h - ETA_BAR_H - MARGIN - ch)
                put(item, RectF(left, top, left + cw, top + ch))
            }
        }

        /**
         * How far to move [item]'s rect [r] (frame pixels) so it snaps, each axis on its own, to the frame's edges or
         * centre (the part above the road bar) or to another card: right beside a neighbour [gap] apart (first), else
         * edges or centres lined up. Null on an axis with nothing within [reach].
         */
        @Suppress("LongParameterList")
        fun snapShift(item: DashItem, r: RectF, w: Int, h: Int, cards: DashCards, gap: Float, reach: Float): Pair<Snap?, Snap?> {
            val others = cardRects(w, h, cards).filterKeys { it != item }.values
            // a neighbour (level with the card on the other axis) first: right beside it wins over any line-up
            val besideX = others.filter { near(it.top..it.bottom, r.top..r.bottom, reach) }.map { it.left..it.right }
            val besideY = others.filter { near(it.left..it.right, r.left..r.right, reach) }.map { it.top..it.bottom }
            val x = snapShift(r.left, r.right, besideLines(besideX, gap), reach)
                ?: snapShift(r.left, r.right, alignLines(MARGIN, w - MARGIN, others.map { it.left..it.right }), reach)
            val y = snapShift(r.top, r.bottom, besideLines(besideY, gap), reach)
                ?: snapShift(r.top, r.bottom, alignLines(MARGIN, h - ETA_BAR_H - MARGIN, others.map { it.top..it.bottom }), reach)
            return x to y
        }

        /**
         * [item] at [scale], held instead at the size where one of its edges meets another card's edge (aligned, or [gap]
         * outside it) when that edge is within [reach] frame pixels of it; null when none is. An edge pinned to the frame
         * doesn't move, so the opposite edge grows twice as fast.
         */
        @Suppress("LongParameterList")
        fun edgeScale(item: DashItem, scale: Float, w: Int, h: Int, cards: DashCards, gap: Float, reach: Float): ScaleSnap? {
            val spot = cards.layout.spots[item] ?: DEFAULT_SPOTS.getValue(item)
            val sized = cards.copy(
                layout = cards.layout.copy(spots = cards.layout.spots + (item to spot), scales = cards.layout.scales + (item to scale)),
            )
            val r = cardRects(w, h, sized)[item] ?: return null
            val (bw, bh) = baseSize(item, sized)
            val others = cardRects(w, h, cards).filterKeys { it != item }.values
            val right = w - MARGIN - PINNED
            val xs = growHits(r.left, r.right, bw, r.left <= MARGIN + PINNED, r.right >= right, others.map { it.left..it.right }, gap)
                .map { it to SnapGuides(it.line, null) }
            val bottom = h - ETA_BAR_H - MARGIN - PINNED
            val ys = growHits(r.top, r.bottom, bh, r.top <= MARGIN + PINNED, r.bottom >= bottom, others.map { it.top..it.bottom }, gap)
                .map { it to SnapGuides(null, it.line) }
            val best = (xs + ys).filter { abs(it.first.move) <= reach }.minByOrNull { abs(it.first.move) }
            return best?.let { (hit, guides) -> ScaleSnap((scale + hit.move / hit.perScale).coerceIn(MIN_SCALE, MAX_SCALE), guides) }
        }

        private const val PINNED = 0.5f // frame px: an edge this close to the frame's is pinned there

        /** ARGB of [item]'s icon on the dash, so app-side samples can match it. */
        fun statIconColor(item: DashStat): Int = STAT_ICONS.getValue(item).color

        fun statValue(item: DashStat, v: LocalRecord, units: Boolean = true): String = statValueOrNull(item, v, units) ?: NO_VALUE

        private fun statValueOrNull(item: DashStat, v: LocalRecord, units: Boolean): String? = when (item) {
            DashStat.AIR -> v.airCelsius?.let { if (units) "$it °C" else "$it°" }
            DashStat.COOLANT -> v.coolantCelsius?.let { if (units) "$it °C" else "$it°" }
            DashStat.FUEL -> v.fuelKmPerL?.let { "%.1f".format(100 / it) + if (units) " L/100km" else "" }
            DashStat.BATTERY -> v.batteryVolts?.let { "%.1f".format(it) + if (units) " V" else "" }
        }

        /** TFT turn icon code → the app's maneuver, so the dash gets the navigation banner's glyph. */
        fun maneuverOf(icon: Int) = when (icon) {
            in 0..2 -> ManeuverType.ARRIVE
            6 -> ManeuverType.SLIGHT_LEFT
            7 -> ManeuverType.SLIGHT_RIGHT
            34 -> ManeuverType.TURN_LEFT
            35 -> ManeuverType.TURN_RIGHT
            32 -> ManeuverType.SHARP_LEFT
            33 -> ManeuverType.SHARP_RIGHT
            36, 37 -> ManeuverType.UTURN
            ROUNDABOUT -> ManeuverType.ROUNDABOUT
            else -> ManeuverType.STRAIGHT
        }

        private val ALERT_ICONS = mapOf(
            AlertKind.SPEED_CAMERA to (Icons.Filled.PhotoCamera to SIGN_RED),
            AlertKind.RED_LIGHT_CAMERA to (Icons.Filled.Traffic to SIGN_RED),
            AlertKind.PENALTY_CAMERA to (Icons.Filled.Videocam to 0xFFAB47BC.toInt()), // purple
            AlertKind.TRAFFIC_LIGHT to (Icons.Filled.Traffic to 0xFFFFCA28.toInt()), // amber
            AlertKind.POLICE to (Icons.Filled.LocalPolice to 0xFF4285F4.toInt()), // blue
            AlertKind.LIMIT_CHANGE to (Icons.Filled.Speed to SIGN_RED),
            AlertKind.BUMP to (Icons.Filled.Warning to 0xFFFF7043.toInt()), // orange-red
            AlertKind.SCHOOL to (Icons.Filled.School to 0xFFFFCA28.toInt()),
            AlertKind.AVERAGE_ZONE to (Icons.Filled.Timer to SIGN_RED),
            AlertKind.OTHER to (Icons.Filled.Warning to 0xFFFFCA28.toInt()),
        )

        /** A Material icon's paths in its 24-unit grid, for drawing straight onto the frame. */
        private fun ImageVector.androidPath(): Path = Path().also { out ->
            fun walk(group: VectorGroup) {
                for (node in group) {
                    when (node) {
                        is VectorPath -> out.addPath(node.pathData.toPath().asAndroidPath())
                        is VectorGroup -> walk(node)
                    }
                }
            }
            walk(root)
        }

        // Material icon path data (24×24), each in its own colour so they stand out on the dark card.
        private val STAT_ICONS = mapOf(
            DashStat.AIR to StatIcon(
                "M14.5,17c0,1.65 -1.35,3 -3,3s-3,-1.35 -3,-3h2c0,0.55 0.45,1 1,1s1,-0.45 1,-1s-0.45,-1 -1,-1H2v-2h9.5" +
                    "C13.15,14 14.5,15.35 14.5,17zM19,6.5C19,4.57 17.43,3 15.5,3S12,4.57 12,6.5h2C14,5.67 14.67,5 15.5,5S17,5.67 17,6.5" +
                    "S16.33,8 15.5,8H2v2h13.5C17.43,10 19,8.43 19,6.5zM18.5,11H2v2h16.5c0.83,0 1.5,0.67 1.5,1.5S19.33,16 18.5,16v2" +
                    "c1.93,0 3.5,-1.57 3.5,-3.5S20.43,11 18.5,11z",
                0xFF4FC3F7.toInt(), // sky blue
            ),
            DashStat.COOLANT to StatIcon(
                "M15,13V5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v8c-1.21,0.91 -2,2.37 -2,4 0,2.76 2.24,5 5,5s5,-2.24 5,-5" +
                    "c0,-1.63 -0.79,-3.09 -2,-4zM11,5c0,-0.55 0.45,-1 1,-1s1,0.45 1,1h-1v1h1v2h-1v1h1v2h-2V5z",
                0xFFFF7043.toInt(), // orange-red
            ),
            DashStat.FUEL to StatIcon(
                "M19.77,7.23l0.01,-0.01 -3.72,-3.72L15,4.56l2.11,2.11c-0.94,0.36 -1.61,1.26 -1.61,2.33 0,1.38 1.12,2.5 2.5,2.5" +
                    " 0.36,0 0.69,-0.08 1,-0.21v7.21c0,0.55 -0.45,1 -1,1s-1,-0.45 -1,-1V14" +
                    "c0,-1.1 -0.9,-2 -2,-2h-1V5c0,-1.1 -0.9,-2 -2,-2H6" +
                    "c-1.1,0 -2,0.9 -2,2v16h10v-7.5h1.5v5c0,1.38 1.12,2.5 2.5,2.5s2.5,-1.12 2.5,-2.5V9c0,-0.69 -0.28,-1.32 -0.73,-1.77z" +
                    "M12,10H6V5h6v5zM18,10c-0.55,0 -1,-0.45 -1,-1s0.45,-1 1,-1 1,0.45 1,1 -0.45,1 -1,1z",
                0xFF66BB6A.toInt(), // green
            ),
            DashStat.BATTERY to StatIcon(
                "M15.67,4H14V2h-4v2H8.33C7.6,4 7,4.6 7,5.33v15.33C7,21.4 7.6,22 8.33,22h7.33c0.74,0 1.34,-0.6 1.34,-1.33V5.33" +
                    "C17,4.6 16.4,4 15.67,4z",
                0xFFFFCA28.toInt(), // amber
            ),
        )
    }
}

/** A full-size layout's frame px → where the tachometer's map window draws them: x' = [x] + x·[sx], y' = [y] + y·[sy]. */
data class Miniature(val x: Float, val y: Float, val sx: Float, val sy: Float) {
    fun drawnX(layoutX: Float) = x + layoutX * sx
    fun drawnY(layoutY: Float) = y + layoutY * sy

    companion object {
        val FULL = Miniature(0f, 0f, 1f, 1f)
    }
}

package com.lampp.nmaxconnect.core.map

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.protocol.ccu.LocalRecord
import com.lampp.nmaxconnect.core.settings.TachStyle
import com.lampp.nmaxconnect.ui.theme.OnSurfaceDark
import com.lampp.nmaxconnect.ui.theme.OnSurfaceVariantDark
import com.lampp.nmaxconnect.ui.theme.OutlineVariantDark
import com.lampp.nmaxconnect.ui.theme.SurfaceContainerHighDark
import com.lampp.nmaxconnect.ui.theme.SurfaceDark

/**
 * Draws the tachometer mode overlay onto a frame-pixel canvas in the selected [TachStyle]: [TachStyle.L_BAR] is the
 * classic L-shaped RPM gauge with 3 right-hand stat tiles; the other styles delegate to [DashTachStyles].
 */
object DashTachometer {
    const val LEFT_W = 30f
    const val BAND_H = 38f
    const val STATS_W = 72f

    /** The one gap between parts of every tachometer style: gauge to map, tile to tile, tile to edge. */
    internal const val GAP = 6f

    private const val MAX_RPM = 10_000
    internal const val STEP_RPM = 500
    internal const val SEGS = MAX_RPM / STEP_RPM
    private const val RED_BLOCKS = 3
    private const val RED_FROM = MAX_RPM - RED_BLOCKS * STEP_RPM
    private const val UNLIT_RED_ALPHA = 0.4f
    private const val TRAIL = 3
    private const val TICK_RPM = 1_000
    internal const val MAX_TICK = MAX_RPM / TICK_RPM

    private const val BAR_T = 10f
    private const val SEP_W = 2f
    private const val SLANT = 5f
    private const val GAUGE_LEFT = LEFT_W - GAP - BAR_T / 2f
    private const val GAUGE_TOP = BAND_H - GAP - BAR_T / 2f
    private const val GAUGE_BOTTOM_PAD = GAP
    private const val GAUGE_CORNER_R = 16f
    private const val GAUGE_RIGHT_PAD = 8f
    private const val L_TICK_GAP = 12f

    private const val TILE_COUNT = 3
    private const val TILE_GAP = GAP
    private const val TILE_RADIUS = 12f
    private const val ACCENT_X = 5f
    private const val ACCENT_Y = 8f
    private const val ACCENT_W = 3f
    private const val ACCENT_R = 1.5f
    private const val TILE_TEXT_X = 13f
    private const val LABEL_Y = 16f
    private const val VALUE_BOTTOM_PAD = 9f
    private const val UNIT_GAP = 1f

    private const val TICK_TEXT = 12f
    private const val STAT_LABEL_TEXT = 8f
    private const val STAT_LABEL_SPACING = 0.05f
    private const val STAT_VALUE_TEXT = 16f
    private const val STAT_UNIT_TEXT = 9f

    internal const val RPM_SCALE = "RPM ×1000"

    // the bike's own gauge colours (a dash drawing, not app UI: no theme role matches them)
    private val GAUGE_CYAN = Color(0xFF00E5FF)
    private val GAUGE_BLUE = Color(0xFF2962FF)
    private val GAUGE_AMBER = Color(0xFFFFC400)
    private val GAUGE_RED = Color(0xFFFF1744)

    // stat accents: saturated so they read on the dash in daylight (the dark scheme's tones washed out on the bike)
    internal val AIR_ACCENT = Color(0xFF40C4FF)
    internal val ENGINE_ACCENT = Color(0xFFFF5252)
    internal val BATTERY_ACCENT = Color(0xFF69F0AE)
    internal val FUEL_ACCENT = Color(0xFFFFD740)
    internal const val NO_VALUE = "--"

    data class Labels(
        val air: String,
        val engine: String,
        val battery: String,
        val fuel: String = "",
        val speedUnit: String = "",
    ) {
        companion object {
            val NONE = Labels("", "", "", "", "")

            fun of(context: Context) = Labels(
                air = context.getString(R.string.dash_tach_air),
                engine = context.getString(R.string.dash_tach_engine),
                battery = context.getString(R.string.dash_tach_battery),
                fuel = context.getString(R.string.dash_tach_fuel),
                speedUnit = context.getString(R.string.dash_tach_speed_unit),
            )
        }
    }

    internal class TachDrawInput(
        val stats: LocalRecord?,
        val labels: Labels,
        val speedKmh: Int?,
        val width: Float,
        val roadBarTop: Float,
        /** The frame's bottom: surfaces fill down to it, under the road bar, or a sliver of map shows above the bike's bar. */
        val height: Float,
    )

    internal data class TickSpec(
        val count: Int = MAX_TICK,
        val side: Float = -1f,
        val gap: Float,
        val size: Float,
        val label: (Int) -> String = { it.toString() },
        val color: (Int) -> Int = ::rpmTickColor,
    )

    internal data class SegmentedBar(
        val path: Path,
        val width: Float,
        val segs: Int = SEGS,
        val ticks: TickSpec,
        val color: (Int) -> Int,
    )

    /** RPM clamped to 0..10000 and floored to a 500 multiple (null -> 0): the dash redraws ~8 fps, so whole blocks light. */
    fun litRpm(rpm: Int?): Int = (rpm ?: 0).coerceIn(0, MAX_RPM) / STEP_RPM * STEP_RPM

    @Suppress("LongParameterList")
    fun draw(
        canvas: Canvas,
        stats: LocalRecord?,
        labels: Labels,
        w: Int,
        h: Int,
        style: TachStyle = TachStyle.L_BAR,
        speedKmh: Int? = null,
    ) {
        val roadBarTop = h - DashMockup.ROAD_BAR_H
        val width = w.toFloat()
        val input = TachDrawInput(stats, labels, speedKmh, width, roadBarTop, h.toFloat())
        when (style) {
            TachStyle.L_BAR -> drawLBar(canvas, input)
            TachStyle.ARC -> DashTachStyles.drawArc(canvas, input)
            TachStyle.WINGS -> DashTachStyles.drawWings(canvas, input)
            TachStyle.RAMP -> DashTachStyles.drawRamp(canvas, input)
            TachStyle.STRIP -> DashTachStyles.drawStrip(canvas, input)
        }
    }

    private fun drawLBar(canvas: Canvas, input: TachDrawInput) {
        canvas.drawRect(0f, 0f, input.width, BAND_H, paints.surface)
        canvas.drawRect(0f, BAND_H, LEFT_W, input.height, paints.surface)
        drawGauge(canvas, input.stats?.engineRpm, input.width, input.roadBarTop)
        drawStats(canvas, input.stats, input.labels, input.width, input.roadBarTop, input.height)
    }

    private fun drawGauge(canvas: Canvas, rpm: Int?, w: Float, roadBarTop: Float) {
        val right = w - GAUGE_RIGHT_PAD
        val gaugePath = Path().apply {
            moveTo(GAUGE_LEFT, roadBarTop - GAUGE_BOTTOM_PAD)
            lineTo(GAUGE_LEFT, GAUGE_TOP + GAUGE_CORNER_R)
            arcTo(
                GAUGE_LEFT,
                GAUGE_TOP,
                GAUGE_LEFT + 2f * GAUGE_CORNER_R,
                GAUGE_TOP + 2f * GAUGE_CORNER_R,
                180f,
                90f,
                false,
            )
            lineTo(right, GAUGE_TOP)
        }
        val litBlocks = litRpm(rpm) / STEP_RPM
        drawSegmentedBar(
            canvas,
            SegmentedBar(
                path = gaugePath,
                width = BAR_T,
                ticks = TickSpec(side = -1f, gap = L_TICK_GAP, size = TICK_TEXT),
                color = { blockPaint(it, litBlocks).color },
            ),
        )
        drawSlantedEnd(canvas, right)
    }

    /** Draws [bar] along its path: equal segments, slanted 2 px separators, and tick labels offset along one normal. */
    internal fun drawSegmentedBar(canvas: Canvas, bar: SegmentedBar) {
        val pm = PathMeasure(bar.path, false)
        val len = pm.length
        if (len <= 0f) return
        val seg = Path()
        val segPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = bar.width
            strokeCap = Paint.Cap.BUTT
        }
        for (i in 0 until bar.segs) {
            seg.reset()
            pm.getSegment(i * len / bar.segs, (i + 1) * len / bar.segs, seg, true)
            segPaint.color = bar.color(i)
            canvas.drawPath(seg, segPaint)
        }

        val pos = FloatArray(2)
        val tan = FloatArray(2)
        val sepHalf = bar.width / 2f + 1f
        for (i in 1 until bar.segs) {
            pm.getPosTan(i * len / bar.segs, pos, tan)
            val nx = -tan[1] * sepHalf
            val ny = tan[0] * sepHalf
            val sx = tan[0] * SLANT / 2f // leaning forward along the bar: a sporty slash, not a square cut
            val sy = tan[1] * SLANT / 2f
            canvas.drawLine(pos[0] - nx + sx, pos[1] - ny + sy, pos[0] + nx - sx, pos[1] + ny - sy, paints.separator)
        }

        val ticks = bar.ticks
        if (ticks.count <= 0) return
        val tickPaint = TextPaint(paints.tick).apply { textSize = ticks.size }
        val centerOffset = -(tickPaint.ascent() + tickPaint.descent()) / 2f
        for (k in 0..ticks.count) {
            pm.getPosTan(k * len / ticks.count, pos, tan)
            tickPaint.color = ticks.color(k)
            val x = pos[0] + -tan[1] * ticks.side * ticks.gap
            val y = pos[1] + tan[0] * ticks.side * ticks.gap + centerOffset
            canvas.drawText(ticks.label(k), x, y, tickPaint)
        }
    }

    /** Cuts the bar's far end along the separators' slant; the start, at the bottom left, stays square. */
    private fun drawSlantedEnd(canvas: Canvas, right: Float) {
        val top = GAUGE_TOP - BAR_T / 2f - 1f
        val bottom = GAUGE_TOP + BAR_T / 2f + 1f
        val cut = Path().apply {
            moveTo(right, top)
            lineTo(right + 2f, top)
            lineTo(right + 2f, bottom)
            lineTo(right - SLANT, bottom)
            close()
        }
        canvas.drawPath(cut, paints.surface)
    }

    /** Whether [litBlocks] reach the redline (8,500 rpm): the whole bar turns amber to red. */
    internal fun inRedline(litBlocks: Int) = litBlocks >= SEGS - RED_BLOCKS

    /** Lit block [i]'s step in its fade: 0 (base colour) for all but the last [TRAIL], [TRAIL] on the current block. */
    internal fun trailStep(i: Int, litBlocks: Int) = (i - litBlocks + 1 + TRAIL).coerceAtLeast(0)

    /** Whether RPM tick [tick] (0..10, in thousands) sits in the redline zone (9 and 10). */
    internal fun isRedTick(tick: Int) = tick * TICK_RPM >= RED_FROM

    internal fun rpmTickColor(tick: Int): Int = if (isRedTick(tick)) paints.redTick.color else paints.tick.color

    /**
     * Lit blocks are solid cyan, fading to blue over the last [TRAIL] up to the current one; from [RED_FROM] rpm on
     * the whole bar is solid amber fading to red the same way.
     */
    internal fun blockPaint(i: Int, litBlocks: Int): Paint = when {
        i < litBlocks -> (if (inRedline(litBlocks)) paints.redTrail else paints.trail)[trailStep(i, litBlocks)]
        i >= SEGS - RED_BLOCKS -> paints.redUnlit
        else -> paints.track
    }

    @Suppress("LongParameterList")
    private fun drawStats(canvas: Canvas, stats: LocalRecord?, labels: Labels, w: Float, roadBarTop: Float, h: Float) {
        val p = paints
        val colLeft = w - STATS_W
        canvas.drawRect(colLeft, BAND_H, w, h, p.surface)
        val tileH = (roadBarTop - BAND_H - TILE_GAP * (TILE_COUNT + 1)) / TILE_COUNT
        val tiles = listOf(
            StatTile(labels.air, stats?.airCelsius?.toString(), "°C", p.airAccent),
            StatTile(labels.engine, stats?.coolantCelsius?.toString(), "°C", p.engineAccent),
            StatTile(labels.battery, stats?.batteryVolts?.let { "%.1f".format(it) }, "V", p.batteryAccent),
        )
        tiles.forEachIndexed { i, tile ->
            val ry = BAND_H + TILE_GAP + i * (tileH + TILE_GAP)
            drawStatTile(canvas, RectF(colLeft + TILE_GAP, ry, w - TILE_GAP, ry + tileH), tile)
        }
    }

    internal fun drawStatTile(canvas: Canvas, rect: RectF, tile: StatTile) {
        val p = paints
        canvas.drawRoundRect(rect, TILE_RADIUS, TILE_RADIUS, p.tile)
        canvas.drawRoundRect(
            rect.left + ACCENT_X,
            rect.top + ACCENT_Y,
            rect.left + ACCENT_X + ACCENT_W,
            rect.bottom - ACCENT_Y,
            ACCENT_R,
            ACCENT_R,
            tile.accent,
        )
        val textX = rect.left + TILE_TEXT_X
        canvas.drawText(tile.label, textX, rect.top + LABEL_Y, p.statLabel)
        val baseline = rect.bottom - VALUE_BOTTOM_PAD
        val value = tile.value ?: NO_VALUE
        canvas.drawText(value, textX, baseline, p.statValue)
        if (tile.value != null) {
            canvas.drawText(tile.unit, textX + p.statValue.measureText(value) + UNIT_GAP, baseline, p.statUnit)
        }
    }

    internal class StatTile(val label: String, val value: String?, val unit: String, val accent: Paint)

    // shortcut: the static Google dark scheme, not the phone's dynamic one; pass a scheme in if riders ask
    internal val paints by lazy { Paints() }

    internal class Paints {
        val surface = fill(SurfaceDark)
        val tile = fill(SurfaceContainerHighDark)
        val track = stroke(OutlineVariantDark, BAR_T)

        /** Stock NMAX colours: solid cyan fading to blue up to the current block, amber to red past the redline. */
        val trail = List(TRAIL + 1) { stroke(lerp(GAUGE_CYAN, GAUGE_BLUE, it / TRAIL.toFloat()), BAR_T) }
        val redTrail = List(TRAIL + 1) { stroke(lerp(GAUGE_AMBER, GAUGE_RED, it / TRAIL.toFloat()), BAR_T) }
        val redUnlit = stroke(GAUGE_RED.copy(alpha = UNLIT_RED_ALPHA), BAR_T)
        val separator = stroke(SurfaceDark, SEP_W)
        val tick = text(TICK_TEXT, OnSurfaceDark, bold = true, align = Paint.Align.CENTER)
        val redTick = text(TICK_TEXT, GAUGE_RED, bold = true, align = Paint.Align.CENTER)
        val airAccent = fill(AIR_ACCENT)
        val engineAccent = fill(ENGINE_ACCENT)
        val batteryAccent = fill(BATTERY_ACCENT)
        val fuelAccent = fill(FUEL_ACCENT)
        val statLabel = text(STAT_LABEL_TEXT, OnSurfaceVariantDark).apply { letterSpacing = STAT_LABEL_SPACING }
        val statValue = text(STAT_VALUE_TEXT, OnSurfaceDark, bold = true)
        val statUnit = text(STAT_UNIT_TEXT, OnSurfaceVariantDark)

        private fun fill(color: Color) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toArgb() }

        private fun stroke(color: Color, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color.toArgb()
            style = Paint.Style.STROKE
            strokeWidth = width
            strokeCap = Paint.Cap.BUTT
        }

        private fun text(size: Float, color: Color, bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT) =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color.toArgb()
                textSize = size
                textAlign = align
                if (bold) typeface = Typeface.DEFAULT_BOLD
            }
    }
}

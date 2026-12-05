package com.lampp.nmaxconnect.core.map

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Typeface
import android.text.TextPaint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.protocol.ccu.LocalRecord
import com.lampp.nmaxconnect.ui.theme.ErrorDark
import com.lampp.nmaxconnect.ui.theme.OnSurfaceDark
import com.lampp.nmaxconnect.ui.theme.OnSurfaceVariantDark
import com.lampp.nmaxconnect.ui.theme.OutlineVariantDark
import com.lampp.nmaxconnect.ui.theme.PrimaryDark
import com.lampp.nmaxconnect.ui.theme.SurfaceContainerHighDark
import com.lampp.nmaxconnect.ui.theme.SurfaceDark
import com.lampp.nmaxconnect.ui.theme.TertiaryDark

/**
 * Draws the tachometer mode overlay onto a frame-pixel canvas: an L-shaped segmented RPM gauge along the left strip
 * and top band, and a 3-tile bike stats column (air, engine, battery) on the right down to the dash road bar.
 */
object DashTachometer {
    const val LEFT_W = 30f
    const val BAND_H = 38f
    const val STATS_W = 72f

    private const val MAX_RPM = 10_000
    private const val STEP_RPM = 500
    private const val SEGS = MAX_RPM / STEP_RPM
    private const val RED_BLOCKS = 3
    private const val RED_FROM = MAX_RPM - RED_BLOCKS * STEP_RPM
    private const val UNLIT_RED_ALPHA = 0.4f
    private const val TRAIL = 3
    private const val TICK_RPM = 1_000
    private const val MAX_TICK = MAX_RPM / TICK_RPM

    private const val BAR_T = 10f
    private const val SEP_W = 2f
    private const val SLANT = 5f
    private const val GAUGE_LEFT = 16f
    private const val GAUGE_TOP = 17f
    private const val GAUGE_BOTTOM_PAD = 6f
    private const val GAUGE_CORNER_R = 16f
    private const val GAUGE_RIGHT_PAD = 8f
    private const val TICK_GAP_X = 6f
    private const val TICK_OFFSET_Y = 3f
    private const val TICK_GAP_Y = 3f
    private const val READOUT_GAP_Y = 12f

    private const val TILE_COUNT = 3
    private const val TILE_GAP = 4f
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
    private const val RPM_SCALE_TEXT = 8f
    private const val STAT_LABEL_TEXT = 8f
    private const val STAT_LABEL_SPACING = 0.05f
    private const val STAT_VALUE_TEXT = 16f
    private const val STAT_UNIT_TEXT = 9f

    private const val RPM_SCALE = "RPM ×1000"

    // the bike's own gauge colours (a dash drawing, not app UI: no theme role matches them)
    private val GAUGE_CYAN = Color(0xFF00E5FF)
    private val GAUGE_BLUE = Color(0xFF2962FF)
    private val GAUGE_AMBER = Color(0xFFFFC400)
    private val GAUGE_RED = Color(0xFFFF1744)
    private const val NO_VALUE = "--"

    data class Labels(val air: String, val engine: String, val battery: String) {
        companion object {
            val NONE = Labels("", "", "")

            fun of(context: Context) = Labels(
                air = context.getString(R.string.dash_tach_air),
                engine = context.getString(R.string.dash_tach_engine),
                battery = context.getString(R.string.dash_tach_battery),
            )
        }
    }

    /** RPM clamped to 0..10000 and floored to a 500 multiple (null -> 0): the dash redraws ~8 fps, so whole blocks light. */
    fun litRpm(rpm: Int?): Int = (rpm ?: 0).coerceIn(0, MAX_RPM) / STEP_RPM * STEP_RPM

    fun draw(canvas: Canvas, stats: LocalRecord?, labels: Labels, w: Int, h: Int) {
        val roadBarTop = h - DashMockup.ROAD_BAR_H
        val width = w.toFloat()
        canvas.drawRect(0f, 0f, width, BAND_H, paints.surface)
        canvas.drawRect(0f, BAND_H, LEFT_W, roadBarTop, paints.surface)
        drawGauge(canvas, stats?.engineRpm, width, roadBarTop)
        drawStats(canvas, stats, labels, width, roadBarTop)
    }

    private fun drawGauge(canvas: Canvas, rpm: Int?, w: Float, roadBarTop: Float) {
        val p = paints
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
        val pm = PathMeasure(gaugePath, false)
        val len = pm.length
        val seg = Path()
        fun at(v: Int) = v / MAX_RPM.toFloat() * len
        fun drawPart(from: Int, to: Int, paint: Paint) {
            if (to <= from) return
            seg.reset()
            pm.getSegment(at(from), at(to), seg, true)
            canvas.drawPath(seg, paint)
        }

        val litBlocks = litRpm(rpm) / STEP_RPM
        for (i in 0 until SEGS) drawPart(i * STEP_RPM, (i + 1) * STEP_RPM, blockPaint(i, litBlocks))

        val pos = FloatArray(2)
        val tan = FloatArray(2)
        val sepHalf = BAR_T / 2f + 1f
        for (i in 1 until SEGS) {
            pm.getPosTan(at(i * STEP_RPM), pos, tan)
            val nx = -tan[1] * sepHalf
            val ny = tan[0] * sepHalf
            val sx = tan[0] * SLANT / 2f // leaning forward along the bar: a sporty slash, not a square cut
            val sy = tan[1] * SLANT / 2f
            canvas.drawLine(pos[0] - nx + sx, pos[1] - ny + sy, pos[0] + nx - sx, pos[1] + ny - sy, p.separator)
        }
        drawSlantedEnd(canvas, right)

        for (k in 0..MAX_TICK) {
            pm.getPosTan(at(k * TICK_RPM), pos, tan)
            val vertical = pos[1] > GAUGE_TOP + GAUGE_CORNER_R - 1f
            val lx = if (vertical) pos[0] - BAR_T / 2f - TICK_GAP_X else pos[0]
            val ly = if (vertical) pos[1] + TICK_OFFSET_Y else pos[1] - BAR_T / 2f - TICK_GAP_Y
            canvas.drawText(k.toString(), lx, ly, if (k * TICK_RPM >= RED_FROM) p.redTick else p.tick)
        }

        val readoutY = GAUGE_TOP + BAR_T / 2f + READOUT_GAP_Y
        canvas.drawText(RPM_SCALE, right, readoutY, p.rpmScale)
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

    /**
     * Lit blocks are solid cyan, fading to blue over the last [TRAIL] up to the current one; from [RED_FROM] rpm on
     * the whole bar is solid amber fading to red the same way.
     */
    private fun blockPaint(i: Int, litBlocks: Int): Paint = when {
        i < litBlocks -> (if (inRedline(litBlocks)) paints.redTrail else paints.trail)[trailStep(i, litBlocks)]
        i >= SEGS - RED_BLOCKS -> paints.redUnlit
        else -> paints.track
    }

    private fun drawStats(canvas: Canvas, stats: LocalRecord?, labels: Labels, w: Float, roadBarTop: Float) {
        val p = paints
        val colLeft = w - STATS_W
        canvas.drawRect(colLeft, BAND_H, w, roadBarTop, p.surface)
        val tileH = (roadBarTop - BAND_H - TILE_GAP * (TILE_COUNT + 1)) / TILE_COUNT
        val tiles = listOf(
            StatTile(labels.air, stats?.airCelsius?.toString(), "°C", p.airAccent),
            StatTile(labels.engine, stats?.coolantCelsius?.toString(), "°C", p.engineAccent),
            StatTile(labels.battery, stats?.batteryVolts?.let { "%.1f".format(it) }, "V", p.batteryAccent),
        )
        tiles.forEachIndexed { i, tile ->
            val ry = BAND_H + TILE_GAP + i * (tileH + TILE_GAP)
            val tileLeft = colLeft + TILE_GAP
            val tileRight = w - TILE_GAP
            canvas.drawRoundRect(tileLeft, ry, tileRight, ry + tileH, TILE_RADIUS, TILE_RADIUS, p.tile)
            canvas.drawRoundRect(
                tileLeft + ACCENT_X,
                ry + ACCENT_Y,
                tileLeft + ACCENT_X + ACCENT_W,
                ry + tileH - ACCENT_Y,
                ACCENT_R,
                ACCENT_R,
                tile.accent,
            )
            val textX = tileLeft + TILE_TEXT_X
            canvas.drawText(tile.label, textX, ry + LABEL_Y, p.statLabel)
            val baseline = ry + tileH - VALUE_BOTTOM_PAD
            val value = tile.value ?: NO_VALUE
            canvas.drawText(value, textX, baseline, p.statValue)
            if (tile.value != null) {
                canvas.drawText(tile.unit, textX + p.statValue.measureText(value) + UNIT_GAP, baseline, p.statUnit)
            }
        }
    }

    private class StatTile(val label: String, val value: String?, val unit: String, val accent: Paint)

    // shortcut: the static Google dark scheme, not the phone's dynamic one; pass a scheme in if riders ask
    private val paints by lazy { Paints() }

    private class Paints {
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
        val rpmScale = text(RPM_SCALE_TEXT, OnSurfaceVariantDark, align = Paint.Align.RIGHT)
        val airAccent = fill(PrimaryDark)
        val engineAccent = fill(ErrorDark)
        val batteryAccent = fill(TertiaryDark)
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

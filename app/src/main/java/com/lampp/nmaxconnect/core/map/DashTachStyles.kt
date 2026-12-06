package com.lampp.nmaxconnect.core.map

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.TextPaint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import com.lampp.nmaxconnect.core.map.DashTachometer.GAP
import com.lampp.nmaxconnect.core.map.DashTachometer.NO_VALUE
import com.lampp.nmaxconnect.core.map.DashTachometer.RPM_SCALE
import com.lampp.nmaxconnect.core.map.DashTachometer.SEGS
import com.lampp.nmaxconnect.core.map.DashTachometer.STEP_RPM
import com.lampp.nmaxconnect.core.map.DashTachometer.SegmentedBar
import com.lampp.nmaxconnect.core.map.DashTachometer.StatTile
import com.lampp.nmaxconnect.core.map.DashTachometer.TachDrawInput
import com.lampp.nmaxconnect.core.map.DashTachometer.TickSpec
import com.lampp.nmaxconnect.ui.theme.OnSurfaceDark
import com.lampp.nmaxconnect.ui.theme.OnSurfaceVariantDark
import com.lampp.nmaxconnect.ui.theme.SurfaceDark
import kotlin.math.pow

/**
 * Draws the 4 tachometer styles added alongside [DashTachometer]'s classic L-bar: Arc, Wings, Ramp and Strip
 * (mock: docs/plans/tach-designs.html). Shares [DashTachometer]'s colour rules, segmented-bar helper and stat tiles.
 */
internal object DashTachStyles {
    // Arc (dA)
    private const val ARC_PANEL_W = 170f
    private const val ARC_CX = 85f
    private const val ARC_CY = 96f
    private const val ARC_R = 68f
    private const val ARC_START_DEG = 135f
    private const val ARC_SWEEP_DEG = 270f
    private const val ARC_BAR_W = 13f
    private const val ARC_TICK_GAP = 20f
    private const val ARC_TICK_TEXT = 11f
    private const val ARC_SPEED_TEXT = 40f
    private const val ARC_SPEED_DY = 6f
    private const val ARC_UNIT_TEXT = 9f
    private const val ARC_UNIT_DY = 22f
    private const val ARC_SCALE_TEXT = 7f
    private const val ARC_SCALE_DY = 50f
    private const val ARC_SCALE_LABEL = "×1000 rpm"
    private const val CHIP_X0 = GAP
    private const val CHIP_H = 27f
    private const val CHIP_W = (ARC_PANEL_W - 4 * GAP) / 3f
    private const val CHIP_STEP = CHIP_W + GAP
    private const val CHIP_Y = 187f - GAP - CHIP_H // 187: the road bar's top in the 234 px frame
    private const val CHIP_R = 8f
    private const val CHIP_ACCENT_X = 4f
    private const val CHIP_ACCENT_Y = 6f
    private const val CHIP_ACCENT_W = 2.5f
    private const val CHIP_ACCENT_H = 15f
    private const val CHIP_ACCENT_R = 1.2f
    private const val CHIP_TEXT_X = 10f
    private const val CHIP_LABEL_DY = 10f
    private const val CHIP_VALUE_DY = 23f
    private const val CHIP_VALUE_TEXT = 12f

    // Wings (dB)
    private const val WING_STRIP_W = 52f
    private const val WING_BAR_W = 11f
    private const val WING_X = WING_STRIP_W - GAP - WING_BAR_W / 2f
    private const val WING_CTRL_X = WING_X - 30f
    private const val WING_Y0 = 174f
    private const val WING_CTRL_Y = 101f
    private const val WING_Y1 = 22f // the top labels clear the frame's edge
    private const val WING_TICK_GAP = 15f
    private const val WING_RPM_TICK_TEXT = 10f
    private const val WING_THROTTLE_TICK_TEXT = 9f
    private const val THROTTLE_SEGS = 10
    private const val THROTTLE_STEP = 10f
    private const val THROTTLE_MAX = 100f
    private const val THROTTLE_TICKS = 4
    private const val THROTTLE_TICK_STEP = 25

    // Ramp (dC)
    private const val RAMP_X0 = 22f
    private const val RAMP_PITCH = 22f
    private const val RAMP_GAP = 3f
    private const val RAMP_BASE_Y = 64f
    private const val RAMP_LEAN = 6f
    private const val RAMP_MIN_H = 10f
    private const val RAMP_DELTA_H = 46f
    private const val RAMP_EXP = 1.3f
    private const val RAMP_TICK_Y = 77f
    private const val RAMP_TICK_TEXT = 11f
    private const val RAMP_SCALE_TEXT = 8f
    private const val RAMP_SCALE_Y = 12f
    private const val RAMP_SPEED_TEXT = 64f
    private const val RAMP_SPEED_Y = 152f
    private const val RAMP_UNIT_TEXT = 10f
    private const val RAMP_UNIT_Y = 172f
    private const val RAMP_TILE_W = 96f
    private const val RAMP_TILE_H = 44f
    private const val RAMP_LEFT_X = GAP
    private const val RAMP_RIGHT_X = 480f - GAP - RAMP_TILE_W
    private const val RAMP_ROW1_Y = 187f - GAP - RAMP_TILE_H
    private const val RAMP_ROW0_Y = RAMP_ROW1_Y - GAP - RAMP_TILE_H

    // Strip (dD)
    private const val STRIP_TOP = 160f // TachStyle.STRIP's map window ends here
    private const val STRIP_PAD_X = 8f
    private const val STRIP_BAR_W = 8f
    private const val STRIP_BAR_Y = 187f - GAP - STRIP_BAR_W / 2f
    private const val STRIP_TICK_GAP = 9f
    private const val STRIP_TICK_TEXT = 8f

    // bike gauge colours (a dash drawing, not app UI: no theme role matches them)
    private val GAUGE_TEAL = Color(0xFF1DE9B6)
    private val GAUGE_GREEN = Color(0xFF00C853)

    private const val EXTRA_BOLD_WEIGHT = 800

    /** Throttle % clamped to 0..100 and floored to 10-% blocks (null -> 0). */
    internal fun litThrottle(percent: Float?): Int {
        val safe = if (percent == null || percent.isNaN()) 0f else percent
        return (safe.coerceIn(0f, THROTTLE_MAX) / THROTTLE_STEP).toInt()
    }

    internal fun throttleTickLabel(tick: Int): String =
        if (tick == THROTTLE_TICKS) "100%" else "${tick * THROTTLE_TICK_STEP}"

    /** Height of Ramp bar [index] (0..19): rises non-linearly from 10 to 56 px. */
    internal fun rampBarHeight(index: Int): Float =
        RAMP_MIN_H + RAMP_DELTA_H * (index / (SEGS - 1).toFloat()).pow(RAMP_EXP)

    internal fun drawArc(canvas: Canvas, input: TachDrawInput) {
        val p = DashTachometer.paints
        val sp = paints
        canvas.drawRect(0f, 0f, ARC_PANEL_W, input.height, p.surface)

        val ring = Path().apply {
            addArc(ARC_CX - ARC_R, ARC_CY - ARC_R, ARC_CX + ARC_R, ARC_CY + ARC_R, ARC_START_DEG, ARC_SWEEP_DEG)
        }
        val litBlocks = DashTachometer.litRpm(input.stats?.engineRpm) / STEP_RPM
        DashTachometer.drawSegmentedBar(
            canvas,
            SegmentedBar(
                path = ring,
                width = ARC_BAR_W,
                ticks = TickSpec(side = 1f, gap = ARC_TICK_GAP, size = ARC_TICK_TEXT),
                color = { DashTachometer.blockPaint(it, litBlocks).color },
            ),
        )

        canvas.drawText(input.speedKmh?.toString() ?: NO_VALUE, ARC_CX, ARC_CY + ARC_SPEED_DY, sp.arcSpeed)
        canvas.drawText(input.labels.speedUnit, ARC_CX, ARC_CY + ARC_UNIT_DY, sp.arcUnit)
        canvas.drawText(ARC_SCALE_LABEL, ARC_CX, ARC_CY + ARC_SCALE_DY, sp.arcScale)

        val chips = listOf(
            Chip(input.labels.air, input.stats?.airCelsius?.let { "$it°" } ?: NO_VALUE, p.airAccent),
            Chip(input.labels.engine, input.stats?.coolantCelsius?.let { "$it°" } ?: NO_VALUE, p.engineAccent),
            Chip(input.labels.battery, input.stats?.batteryVolts?.let { "%.1f".format(it) } ?: NO_VALUE, p.batteryAccent),
        )
        chips.forEachIndexed { i, chip ->
            val x = CHIP_X0 + i * CHIP_STEP
            canvas.drawRoundRect(x, CHIP_Y, x + CHIP_W, CHIP_Y + CHIP_H, CHIP_R, CHIP_R, p.tile)
            canvas.drawRoundRect(
                x + CHIP_ACCENT_X,
                CHIP_Y + CHIP_ACCENT_Y,
                x + CHIP_ACCENT_X + CHIP_ACCENT_W,
                CHIP_Y + CHIP_ACCENT_Y + CHIP_ACCENT_H,
                CHIP_ACCENT_R,
                CHIP_ACCENT_R,
                chip.accent,
            )
            canvas.drawText(chip.label, x + CHIP_TEXT_X, CHIP_Y + CHIP_LABEL_DY, sp.chipLabel)
            canvas.drawText(chip.value, x + CHIP_TEXT_X, CHIP_Y + CHIP_VALUE_DY, sp.chipValue)
        }
    }

    internal fun drawWings(canvas: Canvas, input: TachDrawInput) {
        val p = DashTachometer.paints
        val sp = paints
        canvas.drawRect(0f, 0f, WING_STRIP_W, input.height, p.surface)
        canvas.drawRect(input.width - WING_STRIP_W, 0f, input.width, input.height, p.surface)

        val leftPath = Path().apply {
            moveTo(WING_X, WING_Y0)
            quadTo(WING_CTRL_X, WING_CTRL_Y, WING_X, WING_Y1)
        }
        val litBlocks = DashTachometer.litRpm(input.stats?.engineRpm) / STEP_RPM
        DashTachometer.drawSegmentedBar(
            canvas,
            SegmentedBar(
                path = leftPath,
                width = WING_BAR_W,
                ticks = TickSpec(side = -1f, gap = WING_TICK_GAP, size = WING_RPM_TICK_TEXT),
                color = { DashTachometer.blockPaint(it, litBlocks).color },
            ),
        )

        val rightPath = Path().apply {
            moveTo(input.width - WING_X, WING_Y0)
            quadTo(input.width - WING_CTRL_X, WING_CTRL_Y, input.width - WING_X, WING_Y1)
        }
        val litThrottle = litThrottle(input.stats?.throttlePercent)
        DashTachometer.drawSegmentedBar(
            canvas,
            SegmentedBar(
                path = rightPath,
                width = WING_BAR_W,
                segs = THROTTLE_SEGS,
                ticks = TickSpec(
                    count = THROTTLE_TICKS,
                    side = 1f,
                    gap = WING_TICK_GAP,
                    size = WING_THROTTLE_TICK_TEXT,
                    label = ::throttleTickLabel,
                    color = { sp.throttleTickColor },
                ),
                color = { i -> if (i < litThrottle) sp.throttleColors[i] else p.track.color },
            ),
        )
    }

    internal fun drawRamp(canvas: Canvas, input: TachDrawInput) {
        val p = DashTachometer.paints
        val sp = paints
        canvas.drawRect(0f, 0f, input.width, input.height, p.surface)

        val litBlocks = DashTachometer.litRpm(input.stats?.engineRpm) / STEP_RPM
        val barW = RAMP_PITCH - RAMP_GAP
        val bar = Path()
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until SEGS) {
            val h = rampBarHeight(i)
            val x = RAMP_X0 + i * RAMP_PITCH
            bar.reset()
            bar.moveTo(x, RAMP_BASE_Y)
            bar.lineTo(x + RAMP_LEAN, RAMP_BASE_Y - h)
            bar.lineTo(x + barW + RAMP_LEAN, RAMP_BASE_Y - h)
            bar.lineTo(x + barW, RAMP_BASE_Y)
            bar.close()
            fill.color = DashTachometer.blockPaint(i, litBlocks).color
            canvas.drawPath(bar, fill)
        }

        val tickPaint = TextPaint(p.tick).apply { textSize = RAMP_TICK_TEXT }
        for (k in 0..DashTachometer.MAX_TICK) {
            tickPaint.color = DashTachometer.rpmTickColor(k)
            canvas.drawText(k.toString(), RAMP_X0 + k * 2f * RAMP_PITCH, RAMP_TICK_Y, tickPaint)
        }
        canvas.drawText(RPM_SCALE, RAMP_X0, RAMP_SCALE_Y, sp.rampScale)

        val cx = input.width / 2f
        canvas.drawText(input.speedKmh?.toString() ?: NO_VALUE, cx, RAMP_SPEED_Y, sp.rampSpeed)
        canvas.drawText(input.labels.speedUnit, cx, RAMP_UNIT_Y, sp.rampUnit)

        val stats = input.stats
        val labels = input.labels
        DashTachometer.drawStatTile(
            canvas,
            tileRect(RAMP_LEFT_X, RAMP_ROW0_Y),
            StatTile(labels.air, stats?.airCelsius?.toString(), "°C", p.airAccent),
        )
        DashTachometer.drawStatTile(
            canvas,
            tileRect(RAMP_LEFT_X, RAMP_ROW1_Y),
            StatTile(labels.engine, stats?.coolantCelsius?.toString(), "°C", p.engineAccent),
        )
        DashTachometer.drawStatTile(
            canvas,
            tileRect(RAMP_RIGHT_X, RAMP_ROW0_Y),
            StatTile(labels.battery, stats?.batteryVolts?.let { "%.1f".format(it) }, "V", p.batteryAccent),
        )
        DashTachometer.drawStatTile(
            canvas,
            tileRect(RAMP_RIGHT_X, RAMP_ROW1_Y),
            StatTile(labels.fuel, stats?.fuelKmPerL?.let { "%.1f".format(it) }, "km/L", p.fuelAccent),
        )
    }

    internal fun drawStrip(canvas: Canvas, input: TachDrawInput) {
        canvas.drawRect(0f, STRIP_TOP, input.width, input.height, DashTachometer.paints.surface)
        val strip = Path().apply {
            moveTo(STRIP_PAD_X, STRIP_BAR_Y)
            lineTo(input.width - STRIP_PAD_X, STRIP_BAR_Y)
        }
        val litBlocks = DashTachometer.litRpm(input.stats?.engineRpm) / STEP_RPM
        DashTachometer.drawSegmentedBar(
            canvas,
            SegmentedBar(
                path = strip,
                width = STRIP_BAR_W,
                ticks = TickSpec(side = -1f, gap = STRIP_TICK_GAP, size = STRIP_TICK_TEXT),
                color = { DashTachometer.blockPaint(it, litBlocks).color },
            ),
        )
    }

    private fun tileRect(x: Float, y: Float) = RectF(x, y, x + RAMP_TILE_W, y + RAMP_TILE_H)

    private class Chip(val label: String, val value: String, val accent: Paint)

    private val paints by lazy { StylePaints() }

    private class StylePaints {
        private val extraBold: Typeface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(Typeface.DEFAULT, EXTRA_BOLD_WEIGHT, false)
        } else {
            Typeface.DEFAULT_BOLD
        }

        val arcSpeed = text(ARC_SPEED_TEXT, OnSurfaceDark, extraBold, Paint.Align.CENTER)
        val arcUnit = text(ARC_UNIT_TEXT, OnSurfaceVariantDark, Typeface.DEFAULT, Paint.Align.CENTER)
        val arcScale = text(ARC_SCALE_TEXT, OnSurfaceVariantDark, Typeface.DEFAULT, Paint.Align.CENTER)
        val chipLabel = text(ARC_SCALE_TEXT, OnSurfaceVariantDark, Typeface.DEFAULT, Paint.Align.LEFT)
        val chipValue = text(CHIP_VALUE_TEXT, OnSurfaceDark, Typeface.DEFAULT_BOLD, Paint.Align.LEFT)

        val throttleColors = List(THROTTLE_SEGS) {
            lerp(GAUGE_TEAL, GAUGE_GREEN, it / (THROTTLE_SEGS - 1).toFloat()).toArgb()
        }
        val throttleTickColor = OnSurfaceVariantDark.toArgb()

        val rampScale = text(RAMP_SCALE_TEXT, OnSurfaceVariantDark, Typeface.DEFAULT, Paint.Align.LEFT)
        val rampSpeed = text(RAMP_SPEED_TEXT, OnSurfaceDark, extraBold, Paint.Align.CENTER)
        val rampUnit = text(RAMP_UNIT_TEXT, OnSurfaceVariantDark, Typeface.DEFAULT, Paint.Align.CENTER)

        private fun text(size: Float, color: Color, face: Typeface, align: Paint.Align) =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color.toArgb()
                textSize = size
                typeface = face
                textAlign = align
            }
    }
}

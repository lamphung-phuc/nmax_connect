package com.lampp.nmaxconnect.feature.vehicle

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Traffic
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.ViewWeek
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.map.AlertKind
import com.lampp.nmaxconnect.core.map.DashAlert
import com.lampp.nmaxconnect.core.map.DashCards
import com.lampp.nmaxconnect.core.map.DashGuidance
import com.lampp.nmaxconnect.core.map.DashHud
import com.lampp.nmaxconnect.core.map.DashLane
import com.lampp.nmaxconnect.core.map.DashMockup
import com.lampp.nmaxconnect.core.map.DashPalette
import com.lampp.nmaxconnect.core.map.DashPictures
import com.lampp.nmaxconnect.core.map.DashPreviewMap
import com.lampp.nmaxconnect.core.map.DashTachometer
import com.lampp.nmaxconnect.core.map.DashTrip
import com.lampp.nmaxconnect.core.map.Miniature
import com.lampp.nmaxconnect.core.map.SnapGuides
import com.lampp.nmaxconnect.core.map.reportIcons
import com.lampp.nmaxconnect.core.navigation.Congestion
import com.lampp.nmaxconnect.core.navigation.Jam
import com.lampp.nmaxconnect.core.navigation.trafficBar
import com.lampp.nmaxconnect.core.protocol.ccu.LocalRecord
import com.lampp.nmaxconnect.core.protocol.tft.DisplayModel
import com.lampp.nmaxconnect.core.settings.DashItem
import com.lampp.nmaxconnect.core.settings.DashLayout
import com.lampp.nmaxconnect.core.settings.DashLook
import com.lampp.nmaxconnect.core.settings.DashMapType
import com.lampp.nmaxconnect.core.settings.DashReport
import com.lampp.nmaxconnect.core.settings.DashSpot
import com.lampp.nmaxconnect.core.settings.DashStat
import com.lampp.nmaxconnect.core.settings.PUCK_EDGE
import kotlin.math.hypot
import kotlinx.coroutines.delay

/** A card's spot and size while it is being dragged. */
private data class Placement(val item: DashItem, val spot: DashSpot, val scale: Float)

/**
 * The whole dash as the rider will see it, pixel for pixel; the frame part is the streamer's own [DashMockup]/DashHud
 * drawing. With [onPlace] it is the editor: a touch on a card selects it ([onSelect]) and drags it, and the new spot
 * is reported on release (the size is the editor's slider).
 */
@Composable
internal fun DashPreview(
    display: DisplayModel,
    cards: DashCards,
    modifier: Modifier = Modifier,
    look: DashLook = DashLook(),
    selected: DashItem? = null,
    onSelect: (DashItem) -> Unit = {},
    onPlace: ((DashItem, DashSpot, Float) -> Unit)? = null,
    onPlacePuck: (DashSpot) -> Unit = {},
    /** The [selected] card's size while the editor's slider is held. */
    resize: Float? = null,
    /** The lines the slider's size snapped to. */
    resizeGuides: SnapGuides? = null,
) {
    // Kept after release until the saved placement comes back, so the card doesn't jump back for a frame.
    var edit by remember { mutableStateOf<Placement?>(null) }
    var puckEdit by remember { mutableStateOf<DashSpot?>(null) }
    var held by remember { mutableStateOf(false) }
    var dragGuides by remember { mutableStateOf<SnapGuides?>(null) }
    LaunchedEffect(cards, held) {
        if (!held && cards.layout.puck == puckEdit) puckEdit = null
        val e = edit ?: return@LaunchedEffect
        if (!held && cards.layout.spots[e.item] == e.spot && cards.layout.scales[e.item] == e.scale) edit = null
    }
    // the samples in the rider's language, as the streamer words them on the dash
    val then = stringResource(R.string.dash_then)
    val timeLeft = stringResource(R.string.dash_trip_min, PREVIEW_MINUTES)
    val worded = cards.copy(turn = cards.turn?.copy(thenLabel = then), trip = cards.trip?.copy(timeLeft = timeLeft))
    val shown = worded.withEdits(edit, puckEdit)
    val drawn = shown.resized(selected.takeIf { edit == null }, resize)
    val latest by rememberUpdatedState(shown)
    val select by rememberUpdatedState(onSelect)
    val place by rememberUpdatedState(onPlace)
    val placePuck by rememberUpdatedState(onPlacePuck)
    val haptics = LocalHapticFeedback.current
    val gestures = if (onPlace == null) {
        Modifier
    } else {
        Modifier.pointerInput(display) {
            editCards(
                display,
                cards = { latest },
                onStart = { select(it); held = true },
                onMove = { placement, guides ->
                    edit = placement
                    dragGuides = guides
                },
                onEnd = {
                    held = false
                    dragGuides = null
                    edit?.let { e -> place?.invoke(e.item, e.spot, e.scale) }
                },
                onPuckMove = { held = true; puckEdit = it },
                onPuckEnd = { held = false; puckEdit?.let { placePuck(it) } },
                onSnap = { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) },
            )
        }
    }
    val description = stringResource(R.string.home_dash_preview)
    // The gestures sit on this box, so swapping the image below doesn't cancel a drag in progress.
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .aspectRatio(display.width / DashMockup.PANEL_H)
            .then(gestures),
    ) {
        DashCanvas(display, drawn, look, description)
        val r = selected?.let { DashHud.cardRects(display.width, display.height, drawn)[it] }
        if (onPlace != null && r != null) SelectionOverlay(display, r)
        SnapGuideOverlay(display, dragGuides, resizeGuides, DashHud.miniature(display.width, display.height, drawn.layout))
    }
}

/**
 * One editing gesture: a touch on a card selects and drags it, one on the rider's arrow drags that; a touch on the
 * bare map does nothing, so the list can scroll.
 */
@Suppress("LongParameterList") // the card drag's three callbacks and the arrow's two
private suspend fun PointerInputScope.editCards(
    display: DisplayModel,
    cards: () -> DashCards,
    onStart: (DashItem) -> Unit,
    onMove: (Placement, SnapGuides?) -> Unit,
    onEnd: () -> Unit,
    onPuckMove: (DashSpot) -> Unit,
    onPuckEnd: () -> Unit,
    onSnap: () -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown()
    fun frame(p: Offset) = DashMockup.toFrame(display, p.x / size.width, p.y / size.height)
    val rects = DashHud.cardRects(display.width, display.height, cards())
    val at = frame(down.position)
    val item = rects.entries.lastOrNull { it.value.contains(at.x, at.y) }?.key
    if (item == null) {
        val puck = cards().layout.puck
        var x = puck.x * display.width
        var y = puck.y * display.height
        if (hypot(at.x - x, at.y - y) > PUCK_HIT) return@awaitEachGesture
        down.consume()
        drag(down.id) { change ->
            change.consume()
            val from = frame(change.previousPosition)
            val to = frame(change.position)
            x = (x + to.x - from.x).coerceIn(PUCK_EDGE * display.width, (1 - PUCK_EDGE) * display.width)
            y = (y + to.y - from.y).coerceIn(PUCK_EDGE * display.height, (1 - PUCK_EDGE) * display.height)
            onPuckMove(DashSpot(x / display.width, y / display.height))
        }
        onPuckEnd()
        return@awaitEachGesture
    }
    down.consume()
    onStart(item)
    // with a tachometer the cards are drawn in miniature in its map window: the drag and its snapping work on the
    // full-size layout, the finger's moves scaled up to it
    val mini = DashHud.miniature(display.width, display.height, cards().layout)
    val fullSize = { cards().let { it.copy(layout = it.layout.copy(tachometer = false)) } }
    val start = DashHud.cardRects(display.width, display.height, fullSize()).getValue(item)
    var centreX = start.centerX()
    var centreY = start.centerY()
    val scale = cards().layout.scales[item] ?: 1f // kept as saved, so a drag never changes the slider's size
    // the selection outline's outer edge is the snapped neighbour's line, so snapped cards keep that space between them
    val framePx = display.width / size.width.toFloat() / mini.sx
    val gap = SNAP_GAP.toPx() * framePx
    val reach = SNAP_REACH.toPx() * framePx
    var snapped = false to false
    drag(down.id) { change ->
        change.consume()
        val from = frame(change.previousPosition)
        val to = frame(change.position)
        centreX += (to.x - from.x) / mini.sx
        centreY += (to.y - from.y) / mini.sy
        // where the card can really go, so dragging back from past an edge moves it at once
        val wanted = Placement(item, DashSpot(centreX / display.width, centreY / display.height), scale)
        val r = DashHud.cardRects(display.width, display.height, fullSize().placed(wanted)).getValue(item)
        centreX = r.centerX()
        centreY = r.centerY()
        // the finger's own spot stays in centreX/Y, so a card pulls free of a line once dragged past its reach
        val (dx, dy) = DashHud.snapShift(item, r, display.width, display.height, fullSize(), gap, reach)
        val now = (dx != null) to (dy != null)
        val newLine = (now.first && !snapped.first) || (now.second && !snapped.second)
        if (newLine) onSnap()
        snapped = now
        val x = centreX + (dx?.shift ?: 0f)
        val y = centreY + (dy?.shift ?: 0f)
        val guides = if (dx == null && dy == null) null else SnapGuides(dx?.line, dy?.line)
        onMove(Placement(item, DashSpot(x / display.width, y / display.height), scale), guides)
    }
    onEnd()
}

/**
 * The dash drawn straight onto the screen every frame: no image to rebuild, so a drag (card, size, the rider's arrow)
 * only redraws, and the +/- and road bar stay on top as on the dash.
 */
@Composable
private fun BoxScope.DashCanvas(display: DisplayModel, cards: DashCards, look: DashLook, description: String) {
    val (palette, mapDark) = rememberDashColors(look)
    val map = rememberPreviewMap(display, look, mapDark)
    val hud = remember { DashHud() }
    val painted = cards.copy(palette = palette)
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = description }) {
        val k = size.width / display.width
        drawIntoCanvas { c ->
            c.nativeCanvas.withScale(k, k) {
                DashMockup.draw(
                    this, display, painted, PREVIEW_ROAD, PREVIEW_TRIP.arrival, mapDark, look, map.bitmap, hud,
                    sketch = !map.loading,
                    mapArrow = map.arrow,
                )
            }
        }
    }
    if (map.loading) SlowMapIndicator()
}

/** [item] alone, as the dash draws it with [cards] and [look], fitted and centred in the box: the editor's variant tiles. */
@Composable
internal fun DashCardThumb(display: DisplayModel, cards: DashCards, item: DashItem, look: DashLook, modifier: Modifier = Modifier) {
    val (palette, _) = rememberDashColors(look)
    val hud = remember { DashHud() }
    val painted = cards.copy(palette = palette)
    Canvas(modifier) {
        val r = DashHud.cardRects(display.width, display.height, painted)[item] ?: return@Canvas
        val k = minOf(size.width / r.width(), size.height / r.height())
        drawIntoCanvas { c ->
            c.nativeCanvas.withTranslation((size.width - r.width() * k) / 2 - r.left * k, (size.height - r.height() * k) / 2 - r.top * k) {
                withScale(k, k, 0f, 0f) { hud.drawCards(this, painted, display.width, display.height) }
            }
        }
    }
}

/** Shown only when the map takes longer than a glance (offline it can take [DashPreviewMap]'s whole timeout). */
@Composable
private fun BoxScope.SlowMapIndicator() {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(SLOW_MAP_MS)
        slow = true
    }
    if (slow) CircularProgressIndicator(Modifier.align(Alignment.Center))
}

private const val SLOW_MAP_MS = 1_000L

/** The preview's map for one look; [loading] until it is drawn (a null [bitmap] after that means offline: sketch). */
private class PreviewMap(val bitmap: Bitmap?, val loading: Boolean, val complete: Boolean = false, val arrow: Boolean = false)

/** One big map per look; the rider's arrow slides over it, so dragging never waits for a new one. */
@Composable
private fun rememberPreviewMap(display: DisplayModel, look: DashLook, mapDark: Boolean): PreviewMap {
    val context = LocalContext.current
    // key(): a new look starts from bare ground; produceState alone keeps the last look's map for a frame, and a
    // thumbnail drawn over it was saved as the new look's picture (the Waze map stuck on Google Maps templates)
    return key(display, mapDark, look.mapType, look.traffic, look.cardDesign) {
        produceState(PreviewMap(null, loading = true)) {
            // a cached map comes back in the same frame, so this never flickers
            val frame = DashPreviewMap.get(context, display, mapDark, look)
            value = PreviewMap(frame?.bitmap, loading = false, complete = frame?.complete == true, arrow = frame?.arrow == true)
        }.value
    }
}

/** The cards' colours and whether the map is dark for [look]; the app's light or dark stands in for the sun on AUTO. */
@Composable
private fun rememberDashColors(look: DashLook): Pair<DashPalette, Boolean> {
    val appNight = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val mapDark = when (look.mapType) {
        DashMapType.LIGHT -> false
        DashMapType.DARK -> true
        DashMapType.AUTO, DashMapType.SATELLITE -> appNight
    }
    val cardsDark = look.mapType == DashMapType.SATELLITE || mapDark
    val context = LocalContext.current
    val palette = remember(context, look.cardStyle, cardsDark, look.cardDesign) {
        DashPalette.of(context, look.cardStyle, cardsDark, look.cardDesign)
    }
    return palette to mapDark
}

/**
 * The lines a card snapped to, across the map above the road bar ([guides] in the full-size layout's frame pixels;
 * [mini] places them in a tachometer's map window).
 */
@Composable
private fun SnapGuideOverlay(display: DisplayModel, drag: SnapGuides?, resize: SnapGuides?, mini: Miniature) {
    val guides = drag ?: resize ?: return
    val color = MaterialTheme.colorScheme.tertiary
    Canvas(Modifier.fillMaxSize()) {
        val stroke = GUIDE_STROKE.toPx()
        fun at(x: Float, y: Float) = DashMockup.toPreview(display, mini.drawnX(x), mini.drawnY(y))
            .let { Offset(it.x * size.width, it.y * size.height) }
        val mapBottom = display.height - DashMockup.ROAD_BAR_H
        guides.x?.let { x -> drawLine(color, at(x, 0f), at(x, mapBottom), stroke) }
        guides.y?.let { y -> drawLine(color, at(0f, y), at(display.width.toFloat(), y), stroke) }
    }
}

/** Outline round the selected card [r] (frame pixels). */
@Composable
private fun SelectionOverlay(display: DisplayModel, r: RectF) {
    val outline = MaterialTheme.colorScheme.primary
    val halo = MaterialTheme.colorScheme.surface
    Canvas(Modifier.fillMaxSize()) {
        val topLeft = DashMockup.toPreview(display, r.left, r.top)
        val bottomRight = DashMockup.toPreview(display, r.right, r.bottom)
        val pad = SELECTION_PAD.toPx()
        val tl = Offset(topLeft.x * size.width - pad, topLeft.y * size.height - pad)
        val br = Offset(bottomRight.x * size.width + pad, bottomRight.y * size.height + pad)
        // a light halo under the primary line, so the frame reads on the cards' own primary and on the map alike
        for ((color, width) in listOf(halo to SELECTION_HALO, outline to SELECTION_STROKE)) {
            drawRoundRect(
                color,
                topLeft = tl,
                size = Size(br.x - tl.x, br.y - tl.y),
                cornerRadius = CornerRadius(SELECTION_RADIUS.toPx()),
                style = Stroke(width.toPx()),
            )
        }
    }
}

/**
 * The dash drawn as it would be with [look]: the app's own light or dark stands in for the sun on AUTO, and the cards
 * take the app theme's colours as the streamer gives them. Drawn once, then kept as a picture ([DashPictures]); null
 * while that picture is read.
 */
@Composable
internal fun rememberDashRender(display: DisplayModel, cards: DashCards, look: DashLook, width: Dp, blankMap: Boolean = false): Bitmap? {
    // one image pixel per screen pixel at [width], so nothing is stretched
    val scale = with(LocalDensity.current) { width.toPx() } / display.width
    val (palette, mapDark) = rememberDashColors(look)
    val painted = cards.copy(palette = palette)
    // bare ground, no tiles: quick to draw, so nothing to keep on disk
    return if (blankMap) {
        remember(display, painted, look, mapDark, scale) {
            DashMockup.render(display, painted, PREVIEW_ROAD, PREVIEW_TRIP.arrival, mapDark, look, scale, sketch = false, arrow = false)
        }
    } else {
        rememberMapRender(display, painted, look, mapDark, scale)
    }
}

@Composable
private fun rememberMapRender(display: DisplayModel, painted: DashCards, look: DashLook, mapDark: Boolean, scale: Float): Bitmap? {
    val context = LocalContext.current
    val name = remember(display, painted, look, mapDark, scale) { "thumb-$display-$painted-$look-$mapDark-$scale" }
    val kept = key(name) {
        produceState<Kept>(Kept.Reading) { value = DashPictures.load(context, name)?.let(Kept::Found) ?: Kept.Missing }.value
    }
    if (kept != Kept.Missing) return (kept as? Kept.Found)?.bitmap
    val map = rememberPreviewMap(display, look, mapDark)
    val render = remember(display, painted, look, mapDark, scale, map) {
        DashMockup.render(display, painted, PREVIEW_ROAD, PREVIEW_TRIP.arrival, mapDark, look, scale, map.bitmap, !map.loading, map.arrow)
    }
    // only over a fully drawn map: a sketch or missing tiles would stay after the map comes back online
    if (map.complete) LaunchedEffect(render) { DashPictures.save(context, name, render) }
    return render
}

private sealed interface Kept {
    data object Reading : Kept
    data object Missing : Kept
    class Found(val bitmap: Bitmap) : Kept
}

/** The cards with the drag in progress: a card's [edit] or the arrow's [puck]. */
private fun DashCards.withEdits(edit: Placement?, puck: DashSpot?): DashCards {
    val placed = edit?.let(::placed) ?: this
    return puck?.let { placed.copy(layout = placed.layout.copy(puck = it)) } ?: placed
}

/** [item] at the slider's live [scale], when there is one. */
private fun DashCards.resized(item: DashItem?, scale: Float?) = if (item == null || scale == null) {
    this
} else {
    placed(Placement(item, layout.spots[item] ?: DashHud.DEFAULT_SPOTS.getValue(item), scale))
}

private fun DashCards.placed(p: Placement) =
    copy(layout = layout.copy(spots = layout.spots + (p.item to p.spot), scales = layout.scales + (p.item to p.scale)))

private const val PUCK_HIT = 24f // frame px round the arrow that pick it up

private val SELECTION_PAD = 4.dp
private val SELECTION_RADIUS = 8.dp
private val SELECTION_STROKE = 3.dp
private val SELECTION_HALO = 7.dp
private val GUIDE_STROKE = 1.5.dp

/** On screen: how close a card's edge or centre must come to a line to snap onto it. */
internal val SNAP_REACH = 12.dp

/** Space between two snapped cards: the selection outline's outer edge sits on the neighbour. */
internal val SNAP_GAP = SELECTION_PAD + SELECTION_HALO / 2

/** Cards only Waze feeds (speed limit, alert rail, lanes): the OpenStreetMap dash has no data for them. */
internal val WAZE_ONLY = setOf(DashItem.LIMIT, DashItem.ALERTS, DashItem.LANES)

/** The rider's layout with sample values, so every switched-on card shows ([waze] off: none of [WAZE_ONLY]). */
internal fun sampleCards(
    layout: DashLayout,
    waze: Boolean = false,
    wazeIcons: Map<String, Bitmap> = emptyMap(),
    tachLabels: DashTachometer.Labels = DashTachometer.Labels.NONE,
) = DashCards(
    layout = layout,
    turn = PREVIEW_TURN,
    trip = PREVIEW_TRIP,
    stats = PREVIEW_STATS,
    speedKmh = PREVIEW_SPEED,
    traffic = PREVIEW_TRAFFIC.takeIf { !waze }, // Waze gives no traffic
    speedLimitKmh = PREVIEW_LIMIT.takeIf { waze },
    alerts = if (waze) PREVIEW_ALERTS.map { (alert, icon) -> alert.copy(icon = wazeIcons[icon]) } else emptyList(),
    lanes = if (waze) PREVIEW_LANES else emptyList(),
    // the cards' shapes (the Waze speed card carries the limit sign) for hit tests and snaps; drawing sets the colours
    palette = DashPalette.DEFAULT.copy(waze = waze),
    reportIcons = layout.look.reportIcons(wazeIcons::get).takeIf { waze },
    tachLabels = tachLabels,
)

internal val DashItem.label
    get() = when (this) {
        DashItem.TURN -> R.string.home_dash_turns
        DashItem.TRIP -> R.string.home_dash_trip
        DashItem.STATS -> R.string.home_dash_stats
        DashItem.SPEED -> R.string.home_dash_speed
        DashItem.TRAFFIC -> R.string.home_dash_traffic
        DashItem.LIMIT -> R.string.home_dash_speed_limit
        DashItem.ALERTS -> R.string.home_dash_alerts
        DashItem.LANES -> R.string.home_dash_lanes
    }

internal val DashItem.body
    get() = when (this) {
        DashItem.TURN -> R.string.home_dash_turns_body
        DashItem.TRIP -> R.string.home_dash_trip_body
        DashItem.STATS -> R.string.home_dash_stats_body
        DashItem.SPEED -> R.string.home_dash_speed_body
        DashItem.TRAFFIC -> R.string.home_dash_traffic_body
        DashItem.LIMIT -> R.string.home_dash_speed_limit_body
        DashItem.ALERTS -> R.string.home_dash_alerts_body
        DashItem.LANES -> R.string.home_dash_lanes_body
    }

internal val DashItem.icon: ImageVector
    get() = when (this) {
        DashItem.TURN -> Icons.Filled.TurnRight
        DashItem.TRIP -> Icons.Filled.Schedule
        DashItem.STATS -> Icons.Filled.Insights
        DashItem.SPEED -> Icons.Filled.GpsFixed
        DashItem.TRAFFIC -> Icons.Filled.Traffic
        DashItem.LIMIT -> Icons.Filled.Speed
        DashItem.ALERTS -> Icons.Filled.PhotoCamera
        DashItem.LANES -> Icons.Filled.ViewWeek
    }

internal val DashStat.label
    get() = when (this) {
        DashStat.AIR -> R.string.vehicle_air
        DashStat.COOLANT -> R.string.vehicle_coolant
        DashStat.FUEL -> R.string.vehicle_fuel_economy
        DashStat.BATTERY -> R.string.vehicle_battery
    }

internal val DashStat.icon
    get() = when (this) {
        DashStat.AIR -> Icons.Filled.Air
        DashStat.COOLANT -> Icons.Filled.Thermostat
        DashStat.FUEL -> Icons.Filled.LocalGasStation
        DashStat.BATTERY -> Icons.Filled.BatteryFull
    }

// Sample values from a bike photo; the road bar is the dash's ASCII style (it strips diacritics), our cards are not.
private val PREVIEW_TURN = DashGuidance(icon = 35, distance = "250 m", street = "Nguyễn Khánh Toàn", thenIcon = 34, thenLabel = "Then")
private const val PREVIEW_MINUTES = 9
private val PREVIEW_TRAFFIC = trafficBar(
    totalM = 5_000.0,
    traveledM = 1_500.0,
    jams = listOf(
        Jam(2_300.0, 2_800.0, Congestion.MODERATE),
        Jam(2_800.0, 3_100.0, Congestion.HEAVY),
        Jam(4_200.0, 4_400.0, Congestion.MODERATE),
    ),
)
private val PREVIEW_TRIP = DashTrip(timeLeft = "9 min", distanceLeft = "3.5 km", arrival = "22:58")
internal const val PREVIEW_ROAD = "Đào Tấn" // the rider in DashPreviewMap
private const val PREVIEW_SPEED = 42
private const val PREVIEW_LIMIT = 50

// the sample alerts, each with the name of the drawable Waze NMAX shows for it
private val PREVIEW_ALERTS = listOf(
    DashAlert(AlertKind.SPEED_CAMERA, "300 m") to "icon_alerter_cam_speed",
    DashAlert(AlertKind.RED_LIGHT_CAMERA, "650 m") to "icon_alerter_cam_red_light",
)
internal val PREVIEW_ALERT_ICONS = PREVIEW_ALERTS.map { it.second } + DashReport.entries.mapNotNull { it.icon }
private val PREVIEW_LANES = listOf(DashLane(4, false), DashLane(1, true), DashLane(1, true), DashLane(32, false))
private val PREVIEW_STATS = LocalRecord(
    engineRpm = 6_200,
    batteryVolts = 14.4f,
    coolantCelsius = 86,
    airCelsius = 46,
    fuelKmPerL = 40f,
    throttlePercent = 45f,
)

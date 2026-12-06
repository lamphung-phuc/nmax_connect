package com.lampp.nmaxconnect.feature.map.ui.map

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.ui.dpadHighlight
import com.lampp.nmaxconnect.feature.map.ui.formatDuration
import com.lampp.nmaxconnect.feature.map.ui.icons.Sym
import com.lampp.nmaxconnect.feature.map.ui.theme.isAppInDarkTheme
import kotlin.math.roundToInt

// Landscape side-panel width for the place/results sheets (Google's landscape treatment):
// wide enough for the sheet content, narrow enough that a phone landscape (~730dp+) keeps a
// real map strip with all the right-side buttons beside it.
// Landscape side-panel width: half the screen up to a cap, floored at the old 400dp - the fixed
// 400 read too narrow on wide screens (user 2026-07-23); Google's landscape panel takes roughly
// half a phone's width too. Computed per-configuration in sidePanelWidth().
private val SIDE_PANEL_WIDTH_MIN = 400.dp
private val SIDE_PANEL_WIDTH_MAX = 600.dp

/** Gap in px between the puck glyph's center and the current-road pill below it (issue #288).
 *  The nav puck bitmap is 202px drawn at ~half that on screen, so this clears its lower edge. */
internal const val PUCK_LABEL_GAP_PX = NavFraming.ARROW_BELOW_PX

/** How far the OpenStreetMap credit lifts to clear the free-drive speed box, which sits in the same
 *  bottom-left corner: the box's height plus its 16 dp margin and a couple of dp of air. */
internal val SPEED_BOX_LIFT_DP = 78.dp

/** The nav FAB column: a stack of 56 dp buttons hard against the right edge with this much air
 *  outside it. MapCanvas steps MapLibre's compass in by [NAV_FAB_COLUMN_DP] in landscape so the
 *  two cannot overlap, which is the only reason these are shared constants rather than literals. */
internal val NAV_FAB_EDGE_DP = 16.dp
internal val NAV_FAB_COLUMN_DP = 56.dp + NAV_FAB_EDGE_DP

// The route chooser's body cap on short screens (issue #400): the map strip that must stay
// visible between the endpoints card and the chooser, the chooser's own header (handle + mode
// chips) above the body, and the least the body may shrink to.
internal const val CHOOSER_MAP_STRIP_DP = 96f
internal const val CHOOSER_HEADER_DP = 84f

// Landscape leaves a thinner strip of map: the column is short, and the endpoints card above it is
// what the panel must not reach.
internal const val CHOOSER_MAP_STRIP_LAND_DP = 16f

// Landscape floors: the expandable body may shrink to one row, and the card itself never gets
// squeezed below a usable height even if the endpoints card is unusually tall.
internal const val CHOOSER_BODY_MIN_LAND_DP = 64f
internal val CHOOSER_CARD_MIN_LAND_DP = 170.dp

// How far down the ramp the exit callout sits, past the maneuver point where the ramp leaves.
internal const val EXIT_CALLOUT_AHEAD_M = 70.0

// The blue turn bubble's tail sits on the corner itself; the steps below move it into the new
// street only when a light, stop sign or camera stands there.
internal const val TURN_CALLOUT_AHEAD_M = 0.0

/** Extra steps along the new street, tried in order, until no drawn light, stop sign or camera is
 *  within [TURN_CALLOUT_CLEAR_M] of the callout's anchor. */
internal val TURN_CALLOUT_STEPS_M = doubleArrayOf(0.0, 15.0, 30.0, 45.0, 60.0)
internal const val TURN_CALLOUT_CLEAR_M = 30.0
private val TURN_CALLOUT_TYPES = setOf(
    com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.TURN_LEFT, com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.TURN_RIGHT,
    com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.SLIGHT_LEFT, com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.SLIGHT_RIGHT,
    com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.SHARP_LEFT, com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.SHARP_RIGHT,
    com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.EXIT_ROUNDABOUT,
)

/** The street a turn maneuver enters, named the way the bubble shows it, or null when the
 *  maneuver is not a turn or names no street. */
internal fun turnCalloutRoadOf(m: com.lampp.nmaxconnect.feature.map.core.model.Maneuver?): String? =
    if (m == null || m.type !in TURN_CALLOUT_TYPES) null
    else m.road?.takeIf { it.isNotBlank() } ?: m.ref?.takeIf { it.isNotBlank() }
internal const val CHOOSER_BODY_MIN_DP = 120f

/** Density-aware default for the POI icon size: 1 at hdpi and above (every phone), scaling down
 *  with the density below that so fixed-pixel bitmaps keep a phone's physical size on ldpi/mdpi
 *  screens (car units, tiny phones). Floored so icons stay tappable. */
internal fun lowDensityIconScale(density: Float): Float =
    if (density >= 1.75f) 1f else (density / 2.625f).coerceIn(0.4f, 1f)

@Composable
internal fun sidePanelWidth(): androidx.compose.ui.unit.Dp {
    val w = LocalConfiguration.current.screenWidthDp
    // 0.56 of the width: with the cutout's margin taken off, that is the 47% Google's panel covers.
    return (w * 0.56f).dp.coerceIn(SIDE_PANEL_WIDTH_MIN, SIDE_PANEL_WIDTH_MAX)
}

/**
 * The OpenStreetMap credit in the map's bottom-left corner (issue #302), [start] and [bottom] in
 * from it. The basemap is OSM data and the ODbL asks for a visible credit wherever the map is
 * shown, so it stays up in every map state, browse and nav alike. The short form is deliberate:
 * the OSMF attribution guidelines accept "\u00a9 OpenStreetMap contributors" and "\u00a9 OpenStreetMap"
 * alike, and require that the credit make the ODbL findable, which the tap-through to
 * openstreetmap.org/copyright does. Do not shorten it further. MapLibre's own button is off (it
 * covered the scale bar and read as a control).
 *
 * It fades out while the speaker's three voice choices are slid open: that row runs across the
 * same strip and was drawn under the credit (issue #840). The row closes on its own in seconds.
 * Its own composable because MapScreen is at the verifier's limit.
 */
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.OsmCredit(
    darkTheme: Boolean,
    start: androidx.compose.ui.unit.Dp,
    bottom: androidx.compose.ui.unit.Dp,
    movingFree: Boolean,
) {
    val context = LocalContext.current
    val shown by androidx.compose.animation.core.animateFloatAsState(
        if (com.lampp.nmaxconnect.feature.map.ui.nav.VoiceSlideOutOpen.value) 0f else 1f,
        label = "osmCredit",
    )
    Text(
        stringResource(R.string.map_osm_attribution),
        style = MaterialTheme.typography.labelSmall,
        color = if (darkTheme) Color(0xFFB8C2CC) else Color(0xFF4A4A4A),
        modifier = Modifier
            .align(Alignment.BottomStart)
            .navigationBarsPadding()
            .padding(start = start, bottom = bottom + speedBoxLift(movingFree))
            .alpha(shown)
            .dpadHighlight(MaterialTheme.shapes.small)
            .clickable {
                runCatching {
                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.openstreetmap.org/copyright")))
                }
            }
            .padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

@Composable
internal fun InfoCard(
    title: String,
    body: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    pillLabel: String? = null,
    onPill: (() -> Unit)? = null,
    // Self-dismissing after this long, with the faster-route card's draining bar as the clock;
    // focus anywhere on the card (reaching for it with keys) freezes it. Null = stays put.
    autoMs: Long? = null,
) {
    // Fixed sheet palette so this banner reads as the same gray as the place sheet
    // and results list, not a wallpaper-tinted Material card.
    val dark = isAppInDarkTheme()
    val left = remember(body, autoMs) { androidx.compose.animation.core.Animatable(1f) }
    val dismiss = rememberUpdatedState(onAction)
    var held by remember(body) { mutableStateOf(false) }
    if (autoMs != null) {
        LaunchedEffect(body, autoMs, held) {
            if (held) return@LaunchedEffect
            val remaining = (autoMs * left.value).toInt()
            left.animateTo(0f, androidx.compose.animation.core.tween(remaining.coerceAtLeast(1), easing = androidx.compose.animation.core.LinearEasing))
            dismiss.value()
        }
    }
    Card(
        modifier.fillMaxWidth().onFocusChanged { held = it.hasFocus },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        if (pillLabel != null && onPill != null) {
            // With a primary action the card takes the UpdateCard layout: text block, then a
            // trailing row of quiet-dismiss + filled pill (reads by shape/fill, color-blind safe).
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 10.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onAction) { Text(actionLabel) }
                    Spacer(Modifier.width(4.dp))
                    Button(
                        onClick = onPill,
                        shape = CircleShape,
                        modifier = Modifier.dpadHighlight(CircleShape),
                    ) { Text(pillLabel) }
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = onAction) { Text(actionLabel) }
            }
        }
        if (autoMs != null) {
            com.lampp.nmaxconnect.feature.map.ui.MapProgressBarOf({ left.value }, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp))
        }
    }
}

/** Progress card for a region (state/country) offline download — the routing graph, then the
 *  region's place pack. Mirrors [VoiceDownloadCard] so a Settings-started download stays visible
 *  on the map. */
@Composable
internal fun RegionDownloadCard(name: String, places: Boolean, pct: Int, stage: Int = 0, fileStep: Int? = null, onCancel: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        // An update's two quiet moments, named: the file being checked and
                        // written (the bar sat at 100 with nothing said), and the whole file again
                        // when the small update did not fit (the count restarting from 0).
                        stage == 1 -> stringResource(
                            if (fileStep == 2) R.string.map_region_update_applying_map else R.string.map_region_update_applying,
                            name,
                        )
                        stage == 2 -> stringResource(
                            if (fileStep == 2) R.string.map_region_update_full_map else R.string.map_region_update_full,
                            name,
                            pct,
                        )
                        places -> stringResource(R.string.map_region_places_downloading, name, pct)
                        fileStep == 1 -> stringResource(R.string.map_region_placesfile_downloading, name, pct)
                        fileStep == 2 -> stringResource(R.string.map_region_map_downloading, name, pct)
                        else -> stringResource(R.string.map_region_downloading, name, pct)
                    },
                    modifier = Modifier.weight(1f),
                )
                if (onCancel != null) {
                    IconButton(onClick = onCancel, modifier = Modifier.size(28.dp).dpadHighlight(androidx.compose.foundation.shape.CircleShape)) {
                        Icon(Sym.Close, contentDescription = stringResource(R.string.mapscreen_cancel), modifier = Modifier.size(18.dp))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            com.lampp.nmaxconnect.feature.map.ui.MapProgressBar(if (stage == 1) null else pct / 100f)
        }
    }
}

/** A notice pushed through the signed calibration channel - level-tinted, with an
 *  optional "Learn more" link and a per-id Dismiss. */
@Composable
internal fun FasterRouteCard(
    savingSeconds: Double,
    onSwitch: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    // Issue #594: the offer used to wait forever, so a driver had to answer a prompt covering the
    // map with their hands on the wheel. It resolves itself now, and the bar across the bottom of
    // the card is the clock: no number to read at speed, and it drains toward whichever button is
    // about to be pressed for you.
    autoMs: Long = 10_000L,
    // Identity of THIS offer, so a recomposition (the speedo ticking, the ETA moving) cannot give
    // the driver their ten seconds back, and a second offer restarts the clock.
    offerKey: Any = savingSeconds,
) {
    val left = remember(offerKey, autoMs) { androidx.compose.animation.core.Animatable(1f) }
    val act = rememberUpdatedState(onSwitch) // an unanswered offer is taken, as Google does
    // REACHING FOR IT STOPS THE CLOCK (benwiley4000 on #594). The first cut gave key-driven phones
    // a longer window because reaching a button takes more presses, and he pointed out that this
    // is backwards: a longer window mostly means the interruption sits on the screen longer, since
    // someone driving with keys is LESS likely to answer at all. So everybody gets the same ten
    // seconds, and focus landing anywhere on the card, which is what reaching for it looks like on
    // a key-driven phone, freezes the countdown until it leaves again.
    var held by remember(offerKey) { mutableStateOf(false) }
    LaunchedEffect(offerKey, autoMs, held) {
        if (held) return@LaunchedEffect
        val remaining = (autoMs * left.value).toInt()
        left.animateTo(
            0f,
            androidx.compose.animation.core.tween(remaining.coerceAtLeast(1), easing = androidx.compose.animation.core.LinearEasing),
        )
        act.value()
    }
    Card(
        modifier
            .fillMaxWidth()
            .onFocusChanged { held = it.hasFocus },
        // The same dress as every other card in the stack (update, downloads, notices) and the
        // same pair as its own countdown bar (primary on secondaryContainer): it used to be the one
        // tertiary card with a primary bar inside, which read as a different kind of thing
        // (user 2026-09-23).
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.mapscreen_faster_route_title), fontWeight = FontWeight.SemiBold)
                Text(
                    stringResource(R.string.mapscreen_faster_route_saves, formatDuration(savingSeconds)),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            // The dismiss keeps an explicit contrast pair: under Material You a default primary
            // TextButton can land on the same pastel as the card (the "No" all but vanished,
            // user 2026-07-14); onSecondaryContainer is guaranteed against secondaryContainer. The
            // confirm is the app's filled primary pill, like the update card's, in the same color
            // as the countdown bar under it.
            TextButton(
                onClick = onDismiss,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSecondaryContainer),
            ) { Text(stringResource(R.string.mapscreen_no)) }
            Button(
                onClick = onSwitch,
                shape = CircleShape,
                modifier = Modifier.dpadHighlight(CircleShape),
            ) { Text(stringResource(R.string.mapscreen_switch)) }
        }
        // INSIDE the card, where every other progress bar in the app sits (user 2026-09-18: the
        // update card draws its bar inside the box and this one drew a hairline along the very
        // bottom edge, so the two read as different kinds of thing). The value is read in the draw
        // phase, so the countdown still never recomposes the card.
        com.lampp.nmaxconnect.feature.map.ui.MapProgressBarOf(
            { left.value },
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        )
    }
}

/**
 * The place sheet's top edge, read in LAYOUT by what follows it, plus the three yes/no answers
 * composition needs, which change only when the edge crosses a line. Composition reading the
 * edge itself recomposed all of MapScreen on every frame of a sheet drag or settle.
 */
internal class SheetEdge {
    val top = mutableStateOf(0)

    /** The place sheet is on screen. False while the search page or another surface has taken
     *  its place with the place still selected: what floats beside the sheet goes with it. */
    val shown = mutableStateOf(false)

    /** Reports the sheet's top edge as it moves, and its leaving. */
    val report: Modifier = SheetEdgeElement(this)

    fun gone() {
        if (shown.value) shown.value = false
        set(0)
    }
    val above40 = mutableStateOf(true) // top < 40% of the screen (it covers the search bar)
    val below55 = mutableStateOf(false) // top > 55% (room for the recenter button above it)
    val clearLayers = mutableStateOf(false) // top below the layers button
    var screenH = 0f
    var layersBottom = 0f

    fun seen(y: Int) {
        if (!shown.value) shown.value = true
        set(y)
    }

    fun set(y: Int) {
        top.value = y
        val a = y < screenH * 0.40f
        val b = y > screenH * 0.55f
        val c = y > layersBottom
        if (above40.value != a) above40.value = a
        if (below55.value != b) below55.value = b
        if (clearLayers.value != c) clearLayers.value = c
    }
}

private class SheetEdgeElement(val edge: SheetEdge) : androidx.compose.ui.node.ModifierNodeElement<SheetEdgeNode>() {
    override fun create() = SheetEdgeNode(edge)
    override fun update(node: SheetEdgeNode) { node.edge = edge }
    override fun equals(other: Any?) = other is SheetEdgeElement && other.edge === edge
    override fun hashCode() = System.identityHashCode(edge)
}

private class SheetEdgeNode(var edge: SheetEdge) : Modifier.Node(), androidx.compose.ui.node.GlobalPositionAwareModifierNode {
    override fun onGloballyPositioned(coordinates: androidx.compose.ui.layout.LayoutCoordinates) =
        edge.seen(coordinates.positionInRoot().y.roundToInt())
    override fun onDetach() = edge.gone()
}

/** The nav puck's screen position, read in layout by the labels pinned to it, plus whether it
 *  has one, which is all composition reads (the position moves every frame of a turn). */
internal class PuckScreen {
    val at = mutableStateOf<Offset?>(null)
    val have = mutableStateOf(false)

    fun set(o: Offset?) {
        at.value = o
        if (have.value != (o != null)) have.value = o != null
    }
}

/** An open custom map's layers for the results sheet's Layers chip (issue #669). */
class MapLayers(val names: List<String>, val hidden: Set<String>, val onToggle: (String) -> Unit)

/** The card shown when no location has come after a few seconds. With no network location on,
 *  it names that setting and offers the system's location page; else it suggests PSDS. */
@Composable
internal fun BoxScope.LocationTip(networkOff: Boolean, vm: MapViewModel) {
    val context = LocalContext.current
    InfoCard(
        title = stringResource(if (networkOff) R.string.mapscreen_location_tip_title else R.string.mapscreen_psds_tip_title),
        body = stringResource(if (networkOff) R.string.mapscreen_location_tip_body else R.string.mapscreen_psds_tip_body),
        actionLabel = stringResource(R.string.mapscreen_got_it),
        onAction = vm::dismissPsdsTip,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(16.dp),
        pillLabel = if (networkOff) stringResource(R.string.mapscreen_location_tip_settings) else null,
        onPill = if (networkOff) {
            {
                runCatching {
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        } else null,
    )
}

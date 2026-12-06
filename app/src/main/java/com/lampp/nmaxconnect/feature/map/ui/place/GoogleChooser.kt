package com.lampp.nmaxconnect.feature.map.ui.place

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.model.Route
import com.lampp.nmaxconnect.feature.map.ui.dpadHighlight
import com.lampp.nmaxconnect.feature.map.ui.formatDistance
import com.lampp.nmaxconnect.feature.map.ui.formatDuration
import com.lampp.nmaxconnect.feature.map.ui.icons.Sym
import com.lampp.nmaxconnect.feature.map.ui.nav.StepRow
import com.lampp.nmaxconnect.feature.map.ui.nav.StopDividerRow
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * The route chooser laid out like Google Maps' own (the 2026 layout, read off the app on the 4a),
 * an EXPERIMENT behind Settings > Diagnostics so it can be compared with [DirectionsPanel] on the
 * same build. What differs from the shipped chooser, all on purpose:
 *
 * - A header with the destination as the title and three round actions: options, share, close.
 * - ONE route summary - the selected route's time in its traffic color, the distance, and a line
 *   saying why it is the pick - instead of a list of route cards. The other routes are chosen
 *   from their time bubbles on the map ([com.lampp.nmaxconnect.feature.map.ui.map.RouteBubble]), or by tapping their line.
 * - Expanding the sheet shows the time chips, "add a stop along the way", and the TURN
 *   LIST inline (Google's expanded sheet), with the stop bands from the steps sheet.
 * - A sticky bottom bar: Start, Add stops, Share.
 */
@Composable
fun GoogleStyleDirectionsPanel(
    routes: List<Route>,
    activeRoute: Route?,
    onStartNav: () -> Unit,
    onSearchAlongRoute: (String) -> Unit,
    onTimeSelected: (Int, Long?) -> Unit = { _, _ -> },
    onEditStops: () -> Unit,
    onShare: () -> Unit,
    onClose: () -> Unit,
    onStep: (Int) -> Unit = {},
    destName: String? = null,
    destAddress: String? = null,
    legStarts: List<Pair<Int, String>> = emptyList(),
    minimizeTick: Int = 0,
    onCollapsedChange: (Boolean) -> Unit = {},
    bodyMaxDp: Float? = null,
    /** Landscape: the column is short, so the card tightens up and its middle scrolls. */
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val title = destName ?: stringResource(R.string.place_mode_motorbike)
    val collapsed = remember { mutableStateOf(true) } // Google opens at the summary, not the list
    val firstFocus = com.lampp.nmaxconnect.feature.map.ui.rememberDpadAutoFocus() // D-pad: the panel opens on the header's actions
    // A third, smaller state below the summary (issue #616): the time and Start on one line, so a
    // small screen can see the route. Handle tap: summary <-> minimized (list -> summary); swipe
    // down from the summary minimizes, swipe up restores; a map pan minimizes.
    val minimized = remember { mutableStateOf(false) }
    // Back on the minimized picker brings the picker back; only the next Back leaves the route.
    RoutePanelBack(minimized.value) { minimized.value = false }
    var downPull by remember { mutableStateOf(0f) }
    val bodyMax = (LocalConfiguration.current.screenHeightDp * 0.58f).let { cap -> bodyMaxDp?.let { minOf(cap, it) } ?: cap }
    val bodyH = remember { Animatable(0f) }
    val settleSpec = remember { spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 350f) }
    val decay = remember { exponentialDecay<Float>(frictionMultiplier = 1.6f) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val bodyScroll = rememberScrollState()
    LaunchedEffect(collapsed.value) {
        onCollapsedChange(collapsed.value)
        val target = if (collapsed.value) 0f else bodyMax
        if (bodyH.targetValue != target) bodyH.animateTo(target, settleSpec)
    }
    fun dragBy(dyPx: Float) {
        val dyDp = with(density) { dyPx.toDp().value }
        if (minimized.value) { downPull += dyDp; return }
        if (bodyH.value <= 0f && dyDp > 0f) downPull += dyDp else if (dyDp < 0f) downPull = 0f
        scope.launch { bodyH.snapTo((bodyH.value - dyDp).coerceIn(0f, bodyMax)) }
    }
    fun settle(velocityPxPerSec: Float) {
        val vDp = with(density) { velocityPxPerSec.toDp().value }
        val pulled = downPull; downPull = 0f
        if (minimized.value) {
            if (vDp < -FLING_COMMIT_DPS || pulled < -40f) minimized.value = false
            return
        }
        if (bodyH.value <= 0f && (vDp > FLING_COMMIT_DPS || pulled > 40f)) { minimized.value = true; return }
        val naturalEnd = decay.calculateTargetValue(bodyH.value, -vDp)
        val target = when {
            vDp < -FLING_COMMIT_DPS -> bodyMax
            vDp > FLING_COMMIT_DPS -> 0f
            else -> if (kotlin.math.abs(naturalEnd) < kotlin.math.abs(bodyMax - naturalEnd)) 0f else bodyMax
        }
        scope.launch {
            bodyH.animateTo(target, settleSpec, initialVelocity = -vDp)
            collapsed.value = target == 0f
        }
    }
    val conn = remember {
        object : NestedScrollConnection {
            private var dragging = false
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y > 0f && bodyScroll.value == 0 && bodyH.value > 0f) { dragging = true; dragBy(available.y); return available }
                if (available.y < 0f && bodyH.value < bodyMax) { dragging = true; dragBy(available.y); return available }
                return Offset.Zero
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (dragging) { dragging = false; settle(available.y); return available }
                return Velocity.Zero
            }
        }
    }
    var seenTick by remember { mutableStateOf(minimizeTick) }
    LaunchedEffect(minimizeTick) {
        if (minimizeTick == seenTick) return@LaunchedEffect
        seenTick = minimizeTick
        if (collapsed.value) { minimized.value = true; return@LaunchedEffect }
        bodyH.animateTo(0f, settleSpec)
        collapsed.value = true
    }

    Card(
        modifier.fillMaxWidth(),
        shape = com.lampp.nmaxconnect.feature.map.ui.theme.mapSheetShape,
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, contentColor = ink),
    ) {
        Column(
            Modifier
                .navigationBarsPadding()
                .pointerInput(Unit) { sheetDragGestures(dragBy = { dragBy(it) }, settle = { settle(it) }) }
                .padding(top = if (compact) 2.dp else 6.dp, bottom = if (compact) 6.dp else 12.dp),
        ) {
            Box(
                Modifier.fillMaxWidth().dpadHighlight(MaterialTheme.shapes.small).clickable {
                    if (!collapsed.value) collapsed.value = true else minimized.value = !minimized.value
                }
                    .padding(vertical = if (compact) 2.dp else 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(dim.copy(alpha = 0.4f)))
            }
            if (minimized.value) {
                val r = activeRoute ?: routes.firstOrNull()
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            title,
                            style = MaterialTheme.typography.titleMedium,
                            color = ink,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                        if (r == null) {
                            CircularProgressIndicator(Modifier.padding(top = 4.dp).size(18.dp), strokeWidth = 2.dp)
                        } else {
                            val eta = r.durationInTrafficSeconds ?: r.durationSeconds
                            Text(
                                buildAnnotatedString {
                                    withStyle(SpanStyle(color = trafficEtaColor(r) ?: ink, fontWeight = FontWeight.Medium, fontSize = 20.sp)) { append(formatDuration(eta)) }
                                    withStyle(SpanStyle(color = dim, fontSize = 16.sp)) { append(" (${formatDistance(r.distanceMeters)})") }
                                },
                            )
                        }
                    }
                    if (r != null) {
                        Spacer(Modifier.width(8.dp))
                        StartNavButton(onClick = onStartNav)
                    }
                }
                return@Column
            }
            // Header: the place is the title, the actions are round buttons (Google's grammar).
            Row(
                Modifier.padding(start = 20.dp, end = 12.dp).focusRequester(firstFocus),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                    color = ink,
                    maxLines = if (compact) 1 else 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                // Landscape: smaller circles, or they stand taller than the tab row and cross the divider.
                RoundAction(Sym.Tune, stringResource(R.string.exp_chooser_options), small = compact) {
                    collapsed.value = false
                    scope.launch { bodyScroll.animateScrollTo(0) }
                }
                Spacer(Modifier.width(8.dp))
                RoundAction(Sym.Share, stringResource(R.string.place_share), small = compact, onClick = onShare)
                Spacer(Modifier.width(8.dp))
                RoundAction(Sym.Close, stringResource(R.string.place_close_directions), small = compact, onClick = onClose)
            }
            // The selected route, summarized. Always visible (the collapsed sheet is this).
            val route = activeRoute ?: routes.firstOrNull()
            // LANDSCAPE (compact): everything between the header and the action bar scrolls, so a
            // short column can never push the Start button off the card or grow over the endpoints
            // card above it (user 2026-09-17).
            Column(
                if (compact) Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()) else Modifier,
            ) {
                Column(Modifier.padding(start = 20.dp, end = 16.dp, top = if (compact) 6.dp else 12.dp)) {
                    if (route == null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(stringResource(R.string.place_finding_route), style = MaterialTheme.typography.bodyMedium, color = dim)
                        }
                    } else {
                        val eta = route.durationInTrafficSeconds ?: route.durationSeconds
                        val fastest = routes.minOfOrNull { it.durationInTrafficSeconds ?: it.durationSeconds } ?: eta
                        val deltaMin = ((eta - fastest) / 60.0).roundToInt()
                        route.savedName?.let { SavedRouteChip(it, Modifier.padding(bottom = 6.dp)) }
                        Text(
                            buildAnnotatedString {
                                withStyle(SpanStyle(color = trafficEtaColor(route) ?: ink, fontWeight = FontWeight.Medium, fontSize = 22.sp)) {
                                    append(formatDuration(eta))
                                }
                                withStyle(SpanStyle(color = dim, fontSize = 18.sp)) { append(" (${formatDistance(route.distanceMeters)})") }
                            },
                        )
                        Spacer(Modifier.height(2.dp))
                        // "Fastest" belongs to the fastest route only: a near-tie a few seconds slower
                        // rounds to the same minute and used to claim it too.
                        val isFastest = routes.indexOfFirst { (it.durationInTrafficSeconds ?: it.durationSeconds) == fastest } == routes.indexOf(route)
                        val via = route.summary?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.exp_chooser_via, it) }
                        Text(
                            when {
                                isFastest && routes.size > 1 -> listOfNotNull(stringResource(R.string.exp_chooser_fastest), via).joinToString(" · ")
                                deltaMin >= 1 -> listOfNotNull(stringResource(R.string.exp_chooser_slower, formatDuration(eta - fastest)), via).joinToString(" · ")
                                else -> via ?: ""
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = dim,
                        )
                    }
                }
                // Expandable body: options, add-along-the-way, and the inline turn list.
                val bodyComposed by remember { derivedStateOf { !collapsed.value || bodyH.value > 1f } }
                if (bodyComposed && route != null) {
                    Column(
                        Modifier
                            .graphicsLayer {
                                alpha = (bodyH.value / 120f).coerceIn(0f, 1f)
                                clip = true
                                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                            }
                            .layout { measurable, constraints ->
                                val cap = bodyH.value.dp.roundToPx().coerceAtLeast(0)
                                val pl = measurable.measure(constraints.copy(maxHeight = minOf(constraints.maxHeight, cap)))
                                layout(pl.width, pl.height) { pl.place(0, 0) }
                            },
                    ) {
                        Column(Modifier.nestedScroll(conn).verticalScroll(bodyScroll).padding(top = 12.dp)) {
                            Box(Modifier.padding(horizontal = 16.dp)) {
                                DepartTimeChooser(route, dim, onTimeSelected = onTimeSelected)
                            }
                            Text(
                                stringResource(R.string.exp_chooser_along),
                                style = MaterialTheme.typography.titleSmall,
                                color = ink,
                                modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 8.dp),
                            )
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                com.lampp.nmaxconnect.feature.map.ui.QuickCategories.all().map { Triple(it.label, it.query, it.icon) }.forEach { (labelRes, query, icon) ->
                                    FilterChip(
                                        selected = false,
                                        onClick = { onSearchAlongRoute(query) },
                                        label = { Text(stringResource(labelRes)) },
                                        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = dim) },
                                        shape = CircleShape,
                                    )
                                }
                            }
                            if (route.maneuvers.isNotEmpty()) {
                                Text(
                                    stringResource(R.string.place_steps),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ink,
                                    modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 4.dp),
                                )
                                Column(Modifier.padding(start = 20.dp, end = 8.dp)) {
                                    route.maneuvers.forEachIndexed { i, m ->
                                        legStarts.firstOrNull { it.first == i }?.let { (_, name) -> StopDividerRow(name) }
                                        StepRow(
                                            m = m, active = false, highlighted = false, romanize = { it },
                                            destName = destName, destAddress = destAddress,
                                            // The list drops to the summary, or it covers the map
                                            // the step is shown on. Keys go back to the header.
                                            onClick = {
                                                onStep(i)
                                                collapsed.value = true
                                                runCatching { firstFocus.requestFocus() }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // Sticky action bar.
            if (route != null) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = if (compact) 6.dp else 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StartNavButton(onClick = onStartNav)
                    FilledTonalButton(onClick = onEditStops) {
                        Icon(Sym.AddLocationAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.exp_chooser_add_stops))
                    }
                    // Share is the header's round button alone (issue #814): a second one here did
                    // the same thing.
                }
            }
        }
    }
}

/** Whether the route picker on screen is minimized. MapScreen reads it to leave Back to the
 *  picker (it cannot take another argument: the method size limit). */
internal object RoutePanelState {
    val minimized = mutableStateOf(false)
}

/** A minimized route picker takes Back to restore itself (user 2026-10-06: a back swipe while
 *  looking at the route on the map closed the route and brought the place card back). */
@Composable
internal fun RoutePanelBack(minimized: Boolean, restore: () -> Unit) {
    androidx.compose.runtime.DisposableEffect(minimized) {
        RoutePanelState.minimized.value = minimized
        onDispose { RoutePanelState.minimized.value = false }
    }
    androidx.activity.compose.BackHandler(enabled = minimized && com.lampp.nmaxconnect.feature.map.ui.LocalSheetActive.current, onBack = restore)
}

/** Google's round header action: a tonal circle with a glyph. */
@Composable
internal fun RoundAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, small: Boolean = false, onClick: () -> Unit) {
    if (small) {
        // A plain box: IconButton keeps a 48 dp minimum, which is what stood over the divider.
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).dpadHighlight(CircleShape).clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp)) }
        return
    }
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    HeaderCircleButton(icon, label, tint, tint, onClick = onClick)
}

/** A saved route's mark in the route lists (issue #622): its name in a filled pill, so it reads
 *  as YOURS at a glance instead of as one more "via". */
@Composable
internal fun SavedRouteChip(name: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.tertiaryContainer)
            .padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Sym.Bookmark, contentDescription = null,
            tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            stringResource(R.string.route_saved_label, name),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}

/** Start stays dead while a drive spins up (naming the route, the first fix can take seconds), so
 *  the button says it heard the tap. Set by NavController, which also guards a second start. */
internal object NavStarting {
    val on = androidx.compose.runtime.mutableStateOf(false)
}

@Composable
internal fun StartNavButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val starting = NavStarting.on.value
    Button(onClick = onClick, enabled = !starting, modifier = modifier) {
        if (starting) {
            androidx.compose.material3.CircularProgressIndicator(
                modifier = Modifier.size(androidx.compose.material3.ButtonDefaults.IconSize),
                color = androidx.compose.material3.LocalContentColor.current,
                strokeWidth = 2.dp,
            )
        } else {
            Icon(Sym.Navigation, contentDescription = null, modifier = Modifier.size(androidx.compose.material3.ButtonDefaults.IconSize))
        }
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.place_start))
    }
}

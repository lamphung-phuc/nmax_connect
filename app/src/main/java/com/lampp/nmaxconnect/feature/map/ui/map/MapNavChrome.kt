package com.lampp.nmaxconnect.feature.map.ui.map

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.model.ManeuverType
import com.lampp.nmaxconnect.feature.map.ui.Units
import com.lampp.nmaxconnect.feature.map.ui.formatSpeed
import com.lampp.nmaxconnect.feature.map.ui.icons.Sym
import com.lampp.nmaxconnect.feature.map.ui.nav.ManeuverBanner
import com.lampp.nmaxconnect.feature.map.ui.place.DirectionsPanel
import com.lampp.nmaxconnect.feature.map.ui.theme.isAppInAmoled
import com.lampp.nmaxconnect.feature.map.ui.theme.isAppInDarkTheme
import kotlin.math.roundToInt

/** The nav bar and the step sheet it opens into: flush with the screen's bottom edge in portrait
 *  (the card pads its own content off the system bar), a floating card in the landscape column. */
internal fun Modifier.navBarHost(landscape: Boolean): Modifier =
    if (landscape) this.padding(start = NAV_LAND_EDGE_DP, end = 16.dp) else this

/** Landscape nav cards sit this far from the safe left edge, as Google's do. */
private val NAV_LAND_EDGE_DP = 8.dp

/** The drive's lower-left corner: the speed box, or the Re-center pill while the camera is away
 *  from the car. One call from MapScreen, which has no room for the two. */
@Composable
internal fun BoxScope.NavCorner(
    state: MapUiState,
    navAway: Boolean,
    movingFree: Boolean,
    landscapeChrome: Boolean,
    navBarClearance: androidx.compose.ui.unit.Dp,
    chromeLift: androidx.compose.ui.unit.Dp,
    onRecenter: () -> Unit,
) {
    // Driving mode's bar (issue #727) takes the drive bar's place: the box sits above it in
    // portrait and beside it in landscape, and shows from the first fix, standing still too.
    val drivingBar = SearchGates.drivingChromeLive.value
    // Landscape drive: both sit in line with the bottom bar, just to its right.
    val beside = (state.navigating || drivingBar) && landscapeChrome
    val barRightPx = if (state.navigating) navBarRightPx.intValue else com.lampp.nmaxconnect.feature.map.ui.nav.DrivingBar.rightPx.intValue
    val besideStart = with(LocalDensity.current) { barRightPx.toDp() } + 10.dp
    val drivingClearance = with(LocalDensity.current) { com.lampp.nmaxconnect.feature.map.ui.nav.DrivingBar.heightPx.intValue.toDp() } + 16.dp
    if (navAway) com.lampp.nmaxconnect.feature.map.ui.nav.NavRecenterPill(
        onClick = onRecenter,
        modifier = Modifier.align(Alignment.BottomStart).navigationBarsPadding()
            .padding(start = if (landscapeChrome) besideStart else 16.dp, bottom = if (landscapeChrome) 16.dp else navBarClearance),
    )
    val drivingBox = drivingBar && state.myLocation != null
    if (!navAway && com.lampp.nmaxconnect.feature.map.ui.SpeedDisplay.on.value && (((state.navigating && !state.showSteps && !state.editingStops) && state.mySpeed != null) || movingFree || drivingBox)) {
        SpeedWidget(
            speedMps = state.mySpeed,
            imperial = Units.imperial.value,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                // During nav the box clears the ETA bar; free-driving there is no bar, so it
                // sits low in the corner, level with the locate FAB (user 2026-07-14). The
                // scale bar yields the spot while the box is there.
                .padding(
                    start = if (beside) besideStart else 16.dp,
                    bottom = if (beside) 16.dp else if (state.navigating) navBarClearance else if (drivingBar) drivingClearance else 16.dp + chromeLift,
                )
                .popIn(),
        )
    }
}

/** The buttons that float over the browse map (locate, parking, layers): one surface for all. */
@Composable
internal fun mapButtonColor() = MaterialTheme.colorScheme.primaryContainer

/** The glyph on one of those buttons. [accent] is for a button that carries state, like a saved parking spot. */
@Composable
internal fun mapButtonInk(accent: Color? = null) = accent ?: MaterialTheme.colorScheme.onPrimaryContainer

/** The locate button's shape (issue #797), read where `CircleShape` was: a getter for a getter, so
 *  `MapScreen` grows no bytecode (see the size notes). */
internal val mapButtonShape: androidx.compose.ui.graphics.Shape = androidx.compose.foundation.shape.CircleShape

/** The locate button's face. */
@Composable
internal fun LocateGlyph() {
    Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
        Icon(Sym.MyLocation, contentDescription = stringResource(R.string.mapscreen_center_on_my_location))
    }
}

/** Building-overlay debug badge + UI-thread FPS readout (Settings -> Developer). Split out of
 *  MapScreen on 2026-09-13: the MapScreen composable had grown past the JVM 64 KB method limit
 *  in the debug variant (Compose source info counts), and this block was the cleanest cut. */

/** The classic route chooser, split out of MapScreen (verifier limit, see PipNavOverlay). */
@Composable
internal fun BoxScope.ClassicDirectionsHost(
    state: MapUiState,
    vm: MapViewModel,
    onStartNav: () -> Unit,
    dirPanTick: Int,
    onMinimized: (Boolean) -> Unit,
    bodyMaxDp: Float?,
    landscapeChrome: Boolean,
    sidePanelWidthDp: androidx.compose.ui.unit.Dp,
    onTopPx: (Int) -> Unit,
) {
    val destLabel = if (state.directionsReversed) (state.directionsOrigin?.name ?: stringResource(R.string.mapscreen_your_location))
    else (state.selected?.name ?: stringResource(R.string.mapscreen_destination))
    DirectionsPanel(
        destinationName = destLabel,
        routes = state.routes,
        activeRoute = state.activeRoute,
        onSelectRoute = vm::selectRoute,
        onStartNav = onStartNav,
        minimizeTick = dirPanTick,
        onSteps = if (state.activeRoute != null) vm::openSteps else null,
        onSearchAlongRoute = vm::searchAlongRoute,
        onTimeSelected = vm::setDirectionsTime,
        onCollapsedChange = onMinimized,
        bodyMaxDp = bodyMaxDp,
        // Landscape: a LEFT side panel, width-capped, exactly like the place and results
        // sheets beside it (issue #297). As a full-width bottom sheet its open height ate
        // a landscape screen whole - the map was not merely obscured, it was completely
        // gone, which is a poor way to ask someone to choose between routes drawn on it.
        modifier = Modifier
            .align(if (landscapeChrome) Alignment.BottomStart else Alignment.BottomCenter)
            .onGloballyPositioned { onTopPx(it.boundsInWindow().top.roundToInt()) }
            .landscapeColumn(landscapeChrome, sidePanelWidthDp),
    )
}

@Composable
internal fun BoxScope.BuildingDebugBadge(overlayDebugState: String) {
    val label = when {
        overlayDebugState == "drawing" -> "MS bldg: DRAWING"
        overlayDebugState == "hidden" -> "MS bldg: hidden (OSM dense)"
        else -> "MS bldg: none here"
    }
    var fps by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        var frames = 0
        var acc = 0L
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (last != 0L) {
                    acc += now - last
                    frames++
                    if (acc >= 500_000_000L) { // recompute twice a second
                        fps = (frames * 1_000_000_000.0 / acc).toInt()
                        frames = 0; acc = 0L
                    }
                }
                last = now
            }
        }
    }
    Column(
        Modifier
            .align(Alignment.BottomStart)
            .padding(start = 8.dp, bottom = 92.dp)
            .background(androidx.compose.ui.graphics.Color(0xCC000000), MaterialTheme.shapes.extraSmall)
            .padding(horizontal = 6.dp, vertical = 3.dp),
    ) {
        Text("$fps fps", color = androidx.compose.ui.graphics.Color.White, fontSize = 11.sp)
        Text(label, color = androidx.compose.ui.graphics.Color.White, fontSize = 11.sp)
    }
}

/** The turn card at the top of the nav screen (live maneuver, or the previewed step while
 *  swiping ahead). Split out of MapScreen on 2026-09-13 - see [BuildingDebugBadge]. */
@Composable
internal fun BoxScope.NavTurnBanner(
    state: MapUiState,
    vm: MapViewModel,
    landscapeChrome: Boolean,
    sidePanelWidthDp: androidx.compose.ui.unit.Dp,
    onBottomPx: (Int) -> Unit,
) {
    val mans = state.activeRoute?.maneuvers
    val liveStep = state.nav.stepIndex
    val previewing = state.previewStepIndex != null
    // Show the previewed step when swiping ahead, else the live maneuver.
    val shownIdx = (state.previewStepIndex ?: liveStep).coerceIn(0, mans?.lastIndex ?: 0)
    val shown = mans?.getOrNull(shownIdx)
    // A roundabout's own EXIT step is not a "then": it repeats the same roundabout ("At the
    // roundabout, take the 2nd exit" twice read as two roundabouts, real drive 2026-10-03). The
    // "then" is the maneuver after it, at the combined distance.
    val skipRbExit = shown?.type == com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.ROUNDABOUT &&
        mans?.getOrNull(shownIdx + 1)?.type == com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.EXIT_ROUNDABOUT
    val next = mans?.getOrNull(shownIdx + if (skipRbExit) 2 else 1)
    // Show the real romanized road name where the basemap gave us one (issue #184): swap the
    // local-script name in the instruction for its Latin form. No ICU fallback here - a name we
    // have no real romanization for keeps its local script (a skeleton on a sign reads broken).
    val navUiLang = com.lampp.nmaxconnect.feature.map.ui.AppLocale.effective().language
    fun navRomanize(s: String): String =
        if (s.isEmpty() || state.roadNameLatin.isEmpty()) s
        else com.lampp.nmaxconnect.feature.map.core.voice.SpokenScript.forDisplay(s, navUiLang, state.roadNameLatin)
    ManeuverBanner(
        offRoute = state.nav.offRoute,
        // The road inside the text is abbreviated the way the pill does it (issue #837); the
        // voice keeps the full words from `maneuverText`.
        text = navRomanize(com.lampp.nmaxconnect.feature.map.core.util.RoadNameShort.inText(if (previewing) (shown?.instruction.orEmpty()) else state.maneuverText, shown?.road)),
        // The headline distance is the APPROACH to the shown maneuver. A maneuver's own
        // distanceMeters is the travel AFTER it (Route.kt convention) — showing it here
        // put the leg-after on the previewed step's headline ("3.1 mi — Turn right onto
        // Elm St" for a turn 500 ft after the previous one). The approach leg is the
        // PREVIOUS maneuver's after-distance.
        distanceMeters = if (previewing) {
            mans?.getOrNull(shownIdx - 1)?.distanceMeters ?: state.nav.distanceToNextManeuver
        } else {
            state.nav.distanceToNextManeuver
        },
        type = shown?.type ?: ManeuverType.STRAIGHT,
        roundabout = shown?.roundabout,
        ref = shown?.ref,
        laneHint = shown?.laneHint,
        lanes = shown?.lanes.orEmpty(),
        nextText = next?.instruction?.let { navRomanize(com.lampp.nmaxconnect.feature.map.core.util.RoadNameShort.inText(it, next.road)) },
        nextType = next?.type,
        nextRoundabout = next?.roundabout,
        // The road being driven = the one entered by the LIVE maneuver last passed
        // (never the previewed one - previewing shouldn't change where you "are").
        currentRef = mans?.getOrNull(liveStep - 1)?.let { m -> m.roadAt(m.distanceMeters - state.nav.distanceToNextManeuver).second },
        // The shown→next gap is the SHOWN maneuver's step length (a maneuver's distanceMeters is
        // the travel AFTER it, to the next maneuver — both OSRM and the Google parser use that
        // convention). Passing next.distanceMeters was the next→next-next gap: it made "then
        // Arrive" (ARRIVE has 0 after it) show permanently while approaching the final turn, and
        // suppressed true exit-then-merge compounds whose merge had a long following leg.
        nextDistanceMeters = shown?.distanceMeters?.let { d -> if (skipRbExit) d + (mans?.getOrNull(shownIdx + 1)?.distanceMeters ?: 0.0) else d },
        destName = state.arrivedLabel,
        destAddress = state.navDestAddress,
        // Speed-scaled approach gate for lanes + the "then" row: identity at city speeds
        // (≤ ~60 mph), ~1 km ≈ 30 s at highway speed — Google's cadence.
        laneShowM = maxOf(800.0, (state.mySpeed ?: 0f).toDouble() * 30.0),
        previewing = previewing,
        onPreviewNext = { vm.previewStep((shownIdx + 1).coerceAtMost(mans?.lastIndex ?: liveStep)) },
        onPreviewPrev = { if (shownIdx - 1 <= liveStep) vm.clearPreview() else vm.previewStep(shownIdx - 1) },
        onExitPreview = vm::clearPreview,
        // Landscape: the turn card becomes a LEFT column rather than a full-width banner
        // (issue #297). Spanning the width, it and the ETA bar left a thin horizontal
        // sliver of map between them with the puck half under the bar - the road ahead is
        // exactly what you need to see while driving.
        modifier = Modifier
            .align(if (landscapeChrome) Alignment.TopStart else Alignment.TopCenter)
            .landscapeColumn(landscapeChrome, sidePanelWidthDp)
            .statusBarsPadding()
            .padding(start = if (landscapeChrome) NAV_LAND_EDGE_DP else 12.dp, top = 12.dp, end = 12.dp, bottom = 12.dp)
            // Report the banner's bottom edge so the compass can drop just below it (any height),
            // and to the drive camera, which keeps the road ahead out from under it.
            .onGloballyPositioned {
                onBottomPx((it.positionInRoot().y + it.size.height).roundToInt())
                NavChromeEdges.bannerBottomPx = (it.positionInWindow().y + it.size.height).roundToInt()
            },
    )
}

/** The right edge of the speed readout in window px, 0 while it is not shown. Read in the road
 *  pill's layout pass, so the pill takes exactly the room beside it. File-level on purpose: a
 *  `remember` in MapScreen is a composable call, and that function is at the verifier's limit. */
internal val speedBoxRightPx = androidx.compose.runtime.mutableIntStateOf(0)

/** The drive bar's right edge in window px: in landscape the speed box and Re-center sit just past it. */
internal val navBarRightPx = androidx.compose.runtime.mutableIntStateOf(0)

/** The top of the nav button column, in window px: the compass sits on it, as the column's first button. */
internal val navFabTopPx = androidx.compose.runtime.mutableIntStateOf(0)

/** The road name in the floating pill: street words shortened as a sign does it (issue #837),
 *  the text shrunk to 80 percent before it is cut with an ellipsis. */
@Composable
internal fun RoadPillText(name: String) {
    val text = remember(name) { com.lampp.nmaxconnect.feature.map.core.util.RoadNameShort.shorten(name) }
    val scale = remember(text) { androidx.compose.runtime.mutableFloatStateOf(1f) }
    val style = MaterialTheme.typography.titleMedium
    // Its height (the tallest at this density and font scale) is what the drive camera leaves
    // under the arrow for it.
    val dens = LocalDensity.current
    val pillKey = dens.density * 100f + dens.fontScale
    Text(
        text,
        style = style,
        fontSize = style.fontSize * scale.floatValue,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (it.hasVisualOverflow && scale.floatValue > 0.8f) scale.floatValue = (scale.floatValue * 0.94f).coerceAtLeast(0.8f) },
        modifier = Modifier
            .onSizeChanged { NavChromeEdges.pill(it.height, pillKey) }
            .padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

@Composable
private fun SpeedWidget(
    speedMps: Float?,
    imperial: Boolean,
    modifier: Modifier = Modifier,
) {
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { speedBoxRightPx.intValue = 0 } }
    val modifier = modifier.onGloballyPositioned { c ->
        val at = c.positionInWindow()
        speedBoxRightPx.intValue = (at.x + c.size.width).roundToInt()
        // The drive camera keeps the arrow above the box once large text widens it under the arrow.
        NavChromeEdges.speedTopPx = at.y.roundToInt()
        NavChromeEdges.speedRightPx = speedBoxRightPx.intValue
    }
    val dark = isAppInDarkTheme()
    val amoled = isAppInAmoled()
    // Smooth the DISPLAYED speed (Google shows the fused estimate, not each raw doppler sample - the
    // raw 1 Hz readout flickered 59/60/61 at a steady cruise), with a small deadband so a stop reads
    // a clean 0 instead of 1 mph jitter.
    val speedAnim = animateFloatAsState(
        targetValue = (speedMps ?: 0f).let { if (it < 0.4f) 0f else it },
        animationSpec = tween(durationMillis = 600),
        label = "speed",
    )
    // Read through the DISPLAYED number: the tween changes every frame for 600 ms of each second,
    // and reading it directly recomposed the widget ~36 times a second to show the same digits.
    val shownSpeed by remember(imperial) {
        androidx.compose.runtime.derivedStateOf {
            val k = if (imperial) 2.236936f else 3.6f
            kotlin.math.round(speedAnim.value * k) / k
        }
    }
    val (value, unit) = formatSpeed(shownSpeed)
    Surface(
        shape = MaterialTheme.shapes.medium,
        border = if (amoled) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("$value", fontSize = 25.sp, fontWeight = FontWeight.Bold, lineHeight = 27.sp)
                Text(unit, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 10.sp)
            }
        }
    }
}

/** Reads scale-bar state from an isolated [MutableState] so per-frame scale changes
 *  recompose only the scale bar, not the entire [MapScreen]. Bottom-left, 30 dp up (the OSM
 *  credit owns the strip under it), and above the free-drive speed box while that is drawn
 *  ([speedBoxLift]). */
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.ScaleBarReader(
    state: MutableState<Double>,
    movingFree: Boolean,
    chromeLift: androidx.compose.ui.unit.Dp,
) {
    // Drawn on the map, so it follows the MAP's theme (Settings > Appearance > Map), read here
    // rather than in MapScreen, which has no bytecode to spare (see PipNavOverlay).
    ScaleBar(
        metersPerPixel = state.value,
        dark = com.lampp.nmaxconnect.feature.map.ui.theme.isMapDark(),
        modifier = Modifier
            .align(Alignment.BottomStart)
            .navigationBarsPadding()
            .padding(start = 46.dp, bottom = 30.dp + chromeLift + speedBoxLift(movingFree)),
    )
}

/**
 * How far the map credit and the scale bar rise to clear the free-drive speed box, which takes
 * their low corner while it is drawn: [SPEED_BOX_LIFT_DP] while the box shows (moving without a
 * route, Show speed on), else nothing. The scale used to hide instead, and for two minutes after
 * any motion while the map followed the dot, whether the box was on or off, which left an
 * empty corner (issue #848). The credit may never hide: the ODbL wants it in every map state.
 */
internal fun speedBoxLift(movingFree: Boolean): androidx.compose.ui.unit.Dp =
    if (movingFree && com.lampp.nmaxconnect.feature.map.ui.SpeedDisplay.on.value) SPEED_BOX_LIFT_DP else 0.dp

/**
 * Route and nav chrome in landscape is a LEFT column (issue #297): width-capped to the side panel
 * and kept clear of a display cutout on that edge. In landscape the notch sits on the left, outside
 * the status-bar insets these cards already pad, so without this the turn card's 12 dp margin ran
 * under it (review 2026-09-12). Portrait is untouched. The caller keeps its own `.align`.
 */
@Composable
internal fun Modifier.landscapeColumn(landscape: Boolean, widthDp: androidx.compose.ui.unit.Dp): Modifier =
    if (!landscape) this
    else this.widthIn(max = widthDp).windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Start))

/** The road the pill names while navigating: the one you are ON (the leg's road, or the last
 *  silent rename already passed on it), else, on an unnamed stretch such as an on- or off-ramp,
 *  the road it leads onto, the one the next instruction names. The pill used to vanish the moment
 *  a ramp began (user 2026-09-23), which is exactly when the driver wants to know where the lane
 *  is taking them. Name or number, and the compass letter, are `roadLabelAt`'s choice. */
internal fun navRoadLabel(state: MapUiState): String? {
    val mans = state.activeRoute?.maneuvers ?: return null
    return com.lampp.nmaxconnect.feature.map.core.nav.roadLabelAt(mans, state.nav.stepIndex, state.nav.distanceToNextManeuver, orNext = true)
}

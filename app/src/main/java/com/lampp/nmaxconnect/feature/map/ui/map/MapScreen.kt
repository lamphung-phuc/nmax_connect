package com.lampp.nmaxconnect.feature.map.ui.map

import com.lampp.nmaxconnect.feature.map.ui.icons.Sym
import com.lampp.nmaxconnect.feature.map.ui.icons.SymOutlined

import android.Manifest
import android.app.Activity
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import android.widget.Toast
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import com.lampp.nmaxconnect.feature.map.ui.theme.isAppInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ElevatedAssistChip
import androidx.compose.material3.ElevatedButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.ElevatedFilterChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import kotlin.math.roundToInt
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.flow.debounce
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import com.lampp.nmaxconnect.R
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lampp.nmaxconnect.BuildConfig
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import com.lampp.nmaxconnect.feature.map.core.model.ManeuverType
import com.lampp.nmaxconnect.feature.map.core.model.Place
import com.lampp.nmaxconnect.feature.map.core.model.areaZoom
import com.lampp.nmaxconnect.feature.map.core.data.RecentPlace
import com.lampp.nmaxconnect.feature.map.core.data.RecentQuery
import com.lampp.nmaxconnect.feature.map.core.model.SavedPlace
import com.lampp.nmaxconnect.feature.map.core.model.ShortcutKind
import com.lampp.nmaxconnect.feature.map.ui.formatDistance
import com.lampp.nmaxconnect.feature.map.ui.formatSpeed
import com.lampp.nmaxconnect.feature.map.ui.formatDuration
import com.lampp.nmaxconnect.feature.map.ui.Units
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import com.lampp.nmaxconnect.feature.map.ui.nav.ArrivalSummary
import com.lampp.nmaxconnect.feature.map.ui.nav.ManeuverBanner
import com.lampp.nmaxconnect.feature.map.ui.nav.NavControls
import com.lampp.nmaxconnect.feature.map.ui.nav.StepsSheet
import com.lampp.nmaxconnect.feature.map.ui.StatusText
import com.lampp.nmaxconnect.feature.map.ui.Traffic
import com.lampp.nmaxconnect.feature.map.ui.place.DirectionsPanel
import com.lampp.nmaxconnect.feature.map.ui.place.PlaceSheet
import com.lampp.nmaxconnect.feature.map.ui.place.atWidth
import com.lampp.nmaxconnect.feature.map.ui.place.sheetDragGestures
import com.lampp.nmaxconnect.feature.map.ui.search.SearchBar
import java.util.Locale
// D-pad-only operation (docs/dpad.md) — kept as one import block so upstream merges stay clean.
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import com.lampp.nmaxconnect.feature.map.ui.dpadHighlight
import com.lampp.nmaxconnect.feature.map.ui.dpadLongClick
import com.lampp.nmaxconnect.feature.map.ui.dpadFieldEscape
import com.lampp.nmaxconnect.feature.map.ui.rememberDpadMode
import com.lampp.nmaxconnect.feature.map.ui.theme.isAppInDarkTheme
import com.lampp.nmaxconnect.feature.map.ui.theme.isAppInAmoled
import com.lampp.nmaxconnect.feature.map.ui.rememberDpadFirstDevice
import com.lampp.nmaxconnect.feature.map.ui.MapMenu // D-pad-first menu (docs/dpad.md)
import com.lampp.nmaxconnect.feature.map.ui.item

@Composable
fun MapScreen(
    vm: MapViewModel,
    onOpenVoiceSettings: () -> Unit,
    onOpenSettings: () -> Unit,
    browseButtons: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val darkTheme = isAppInDarkTheme()
    val amoled = isAppInAmoled()
    // When the place sheet is the active bottom UI it covers ~the bottom 56% of the
    // screen, so push the map's optical center up by that much to keep the focused
    // pin visible above it.
    val screenHeightPx = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    val placeSheetUp = state.selected != null && !state.directionsOpen && !state.navigating
    // Push the optical center up so the place sheet / directions panel doesn't sit on
    // top of the pin or the route (the directions panel is tall — fit the route above it).
    // Bumped by the in-nav Overview button; MapCanvas fits the whole route on each bump.
    var navOverviewTick by remember { mutableStateOf(0) }
    var navRecenterTick by remember { mutableStateOf(0) }
    // A pinch/shove during nav sets a zoom/tilt override WITHOUT detaching the camera, so
    // navCameraDetached never flips and no Re-center showed (issue #238); the map reports the
    // override up so the button appears for that case too.
    var navZoomOverride by remember { mutableStateOf(false) }
    // The route chooser reports its minimized state up: with only the Start bar left on
    // screen the route fit gets nearly the whole map back, so it re-frames closer instead
    // of staying at the zoomed-out framing the full-height panel needed (user 2026-07-14).
    var dirMinimized by remember { mutableStateOf(false) }
    // The chooser's MEASURED top edge, sampled once it settles: the route fit used a fraction of the
    // screen height for the panel, and the real panel is taller than that fraction, so the trip's
    // start sat behind it in the overview (user 2026-09-17). Debounced, because the panel animates
    // its height and every intermediate value would re-run the fit.
    var dirPanelTopRaw by remember { mutableStateOf(0) }
    var dirPanelTopPx by remember { mutableStateOf(0) }
    // The map runs behind the status bar but stops at the app's tab bar, so the panel's top is read
    // in WINDOW coordinates and measured against the map's own bottom edge. The window height
    // counted the tab bar as covered map, which left that much empty strip above the panel.
    val rootView = LocalView.current
    var mapBottomRaw by remember { mutableStateOf(0) }
    val mapBottomPx = mapBottomRaw.takeIf { it > 0 } ?: rootView.height.takeIf { it > 0 } ?: screenHeightPx.toInt()
    val windowWidthPx = rootView.width.takeIf { it > 0 } ?: 1080
    LaunchedEffect(Unit) {
        snapshotFlow { dirPanelTopRaw }.debounce(140).collect { dirPanelTopPx = it }
    }
    LaunchedEffect(state.directionsOpen) { if (!state.directionsOpen) { dirPanelTopRaw = 0; dirPanelTopPx = 0 } }
    // The Google-style chooser's alternates pane: the list slides in over the panel's body and BACK
    // brings the Google view back. While it is open the map's bubbles carry the same detail.
    // Landscape (width > height): the browse top chrome collapses to ONE line (half-width search
    // bar + the chips beside it, Google's landscape layout) and the top-right corner stack
    // (layers button, compass) rises a row - on a phone's ~390dp landscape height the stacked
    // layout pushed the compass down into the parking/locate FABs (user 2026-07-15).
    val landscapeChrome = LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp
    // Mirrored into the VM too: the route-through-here press is gated on the chooser being
    // minimized (stray building taps while the full picker covered the map added stops).
    LaunchedEffect(dirMinimized) { vm.onDirectionsCollapsed(dirMinimized) }
    LaunchedEffect(state.directionsOpen) { if (!state.directionsOpen) dirMinimized = false }
    // Landscape: the place/results sheets render as a LEFT SIDE PANEL (Google's landscape
    // layout, user 2026-07-20) - width-capped, so the right-side chrome (layers, parking,
    // locate) never collides with them. The camera inset moves to the LEFT axis to match:
    // a focused pin frames in the map strip beside the panel, not squeezed into a top sliver.
    val sidePanelWidthDp = sidePanelWidth()
    val sidePanelWidthPx = with(LocalDensity.current) { sidePanelWidthDp.toPx() }.toInt()
    val cameraBottomInset = when {
        placeSheetUp -> if (landscapeChrome) 0 else (screenHeightPx * 0.42f).toInt()
        // Landscape: the chooser is a LEFT side panel (see its modifier), so it costs no bottom
        // inset - the route frames beside it instead of being squeezed into a sliver above it.
        state.directionsOpen && !state.navigating -> when {
            landscapeChrome -> 0
            // The measured panel, when it has reported and settled; the fractions are the fallback
            // for the frame before that.
            dirPanelTopPx > 0 -> (mapBottomPx - dirPanelTopPx).coerceIn(0, (mapBottomPx * 0.72f).toInt())
            else -> (screenHeightPx * (if (dirMinimized) 0.14f else 0.58f)).toInt()
        }
        // Results bottom sheet at peek covers ~the bottom half: frame the result pins
        // in the visible top half, not behind the sheet.
        state.results.isNotEmpty() && state.selected == null && !state.resultsCollapsed &&
            !state.navigating -> if (landscapeChrome) 0 else (screenHeightPx * 0.50f).toInt()
        else -> 0
    }
    val cameraLeftInset = if (!landscapeChrome) 0 else when {
        placeSheetUp -> sidePanelWidthPx
        // Nav chrome is a left column in landscape, so the puck must sit clear of it.
        state.navigating -> sidePanelWidthPx
        // The route chooser is a left panel in landscape too (issue #297), so the route it is
        // asking you to choose has to be framed clear of it.
        state.directionsOpen && !state.navigating && !dirMinimized -> sidePanelWidthPx
        state.results.isNotEmpty() && state.selected == null && !state.resultsCollapsed &&
            !state.navigating -> sidePanelWidthPx
        else -> 0
    }
    val context = LocalContext.current

    // Keep the display awake during turn-by-turn so a driver glancing at the next
    // turn never has to tap to wake it. Gated by the "Keep screen on while
    // navigating" toggle (Settings → Navigation, default on); the flag is cleared
    // the instant nav ends, the setting is turned off, or this screen leaves
    // composition, so the screen sleeps normally again everywhere else.
    // Not while the drive is paused: a car pulled over with the drive held kept the screen on
    // for as long as it sat there.
    val keepAwakeOn = remember(state.navigating, state.navPaused) {
        state.navigating && !state.navPaused &&
            context.getSharedPreferences("map_settings", android.content.Context.MODE_PRIVATE)
                .getBoolean("keep_screen_on_nav", true)
    }
    val activityWindow = remember(context) {
        var c: android.content.Context? = context
        while (c is ContextWrapper && c !is Activity) c = c.baseContext
        (c as? Activity)?.window
    }
    DisposableEffect(keepAwakeOn, activityWindow) {
        if (keepAwakeOn) {
            activityWindow?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activityWindow?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose { activityWindow?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    var searchFocused by remember { mutableStateOf(false) }
    // The ribbon button's own menu: Your lists live here now, not inside the search page.
    var listsSheetOpen by remember { mutableStateOf(false) }

    // --- D-pad-only operation (docs/dpad.md) -------------------------------------
    // dpadMode = user is driving with keys right now (always true with no touchscreen);
    // the map gets a focusable center target (arrows pan, OK selects, hold-OK = pin) and
    // on-screen zoom buttons. mapDpad is the key→camera seam into MapCanvas.
    val dpadMode = rememberDpadMode()
    val dpadFirst = rememberDpadFirstDevice()
    // What the nav bar's right slot carries. The step-list button shows whenever it was asked for
    // (Prefer buttons, or a keypad-first phone). Pause takes the slot too when "Pause in the bar"
    // is on, so someone with Prefer buttons gets BOTH and the figures shrink to fit (FitText); a
    // silent choice between them meant the pause default never reached the people who asked for
    // buttons. A keypad-first phone keeps pause in the right-edge stack, where the key path is.
    val navListButton = dpadFirst
    val navPauseInBar = !dpadFirst
    val mapDpad = remember { MapDpadController() }
    var mapFocused by remember { mutableStateOf(false) }
    var mapEngaged by remember { mutableStateOf(false) } // arrows pan only while engaged (docs/dpad.md)
    // Focuses the center map target. Used ONLY for Choose-on-map (entered mid-session, so
    // requestFocus lands) — the cold-open bare map deliberately does not auto-focus it (docs/dpad.md).
    val mapFocusRequester = remember { FocusRequester() }
    // D-pad (docs/dpad.md): under touch the overlay tracks field focus (blur = close), but
    // under D-pad focus must be able to WALK the overlay's rows without it snapping shut the
    // instant the field blurs — AND back must be able to definitively close it. A derived
    // focus-latch could do the first but got STUCK on the second (focus never fully left the
    // overlay tree, so it never closed — the "no way to go back from search" bug). So the
    // entry overlay is an EXPLICIT boolean instead: opened on field focus, closed on
    // touch-blur / BACK / once a search runs or a place is picked (the effect below).
    var searchExpanded by remember { mutableStateOf(false) }
    // A search producing results, or any place selection, ends the entry page in BOTH input
    // modes (under touch clearFocus already did; under D-pad clearFocus leaves focus in the
    // tree, so close it here). Pick-mode keeps the overlay up (handled via searchOpen below).
    LaunchedEffect(state.results.size, state.selected, state.pickingOrigin, state.pickingDest, state.pickingStop) {
        if (!state.pickingOrigin && !state.pickingDest && !state.pickingStop &&
            (state.results.isNotEmpty() || state.selected != null)
        ) {
            searchExpanded = false
        }
    }
    // The search overlay is open when the entry page is expanded, whenever the field actually
    // holds focus, OR while we're picking a custom directions origin/stop (that opens the same
    // overlay WITHOUT focusing the field). The `searchFocused` term is the invariant that stops
    // a stuck state: the collapse effect above force-clears `searchExpanded` the moment a search
    // yields results or a place is picked, but a long-press-menu interaction can trip that while
    // the field never loses focus — leaving you typing into a focused field with no overlay, and
    // no way back (re-tapping an already-focused field fires no focus change, so `searchExpanded`
    // never flips true again; only a full app exit cleared it). Tying `searchOpen` to live focus
    // means a focused field always shows its overlay, which both prevents and self-heals that.
    // Under D-pad the field blurs when focus walks the rows, so `searchExpanded` still carries the
    // overlay there (blur must not close it); BACK clears both and closes as before.
    val gates = SearchGates.of(state, searchExpanded, searchFocused)
    val searchOpen = gates.searchOpen
    // The results panel is open (not collapsed to the "N results" pill) → hide the bottom map
    // chrome (scale bar / locate FAB / Search this area) so it never draws on top of the list at
    // ANY size, not just full screen. The panel and the chrome are siblings in the same Box and the
    // chrome is declared later, so it stacks above the panel unless gated out (user 2026-07-08).
    // Which result ids survive the results sheet's filters (null = filters off) - feeds the
    // map markers so filtered-out places lose their pins, not just their rows.
    var filteredResultIds by remember { mutableStateOf<Set<String>?>(null) }
    // True while the place sheet sits at its EXPANDED detent (covers the search bar).
    var placeSheetExpanded by remember { mutableStateOf(false) }
    // The sheet's live TOP edge in root px (0 = not measured). The layers button keys its
    // visibility off this: shown while a POI is minimized whenever the button's own corner
    // actually clears the sheet - a measured overlap test, not an orientation/height guess,
    // so a tablet or portrait car screen keeps the button and a phone-landscape peek (where
    // the sheet reaches the corner) drops it, continuously as the sheet is dragged.
    val sheetEdge = remember { SheetEdge() }
    sheetEdge.screenH = screenHeightPx
    // Row-level Menu button target: the place id whose sheet should open onto its
    // Menu tab. Consumed once (a normal pick, a close or Back clears it) so reopening the
    // place later doesn't stick on Menu.
    var sheetMenuAsk by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.selected?.id) {
        if (state.selected == null) { placeSheetExpanded = false; sheetEdge.set(0); sheetMenuAsk = null }
    }
    LaunchedEffect(state.results) { filteredResultIds = null }
    // Street View gates the panel too: opening the viewer clears `selected`, which used to flip
    // this back ON and draw the results list over the bottom-half mini map (user 2026-07-18).
    // A typed query SUBMITTED while picking an origin, destination or stop (issue #405,
    // 2026-09-13): the overlay stays "open" for the pick and the chosen place stays selected, so
    // the results sheet's two gates both held and a search for "Coffee" from Add stop showed
    // nothing at all. The sheet shows for a pick once the field is blurred and results exist;
    // a tap on a row goes through selectPlace, which already adds it as the stop / endpoint.
    val pickingResults = gates.pickingResults
    val resultsShown = gates.resultsShown
    // Free-drive follow (Google's "the map tracks you as you drive, no route needed"). On by
    // default so an open, unobstructed map glides to your fix; a user pan drops it and the locate
    // tap raises it again. Suppressed whenever a focus surface owns the camera (search, a place,
    // directions, the results list) so it never fights that framing. Nav has its own follow.
    // A holder, so driving mode's locate button can re-arm it (issue #727).
    var followMe by com.lampp.nmaxconnect.feature.map.ui.FollowMe.on
    // A programmatic camera jump far from the fix (a recents pick, a search hit, a pasted
    // coordinate, a deep link) means the user went to look somewhere else - drop follow exactly
    // like a pan would. Without this, follow was only SUSPENDED while the place sheet owned the
    // camera, so closing the sheet resumed it and the map glided all the way home (device report
    // 2026-07-13). A POI tapped near the fix keeps follow; 1 km is the "somewhere else" line.
    LaunchedEffect(state.center) {
        val c = state.center ?: return@LaunchedEffect
        val me = state.myLocation ?: return@LaunchedEffect
        if (followMe && c.distanceTo(me) > 1_000.0) followMe = false
    }
    val driveFollowing = followMe && !state.navigating && !resultsShown && state.selected == null &&
        !state.directionsOpen && !state.showSteps && !searchOpen && state.pickOnMap == null
    // Bumped when the user grabs the map with a sheet open — each sheet glides down to its
    // minimized form on its bump (see onUserPan below).
    var resultsPanTick by remember { mutableStateOf(0) }
    var dirPanTick by remember { mutableStateOf(0) }
    // Expanded detent of the results bottom sheet, hoisted here so the BACK gesture can step it
    // one detent (expanded -> peek) before collapsing to the minimized bar (user 2026-07-09).
    var resultsExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(state.results) { if (state.results.isEmpty()) resultsExpanded = false }
    // The results sheet minimized to its short bottom bar — the chrome shows again then, but
    // lifted above the bar so the FAB / scale bar / Search this area never sit on top of it.
    val resultsMinimized = gates.resultsMinimized
    val chromeLift = if (resultsMinimized) 76.dp else 0.dp
    val metersPerPixelState = remember { mutableStateOf(0.0) }
    // Building-overlay debug badge: the last state MapCanvas's idle gate reported
    // ("none" / "hidden" / "drawing"). Only surfaced when the developer toggle is on.
    var overlayDebugState by remember { mutableStateOf("none") }
    // Measured screen-Y of the maneuver banner's bottom edge → so MapCanvas can sit the compass just below
    // it during nav (the banner's height varies with lane guidance + a "then" row, so it can't be guessed).
    var navBannerBottomPx by remember { mutableStateOf(0) }
    // Where the nav puck sits on screen, for the current-road label under it (issue #288).
    // Null until the nav ticker reports one; reset when a drive ends.
    // The arrow's screen position, written by the ticker's rare real moves and READ IN THE
    // LAYOUT LAMBDA of the road pill only, so a report re-lays-out one Surface rather than
    // recomposing this screen (review 2026-09-06). Cleared when a drive ends.
    val puckScreen = remember { PuckScreen() }
    LaunchedEffect(state.navigating) { if (!state.navigating) puckScreen.set(null) }
    // The endpoints card's bottom edge, so the notification column can sit under it in
    // directions mode instead of printing over it (user 2026-07-13).
    var topCardBottomPx by remember { mutableStateOf(0) }
    // In-nav search-along-route: the map search FAB arms a panel (text field + chips) above
    // the bar. Reset when nav ends so a stale-open panel can't greet the next drive.
    var navSearchOpen by remember { mutableStateOf(false) }
    // Issue #629: the saved place whose own map icon is being picked.
    var iconPickFor by remember { mutableStateOf<com.lampp.nmaxconnect.feature.map.core.model.Place?>(null) }
    iconPickFor?.let { p ->
        val list = vm.listsContaining(p).firstOrNull()
        PlaceIconDialog(
            placeName = p.name,
            initial = vm.placeIcon(p) ?: list?.icon,
            color = list?.color ?: 0xFF1A73E8,
            onSave = { vm.setPlaceIcon(p, it); iconPickFor = null },
            onDismiss = { iconPickFor = null },
        )
    }
    // Ending a drive. Back (a swipe from the edge, easy to make by accident) asks first; the red X
    // ends it straight away (issue #624).
    var confirmEndNav by remember { mutableStateOf(false) }
    val requestEndNav: () -> Unit = { vm.stopNav() }
    if (confirmEndNav && state.navigating) {
        com.lampp.nmaxconnect.feature.map.ui.MapDialog(
            onDismissRequest = { confirmEndNav = false },
            title = stringResource(R.string.nav_end_confirm_title),
            confirmText = stringResource(R.string.nav_end_confirm_end),
            onConfirm = { confirmEndNav = false; vm.stopNav() },
            dismissText = stringResource(R.string.nav_end_confirm_keep),
            onDismiss = { confirmEndNav = false },
            text = { Text(stringResource(R.string.nav_end_confirm_body)) },
        )
    }
    var navSearchQuery by remember { mutableStateOf("") }
    LaunchedEffect(state.navigating) {
        // (The End prompt too: left up when a drive ended by itself, it opened on the next drive.)
        if (!state.navigating) { navSearchOpen = false; navSearchQuery = ""; confirmEndNav = false }
    }
    // Measured height of the nav BOTTOM bar (ETA + End) → everything stacked above it (speedometer,
    // speed-limit sign, re-center FAB, GPS-lost chip) offsets from the REAL height instead of a fixed
    // 132dp guess. The bar grows with the system font size, and at a larger font scale the fixed offset
    // left the speedo half-covered by the bar (GitHub issue #2). Falls back to the old constant until
    // the first layout pass measures it.
    var navBarHeightPx by remember { mutableStateOf(0) }
    var navBarTopPx by remember { mutableStateOf(0f) } // the bar's top edge in window px; passed street bubbles fade out above it
    // The step sheet is the nav bar with its list well open: a committing drag hands over the
    // lift (how far the well is already open) and the sheet grows the rest of the way; closing
    // shrinks the well to nothing before the bar takes over again.
    var stepsEnterFromPx by remember { mutableStateOf(0f) }
    var stepsCloseTick by remember { mutableStateOf(0) }
    // The list may grow until the sheet's top sits just under the turn banner: the screen
    // minus the banner's measured bottom, the bar's margins and the header row (~110dp).
    val stepsListMax = with(LocalDensity.current) {
        val bannerBottom = if (navBannerBottomPx > 0) navBannerBottomPx.toDp() else 140.dp
        // A landscape phone has no 200 dp to give: there the floor let the list run up over the banner.
        val cfg = LocalConfiguration.current
        (cfg.screenHeightDp.dp - bannerBottom - 150.dp).coerceAtLeast(if (cfg.screenWidthDp > cfg.screenHeightDp) 64.dp else 200.dp)
    }
    val navBarClearance = with(LocalDensity.current) {
        // bar height + its 16dp bottom padding + a 16dp gap — reproduces the old 132dp at default font scale
        if (navBarHeightPx > 0) navBarHeightPx.toDp() + 32.dp else 132.dp
    }
    val focusManager = LocalFocusManager.current

    // Back peels one layer at a time — steps → navigation → route preview →
    // place sheet → results list — so it behaves like Google Maps instead of
    // dropping straight out of the app. Only the bare map (or collapsed pins,
    // which a back already peeled down to) lets the system handle back and exit.
    // ONE back handler (docs/dpad.md): folding the D-pad "disengage map" case in here
    // (rather than a second BackHandler) keeps a single, well-ordered precedence — a
    // separate handler would win by registration order and could swallow BACK while the
    // search overlay is up over an engaged map. Order: cancel map-pick → disengage map →
    // close search → peel nav/route/place/results.
    BackHandler(
        enabled = mapEngaged || searchOpen || state.showSteps || state.navigating ||
            state.directionsOpen || state.activeRoute != null || state.routes.isNotEmpty() ||
            state.selected != null ||
            state.results.isNotEmpty(),
    ) {
        when {
            state.pickOnMap != null -> vm.cancelChooseOnMap()
            // Disengage map control only when nothing more prominent is open (a sheet /
            // search / route sitting on top should peel first).
            mapEngaged && !searchOpen && !state.showSteps && !state.navigating &&
                !state.directionsOpen && state.activeRoute == null && state.routes.isEmpty() &&
                state.selected == null &&
                (state.results.isEmpty() || state.resultsCollapsed) -> mapEngaged = false
            searchOpen -> { searchExpanded = false; focusManager.clearFocus(); vm.cancelPickOrigin(); vm.cancelPickDestination(); vm.cancelPickStop() }
            state.editingStops -> vm.closeStopsEditor()
            // During nav the sheet animates back into the bar first (StepsSheet closeTick).
            state.showSteps -> if (state.navigating) stepsCloseTick++ else vm.closeSteps()
            // In-nav search: BACK peels the results list / the chip row before it can end the
            // whole drive - ending nav because you browsed gas stations would be brutal.
            state.navigating && state.results.isNotEmpty() -> vm.clearSearch()
            state.navigating && navSearchOpen -> { navSearchOpen = false; focusManager.clearFocus() }
            state.navigating -> confirmEndNav = true
            state.directionsOpen || state.activeRoute != null || state.routes.isNotEmpty() -> vm.clearRoute()
            state.selected != null -> vm.clearSelection()
            // Results sheet: BACK exits the search outright - the drag gestures, the handle and
            // the X already cover stepping between sizes, so back-stepping detents just made
            // leaving take three presses (user 2026-07-11).
            else -> { resultsExpanded = false; vm.clearSearch() }
        }
    }
    // The map target is the focus surface ONLY when the map is primary — hidden while any
    // list/sheet/panel/search owns the screen (those own focus; a crosshair over them stole
    // DOWN traversal into their rows). Nav keeps the map primary (the banner is an overlay).
    // EXCEPTION: "Choose on map" (pickOnMap) — the crosshair pick REQUIRES the map be
    // pannable (arrows) so the user can position the pin, so the map target stays active even
    // though directionsOpen is still true underneath (measured: without this, arrows only
    // moved focus to the cancel X and the pin couldn't be moved). OK then confirms the pick.
    val mapTargetHidden = gates.mapTargetHidden
    // Reset engagement the moment a panel takes over (the target unmounts under it).
    LaunchedEffect(mapTargetHidden) { if (mapTargetHidden) mapEngaged = false }
    // D-pad-first, the bare map (docs/dpad.md): the map does NOT auto-focus or auto-engage on open.
    // The user asked for the search bar to be the landing focus, not the engaged map (which used to
    // force a BACK press to move). Compose won't let us programmatically pre-place focus on the
    // SEARCH BAR on the app's opening screen (verified ~13 ways: requestFocus no-ops with no prior
    // focus; moveFocus lands only on the center map target; moveFocus(Up)/Enter and synthetic
    // KeyEvents don't take), so instead nothing is focused on open and the user's first arrow
    // lands on the search bar — Compose's real-first-key initial focus picks the first focusable,
    // which IS the search bar (measured). Net: no map engage, no BACK, one arrow reaches search.
    // This is the ONE screen that intentionally opens un-focused (the map is ambient; the first key
    // isn't wasted — it goes straight to search). (Was: auto-engage the map — user report 2026-07-08.)
    // Choose-on-map (pickOnMap) is the EXCEPTION to the exception: there the whole task IS moving the
    // map to place a pin, so we DO auto-focus + engage the map target the moment pick mode opens, so
    // arrows pan immediately and OK confirms (the crosshair/pill are suppressed in pick mode because
    // the ChooseOnMapOverlay draws the pin + "Move the map" banner). This is entered mid-session (from
    // the search entry), so focus already exists and requestFocus lands — unlike the cold-open bare map.
    val pickingOnMap = state.pickOnMap != null
    LaunchedEffect(pickingOnMap, dpadFirst) {
        if (dpadFirst && pickingOnMap) {
            repeat(20) {
                if (runCatching { mapFocusRequester.requestFocus() }.isSuccess) { mapEngaged = true; return@LaunchedEffect }
                kotlinx.coroutines.delay(50)
            }
        }
    }

    // When the request comes back fully denied (including Android's instant deny after a permanent
    // "don't ask again"), the locate button used to just do nothing. Explain and point at settings.
    var showLocationOff by remember { mutableStateOf(false) }
    // A coarse-only grant looks broken later (a wide circle for a dot, navigation that can't start),
    // so the locate button's re-ask explains it ONCE when it happens; "Allow precise" re-runs the
    // request, which Android shows as its approximate-to-precise choice.
    var showApproxNotice by remember { mutableStateOf(false) }
    var approxNoticed by remember { mutableStateOf(false) }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val fineNow = result[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarseNow = result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (fineNow || coarseNow) vm.startLocation() else showLocationOff = true
        if (!fineNow && coarseNow && !approxNoticed) {
            approxNoticed = true
            showApproxNotice = true
        }
    }

    // Only START location if it's already granted. The raw system dialog is NOT fired here anymore:
    // the onboarding rationale (MapRoot) owns the first ask so it comes with an explanation, and the
    // locate FAB (below) re-asks for anyone who declined. Firing it unconditionally here was the
    // "permission pops the instant the map loads, no context" problem.
    fun hasLocation() = ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_COARSE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED
    LaunchedEffect(Unit) {
        if (hasLocation()) vm.startLocation()
    }
    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val heard = result.data
                ?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                // Providers write prose too ("Okay."): no voice query searches with a period.
                ?.trim()?.trimEnd('.', '!', '?', ',', ';', ':')?.trim()
            if (!heard.isNullOrEmpty()) {
                focusManager.clearFocus()
                vm.fillQuery(heard)
                vm.search()
            }
        }
    }
    val voiceProviderAvailable = remember { com.lampp.nmaxconnect.feature.map.ui.VoiceSearch.hasProvider(context) }
    val voicePrompt = stringResource(R.string.search_voice_prompt)
    val onMic: (() -> Unit)? = if (com.lampp.nmaxconnect.feature.map.ui.VoiceSearch.enabled.value && voiceProviderAvailable) {
        {
            val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, com.lampp.nmaxconnect.feature.map.ui.AppLocale.effective().toLanguageTag())
                putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, voicePrompt)
            }
            // The check above can go stale (provider uninstalled since launch); a tap never crashes.
            runCatching { voiceLauncher.launch(intent) }
        }
    } else {
        null
    }
    // POI visibility prefs act immediately (clear + re-resolve), not on the next pan.
    LaunchedEffect(
        com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.showPois.value,
        com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.showTransit.value,
        com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.showCivic.value,
    ) { vm.onPoiPrefsChanged() }
    // Tapping the locate button with no permission is an unambiguous "I want my location" - request
    // it (no rationale screen needed, the tap IS the intent). Granted → normal recenter.
    val onRecenter: () -> Unit = {
        if (hasLocation()) {
            followMe = true // re-arm free-drive follow: the locate tap means "track me again"
            vm.recenter()
        } else {
            permLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
        }
    }

    // Covers the map from a Start tap until guidance has framed the drive, so the route picker
    // doesn't linger and then jump to the nav view.
    var navLoading by remember { mutableStateOf(false) }
    LaunchedEffect(navLoading) {
        if (!navLoading) return@LaunchedEffect
        kotlinx.coroutines.withTimeoutOrNull(NAV_LOADING_CAP_MS) {
            val tapped = android.os.SystemClock.elapsedRealtime()
            // Gives up once nothing is fetching or waiting to start (a failed route, a refused permission).
            while (!vm.state.value.navigating) {
                kotlinx.coroutines.delay(200)
                val idle = !vm.routeBusy() && !vm.autoStartPending()
                if (idle && android.os.SystemClock.elapsedRealtime() - tapped > NAV_LOADING_GRACE_MS) return@withTimeoutOrNull
            }
            kotlinx.coroutines.delay(NAV_LOADING_FRAME_MS) // the camera's fly-in to the drive
        }
        navLoading = false
    }
    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { navLoading = true; vm.startNav() }
    fun proceedStartNav() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            navLoading = true
            vm.startNav()
        }
    }
    fun fineGranted() = ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED
    // Turn-by-turn follows you with GPS, which needs PRECISE location: coarse fixes are ~2 km and
    // the nav engine (correctly) refuses them, so starting nav without precise just sat forever at
    // "Searching for GPS" with no explanation. Gate the Start button on it instead - the request
    // doubles as Android's approximate-to-precise upgrade dialog. Demo drive simulates and skips this.
    var showPreciseNeeded by remember { mutableStateOf(false) }
    val finePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            vm.startLocation()
            proceedStartNav()
        } else {
            android.widget.Toast.makeText(context, context.getString(R.string.nav_precise_toast), android.widget.Toast.LENGTH_LONG).show()
        }
    }
    val onStartNav: () -> Unit = {
        if (!fineGranted()) showPreciseNeeded = true else proceedStartNav()
    }

    // START from the place sheet (issue #272): the pill routes, and guidance begins the moment a
    // route exists. It goes through onStartNav, NOT straight to the ViewModel, so the precise-
    // location and notification gates still get their say - a one-tap Start must not be a way to
    // skip the permission prompts that the picker's Start button honors. Consumed once, so a
    // later refetch (mode change, added stop) cannot silently launch a drive.
    LaunchedEffect(state.activeRoute, state.navigating) {
        // The route's follow-up work (road features along it, the camera count and detours) runs
        // on the CPU right after the route lands; starting the fly-in on top of it dropped the map
        // to 5-7 fps on a 4a. From the chooser it has long finished by the time Start is tapped.
        // The flag is taken after the wait: the wait can end this effect, because the work it
        // waits for changes the route (a saved route, a camera re-rank, the naming), and a start
        // taken before it was then lost.
        if (state.activeRoute != null && !state.navigating && vm.autoStartPending()) {
            vm.awaitRouteWork(); if (vm.consumeAutoStart()) onStartNav()
        }
    }
    if (showPreciseNeeded) {
        com.lampp.nmaxconnect.feature.map.ui.MapDialog(
            onDismissRequest = { showPreciseNeeded = false },
            title = stringResource(R.string.nav_precise_title),
            confirmText = stringResource(R.string.nav_precise_allow),
            onConfirm = {
                showPreciseNeeded = false
                finePermLauncher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                )
            },
            dismissText = stringResource(R.string.root_not_now),
            onDismiss = { showPreciseNeeded = false },
            dismissLowEmphasis = true,
            text = { Text(stringResource(R.string.nav_precise_body)) },
        )
    }
    if (showLocationOff) {
        com.lampp.nmaxconnect.feature.map.ui.MapDialog(
            onDismissRequest = { showLocationOff = false },
            title = stringResource(R.string.loc_off_title),
            confirmText = stringResource(R.string.loc_off_settings),
            onConfirm = {
                showLocationOff = false
                runCatching {
                    context.startActivity(
                        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = android.net.Uri.fromParts("package", context.packageName, null)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        },
                    )
                }
            },
            dismissText = stringResource(R.string.root_not_now),
            onDismiss = { showLocationOff = false },
            dismissLowEmphasis = true,
            text = { Text(stringResource(R.string.loc_off_body)) },
        )
    }
    if (showApproxNotice) {
        com.lampp.nmaxconnect.feature.map.ui.MapDialog(
            onDismissRequest = { showApproxNotice = false },
            title = stringResource(R.string.loc_approx_title),
            confirmText = stringResource(R.string.loc_approx_allow),
            onConfirm = {
                showApproxNotice = false
                permLauncher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                )
            },
            dismissText = stringResource(R.string.loc_approx_keep),
            onDismiss = { showApproxNotice = false },
            dismissLowEmphasis = true,
            text = { Text(stringResource(R.string.loc_approx_body)) },
        )
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { mapBottomRaw = it.boundsInWindow().bottom.roundToInt() }) {
        MapSurface(
            state = state,
            vm = vm,
            hasLocation = { hasLocation() },
            driveFollowing = driveFollowing,
            filteredResultIds = filteredResultIds,
            cameraBottomInset = cameraBottomInset,
            cameraLeftInset = cameraLeftInset,
            topCardBottomPx = topCardBottomPx,
            navBannerBottomPx = navBannerBottomPx,
            navBarTopPx = navBarTopPx,
            navOverviewTick = navOverviewTick,
            navRecenterTick = navRecenterTick,
            onNavRecenter = { vm.recenterNav(); navRecenterTick++ },
            metersPerPixelState = metersPerPixelState,
            puckScreen = puckScreen,
            mapDpad = mapDpad,
            onMapTap = {
                // Tapping the map with the along-route panel up dismisses it, same as a pan
                // ("tap off of it should close it", user 2026-07-14).
                if (navSearchOpen) { navSearchOpen = false; focusManager.clearFocus() }
            },
            onUserPan = {
                // Grabbing the map is an explicit "let me look around" - stop tracking until the
                // locate tap re-arms it (Google drops follow the moment you pan).
                followMe = false
                vm.onUserPanned() // and the first fix, if it has not landed yet, must not fly the camera
                // Bump ticks, don't flip state here: each sheet GLIDES down first and only then
                // flips its collapsed state, so the bar/card swap happens invisibly (flipping
                // straight away unmounted the content mid-drop — the "pops down" report).
                if (navSearchOpen) { navSearchOpen = false; focusManager.clearFocus() }
                if (resultsShown) resultsPanTick++
                if (state.directionsOpen && !searchOpen) dirPanTick++
            },
            onOverlayState = { overlayDebugState = it },
            onNavZoomOverride = { navZoomOverride = it },
        )

        // --- Debug badge (Settings → Developer → Building overlay debug) ---
        // Canary aid: fill-buildings auto-suppression state at a glance + a UI-thread FPS readout.
        // The FPS is the Compose/Choreographer frame rate (what the main thread achieves), so it
        // drops exactly when panning janks - the number to watch while chasing map smoothness.
        if (com.lampp.nmaxconnect.feature.map.ui.BuildingDebug.on.value) BuildingDebugBadge(overlayDebugState)

        // --- D-pad map target (docs/dpad.md) -------------------------------
        // TWO-STAGE so the chrome stays reachable (v1 trapped focus on the map):
        //  · FOCUSED (ring + "OK" pill): a normal focus stop — arrows traverse to the
        //    search bar / chips / zoom buttons / FABs like any other element; OK engages.
        //  · ENGAGED (crosshair + edge ring): arrows pan, OK "taps" the crosshair (or
        //    confirms a Choose-on-map pick), holding OK long-presses (pin / direct pick),
        //    +/−/zoom keys zoom, BACK disengages (focus stays on the target).
        // Shown only when the MAP is the primary surface — with a list/sheet/panel open the
        // panel owns focus (a center crosshair + focus stop over the results list stole DOWN
        // traversal into the rows). Closing a panel returns to the bare map un-engaged (the first
        // arrow reaches the search bar); only Choose-on-map auto-engages the target (see above).
        if (dpadMode && !mapTargetHidden) {
            if (mapEngaged) {
                // Screen-edge ring: unmistakable "the MAP has the keys now" signal.
                Box(
                    Modifier
                        .matchParentSize()
                        .border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                )
            }
            val centerHeld = remember { booleanArrayOf(false) } // long-press fired for the held OK
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(140.dp)
                    .focusRequester(mapFocusRequester)
                    .onFocusChanged {
                        mapFocused = it.isFocused
                        if (!it.isFocused) mapEngaged = false
                    }
                    .onKeyEvent { ev ->
                        if (!mapFocused) return@onKeyEvent false
                        val isOk = ev.key == Key.DirectionCenter || ev.key == Key.Enter || ev.key == Key.NumPadEnter
                        if (!mapEngaged) {
                            // Plain focus stop: only OK does anything (engage); arrows fall
                            // through to normal focus traversal so the chrome is reachable.
                            return@onKeyEvent when {
                                isOk && ev.type == KeyEventType.KeyDown -> true
                                isOk && ev.type == KeyEventType.KeyUp -> { mapEngaged = true; true }
                                else -> false
                            }
                        }
                        val pan = 0.22f // fraction of the view per press; holds auto-repeat
                        when (ev.type) {
                            KeyEventType.KeyDown -> when (ev.key) {
                                Key.DirectionUp -> { mapDpad.panBy(0f, -pan); true }
                                Key.DirectionDown -> { mapDpad.panBy(0f, pan); true }
                                Key.DirectionLeft -> { mapDpad.panBy(-pan, 0f); true }
                                Key.DirectionRight -> { mapDpad.panBy(pan, 0f); true }
                                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                    val n = ev.nativeKeyEvent
                                    if (n.repeatCount == 0) {
                                        centerHeld[0] = false
                                    } else if (!centerHeld[0] && n.eventTime - n.downTime >= 500) {
                                        centerHeld[0] = true
                                        mapDpad.longPressAtCenter()
                                    }
                                    true
                                }
                                Key.ZoomIn, Key.Plus, Key.Equals -> { mapDpad.zoomBy(1.0); true }
                                Key.ZoomOut, Key.Minus -> { mapDpad.zoomBy(-1.0); true }
                                else -> false
                            }
                            KeyEventType.KeyUp -> when (ev.key) {
                                Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight,
                                Key.ZoomIn, Key.Plus, Key.Equals, Key.ZoomOut, Key.Minus,
                                -> true
                                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                    if (!centerHeld[0]) {
                                        // In Choose-on-map mode OK = the crosshair confirm;
                                        // otherwise it's a tap at the crosshair.
                                        if (state.pickOnMap != null) vm.confirmMapPick() else mapDpad.selectAtCenter()
                                    }
                                    centerHeld[0] = false
                                    true
                                }
                                else -> false
                            }
                            else -> false
                        }
                    }
                    .focusable(),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    // Crosshair only while the map is key-driven; Choose-on-map draws its own.
                    mapEngaged && state.pickOnMap == null -> {
                        val crossColor = MaterialTheme.colorScheme.primary
                        Canvas(Modifier.size(36.dp)) {
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            drawCircle(Color.White, radius = size.minDimension * 0.30f, style = Stroke(7f))
                            drawCircle(crossColor, radius = size.minDimension * 0.30f, style = Stroke(3.5f))
                            drawLine(crossColor, Offset(cx, 0f), Offset(cx, cy - 8f), 3.5f)
                            drawLine(crossColor, Offset(cx, cy + 8f), Offset(cx, size.height), 3.5f)
                            drawLine(crossColor, Offset(0f, cy), Offset(cx - 8f, cy), 3.5f)
                            drawLine(crossColor, Offset(cx + 8f, cy), Offset(size.width, cy), 3.5f)
                        }
                    }
                    // Focused but not engaged: a visible stop + how to enter map control.
                    // In Choose-on-map mode draw NOTHING here — the ChooseOnMapOverlay
                    // supplies the pin + "Move the map to set…" banner, and the target is
                    // auto-engaged so arrows already pan; the "OK: move the map" pill would
                    // be wrong there (OK confirms the pick, it doesn't enter map control).
                    mapFocused && state.pickOnMap == null -> Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
                    ) {
                        Text(
                            stringResource(R.string.mapscreen_dpad_engage),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }

        // --- top overlay: nav banner while navigating, else search ----------
        // Current road, in a pill under the puck (issue #288) - Google's treatment. The road you
        // are ON is the one entered by the last maneuver you passed, which is what the banner's
        // shield already uses; prefer its ref ("US-23 S") and fall back to the street name.
        // Hidden while previewing a step (previewing must not change where you "are"), in PiP,
        // and until the ticker has reported a puck position.
        if (state.navigating && state.previewStepIndex == null) {
            val onRoad = navRoadLabel(state)
            // Composition reads only "do we have a position"; the value itself is read in layout.
            val havePuck = puckScreen.have.value
            // It gives way while the camera is away from the car: above the bar the Re-center
            // pill takes that strip, and under the arrow the reported car position stops moving
            // with the map, so the label sat where the car had been.
            val yields = state.navCameraDetached || navZoomOverride
            if (onRoad != null && !yields && havePuck) {
                val uiLang = com.lampp.nmaxconnect.feature.map.ui.AppLocale.effective().language
                val shownRoad =
                    if (state.roadNameLatin.isEmpty()) onRoad
                    else com.lampp.nmaxconnect.feature.map.core.voice.SpokenScript.forDisplay(onRoad, uiLang, state.roadNameLatin)
                Surface(
                    shape = CircleShape,
                    border = if (amoled) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        // Long names would otherwise run off the screen when the puck sits near an edge.
                        .widthIn(max = 260.dp)
                        // Centered under the puck, then CLAMPED into the viewport: measured so the
                        // pill can be any width and still sit centered, offset below the puck glyph
                        // rather than over it.
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            layout(placeable.width, placeable.height) {
                                val at = puckScreen.at.value ?: Offset(constraints.maxWidth / 2f, 0f)
                                val margin = 8.dp.roundToPx()
                                // Clamped to the SCREEN, not to this slot: in landscape the slot is
                                // the left column, and the label was pushed back into it, behind
                                // the bar, while the car was out on the map.
                                val origin = coordinates?.positionInWindow() ?: Offset.Zero
                                val maxX = (windowWidthPx - placeable.width - margin).coerceAtLeast(margin)
                                val top = (at.y + PUCK_LABEL_GAP_PX).roundToInt()
                                // Beside the speed readout, never under it: with large text the
                                // readout is wide and the car low enough that a long name slid
                                // behind it. The pill gives up being centered on the car there.
                                val speedTop = NavChromeEdges.speedTopPx
                                val besideSpeed = speedBoxRightPx.intValue > 0 && speedTop > 0 && top + placeable.height > speedTop
                                val minX = if (besideSpeed) minOf(speedBoxRightPx.intValue + margin, maxX) else margin
                                placeable.place(
                                    (at.x - placeable.width / 2f).roundToInt().coerceIn(minX, maxX) - origin.x.roundToInt(),
                                    top - origin.y.roundToInt(),
                                )
                            }
                        },
                ) {
                    RoadPillText(shownRoad)
                }
            }
        }
        NavigationChromeTransition(state) { state ->
            if (state.navigating) {
                NavTurnBanner(state, vm, landscapeChrome, sidePanelWidthDp) { navBannerBottomPx = it }
            } else if (state.pickOnMap == null) {
                // While the search box is focused the whole thing becomes a full-screen
                // page (recent searches over an opaque background, like Google Maps);
                // otherwise it's the floating bar over the map. Running a search clears
                // focus, which drops back to the map + results-list + red pins.
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .then(
                            // Not while a search submitted during a stop or endpoint pick shows its
                            // results: the entry page is gone then, and the full-size sheet gray sat
                            // over the map as a black screen under the results (issue 737).
                            if (searchOpen && !pickingResults) {
                                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)
                            } else {
                                Modifier.fillMaxWidth()
                            },
                        ),
                ) {
                    // Landscape: the open search page keeps clear of the camera cutout's strip, in line
                    // with the keyboard and the status bar, which the system already insets.
                    Column(
                        Modifier.statusBarsPadding()
                            .then(if (searchOpen && landscapeChrome) Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Start)) else Modifier)
                            .padding(12.dp),
                    ) {
                        // Landscape bare-map chrome collapses to one line (bar | chips) below. NB the
                        // condition must NOT include !searchOpen: focusing the bar flips searchOpen,
                        // and if that moved the SearchBar to a different subtree the remount blurred
                        // the field, which flipped searchOpen right back - the search page could
                        // never open. Instead the Row stays and only the MODIFIERS change (bar grows
                        // full width, chips drop out after it), so the field node never moves.
                        val landscapeOneLine = landscapeChrome && state.selected == null &&
                            state.results.isEmpty() && !state.directionsOpen
                        // Directions mode: the search bar swaps for the Google-style endpoints card
                        // (origin / stops / destination, swap, back) — the rows that used to sit in
                        // the bottom chooser. Hidden while the search overlay is up (picking an
                        // origin/stop runs the normal search page) and while the steps preview or
                        // stops editor own the screen.
                        if (state.directionsOpen && !searchOpen && !state.showSteps && !state.editingStops) {
                            com.lampp.nmaxconnect.feature.map.ui.place.RouteTopCard(
                                // Landscape: capped to the side-panel width and start-aligned, so the
                                // card sits ABOVE the chooser in the left column instead of spanning
                                // the screen (issue #297). Full width, the chooser panel covered its
                                // left half and the visible remainder read as an empty dark slab
                                // floating over the map.
                                modifier = Modifier
                                    .then(
                                        if (landscapeChrome) Modifier
                                            .align(Alignment.Start)
                                            .widthIn(max = sidePanelWidthDp)
                                        else Modifier,
                                    )
                                    .onGloballyPositioned {
                                        topCardBottomPx = (it.positionInRoot().y + it.size.height).roundToInt()
                                    },
                                originName = if (state.directionsReversed) (state.selected?.name ?: stringResource(R.string.mapscreen_place))
                                else (state.directionsOrigin?.name ?: stringResource(R.string.mapscreen_your_location)),
                                originIsMe = !state.directionsReversed && state.directionsOrigin == null,
                                destinationName = if (state.directionsReversed) (state.directionsOrigin?.name ?: stringResource(R.string.mapscreen_your_location))
                                else (state.selected?.name ?: stringResource(R.string.mapscreen_destination)),
                                stops = state.directionsWaypoints.map { it.name },
                                // Both ends are editable now (issue #170): the your-location end keeps the
                                // origin picker; the PLACE end swaps the destination in place, keeping the
                                // origin and stops (backing out used to lose the custom origin).
                                onEditOrigin = if (state.directionsReversed) vm::beginPickDestination else vm::beginPickOrigin,
                                onEditDestination = if (state.directionsReversed) vm::beginPickOrigin else vm::beginPickDestination,
                                onEditStops = vm::openStopsEditor,
                                onAddStop = vm::openStopsEditor,
                                onSwap = vm::swapDirections,
                                onClose = vm::clearRoute,
                                googleStyle = com.lampp.nmaxconnect.feature.map.ui.RoutePicker.googleStyle.value,
                                onSaveRoute = if (state.activeRoute != null) vm::saveActiveRoute else null,
                                defaultRouteName = vm.defaultSavedRouteName(),
                                editingRouteName = state.openSavedRouteId?.let { id -> state.savedRoutes.firstOrNull { it.id == id }?.name },
                                onUpdateRoute = vm::updateOpenSavedRoute,
                            )
                        }
                        // The bar hides while an expanded place sheet covers it: the visible sliver
                        // still took taps and opened search OVER the card (user 2026-07-11) — and
                        // while the endpoints card above replaces it in directions mode.
                        val searchBar: @Composable () -> Unit = {
                            SearchBar(
                                query = state.query,
                                searching = state.searching,
                                onQueryChange = vm::onQueryChange,
                                fillTick = state.queryEdits,
                                onSearch = {
                                    focusManager.clearFocus()
                                    vm.search()
                                },
                                onClear = vm::clearSearch,
                                onFocusChange = {
                                    searchFocused = it
                                    // Focus opens the entry page; a touch blur closes it. Under
                                    // D-pad, blur must NOT close (focus walks the rows) — BACK /
                                    // a run search / a pick close it instead.
                                    if (it) searchExpanded = true else if (!dpadMode) searchExpanded = false
                                },
                                onBack = if (searchOpen) (
                                    {
                                        searchExpanded = false; focusManager.clearFocus(); vm.cancelPickOrigin(); vm.cancelPickDestination(); vm.cancelPickStop()
                                    }
                                    ) else null,
                                offline = state.offline,
                                onOfflineTap = vm::recheckConnectivity,
                                dpadMode = dpadMode,
                                onMic = onMic,
                                // Your lists sits beside the gear now (issue #290). Bare map only: with a
                                // place or results on screen the bar has other work to do.
                                onOpenLists = if (state.selected == null && state.results.isEmpty()) {
                                    { listsSheetOpen = true }
                                } else null,
                                onOpenSettings = onOpenSettings,
                            )
                        }
                        if (landscapeOneLine) {
                            // Landscape browse chrome is ONE line, Google-style (user 2026-07-15):
                            // the search bar takes half the width and the category chips scroll
                            // beside it, so the top-right corner stack (layers button, compass)
                            // starts a whole row higher on screens that are already short. With the
                            // search page open the bar grows to full width IN PLACE (see the
                            // landscapeOneLine note above - the field must not remount) and the
                            // chips step aside; the entry page renders full-width below as usual.
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(if (searchOpen) Modifier.fillMaxWidth() else Modifier.weight(1f)) { searchBar() }
                                if (!searchOpen) {
                                    Spacer(Modifier.width(10.dp))
                                    CategoryChips(
                                        home = state.home,
                                        work = state.work,
                                        onPickShortcut = vm::openShortcut,
                                        onPick = vm::quickSearch,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        } else if (!(
                                state.selected != null && placeSheetExpanded && !searchOpen && !landscapeChrome &&
                                    sheetEdge.above40.value
                                ) &&
                            // Landscape: an open place panel takes the bar's place, as on Google's;
                            // minimized, the bar is back.
                            !(landscapeChrome && state.selected != null && !searchOpen && !sheetEdge.below55.value) &&
                            // The results list does the same: pulled up, it ran over the bar.
                            !(landscapeChrome && resultsShown && !searchOpen) &&
                            !(state.directionsOpen && !searchOpen)
                        ) {
                            // The expanded-sheet hide is PORTRAIT-only AND measured (2026-07-23): a
                            // short-content place (no photos, wrap-capped card) flips the LOGICAL
                            // expanded flag on a pill swipe while the card never grows, and the bar
                            // vanished for no visible reason (user report, "thought we killed this").
                            // The 0.40-screen top test only hides the bar when the sheet actually
                            // reaches up the screen (a real expanded sheet tops out near 0.08).
                            // In landscape the sheet is the side panel, which caps BELOW the bar
                            // (PlaceSheet's landscape detents), so the bar deliberately stays -
                            // hiding it would strand the map strip with no
                            // search while nothing actually covers the bar.
                            searchBar()
                        }
                        when {
                            // Show the entry page (Your location, Choose on map, Home/Work, saved, recents)
                            // when the field is focused, when there are no results yet, OR while picking an
                            // origin/stop with a blank query. That last case matters: tapping "From" when the
                            // destination search still had results (plus a place selected) matched NO branch,
                            // so the picker was BLANK and "Choose on map" was unreachable. Typing a query then
                            // fills the entry page with suggestions as usual.
                            searchOpen && (
                                searchFocused || state.results.isEmpty() ||
                                    ((state.pickingOrigin || state.pickingDest || state.pickingStop) && state.query.isBlank())
                                ) -> SearchEntryHost(state, vm, focusManager)

                            // Results now live in a BOTTOM sheet (rendered with the other bottom
                            // surfaces below, Google-style); the top bar keeps only the category
                            // chips, and only on the bare map (in landscape they already rendered
                            // beside the bar above).
                            !landscapeOneLine && state.selected == null && state.results.isEmpty() -> CategoryChips(
                                home = state.home,
                                work = state.work,
                                onPickShortcut = vm::openShortcut,
                                onPick = vm::quickSearch,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }

                        // Quiet offline marker: a small globe-with-a-slash chip tucked just under the category
                        // chips, near the search box (pairs with the grayed "Offline" in the bar). Only on the
                        // bare map — the same state the chips show in — so it never trails a results list.
                        val bareForOfflineChip = !searchOpen && !state.navigating && state.selected == null
                        if (state.offline && bareForOfflineChip && state.results.isEmpty()) {
                            Surface(
                                onClick = vm::recheckConnectivity,
                                color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.82f),
                                shape = CircleShape,
                                modifier = Modifier.padding(top = 8.dp, start = 2.dp).size(34.dp).dpadHighlight(CircleShape),
                            ) {
                                Icon(
                                    Sym.PublicOff,
                                    contentDescription = stringResource(R.string.search_offline_recheck),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(7.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // (The faster-route offer renders in the stacked notification column below, so it can
        // never sit under the turn card or on top of another card.)

        // Right-edge nav FAB stack: volume + search live ON THE MAP (the bottom bar was
        // cramming four controls - user 2026-07-14; Google floats these there too), with the
        // re-center button joining the stack when panned away / previewing a step. Hidden
        // while the along-route results own the bottom slot, and while the step list is open
        // (the sheet reaches the turn banner; they would sit on top of it).
        if (state.navigating && state.results.isEmpty() && !state.showSteps && !state.editingStops) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                // END, not centered: the hold control grows to the LEFT when its mute button slides
                // out, and a centered column re-centers every sibling on the new width - so opening
                // it slid the recenter, overview and search buttons sideways (user 2026-09-18).
                // Pinned to the right edge they stay where they are; every other child is 56 dp
                // wide, so nothing else changes. (Keeping the pop-out INSIDE the column's bounds
                // matters as well: Compose does not hit-test a child drawn outside its parent.)
                horizontalAlignment = Alignment.End,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    // Landscape: the bar is in the left column, so the buttons go to the bottom edge.
                    .padding(end = NAV_FAB_EDGE_DP, bottom = if (landscapeChrome) 16.dp else navBarClearance)
                    .popIn()
                    .onGloballyPositioned { navFabTopPx.intValue = it.boundsInWindow().top.toInt() },
            ) {
                // Whole-route overview (Google's fly-over): camera only, the drive keeps
                // navigating; Re-center (above, it appears the moment this detaches the
                // camera) glides straight back into the follow.
                // A second press while the overview shows goes back to the follow (issue #631: it
                // re-ran the fit, which read as the map jerking and then settling again).
                com.lampp.nmaxconnect.feature.map.ui.nav.NavFab(
                    onClick = {
                        if (state.inNavOverview) { vm.recenterNav(); navRecenterTick++ } else { vm.navOverview(); navOverviewTick++ }
                    },
                    modifier = Modifier.dpadHighlight(CircleShape),
                ) {
                    if (state.inNavOverview) Icon(Sym.ZoomInMap, contentDescription = stringResource(R.string.mapscreen_recenter))
                    else Icon(Sym.ZoomOutMap, contentDescription = stringResource(R.string.nav_overview))
                }
                // With pause in the bar, this slot is plain mute: one button, one meaning, no
                // pop-out to reach past. Otherwise the two hold controls share one button here
                // (tap opens, second tap pauses, long press mutes).
                if (navPauseInBar) {
                    // The glyph is the state; a tap opens the three voice choices (issue 735).
                    com.lampp.nmaxconnect.feature.map.ui.nav.NavVoiceButton(muted = state.voiceMuted, onVoice = vm::setVoiceMode)
                } else {
                    com.lampp.nmaxconnect.feature.map.ui.nav.NavHoldControls(
                        paused = state.navPaused,
                        muted = state.voiceMuted,
                        onPause = vm::toggleNavPause,
                        onVoice = vm::setVoiceMode,
                    )
                }
                com.lampp.nmaxconnect.feature.map.ui.nav.NavFab(
                    onClick = {
                        // Three things have to line up for this panel to appear, and when it does
                        // not the driver just sees a button that does nothing (user 2026-09-18).
                        android.util.Log.d(
                            "MapNavSearch",
                            "search FAB: opening=${!navSearchOpen} navigating=${state.navigating} " +
                                "results=${state.results.size} steps=${state.showSteps} stops=${state.editingStops}",
                        )
                        navSearchOpen = !navSearchOpen
                        if (!navSearchOpen) focusManager.clearFocus()
                    },
                    modifier = Modifier.dpadHighlight(CircleShape),
                ) { Icon(Sym.Search, contentDescription = stringResource(R.string.place_search_along_route)) }
            }
        }

        // "Searching for GPS" chip — the banner distance/ETA freeze silently on signal loss
        // (tunnel, garage, Location toggled off); a confident-looking frozen arrow with no hint
        // it's stale was the audit's "GPS loss is completely invisible" finding. The dot/puck
        // already grays via the same flag.
        if (state.navigating && (state.myLocationStale || state.navStarved)) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                // Pinned ABOVE the arrow (user 2026-09-18). The dot is the thing that has gone
                // gray, so the message belongs on it rather than in a band at the bottom of the
                // screen, where the mute pop-out and the speed widget were already sitting. The
                // road-name pill takes the space under the arrow, so this one goes over it.
                // Bottom center stays the fallback for the frames before a puck position exists
                // (a detached camera, the first fix of a drive).
                modifier = if (puckScreen.have.value) Modifier
                    .widthIn(max = 260.dp)
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, placeable.height) {
                            val at = puckScreen.at.value ?: Offset(constraints.maxWidth / 2f, 0f)
                            val margin = 8.dp.roundToPx()
                            val maxX = (constraints.maxWidth - placeable.width - margin)
                                .coerceAtLeast(margin)
                            placeable.place(
                                (at.x - placeable.width / 2f).roundToInt().coerceIn(margin, maxX),
                                (at.y - PUCK_LABEL_GAP_PX - placeable.height).roundToInt()
                                    .coerceAtLeast(margin),
                            )
                        }
                    }
                else Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = navBarClearance + 68.dp, start = 90.dp, end = 90.dp),
            ) {
                Text(
                    stringResource(R.string.nav_gps_lost),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }

        // Speed readout, bottom-left while MOVING - during nav AND during a free-drive (browsing
        // without a route, moving on the clean map). In free-drive the scale bar hides (below) so
        // the box owns the corner, like Google's driving view.
        val movingFree = !state.navigating && (state.mySpeed ?: 0f) > 3f &&
            !searchOpen && state.selected == null && !state.directionsOpen && !state.showSteps && !resultsShown
        // Away from the car during a drive (panned, pinched, previewing a step): Google's labeled
        // Re-center pill takes the speed box's corner until the camera is back.
        val navAway = state.navigating && !state.showSteps && !state.editingStops && state.results.isEmpty() &&
            (state.navCameraDetached || state.previewStepIndex != null || navZoomOverride)
        NavCorner(state, navAway, movingFree, landscapeChrome, navBarClearance, chromeLift, onRecenter = { vm.recenterNav(); navRecenterTick++ })

        if (!state.navigating && state.showSearchThisArea && state.selected == null && !searchOpen && !resultsShown) {
            ElevatedButton(
                onClick = vm::searchThisArea,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    // Landscape with the results panel on the left: centered in the map beside it
                    // (the start padding shifts the center), low, since nothing is under it there.
                    .padding(
                        start = if (landscapeChrome && state.results.isNotEmpty()) sidePanelWidthDp else 0.dp,
                        bottom = if (landscapeChrome && state.results.isNotEmpty()) 24.dp else 24.dp + chromeLift,
                    ),
            ) {
                Icon(Sym.Refresh, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                Text(stringResource(R.string.mapscreen_search_this_area))
            }
        }

        // Resume-navigation prompt — a drive was cut off by a process-kill (GrapheneOS reaping the
        // backgrounded nav process); offer to pick it back up (re-routes from the current fix).
        if (state.resumeNavLabel != null && !state.navigating && state.selected == null && !searchOpen) {
            val dark = isAppInDarkTheme()
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(16.dp)
                    .fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        stringResource(
                            R.string.mapscreen_resume_nav,
                            state.resumeNavLabel!!.ifBlank { stringResource(R.string.mapscreen_your_destination) },
                        ),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Row(Modifier.align(Alignment.End).padding(top = 8.dp)) {
                        TextButton(onClick = vm::dismissResume) { Text(stringResource(R.string.mapscreen_dismiss)) }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = vm::resumeNav) { Text(stringResource(R.string.mapscreen_resume)) }
                    }
                }
            }
        }

        // --- bottom overlay: arrival summary / nav controls / place sheet ---
        val bottomFrame =
            BottomOverlayFrame(state, BottomOverlay.of(state, searchOpen, pickingResults, com.lampp.nmaxconnect.feature.map.ui.RoutePicker.googleStyle.value))
        com.lampp.nmaxconnect.feature.map.ui.SheetTransition(
            targetState = bottomFrame,
            contentKey = { it.overlay },
            animateContent = { it.overlay.slide },
            animateChange = { from, to -> BottomOverlay.animateChange(from.overlay, to.overlay) },
            onBack = if (state.pickOnMap != null ||
                searchOpen || com.lampp.nmaxconnect.feature.map.ui.place.RoutePanelState.minimized.value ||
                (mapEngaged && bottomFrame.overlay == BottomOverlay.RESULTS && state.resultsCollapsed)
            ) null else when (bottomFrame.overlay) {
                BottomOverlay.PLACE -> if (state.navigating) null else vm::clearSelection
                BottomOverlay.DIRECTIONS, BottomOverlay.CLASSIC_DIRECTIONS -> vm::clearRoute
                // In a drive the list folds back into the bar by its own animation (StepsSheet's Back).
                BottomOverlay.STEPS -> if (state.navigating) null else vm::closeSteps
                BottomOverlay.TRIP_EDITOR, BottomOverlay.NAV_STOPS -> vm::closeStopsEditor
                BottomOverlay.NAV_STOP_OFFER -> vm::dismissNavTapStop
                BottomOverlay.RESULTS -> ({ resultsExpanded = false; vm.clearSearch() })
                else -> null
            },
        ) { frame ->
            val state = frame.state
            // The sheet sliding out must not overwrite the top edge of the one replacing it.
            val reportPanelTop: (Int) -> Unit = { if (frame.overlay == bottomFrame.overlay) dirPanelTopRaw = it }
            when (frame.overlay) {
                BottomOverlay.ARRIVAL -> ArrivalSummary(
                    destinationLabel = state.arrivedLabel,
                    destinationAddress = state.navDestAddress,
                    tripSeconds = state.arrivedSeconds,
                    tripDistanceMeters = state.arrivedDistanceMeters,
                    onDone = vm::finishNav,
                    onSaveDriven = if (state.drivenRouteOffer != null) vm::saveDrivenRoute else null,
                    drivenDefaultName = vm.defaultDrivenRouteName(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(16.dp),
                )

                // Mid-drive stops editor (issue #402): the chooser's editor over the ETA bar's slot,
                // origin = where you are, rows = the stops still ahead; Done replans once. Its Add stop
                // applies the edits and opens the along-route search (issue #623): the search page is
                // not drawn during a drive, so the planning pick left the editor hidden and stuck.
                BottomOverlay.NAV_STOPS -> com.lampp.nmaxconnect.feature.map.ui.place.StopsEditorSheet(
                    originName = stringResource(R.string.mapscreen_your_location),
                    originIsMe = true,
                    destinationName = state.arrivedLabel.ifBlank { stringResource(R.string.mapscreen_destination) },
                    stops = vm.navStopsForEditor(),
                    onApply = vm::applyStops,
                    onAddStop = { vm.closeStopsEditor(); navSearchOpen = true },
                    onDismiss = vm::closeStopsEditor,
                    modifier = Modifier
                        .align(if (landscapeChrome) Alignment.BottomStart else Alignment.BottomCenter)
                        .landscapeColumn(landscapeChrome, sidePanelWidthDp),
                )

                BottomOverlay.STEPS -> StepsSheet(
                    enterFromPx = if (state.navigating) stepsEnterFromPx else 0f,
                    closeTick = stepsCloseTick,
                    maxListHeight = if (state.navigating) stepsListMax else null,
                    stopsRow = if (state.navigating) {
                        val labels = vm.navRemainingStopLabels()
                        ({ com.lampp.nmaxconnect.feature.map.ui.nav.NavStopsRow(labels, onEdit = vm::openStopsEditor, onRemoveNext = vm::removeNextStop) })
                    } else null,
                    // During nav the sheet wears the bar's own top, so bar -> sheet -> bar is one
                    // surface changing height; the chevron points down and closes.
                    header = if (state.navigating) { close ->
                        com.lampp.nmaxconnect.feature.map.ui.nav.NavBarTop(
                            remainingDistanceMeters = state.nav.remainingDistance,
                            remainingSeconds = state.nav.remainingDuration,
                            offRoute = state.nav.offRoute,
                            paused = state.navPaused,
                            onStop = requestEndNav,
                            onSteps = close,
                            trafficRatio = state.activeRoute?.trafficRatio,
                            showListButton = false,
                            handleUp = false,
                            // The sheet wears the bar's own top, so the control has to stay in the
                            // same place when the list is open.
                            onPause = if (navPauseInBar) vm::toggleNavPause else null,
                        )
                    } else null,
                    maneuvers = state.activeRoute?.maneuvers ?: emptyList(),
                    // Issue #519: the maneuver index where each leg after the first starts, named after
                    // its stop (remaining stops while driving, the planned list otherwise).
                    legStarts = remember(state.activeRoute, state.navigating, state.directionsWaypoints, state.nav.stepIndex) {
                        val r = state.activeRoute
                        val stops = if (state.navigating) vm.navRemainingStops().map {
                            it.location to it.label
                        } else state.directionsWaypoints.map { it.location to it.name }
                        if (r == null || stops.isEmpty()) emptyList() else com.lampp.nmaxconnect.feature.map.core.nav.RouteStops.legStarts(r, stops)
                    },
                    etaSeconds = state.activeRoute?.let { it.durationInTrafficSeconds ?: it.durationSeconds } ?: 0.0,
                    distanceMeters = state.activeRoute?.distanceMeters ?: 0.0,
                    hasLiveTraffic = state.activeRoute?.hasLiveTraffic ?: false,
                    previewIndex = state.previewStepIndex,
                    currentStep = if (state.navigating) state.nav.stepIndex else null,
                    onStep = vm::previewStep,
                    onClose = vm::closeSteps,
                    roadLatin = state.roadNameLatin,
                    uiLang = com.lampp.nmaxconnect.feature.map.ui.AppLocale.effective().language,
                    // Arrive-row destination lines: the live nav state while navigating; pre-nav (the
                    // Steps preview from the directions panel) the selected place, unless the trip is
                    // reversed (the destination is you, so a place line would be wrong).
                    destName = when {
                        state.navigating -> state.arrivedLabel
                        !state.directionsReversed -> state.selected?.name
                        else -> null
                    },
                    destAddress = when {
                        state.navigating -> state.navDestAddress
                        !state.directionsReversed -> state.selected?.address
                        else -> null
                    },
                    // Background fills to the bottom; StepsSheet pads its own content. During nav it
                    // takes the bar's exact margins (floating pill, left column in landscape).
                    modifier = if (state.navigating) Modifier
                        .align(if (landscapeChrome) Alignment.BottomStart else Alignment.BottomCenter)
                        .landscapeColumn(landscapeChrome, sidePanelWidthDp)
                        .navBarHost(landscapeChrome)
                    else Modifier.align(Alignment.BottomCenter),
                )

                // Tap-to-stop (Settings > Navigation): the tapped place is OFFERED here, above the
                // nav bar, and only the button adds it. Nothing else about the drive changes until then.
                BottomOverlay.NAV_STOP_OFFER -> {
                    val cand = state.navTapCandidate!!
                    val ahead = remember(cand, state.activeRoute, state.nav.traveledM) {
                        val poly = state.activeRoute?.polyline.orEmpty()
                        if (poly.size < 2) null else {
                            val cum = com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection.cumulative(poly)
                            com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection.alongMeters(poly, cum, cand.location, 2_000.0)
                                ?.minus(state.nav.traveledM)?.takeIf { it > 0 }
                        }
                    }
                    com.lampp.nmaxconnect.feature.map.ui.nav.NavStopOffer(
                        name = cand.name,
                        meta = listOfNotNull(
                            cand.category,
                            ahead?.let { stringResource(R.string.nav_stop_offer_ahead, formatDistance(it)) },
                            // What the stop costs, once the check lands. Absent means the check is
                            // still out, or the two figures were too close to claim a detour.
                            state.navTapDetourMin?.let {
                                stringResource(R.string.nav_stop_offer_detour, formatDuration(it * 60.0))
                            },
                        ).joinToString(" · "),
                        onAdd = vm::confirmNavTapStop,
                        onDismiss = vm::dismissNavTapStop,
                        onRemove = if (vm.navTapCandidateIsStop()) vm::removeNavTapStop else null,
                        // Reaching the button takes more presses on a key-driven phone than a thumb
                        // needs, so the offer waits longer there.
                        autoDismissMs = if (dpadMode) 25_000L else 10_000L,
                        offerKey = state.navTapOfferTick,
                        modifier = Modifier
                            .align(if (landscapeChrome) Alignment.BottomStart else Alignment.BottomCenter)
                            .landscapeColumn(landscapeChrome, sidePanelWidthDp)
                            .navBarHost(landscapeChrome),
                    )
                }

                // While an in-nav search has results, the results branch below takes the bottom
                // slot (Google's in-nav list does the same); clearing it brings the bar back.
                // Landscape: the ETA/End bar joins the turn card in the LEFT column instead of
                // spanning the width (issue #297), so the map keeps the whole right side.
                BottomOverlay.NAV_CONTROLS -> Column(
                    Modifier
                        .align(if (landscapeChrome) Alignment.BottomStart else Alignment.BottomCenter)
                        .landscapeColumn(landscapeChrome, sidePanelWidthDp)
                        .navBarHost(landscapeChrome),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NavControls(
                        remainingDistanceMeters = state.nav.remainingDistance,
                        remainingSeconds = state.nav.remainingDuration,
                        offRoute = state.nav.offRoute && !state.navPaused,
                        paused = state.navPaused,
                        onStop = requestEndNav,
                        onSteps = {
                            // From the button / chevron: the well opens from closed.
                            stepsEnterFromPx = 0f
                            stepsCloseTick = 0
                            vm.openSteps()
                        },
                        onStepsFromDrag = { liftPx ->
                            stepsEnterFromPx = liftPx
                            stepsCloseTick = 0
                            vm.openSteps()
                        },
                        maxLift = stepsListMax,
                        // The rows that show under the figures while the bar is pulled up: the same
                        // StepRow the sheet draws, at the same padding, so nothing moves at the swap.
                        // It starts at the current step (the sheet opens scrolled there), dividers included.
                        preview = {
                            val lat = state.roadNameLatin
                            val lang = com.lampp.nmaxconnect.feature.map.ui.AppLocale.effective().language
                            val stopLabels = vm.navRemainingStopLabels()
                            com.lampp.nmaxconnect.feature.map.ui.nav.NavStepsPreview(
                                maneuvers = state.activeRoute?.maneuvers ?: emptyList(),
                                currentStep = state.nav.stepIndex,
                                romanize = { s -> if (s.isEmpty() || lat.isEmpty()) s else com.lampp.nmaxconnect.feature.map.core.voice.SpokenScript.forDisplay(s, lang, lat) },
                                destName = state.arrivedLabel,
                                destAddress = state.navDestAddress,
                                legStarts = remember(state.activeRoute, state.nav.stepIndex) {
                                    val r = state.activeRoute
                                    val stops = vm.navRemainingStops().map { it.location to it.label }
                                    if (r == null || stops.isEmpty()) emptyList() else com.lampp.nmaxconnect.feature.map.core.nav.RouteStops.legStarts(r, stops)
                                },
                                stopsRow = {
                                    com.lampp.nmaxconnect.feature.map.ui.nav.NavStopsRow(stopLabels, onEdit = vm::openStopsEditor, onRemoveNext = vm::removeNextStop)
                                },
                            )
                        },
                        trafficRatio = state.activeRoute?.trafficRatio,
                        showListButton = navListButton,
                        onPause = if (navPauseInBar) vm::toggleNavPause else null,
                        // Measured AFTER the padding → the bar surface itself; navBarClearance adds the
                        // padding + gap back. Everything stacked above the bar keys off this.
                        modifier = Modifier.onGloballyPositioned {
                            // Everything above the bar assumes a card floating 16dp over the system bar.
                            // Flush on the bottom edge (portrait) the bar holds that space itself, so
                            // it is taken back out here and the gaps above stay what they were.
                            val inside =
                                (
                                    androidx.core.view.ViewCompat.getRootWindowInsets(rootView)
                                        ?.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
                                    ) +
                                    (16 * rootView.resources.displayMetrics.density).toInt()
                            navBarHeightPx = (it.size.height - inside).coerceAtLeast(1)
                            navBarTopPx = it.boundsInWindow().top
                            navBarRightPx.intValue = it.boundsInWindow().right.roundToInt()
                        },
                    )
                }

                // The dedicated stops editor covers the directions panel while open (drag to
                // reorder, remove, add; one reroute on Done).
                // The FULL-TRIP editor for everyone (issue #516): every row, start and destination
                // included, can be dragged or dropped. It used to sit behind the chooser experiment
                // while the plain editor pinned both ends, which is the complaint in that issue.
                BottomOverlay.TRIP_EDITOR ->
                    com.lampp.nmaxconnect.feature.map.ui.place.TripEditorSheet(
                        points = remember(state.selected, state.directionsOrigin, state.directionsReversed, state.directionsWaypoints) { vm.tripPointsForEditor() },
                        meLabel = stringResource(R.string.mapscreen_your_location),
                        onApply = vm::applyTrip,
                        onAddStop = vm::beginPickStopFromEditor,
                        onDismiss = vm::closeStopsEditor,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .onGloballyPositioned { reportPanelTop(it.boundsInWindow().top.roundToInt()) },
                    )

                // Tapping "Directions" opens a dedicated panel (popup) — the time chooser, the
                // route option(s) with traffic-aware ETAs, selectable alternates, Start —
                // instead of burying it at the bottom of the place sheet.
                // Hidden while the search overlay is up (e.g. picking a custom origin) so
                // the panel doesn't render over it.
                BottomOverlay.DIRECTIONS -> {
                    val shareCtx = LocalContext.current
                    val destLabel = if (state.directionsReversed) (state.directionsOrigin?.name ?: stringResource(R.string.mapscreen_your_location))
                    else (state.selected?.name ?: stringResource(R.string.mapscreen_destination))
                    val shareText = state.activeRoute?.let { r ->
                        stringResource(
                            R.string.exp_chooser_share_text, destLabel,
                            com.lampp.nmaxconnect.feature.map.ui.formatDuration(r.durationInTrafficSeconds ?: r.durationSeconds), com.lampp.nmaxconnect.feature.map.ui.formatDistance(r.distanceMeters)
                        )
                    }
                    com.lampp.nmaxconnect.feature.map.ui.place.GoogleStyleDirectionsPanel(
                        routes = state.routes,
                        activeRoute = state.activeRoute,
                        onStartNav = onStartNav,
                        onSearchAlongRoute = vm::searchAlongRoute,
                        onTimeSelected = vm::setDirectionsTime,
                        onEditStops = vm::openStopsEditor,
                        onShare = {
                            val dest = state.selected
                            val body = listOfNotNull(
                                shareText,
                                dest?.let { "geo:${it.location.lat},${it.location.lng}?q=${it.location.lat},${it.location.lng}(${android.net.Uri.encode(it.name)})" },
                            ).joinToString("\n")
                            runCatching {
                                shareCtx.startActivity(
                                    android.content.Intent.createChooser(
                                        android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, body),
                                        null,
                                    ),
                                )
                            }
                        },
                        onClose = vm::clearRoute,
                        onStep = vm::previewStep,
                        destName = destLabel,
                        destAddress = state.selected?.address,
                        legStarts = remember(state.activeRoute, state.directionsWaypoints) {
                            val r = state.activeRoute
                            if (r == null || state.directionsWaypoints.isEmpty()) emptyList()
                            else com.lampp.nmaxconnect.feature.map.core.nav.RouteStops.legStarts(r, state.directionsWaypoints.map { it.location to it.name })
                        },
                        minimizeTick = dirPanTick,
                        onCollapsedChange = { dirMinimized = it },
                        // LANDSCAPE gets the cap too (user 2026-09-17: the panel grew over the
                        // endpoints card). The column is short there, so the panel must stop under the
                        // card rather than assume it can take 58% of the screen.
                        bodyMaxDp = with(LocalDensity.current) {
                            val strip = if (landscapeChrome) CHOOSER_MAP_STRIP_LAND_DP else CHOOSER_MAP_STRIP_DP
                            (screenHeightPx.toDp().value - topCardBottomPx.toDp().value - strip - CHOOSER_HEADER_DP)
                                .coerceAtLeast(if (landscapeChrome) CHOOSER_BODY_MIN_LAND_DP else CHOOSER_BODY_MIN_DP)
                        },
                        compact = landscapeChrome,
                        modifier = Modifier
                            .align(if (landscapeChrome) Alignment.BottomStart else Alignment.BottomCenter)
                            .onGloballyPositioned { reportPanelTop(it.boundsInWindow().top.roundToInt()) }
                            // The WHOLE card is capped in landscape, header and buttons included: the
                            // body cap alone still let the fixed chrome grow over the endpoints card.
                            .then(
                                if (!landscapeChrome) Modifier else Modifier.heightIn(
                                    max = with(LocalDensity.current) {
                                        (screenHeightPx - topCardBottomPx).toDp() - CHOOSER_MAP_STRIP_LAND_DP.dp
                                    }.coerceAtLeast(CHOOSER_CARD_MIN_LAND_DP),
                                ),
                            )
                            .landscapeColumn(landscapeChrome, sidePanelWidthDp),
                    )
                }

                // The classic panel lives in its own
                // composable: MapScreen is at ART's verifier limit, and this call was ~30 arguments.
                BottomOverlay.CLASSIC_DIRECTIONS -> ClassicDirectionsHost(
                    state = state,
                    vm = vm,
                    onStartNav = onStartNav,
                    dirPanTick = dirPanTick,
                    onMinimized = { dirMinimized = it },
                    // Portrait: the body may open only as far as the endpoints card leaves over a
                    // minimum strip of map (issue #400, 240x320 phones); the chooser's own header
                    // (the handle) is allowed for above the body. Floored so the list is
                    // never a sliver; a normal phone never hits this cap.
                    bodyMaxDp = if (landscapeChrome) null else with(LocalDensity.current) {
                        (screenHeightPx.toDp().value - topCardBottomPx.toDp().value - CHOOSER_MAP_STRIP_DP - CHOOSER_HEADER_DP)
                            .coerceAtLeast(CHOOSER_BODY_MIN_DP)
                    },
                    landscapeChrome = landscapeChrome,
                    sidePanelWidthDp = sidePanelWidthDp,
                    onTopPx = reportPanelTop,
                )

                // The place sheet yields while Street View is up - the pano takes the top half and the
                // bottom half must stay pure map (the pose cone), not a sheet.
                BottomOverlay.PLACE -> PlaceSheet(
                    place = state.selected!!,
                    resolving = state.tapResolvingFor != null && state.tapResolvingFor == state.selected?.id,
                    unlinked = state.tapUnlinkedFor != null && state.tapUnlinkedFor == state.selected?.id,
                    sheetKey = state.selected!!.id.let { id -> state.sheetAlias?.takeIf { it.first == id }?.second ?: id },
                    // Row-level Menu button (results list): open the sheet on its Menu tab.
                    initialTab = sheetMenuAsk?.takeIf { it == state.selected?.id }?.let { "Menu" },
                    onExpandedChange = { placeSheetExpanded = it },
                    // Home and Work count as saved (their bookmark is dropped when set), so Unsave can clear them.
                    isSaved = state.selected!!.id.let { id -> state.saved.any { it.id == id } || state.home?.id == id || state.work?.id == id },
                    reviews = state.reviews,
                    reviewsLoading = state.reviewsLoading,
                    reviewsFound = state.reviewsFound,
                    reviewsLimited = state.reviewsLimited,
                    onMoreReviews = if (state.reviewsNextToken != null) vm::loadMoreReviews else null,
                    reviewsMoreLoading = state.reviewsMoreLoading,
                    photosLoading = state.photosLoading,
                    morePhotos = state.morePhotosFor != null && state.morePhotosFor == state.selected?.featureId,
                    onMorePhotos = vm::loadAllPhotos,
                    onPhotoCategories = if (state.selected?.photoCategories?.any {
                            it != null
                        } == true || state.photoWalkedFor == state.selected?.featureId
                    ) null else vm::loadPhotoCategories,
                    detailsLoading = state.loadingDetails,
                    placesHere = state.placesHere,
                    onClose = { sheetMenuAsk = null; vm.clearSelection() },
                    onToggleSave = vm::toggleSave,
                    onDirections = vm::routeToSelected,
                    onStartNavigation = { navLoading = true; vm.startNavToSelected() },
                    onOpenPlace = vm::selectPlace,
                    onOpenSimilar = vm::openSimilar,
                    onSetShortcut = vm::setSelectedAsShortcut,
                    onRetryReviews = vm::retryReviews,
                    onNeedReviews = vm::ensureReviews,
                    onClearParking = {
                        vm.clearParkingSpot()
                        vm.clearSelection()
                        Toast.makeText(context, context.getString(R.string.map_parking_cleared), Toast.LENGTH_SHORT).show()
                    },
                    lists = state.lists,
                    onAddToList = { listId -> vm.addPlaceToList(listId, state.selected!!) },
                    onRemoveFromList = { listId -> vm.removePlaceFromList(listId, state.selected!!) },
                    onCreateListWith = { name -> val id = vm.createList(name); vm.addPlaceToList(id, state.selected!!) },
                    onSetNote = { note -> vm.setPlaceNote(state.selected!!, note) },
                    onChooseIcon = { iconPickFor = state.selected },
                    // No navigationBarsPadding here: the sheet's background should reach
                    // the screen bottom (no map peeking through under the nav bar); the
                    // sheet pads its own content for the nav bar instead.
                    // Landscape: a LEFT side panel (width-capped) instead of a full-width sheet,
                    // so the map and its right-side buttons stay usable beside it (Google's
                    // landscape layout, user 2026-07-20).
                    modifier = Modifier
                        .align(if (landscapeChrome) Alignment.BottomStart else Alignment.BottomCenter)
                        .landscapeColumn(landscapeChrome, sidePanelWidthDp)
                        // Live top edge for the layers button's overlap gate (see placeSheetTopPx).
                        .then(sheetEdge.report),
                )

                // Search results as a BOTTOM sheet, Google-style — same detent family as the place
                // sheet (minimized bar ↔ peek ↔ expanded). Reached only when nothing above matched,
                // so a selected place / directions / nav always win the bottom slot. Street View
                // gates it too: opening the viewer clears `selected`, which used to fall through to
                // THIS branch and draw the results list over the bottom-half mini map (user
                // 2026-07-18); the sheet returns when the viewer closes.
                BottomOverlay.RESULTS -> Box(Modifier.fillMaxSize()) {
                    ResultsSheet(
                        state = state,
                        vm = vm,
                        focusManager = focusManager,
                        context = context,
                        resultsExpanded = resultsExpanded,
                        onExpandedChange = { resultsExpanded = it },
                        onShownChange = { filteredResultIds = it },
                        minimizeTick = resultsPanTick,
                        onMenuAsk = { sheetMenuAsk = it },
                        // Landscape: left side panel like the place sheet (see its modifier note).
                        modifier = Modifier
                            .align(if (landscapeChrome) Alignment.BottomStart else Alignment.BottomCenter)
                            .landscapeColumn(landscapeChrome, sidePanelWidthDp),
                    )
                    // Not over the expanded list: the banner sat on its filter row.
                    state.pendingImport?.takeIf { !resultsExpanded }?.let { imp ->
                        val savedMsg = stringResource(R.string.map_list_saved, imp.title)
                        Surface(
                            shape = MaterialTheme.shapes.extraLarge,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .statusBarsPadding()
                                .padding(top = 76.dp)
                                .dpadHighlight(MaterialTheme.shapes.large)
                                .clickable {
                                    vm.saveImportedList()
                                    Toast.makeText(context, savedMsg, Toast.LENGTH_SHORT).show()
                                },
                        ) {
                            Row(
                                Modifier.padding(start = 16.dp, end = 20.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Sym.BookmarkBorder, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (imp.shapes.isNotEmpty()) stringResource(R.string.map_save_mymap) else saveListLabel(imp.places.size),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
                BottomOverlay.NONE -> Unit
            }
        }

        // "Choose on map" crosshair — the map is visible; a fixed pin marks screen center. Move the
        // map under it (or long-press) and Confirm to set the start/stop from that point (Google-style).
        state.pickOnMap?.let { target ->
            ChooseOnMapOverlay(
                target = target,
                onConfirm = vm::confirmMapPick,
                onCancel = vm::cancelChooseOnMap,
            )
        }

        // D-pad zoom buttons (docs/dpad.md): pinch has no key equivalent, so give zoom a
        // first-class on-screen control while the UI is key-driven. Shown ONLY while
        // browsing the map with no list/sheet/panel over it — the mid-right buttons sit in
        // the vertical focus path of the results list / place sheet and would intercept
        // DOWN traversal into their rows (measured: DOWN from the results header jumped to
        // the zoom + button instead of the first result). During those, the map is behind
        // a panel anyway; zoom the map via the engaged crosshair after closing the panel.
        // Touch phones get the same pair behind Settings > Navigation > "Prefer buttons over
        // swipes" (issue #393): one pill in the bottom-right stack, above the parking button,
        // in the parking button's own dress so the corner reads as one set of controls.
        val zoomButtonsVisible = dpadMode && !searchOpen && !state.navigating && !com.lampp.nmaxconnect.feature.map.ui.DrivingMode.on.value &&
            state.selected == null && !state.directionsOpen && !state.showSteps &&
            state.activeRoute == null && state.routes.isEmpty() &&
            (state.results.isEmpty() || state.resultsCollapsed)
        if (zoomButtonsVisible) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 24.dp, bottom = chromeLift + 144.dp),
            ) {
                Column(Modifier.width(40.dp)) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .dpadHighlight(MaterialTheme.shapes.medium)
                            .clickable(onClick = { mapDpad.zoomBy(1.0) }),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Sym.Add, contentDescription = stringResource(R.string.mapscreen_zoom_in)) }
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f),
                    )
                    Box(
                        Modifier
                            .size(40.dp)
                            .dpadHighlight(MaterialTheme.shapes.medium)
                            .clickable(onClick = { mapDpad.zoomBy(-1.0) }),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Sym.Remove, contentDescription = stringResource(R.string.mapscreen_zoom_out)) }
                }
            }
        }

        // Replaying a recorded trip drives the dot + camera like a live drive; give the
        // user an explicit way out (its tap stops the replay and resumes live GPS). A DEMO drive
        // (Settings → Simulate driving) is meant to look like real nav — its own "End" button stops
        // it (stopNav cancels the demo), so don't show the replay pill over the nav chrome.
        MapFloaters(state, vm)
        // Search along the route: Google's page (the whole screen in portrait, the left column
        // over a dimmed map in landscape). Drawn last, so it covers the banner, bar and buttons.
        if (state.navigating && navSearchOpen && state.results.isEmpty()) {
            com.lampp.nmaxconnect.feature.map.ui.nav.NavSearchChips(
                query = navSearchQuery,
                onQueryChange = { navSearchQuery = it },
                onPick = { q ->
                    navSearchOpen = false
                    navSearchQuery = ""
                    focusManager.clearFocus()
                    android.util.Log.d("MapNavSearch", "picked a search along the route")
                    vm.searchAlongRoute(q)
                },
                onClose = { navSearchOpen = false; focusManager.clearFocus() },
                recents = state.recents,
            )
        }

        // The locate + parking buttons yield to the bottom surfaces that actually REACH them:
        // the route chooser and step list always (full width), and in PORTRAIT the place/results
        // sheets too. In LANDSCAPE those two render as the width-capped left panel, so the
        // bottom-right corner is free and both buttons stay up beside an open list or place
        // (user 2026-07-20: stop hiding buttons that nothing is covering). Street View keeps
        // them hidden - its bottom half is the pose mini-map.
        val fabChromeOk = gates.fabChromeOk
        // True while the landscape left panel (place sheet or results, any detent) is on screen -
        // bottom-LEFT chrome (scale bar) yields to it and the attribution centers in the strip.
        val sidePanelUp = landscapeChrome &&
            (placeSheetUp || (state.results.isNotEmpty() && state.selected == null && !searchOpen))
        if (fabChromeOk && (landscapeChrome || (state.selected == null && !resultsShown))) {
            // Stock M3 FAB, deliberately: a Google-style flat circle was tried (2026-07-08)
            // and reverted — every surface tone melted into the dark tiles.
            FloatingActionButton(
                onClick = onRecenter,
                shape = mapButtonShape,
                containerColor = mapButtonColor(), contentColor = mapButtonInk(),
                elevation = androidx.compose.material3.FloatingActionButtonDefaults.elevation(defaultElevation = 0.dp),
                modifier = Modifier
                    .dpadHighlight(mapButtonShape)
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(16.dp)
                    .padding(bottom = chromeLift),
            ) {
                LocateGlyph() // draws the ring itself
            }
            // The parking button, its menu and its history sheet (ParkingControl, below).
            ParkingControl(state, vm, chromeLift)
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 20.dp, bottom = chromeLift + 148.dp),
                content = browseButtons,
            )
            // (The live-traffic overlay toggle moved to Settings → Map — it's a
            // niche browse-only layer, and nav now shows per-segment route traffic,
            // so it no longer earns a spot on the map.)
            // Scale bar (below, ScaleBarReader): bottom-left over the credit, raised over the
            // free-drive speed box while that shows (speedBoxLift).
            // Required Esri attribution while the imagery is on - bottom center, clear of the
            // scale bar and FABs, the year centered on its own line under the credit.
            if (com.lampp.nmaxconnect.feature.map.ui.SatelliteLayer.on.value) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        // Centered in the map STRIP while the landscape panel owns the left.
                        .padding(start = if (sidePanelUp) sidePanelWidthDp else 0.dp)
                        .padding(bottom = 16.dp + chromeLift),
                ) {
                    // Whose pixels are on screen. Past z19 where Esri has no native tiles the
                    // deep layer is Google's imagery (satDeep == -1), cross-faded in over
                    // z18.6..19.6 (ensureSatelliteDeep): credit Google there, both in the blend,
                    // and drop Esri's capture year once Esri is no longer what you are looking at.
                    val zoomNow = remember(metersPerPixelState.value, state.center) {
                        val lat = state.center?.lat ?: 0.0
                        val mpp = metersPerPixelState.value
                        if (mpp <= 0.0) 0.0 else kotlin.math.ln(78271.517 * kotlin.math.cos(Math.toRadians(lat)) / mpp) / kotlin.math.ln(2.0)
                    }
                    val googleDeep = state.satDeep == -1 && zoomNow >= 18.6
                    val googleOnly = state.satDeep == -1 && zoomNow >= 19.6
                    Text(
                        when {
                            googleOnly -> stringResource(R.string.map_satellite_attribution_google)
                            googleDeep -> stringResource(R.string.map_satellite_attribution) + " \u00b7 " + stringResource(R.string.map_satellite_attribution_google)
                            else -> stringResource(R.string.map_satellite_attribution)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (darkTheme) Color(0xFFB8C2CC) else Color(0xFF4A4A4A),
                    )
                    state.imageryYear?.takeIf { !googleOnly }?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (darkTheme) Color(0xFFB8C2CC) else Color(0xFF4A4A4A),
                        )
                    }
                }
            }
            // Also step aside while the free-drive speed box occupies the low corner (it moved
            // down level with the locate FAB, user 2026-07-14) - the follow gate alone missed a
            // moving-but-panned map, where both used to want the same spot.
            // The landscape panel owns the bottom-left corner - the bar would draw on top of it.
            // OpenStreetMap attribution (issue #302, [OsmCredit] has the rules): bottom-left under
            // the scale bar, lifted over the nav bar and the minimized results bar, into the map
            // strip in landscape. Satellite keeps its own centered credit.
            run {
                val navLift = if (state.navigating) with(LocalDensity.current) { navBarHeightPx.toDp() } + 6.dp else 0.dp
                OsmCredit(
                    darkTheme,
                    start = if (sidePanelUp) sidePanelWidthDp + 8.dp else 8.dp,
                    bottom = 2.dp + chromeLift + navLift,
                    movingFree = movingFree,
                )
            }
            // Never hidden for the speed box: it rides above it with the credit (issue #848).
            if (!sidePanelUp) ScaleBarReader(metersPerPixelState, movingFree, chromeLift)
        }
        // Outside the FAB-chrome block on purpose: the Your-lists button in the search bar is
        // reachable while the search overlay is open, and that block is not composed then,
        // so the button set a flag nothing rendered (issue #343).
        if (listsSheetOpen) {
            ListsSheet(
                lists = state.lists,
                onOpenList = { listsSheetOpen = false; vm.openList(it) },
                onCreateList = { name -> vm.createList(name) },
                onUpdateList = vm::updateList,
                onDeleteList = vm::deleteList,
                onMoveList = vm::moveList,
                onDismiss = { listsSheetOpen = false },
                vm = vm,
            )
        }

        // Portrait, place card at (or near) its minimized bar: the locate FAB rides ABOVE the
        // card's measured top edge (user 2026-07-20: current location stays reachable with a
        // card minimized). Offset from the sheet's live top so it tracks the card; the >55%
        // floor keeps it to the minimized neighborhood - at peek/expanded the measured top
        // sits above the floor so it stays hidden. MEASURED ONLY (2026-07-23): the logical
        // expanded flag also gated this, and a pill swipe on a short-content card flips that
        // flag while the card never grows, so the button vanished with the card unmoved
        // (the same phantom-expanded class as the search-bar/layers hides).
        // Landscape needs none of this: the side panel leaves the normal FABs standing.
        if (fabChromeOk && !landscapeChrome && state.selected != null &&
            state.pickOnMap == null && sheetEdge.below55.value
        ) {
            FloatingActionButton(
                onClick = onRecenter,
                shape = mapButtonShape,
                containerColor = mapButtonColor(), contentColor = mapButtonInk(),
                elevation = androidx.compose.material3.FloatingActionButtonDefaults.elevation(defaultElevation = 0.dp),
                modifier = Modifier
                    .dpadHighlight(mapButtonShape)
                    .align(Alignment.TopEnd)
                    .offset {
                        androidx.compose.ui.unit.IntOffset(
                            -16.dp.roundToPx(),
                            sheetEdge.top.value - 72.dp.roundToPx(),
                        )
                    },
            ) {
                LocateGlyph()
            }
        }

        // Layers/satellite toggle, top-right under the search bar + chips. Shown on the browse
        // map AND while a place sheet is open, WHENEVER the button's corner actually clears the
        // sheet (user 2026-07-20: never hide it just for orientation, only for overlap - the
        // compass coexists the same way). The gate compares the sheet's MEASURED top edge
        // against the button's bottom edge, so it's continuously right on any screen: phone
        // portrait and tablets keep the button beside a minimized sheet, a phone-landscape PEEK
        // (sheet reaches the corner) drops it, and the slim minimized bar brings it back.
        // sheetTopPx == 0 = unmeasured (first frame) - treated as covered, no flash.
        // Street View / pick-on-map keep a selected place with NO sheet composed, so the stale
        // measurement must not show the button over the pano/picker - both are excluded.
        val layersDensity = LocalDensity.current
        val layersButtonBottomPx = WindowInsets.statusBars.getTop(layersDensity) +
            with(layersDensity) { ((if (landscapeChrome) 74.dp else 128.dp) + 42.dp + 8.dp).toPx() }
        // Landscape short-circuits the vertical test: the sheet is the width-capped LEFT
        // panel there, which never reaches the top-right corner whatever its detent.
        sheetEdge.layersBottom = layersButtonBottomPx
        val clearOfPlaceSheet = state.selected == null ||
            (
                state.pickOnMap == null &&
                    (landscapeChrome || sheetEdge.clearLayers.value)
                )
        // The expanded/results hides are portrait-only too: the landscape panel caps below
        // the search bar and never reaches this corner at ANY detent.
        // Not over the route chooser either (issue #405): the endpoints card owns that corner
        // and a map-style button beside a route list is noise.
        // Not in driving mode either (issue #727): the mode's X is the way back to this button.
        val layersIdle = !searchOpen && !state.directionsOpen && !state.navigating
        val layersVisible = layersIdle && !com.lampp.nmaxconnect.feature.map.ui.DrivingMode.on.value
        val resultsClear = !resultsShown || landscapeChrome
        if (layersVisible && resultsClear && clearOfPlaceSheet) {
            // The button and its tile panel (LayersPanel.kt); the gate above is the one thing
            // MapScreen keeps.
            LayersCorner(vm, landscapeChrome)
        }

        // --- transient surfaces --------------------------------------------
        if (state.showPsdsTip && state.selected == null && !searchOpen && !state.navigating &&
            state.resumeNavLabel == null
        ) {
            LocationTip(state.tipNetworkLocation, vm)
        }
        // ONE notification area: the heads-up flash, downloads, the update card and pushed notices
        // all STACK here (each with its own dismiss) instead of painting over each other — the old
        // separate status card sat on the chips and could cover the update card. Position: just
        // below the search bar + chips on the browse map; during nav just below the turn card,
        // whose height VARIES (lanes, "then" row) — so it hangs off the banner's MEASURED bottom
        // edge, the same navBannerBottomPx the compass uses, and slides with it.
        val downloadingRegion = state.routingDownloadingId != null || state.poiPackDownloadingId != null || state.regionFileStep != null
        val bareMap = gates.bareMap
        // Download progress shows over a place sheet or the route chooser too (2026-09-28: an area
        // pick started from a dropped pin ran its whole pull with no card); only the search page
        // keeps every card off. Notices and the update offer stay bare-map only.
        val downloadsOk = !searchOpen
        val fasterOffer = state.navigating && state.fasterRoute != null
        if (state.status != null || fasterOffer ||
            (downloadsOk && downloadingRegion)
        ) {
            val bannerBottom = with(LocalDensity.current) { navBannerBottomPx.toDp() }
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .then(
                        if (state.navigating && navBannerBottomPx > 0) {
                            // positionInRoot already spans the status bar — no statusBarsPadding here.
                            Modifier.padding(top = bannerBottom + 10.dp, start = 12.dp, end = 12.dp)
                        } else if (state.directionsOpen && !searchOpen && topCardBottomPx > 0) {
                            // Below the endpoints card, which is taller than the search bar the
                            // 132dp constant was tuned for (cards printed over it otherwise).
                            Modifier.padding(
                                top = with(LocalDensity.current) { topCardBottomPx.toDp() } + 10.dp,
                                start = 12.dp, end = 12.dp,
                            )
                        } else {
                            Modifier.statusBarsPadding().padding(top = 132.dp, start = 12.dp, end = 12.dp)
                        },
                    ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (fasterOffer) {
                    FasterRouteCard(
                        savingSeconds = state.fasterSavingSeconds,
                        onSwitch = vm::acceptFasterRoute,
                        onDismiss = vm::dismissFasterRoute,
                        // The same ten seconds however you drive the UI: focus on the card stops
                        // the clock, so a key-driven phone has all the time it needs.
                        autoMs = 10_000L,
                        offerKey = state.fasterRoute ?: state.fasterSavingSeconds,
                    )
                }
                state.status?.let { msg ->
                    InfoCard(
                        title = stringResource(R.string.mapscreen_heads_up),
                        body = msg,
                        actionLabel = stringResource(R.string.mapscreen_dismiss),
                        onAction = vm::clearStatus,
                        // A voice problem carries its fix. Normally a pill straight to Map's voice
                        // library; for a language with no Map voice (Japanese) it opens the phone's
                        // own voice settings instead, where the user can add a system voice.
                        autoMs = state.statusAutoMs,
                        pillLabel = when {
                            state.statusOpensTtsSettings -> stringResource(R.string.mapscreen_system_voices)
                            state.statusVoiceAction -> stringResource(R.string.mapscreen_get_voice)
                            else -> null
                        },
                        onPill = when {
                            state.statusOpensTtsSettings -> {
                                {
                                    vm.clearStatus()
                                    runCatching {
                                        context.startActivity(
                                            Intent("com.android.settings.TTS_SETTINGS")
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }.onFailure {
                                        runCatching {
                                            context.startActivity(
                                                Intent(android.provider.Settings.ACTION_SETTINGS)
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                            )
                                        }
                                    }
                                }
                            }
                            state.statusVoiceAction -> {
                                { vm.clearStatus(); onOpenVoiceSettings() }
                            }
                            else -> null
                        },
                    )
                }
                if (downloadsOk) {
                    // A region (state/country) download: the routing graph first, then its place
                    // pack — same progress card treatment as the voice download, so a Settings-
                    // started state download stays visible after backing out to the map.
                    if (downloadingRegion) {
                        RegionDownloadCard(
                            name = state.regionDownloadName ?: "",
                            places = state.poiPackDownloadingId != null,
                            stage = state.updateStage,
                            fileStep = state.regionFileStep,
                            pct = when {
                                state.poiPackDownloadingId != null -> state.poiPackDownloadPct
                                state.regionFileStep != null -> state.regionFilePct
                                else -> state.routingDownloadPct
                            },
                            onCancel = { vm.cancelRegionDownload() },
                        )
                    }
                }
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = navLoading && !showPreciseNeeded,
            enter = androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.fadeOut(),
        ) {
            com.lampp.nmaxconnect.ui.components.RideLoading(stringResource(R.string.nav_loading_routes))
        }
    }
}

private const val NAV_LOADING_CAP_MS = 30_000L
private const val NAV_LOADING_GRACE_MS = 1_500L
private const val NAV_LOADING_FRAME_MS = 1_200L

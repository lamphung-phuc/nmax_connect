package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ElevatedFilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.model.Place
import com.lampp.nmaxconnect.feature.map.ui.MapMenu
import com.lampp.nmaxconnect.feature.map.ui.dpadHighlight
import com.lampp.nmaxconnect.feature.map.ui.icons.Sym
import com.lampp.nmaxconnect.feature.map.ui.icons.SymOutlined
import com.lampp.nmaxconnect.feature.map.ui.item
import com.lampp.nmaxconnect.feature.map.ui.place.sheetDragGestures
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
private fun SearchResults(
    results: List<Place>,
    searching: Boolean,
    collapsed: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onPick: (Place) -> Unit,
    onMinimize: () -> Unit,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    listName: String? = null, // set when the results ARE an open list — shown as the sheet title
    query: String = "", // the search text — leads the minimized bar so it says WHAT the results are
    minimizeTick: Int = 0, // bumped when the user grabs the map — glide down, THEN flip collapsed
    onShownChange: (Set<String>?) -> Unit = {}, // filtered-surviving ids (null = no filter active)
    moreAvailable: Boolean = false, // a "More results" row at the end of the list (next pages of the same search)
    loadingMore: Boolean = false,
    moreBranches: Boolean = false, // the row reads "Show other locations" (a name search that landed on one place)
    mapLayers: MapLayers? = null, // an open custom map's layers, to show and hide (issue #669)
    bulk: ListBulk? = null, // an open list: its places can be selected, then removed or moved
    onMore: () -> Unit = {},
    onActionDirections: (Place) -> Unit = {},
    onActionCall: (Place) -> Unit = {},
    onActionShare: (Place) -> Unit = {},
    onActionMenu: (Place) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // A BOTTOM sheet, Google-style, sharing the place sheet's detent grammar:
    // MINIMIZED (a short "N results" bar, = the VM's resultsCollapsed so back agrees)
    // ↔ PEEK (~0.42) ↔ EXPANDED (~0.82, hoisted to MapScreen so BACK steps it first).
    // Drag the handle (or the list at its top) DOWN to shrink a detent, UP to grow
    // one; tap the handle to step up. The X exits the search entirely (results + query),
    // same as backing all the way out.
    var openOnly by remember { mutableStateOf(false) }
    // The places picked in an open list (long press a card, or the header's select button); null
    // while not selecting. Forgotten when another list or a search takes the sheet.
    var picked by remember(listName, bulk != null) { mutableStateOf<Set<String>?>(null) }
    // 0 = off; else the max price level to show (1=$ … 4=$$$$). Tapping the chip cycles.
    var priceMax by remember { mutableStateOf(0) }
    val screenH = LocalConfiguration.current.screenHeightDp
    // The list height is a hand-driven Animatable, the place sheet's physics: drags move it 1:1
    // with the finger, releases ride the throw's own decay to the nearest size (0 = the minimized
    // bar, peek, expanded), and the detent just stops the coast. Minimizing animates the list to
    // ZERO first and only then flips the collapsed state, so the bar swap happens invisibly.
    val peekL = screenH * 0.42f
    // Landscape (side-panel layout): expanded caps below the search bar - the full-width bar
    // deliberately stays in landscape, so the panel must stop under it, not slide beneath it.
    val resultsLandscape = LocalConfiguration.current.screenWidthDp > screenH
    val expL = if (resultsLandscape) minOf(screenH * 0.82f, maxOf(screenH - 104f, screenH * 0.55f)) else screenH * 0.82f
    val listH = remember { Animatable(if (collapsed) 0f else if (expanded) expL else peekL) }
    val resultsSettleSpec = remember { spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 350f) }
    // Dropping to the bar GLIDES on a soft spring — at the settle stiffness the pan-triggered
    // drop read as an abrupt blink (user 2026-07-10). Growing keeps the quicker settle so taps
    // feel responsive.
    val resultsGlideSpec = remember { spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 140f) }
    val resultsDecay = remember { exponentialDecay<Float>(frictionMultiplier = 1.6f) }
    // expL/peekL in the keys via screenH: rotation kept the other orientation's height (same
    // stale-geometry trap the place sheet had - user 2026-07-23), so re-snap on a geometry change.
    LaunchedEffect(collapsed, expanded, screenH) {
        val target = if (collapsed) 0f else if (expanded) expL else peekL
        if (listH.targetValue != target) listH.animateTo(target, if (target == 0f) resultsGlideSpec else resultsSettleSpec)
    }
    // Map grabbed: glide the OPEN list down to zero and only then flip collapsed — the same
    // order the drag path uses. Flipping first unmounts the list mid-drop (the visible "pop").
    // seenTick consumes the mount-time value so a REMOUNT (returning from a place sheet) can't
    // replay a stale pan as a fresh minimize (same guard as the place sheet).
    var seenTick by remember { mutableStateOf(minimizeTick) }
    LaunchedEffect(minimizeTick) {
        if (minimizeTick == seenTick || collapsed) return@LaunchedEffect
        seenTick = minimizeTick
        listH.animateTo(0f, resultsGlideSpec)
        onMinimize()
    }
    val listState = rememberLazyListState()
    val minimize = rememberUpdatedState(onMinimize)
    val expand = rememberUpdatedState(onExpand)
    val isCollapsed = rememberUpdatedState(collapsed)
    val setExpanded = rememberUpdatedState(onExpandedChange)
    val density = LocalDensity.current
    val sheetScope = rememberCoroutineScope()
    fun dragListBy(dyPx: Float) {
        val dyDp = with(density) { dyPx.toDp().value }
        sheetScope.launch { listH.snapTo((listH.value - dyDp).coerceIn(0f, expL)) }
    }
    fun settleList(velocityPxPerSec: Float) {
        val vDp = with(density) { velocityPxPerSec.toDp().value }
        val naturalEnd = resultsDecay.calculateTargetValue(listH.value, -vDp)
        // Flick = commit at least one detent in the flick's direction (the place sheet's
        // grammar; the pure projection made short flicks feel dead - user 2026-07-11).
        val detents = listOf(0f, peekL, expL)
        val target = when {
            vDp < -com.lampp.nmaxconnect.feature.map.ui.place.FLING_COMMIT_DPS -> {
                val up = detents.filter { it > listH.value + 1f }
                maxOf(up.minOrNull() ?: expL, up.minByOrNull { kotlin.math.abs(it - naturalEnd) } ?: expL)
            }
            vDp > com.lampp.nmaxconnect.feature.map.ui.place.FLING_COMMIT_DPS -> {
                val down = detents.filter { it < listH.value - 1f }
                minOf(down.maxOrNull() ?: 0f, down.minByOrNull { kotlin.math.abs(it - naturalEnd) } ?: 0f)
            }
            else -> detents.minByOrNull { kotlin.math.abs(it - naturalEnd) } ?: peekL
        }
        sheetScope.launch {
            // States first for peek/expanded so everything keyed on them stays honest; the
            // MINIMIZED flip waits until the list has ridden down to zero (see above).
            if (target != 0f) {
                if (isCollapsed.value) expand.value()
                setExpanded.value(target == expL)
            }
            val towardTarget = (naturalEnd - listH.value) * (target - listH.value) > 0f
            if (towardTarget && kotlin.math.abs(naturalEnd - listH.value) >= kotlin.math.abs(target - listH.value)) {
                try {
                    listH.updateBounds(lowerBound = minOf(listH.value, target), upperBound = maxOf(listH.value, target))
                    listH.animateDecay(-vDp, resultsDecay)
                } finally {
                    listH.updateBounds(lowerBound = null, upperBound = null)
                }
                if (kotlin.math.abs(listH.value - target) > 0.5f) listH.animateTo(target, resultsSettleSpec)
            } else {
                listH.animateTo(target, resultsSettleSpec, initialVelocity = -vDp)
            }
            if (target == 0f && !isCollapsed.value) minimize.value()
        }
    }
    val dismissConn = remember {
        object : NestedScrollConnection {
            private var draggingSheet = false
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
                if (available.y > 0f && atTop && listH.value > 0f) {
                    draggingSheet = true
                    dragListBy(available.y)
                    return available
                }
                if (available.y < 0f && listH.value < expL) {
                    draggingSheet = true
                    dragListBy(available.y)
                    return available
                }
                return Offset.Zero
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (draggingSheet) {
                    draggingSheet = false
                    settleList(available.y)
                    return available
                }
                return Velocity.Zero
            }
        }
    }
    // Sort: 0 = relevance (Google's order), 1 = rating, 2 = distance. Picked from a menu — a
    // cycling chip hid what the options even were (user 2026-07-10, same for price + rating).
    var sortMode by remember { mutableStateOf(0) }
    var sortMenu by remember { mutableStateOf(false) }
    var priceMenu by remember { mutableStateOf(false) }
    var ratingMenu by remember { mutableStateOf(false) }
    // Rating floor: 0 = off, else 3.5 / 4.0 / 4.5 (Google's tiers).
    var minRating by remember { mutableStateOf(0.0) }
    // Wheelchair accessible only — the one attribute the keyless search response carries
    // per result (see Place.wheelchairAccessible); the rest of Google's attribute filters
    // would need a details fetch per place.
    var accessibleOnly by remember { mutableStateOf(false) }
    // Google-style filters: currently open, 4.0★+, and price (≤ the chosen level).
    // "Open now" falls back to the WEEKLY HOURS when Google sent no live status (openNow == null) —
    // the multi-result response often omits the status string, and dropping those places made the
    // filter read as broken ("open places disappear"); the place sheet already computes the same
    // fallback. A place with no status AND no parseable hours still drops (can't confirm open).
    val nowForHours = remember(openOnly) { java.time.LocalDateTime.now() }
    // Names that occur more than once (a chain's branches): those cards keep their address.
    val repeatedNames = remember(results) { results.groupingBy { it.name.trim().lowercase() }.eachCount().filterValues { it > 1 }.keys }
    val shown = results
        .let { list ->
            if (!openOnly) list else list.filter { p ->
                p.openNow ?: (com.lampp.nmaxconnect.feature.map.core.util.OpeningHours.statusAt(p.hours, nowForHours)?.open == true)
            }
        }
        .let { list -> if (minRating > 0.0) list.filter { (it.rating ?: 0.0) >= minRating } else list }
        .let { list -> if (priceMax > 0) list.filter { (it.priceLevel ?: Int.MAX_VALUE) <= priceMax } else list }
        .let { list -> if (accessibleOnly) list.filter { it.wheelchairAccessible } else list }
        .let { list ->
            when (sortMode) {
                1 -> list.sortedByDescending { it.rating ?: -1.0 }
                2 -> list.sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
                else -> list
            }
        }
    // Tell the map which pins survived (sort doesn't change membership, so it isn't a key).
    LaunchedEffect(openOnly, minRating, priceMax, accessibleOnly, results) {
        onShownChange(
            if (!openOnly && minRating == 0.0 && priceMax == 0 && !accessibleOnly) null
            else shown.mapTo(HashSet()) { it.id },
        )
    }
    Box(modifier) {
        Card(
            // statusBarsPadding caps the sheet's growth below the status bar, so the handle pill
            // never slides under the clock / camera cutout when expanded (user 2026-07-09).
            Modifier.statusBarsPadding().padding(top = 8.dp).fillMaxWidth(),
            shape = com.lampp.nmaxconnect.feature.map.ui.theme.mapSheetShape,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, contentColor = MaterialTheme.colorScheme.onSurface),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        ) {
            Column(Modifier.navigationBarsPadding()) {
                // Handle, the place sheet's exact grammar for a bottom sheet: TAP steps one
                // detent UP (minimized→peek, peek↔expanded). Drag UP grows a detent, drag
                // DOWN shrinks one (expanded→peek→minimized). No hide button; the minimized
                // bar IS the collapsed state.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .pointerInput(collapsed, expanded) {
                            detectTapGestures(onTap = {
                                if (collapsed) onExpand() else onExpandedChange(!expanded)
                            })
                        }
                        .pointerInput(Unit) {
                            // Same physics as the place sheet (the shared sheetDragGestures grammar).
                            sheetDragGestures(
                                dragBy = { dy ->
                                    if (isCollapsed.value && dy < 0f) expand.value() // list mounts at 0 and grows with the finger
                                    dragListBy(dy)
                                },
                                settle = { settleList(it) },
                            )
                        },
                ) {
                    // The handle pill is a real focus stop under D-pad: OK steps the sheet up a
                    // detent (the tap grammar), BACK steps it down as always - the tap/drag gestures
                    // on the Column above have no key path of their own (docs/dpad.md).
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp, bottom = 2.dp)
                            .dpadHighlight(MaterialTheme.shapes.small)
                            .onKeyEvent { ev ->
                                if ((ev.key == Key.DirectionCenter || ev.key == Key.Enter) && ev.type == KeyEventType.KeyUp) {
                                    if (collapsed) onExpand() else onExpandedChange(!expanded)
                                    true
                                } else {
                                    false
                                }
                            }
                            .focusable(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(width = 36.dp, height = 4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
                        )
                    }
                    val pickedNow = picked
                    if (bulk != null && pickedNow != null) BulkBar(
                        selection = pickedNow,
                        all = shown.map { it.id }.toSet(),
                        bulk = bulk,
                        ink = MaterialTheme.colorScheme.onSurface,
                        onChange = { picked = it },
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 8.dp),
                    ) else Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // The bar says WHAT you're looking at, not just how many: the list name or
                        // the search text leads in full ink with the count on its own line UNDER it —
                        // the inline "title · count" floated awkwardly against the right-side buttons
                        // (user 2026-07-10); stacked left-aligned lines read like a proper header.
                        val barTitle = listName ?: query.trim().ifBlank { null }
                        Column(Modifier.weight(1f)) {
                            if (barTitle != null) {
                                Text(
                                    barTitle,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (searching) {
                                CircularProgressIndicator(modifier = Modifier.padding(top = 4.dp).size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Text(
                                    androidx.compose.ui.res.pluralStringResource(R.plurals.mapscreen_results_count, shown.size, shown.size),
                                    style = if (barTitle != null) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                        // Circled like the place-sheet header (one control language). The chevron
                        // STAYS: it's the discoverable expand affordance AND the D-pad path (the
                        // handle's tap detector isn't focusable) — removing it would orphan keypad
                        // users (user 2026-07-11).
                        if (bulk != null && shown.isNotEmpty()) {
                            // The key path to selecting (a long press on a card is the touch one).
                            com.lampp.nmaxconnect.feature.map.ui.place.HeaderCircleButton(
                                SymOutlined.CheckCircle,
                                stringResource(R.string.bulk_select),
                                tint = MaterialTheme.colorScheme.onSurface,
                                bg = MaterialTheme.colorScheme.onSurfaceVariant,
                            ) { picked = emptySet() }
                            Spacer(Modifier.width(8.dp))
                        }
                        com.lampp.nmaxconnect.feature.map.ui.place.HeaderCircleButton(
                            if (!collapsed && expanded) Sym.KeyboardArrowDown else Sym.KeyboardArrowUp,
                            if (!collapsed && expanded) stringResource(R.string.mapscreen_shrink_list) else stringResource(R.string.mapscreen_expand_list),
                            tint = MaterialTheme.colorScheme.onSurface,
                            bg = MaterialTheme.colorScheme.onSurfaceVariant,
                        ) { if (collapsed) onExpand() else onExpandedChange(!expanded) }
                        Spacer(Modifier.width(8.dp))
                        com.lampp.nmaxconnect.feature.map.ui.place.HeaderCircleButton(
                            Sym.Close,
                            stringResource(R.string.mapscreen_close_results),
                            tint = MaterialTheme.colorScheme.onSurface,
                            bg = MaterialTheme.colorScheme.onSurfaceVariant,
                        ) { onClose() }
                        Spacer(Modifier.width(8.dp))
                    }
                    // The chips (and the divider under them) FOLD with the sheet height over
                    // its last 140dp of travel (SheetFold, the place sheet's minimize primitive):
                    // by the time only the bar remains they are zero-height, so the collapsed
                    // flip removes nothing visible - they used to pop out at the flip while the
                    // sheet itself had already stopped moving (user 2026-07-11).
                    val chipsFraction: () -> Float = { (listH.value / 140f).coerceIn(0f, 1f) }
                    com.lampp.nmaxconnect.feature.map.ui.SheetFold(composed = !collapsed, fraction = chipsFraction) {
                        // Filter chips on their own horizontally-scrollable row, so a third (or
                        // future) chip never crowds the header or clips on a narrow screen. Filled pills
                        // (a subtle tint when off, solid teal when on) so they read modern on the sheet —
                        // the default outlined M3 chip looked "old" against the filled category chips
                        // (user 2026-07-08). No border; a check icon marks an active toggle.
                        // OPAQUE container colors: these are ELEVATED chips, and a translucent container
                        // let the elevation SHADOW show through the pill — invisible on the dark sheet but
                        // a muddy near-black blob on the light one (user report 2026-07-08). The solids are
                        // the translucent values composited over each sheet color.
                        val chipColors = FilterChipDefaults.elevatedFilterChipColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            labelColor = MaterialTheme.colorScheme.onSurface,
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary,
                        )
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(start = 16.dp, end = 8.dp, bottom = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (mapLayers != null) Box {
                                var layerMenu by remember { mutableStateOf(false) }
                                ElevatedFilterChip(
                                    selected = mapLayers.hidden.isNotEmpty(),
                                    onClick = { layerMenu = true },
                                    label = { Text(stringResource(R.string.mapscreen_layers_chip)) },
                                    shape = androidx.compose.foundation.shape.CircleShape,
                                    colors = chipColors,
                                    border = null,
                                    trailingIcon = { Icon(Sym.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                )
                                MapMenu(expanded = layerMenu, onDismissRequest = { layerMenu = false }) {
                                    mapLayers.names.forEach { name ->
                                        item((if (name in mapLayers.hidden) "\u2610  " else "\u2611  ") + name) { mapLayers.onToggle(name); layerMenu = false }
                                    }
                                }
                            }
                            // A custom map's markers are not business listings: no hours, rating or price to filter by.
                            if (!results.any { it.pinColor != null || it.pinIconUrl != null || it.mapLayer != null }) {
                                ElevatedFilterChip(
                                    selected = openOnly,
                                    onClick = { openOnly = !openOnly; com.lampp.nmaxconnect.feature.map.ui.SearchActions.openNow?.invoke(openOnly) },
                                    label = { Text(stringResource(R.string.mapscreen_filter_open_now)) },
                                    shape = androidx.compose.foundation.shape.CircleShape,
                                    colors = chipColors,
                                    border = null,
                                    leadingIcon = if (openOnly) {
                                        { Icon(Sym.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                    } else null,
                                )
                                // Sort: a menu (Relevance / Rating / Distance). LEFT of the filters like
                                // Google's results header (user 2026-07-13).
                                Box {
                                    ElevatedFilterChip(
                                        selected = sortMode > 0,
                                        onClick = { sortMenu = true },
                                        label = {
                                            Text(
                                                when (sortMode) {
                                                    1 -> stringResource(R.string.mapscreen_sort_rating)
                                                    2 -> stringResource(R.string.mapscreen_sort_distance)
                                                    else -> stringResource(R.string.mapscreen_sort)
                                                },
                                            )
                                        },
                                        shape = androidx.compose.foundation.shape.CircleShape,
                                        colors = chipColors,
                                        border = null,
                                        trailingIcon = { Icon(Sym.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    )
                                    MapMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                                        item(stringResource(R.string.mapscreen_sort_relevance)) { sortMode = 0; sortMenu = false }
                                        item(stringResource(R.string.mapscreen_sort_rating_item)) { sortMode = 1; sortMenu = false }
                                        item(stringResource(R.string.mapscreen_sort_distance_item)) { sortMode = 2; sortMenu = false }
                                    }
                                }
                                // Rating floor: a MENU of Google's tiers (3.5+/4.0+/4.5+) — the old fixed
                                // 4.0★ toggle couldn't say what it did or offer another bar.
                                Box {
                                    ElevatedFilterChip(
                                        selected = minRating > 0.0,
                                        onClick = { ratingMenu = true },
                                        label = { Text(if (minRating > 0.0) String.format(Locale.US, "%.1f+ ★", minRating) else stringResource(R.string.mapscreen_filter_rating)) },
                                        shape = androidx.compose.foundation.shape.CircleShape,
                                        colors = chipColors,
                                        border = null,
                                        trailingIcon = { Icon(Sym.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    )
                                    MapMenu(expanded = ratingMenu, onDismissRequest = { ratingMenu = false }) {
                                        item(stringResource(R.string.mapscreen_filter_any_rating)) { minRating = 0.0; ratingMenu = false }
                                        item("3.5+ ★") { minRating = 3.5; ratingMenu = false }
                                        item("4.0+ ★") { minRating = 4.0; ratingMenu = false }
                                        item("4.5+ ★") { minRating = 4.5; ratingMenu = false }
                                    }
                                }
                                // Price ceiling: a menu of the four levels instead of blind cycling.
                                Box {
                                    ElevatedFilterChip(
                                        selected = priceMax > 0,
                                        onClick = { priceMenu = true },
                                        label = { Text(if (priceMax == 0) stringResource(R.string.mapscreen_filter_price) else "≤ " + "$".repeat(priceMax)) },
                                        shape = androidx.compose.foundation.shape.CircleShape,
                                        colors = chipColors,
                                        border = null,
                                        trailingIcon = { Icon(Sym.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    )
                                    MapMenu(expanded = priceMenu, onDismissRequest = { priceMenu = false }) {
                                        item(stringResource(R.string.mapscreen_filter_any_price)) { priceMax = 0; priceMenu = false }
                                        (1..4).forEach { lvl ->
                                            item("$".repeat(lvl)) { priceMax = lvl; priceMenu = false }
                                        }
                                    }
                                }
                                // Wheelchair accessible — the one attribute filter the keyless response supports.
                                ElevatedFilterChip(
                                    selected = accessibleOnly,
                                    onClick = { accessibleOnly = !accessibleOnly },
                                    label = { Text(stringResource(R.string.mapscreen_filter_accessible)) },
                                    shape = androidx.compose.foundation.shape.CircleShape,
                                    colors = chipColors,
                                    border = null,
                                    leadingIcon = if (accessibleOnly) {
                                        { Icon(Sym.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                    } else null,
                                )
                            } // not a custom map
                        }
                        Divider()
                    } // SheetFold - chips
                }
                if (!collapsed) {
                    LazyColumn(
                        Modifier
                            .nestedScroll(dismissConn)
                            .layout { measurable, constraints ->
                                // Layout-phase read: animation frames re-layout the list, never recompose it.
                                val maxHPx = listH.value.dp.roundToPx().coerceAtLeast(0)
                                val pl = measurable.measure(constraints.copy(maxHeight = minOf(constraints.maxHeight, maxHPx)))
                                layout(pl.width, pl.height) { pl.place(0, 0) }
                            },
                        state = listState,
                    ) {
                        items(shown) { place ->
                            if (place === shown.firstOrNull()) Spacer(Modifier.fillMaxWidth().height(8.dp).background(MaterialTheme.colorScheme.surfaceContainer))
                            ResultPlaceCard(
                                place = place,
                                showAddress = place.rating == null || place.name.trim().lowercase() in repeatedNames,
                                selected = picked?.contains(place.id),
                                onLongPress = if (bulk == null) null else { { picked = (picked ?: emptySet()) + place.id } },
                                onPick = {
                                    val now = picked
                                    if (now == null) onPick(place) else picked = if (place.id in now) now - place.id else now + place.id
                                },
                                onActionDirections = { onActionDirections(place) },
                                onActionCall = { onActionCall(place) },
                                onActionShare = { onActionShare(place) },
                                onActionMenu = { onActionMenu(place) },
                            )
                            // A band in the color behind the sheet between cards, as on Google's list.
                            Spacer(
                                Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .background(MaterialTheme.colorScheme.surfaceContainer),
                            )
                        }
                        // Next pages of the same search, on demand (the first fetch is three pages).
                        if (moreAvailable) item {
                            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                if (loadingMore) CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                                else TextButton(
                                    onClick = onMore,
                                    modifier = Modifier.dpadHighlight(CircleShape),
                                ) { Text(stringResource(if (moreBranches) R.string.mapscreen_other_locations else R.string.mapscreen_more_results)) }
                            }
                        }
                    }
                } // if (!collapsed) — list
            }
        }
    } // Box overlay for the list FAB
} // SearchResults end

/** Results bottom sheet call, split out of MapScreen: the call-site lambdas overflowed
 *  the 64KB per-method bytecode limit on the giant MapScreen composable. */
@Composable
internal fun ResultsSheet(
    state: MapUiState,
    vm: MapViewModel,
    focusManager: androidx.compose.ui.focus.FocusManager,
    context: android.content.Context,
    resultsExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onShownChange: (Set<String>?) -> Unit,
    minimizeTick: Int,
    onMenuAsk: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    SearchResults(
        results = state.results,
        searching = state.searching,
        onShownChange = onShownChange,
        collapsed = state.resultsCollapsed,
        expanded = resultsExpanded,
        onExpandedChange = onExpandedChange,
        onPick = {
            focusManager.clearFocus()
            onMenuAsk(null)
            vm.selectPlace(it)
        },
        onMinimize = vm::collapseResults,
        onExpand = vm::expandResults,
        onClose = vm::clearSearch,
        listName = state.openListId?.let { id -> state.lists.firstOrNull { it.id == id }?.name },
        query = state.query,
        minimizeTick = minimizeTick,
        moreAvailable = state.resultsMoreQuery != null && state.resultsMoreQuery == state.query && state.openListId == null && state.pendingImport == null,
        loadingMore = state.resultsLoadingMore,
        moreBranches = state.resultsBranches,
        mapLayers = mapLayersOf(state, vm),
        bulk = listBulkOf(state, vm),
        onMore = vm::loadMoreResults,
        onActionDirections = { p ->
            focusManager.clearFocus()
            vm.directionsTo(p)
        },
        onActionCall = { p ->
            p.phone?.let { ph ->
                val dialable = "tel:" + ph.filter { it.isDigit() || it == '+' }
                runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse(dialable))) }
            }
        },
        onActionShare = { p ->
            val url = com.lampp.nmaxconnect.feature.map.ui.place.sharePlaceUrl(p)
            runCatching {
                context.startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, url)
                        },
                        context.getString(R.string.place_share_place),
                    ),
                )
            }
        },
        onActionMenu = { p ->
            focusManager.clearFocus()
            onMenuAsk(p.id)
            vm.selectPlace(p)
        },
        modifier = modifier,
    )
}

/** "Save list · 12 places", with the count's own plural. A function of its own keeps the call
 *  in MapScreen as small as the one it replaced. */
@Composable
internal fun saveListLabel(count: Int): String =
    androidx.compose.ui.res.pluralStringResource(R.plurals.map_save_list, count, count)

/** The bulk actions for the list the results sheet is showing, or null when it is not showing
 *  one of your lists (a search, an import not yet saved). */
@Composable
private fun listBulkOf(state: MapUiState, vm: MapViewModel): ListBulk? {
    val listId = state.openListId ?: return null
    if (state.pendingImport != null) return null
    return remember(listId, state.lists) {
        val list = state.lists.firstOrNull { it.id == listId }
        ListBulk(
            targets = state.lists.filter { it.id != listId }.map { it.id to it.name },
            onRemove = { ids -> vm.removePlacesFromList(listId, ids) },
            onMove = { ids, to -> vm.movePlacesToList(listId, ids, to) },
            onCreateList = { name -> vm.createList(name) },
            nameOf = { id -> list?.places?.firstOrNull { it.id == id }?.name },
            onRename = { id, name -> vm.renameListEntry(listId, id, name) },
        )
    }
}

/** Non-null when the open list is a saved custom map with two or more layers. */
private fun mapLayersOf(state: MapUiState, vm: MapViewModel): MapLayers? {
    // A custom map still being looked at (not saved yet): the same chip over the import itself.
    state.pendingImport?.let { imp ->
        val names = (imp.places.mapNotNull { it.mapLayer } + imp.shapes.mapNotNull { it.layer }).distinct()
        return if (names.size < 2) null else MapLayers(names, state.pendingHiddenLayers) { vm.togglePendingLayer(it) }
    }
    val list = state.openListId?.let { id -> state.lists.firstOrNull { it.id == id } } ?: return null
    val names = list.layers
    if (names.size < 2) return null
    return MapLayers(names, list.hiddenLayers.toSet()) { vm.toggleListLayer(list.id, it) }
}

package com.lampp.nmaxconnect.feature.map.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Divider
import androidx.compose.material3.ElevatedAssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.data.RecentPlace
import com.lampp.nmaxconnect.feature.map.core.data.RecentQuery
import com.lampp.nmaxconnect.feature.map.core.model.Place
import com.lampp.nmaxconnect.feature.map.core.model.SavedPlace
import com.lampp.nmaxconnect.feature.map.core.model.ShortcutKind
import com.lampp.nmaxconnect.feature.map.ui.MapMenu
import com.lampp.nmaxconnect.feature.map.ui.dpadFieldEscape
import com.lampp.nmaxconnect.feature.map.ui.dpadHighlight
import com.lampp.nmaxconnect.feature.map.ui.icons.Sym
import com.lampp.nmaxconnect.feature.map.ui.icons.SymOutlined
import com.lampp.nmaxconnect.feature.map.ui.item
import com.lampp.nmaxconnect.feature.map.ui.theme.isAppInDarkTheme

/** The search entry page (recents, saved, Home/Work, suggestions, pickers). Split out of
 *  MapScreen on 2026-09-13 - see [BuildingDebugBadge]. */
@Composable
internal fun SearchEntryHost(state: MapUiState, vm: MapViewModel, focusManager: androidx.compose.ui.focus.FocusManager) {
    SearchEntryContent(
        savedRoutes = state.savedRoutes.filter { it.pinned },
        onPickSavedRoute = { focusManager.clearFocus(); vm.openSavedRoute(it) },
        suggestions = state.suggestions,
        localSuggestions = state.localSuggestions,
        onPickLocal = {
            focusManager.clearFocus()
            vm.pickLocalSuggestion(it)
        },
        querySuggestions = state.querySuggestions,
        onPickQuery = {
            focusManager.clearFocus()
            vm.searchRecent(it)
        },
        onFillQuery = vm::fillQuery,
        onRemoveLocal = vm::removeLocalSuggestion,
        lists = state.lists,
        onAddToList = { place, listId -> vm.addPlaceToList(listId, place) },
        onRemoveFromList = { place, listId -> vm.removePlaceFromList(listId, place) },
        onCreateListWith = { place, name -> vm.addPlaceToList(vm.createList(name), place) },
        saved = state.saved.filter { it.pinned },
        savedTip = !vm.savedPinTipDone.value && state.saved.isNotEmpty() && state.saved.none { it.pinned },
        onDismissSavedTip = vm::dismissSavedPinTip,
        recents = state.recents,
        recentPlaces = state.recentPlaces,
        home = state.home,
        work = state.work,
        assigning = state.assigningShortcut,
        pickingOrigin = state.pickingOrigin,
        pickingDest = state.pickingDest,
        pickingStop = state.pickingStop,
        onUseMyLocation = vm::useMyLocationAsOrigin,
        onChooseOnMap = {
            focusManager.clearFocus()
            if (state.pickingOrigin) vm.chooseOriginOnMap()
            else if (state.pickingDest) vm.chooseDestOnMap()
            else vm.chooseStopOnMap()
        },
        onPickSuggestion = {
            focusManager.clearFocus()
            vm.selectPlace(it)
        },
        onPickSaved = {
            focusManager.clearFocus()
            vm.selectSaved(it)
        },
        onPickRecent = {
            focusManager.clearFocus()
            vm.searchRecent(it)
        },
        onPickRecentPlace = {
            focusManager.clearFocus()
            vm.selectSaved(it)
        },
        onRemoveRecent = vm::removeRecentQuery,
        onRemoveRecentPlace = vm::removeRecentPlace,
        onClearRecents = vm::clearRecents,
        onPickShortcut = {
            focusManager.clearFocus()
            vm.openShortcut(it)
        },
        onAssignShortcut = vm::beginAssignShortcut,
        onClearShortcut = vm::clearShortcut,
        onCancelAssign = vm::cancelAssign,
        onPinSavedAs = vm::pinSavedAs,
        onUnpinSaved = { vm.setSavedPlacePinned(it.id, false) },
        onUnpinSavedRoute = { vm.setSavedRoutePinned(it.id, false) },
        onRemoveSaved = vm::removeSaved,
        onRenameSaved = vm::renameSaved,
    )
}

@Composable
internal fun CategoryChips(
    home: SavedPlace?,
    work: SavedPlace?,
    onPickShortcut: (ShortcutKind) -> Unit,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Driving mode keeps the search bar alone at the top (issue #727). The row's place stays
    // taken, so the landscape bar keeps its half width and the compass its corner.
    if (com.lampp.nmaxconnect.feature.map.ui.DrivingMode.on.value) { Spacer(modifier); return }
    // (localized label, STABLE English search query, icon) — the query is the logic key sent to Google
    // search (works in any locale), the label is what the user sees, so the chips localize without
    // changing what's searched. The list is in the user's order, less the chips switched off
    // (Settings > Search > Quick search buttons, issue #779).
    val categories = com.lampp.nmaxconnect.feature.map.ui.QuickCategories.all().map { Triple(it.label, it.query, it.icon) }
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (home != null) MapChip(stringResource(R.string.shortcut_home), Sym.Home) { onPickShortcut(ShortcutKind.HOME) }
        if (work != null) MapChip(stringResource(R.string.shortcut_work), Sym.Work) { onPickShortcut(ShortcutKind.WORK) }
        // Your lists used to lead this row as a round button. It moved into the search bar beside
        // the settings gear (issue #290): on the far left it competed with the quick-category
        // chips, which are a different kind of control, and the reach was awkward.
        categories.forEach { (labelRes, query, icon) ->
            MapChip(stringResource(labelRes), icon) { onPick(query) }
        }
        // Every chip, hidden ones included, behind one More (issue #779).
        MoreCategoriesChip(onPick)
    }
}

@Composable
private fun MapChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    ElevatedAssistChip(
        onClick = onClick,
        modifier = Modifier.dpadHighlight(MaterialTheme.shapes.small),
        label = { Text(label) },
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
        // Full pill, Google-style — the M3 default 8dp corners read dated on a map chip row.
        shape = androidx.compose.foundation.shape.CircleShape,
        // MONOCHROME glyphs (user 2026-07-06), SOFT ink (user 2026-07-11): the M3
        // default tints the icon primary teal; full onSurface made the solid glyph
        // read DARKER than the label. onSurfaceVariant matches the glyph weight to
        // the text, like Google's rows.
        colors = androidx.compose.material3.AssistChipDefaults.elevatedAssistChipColors(
            leadingIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    )
}

/** "Choose on map" mode: a full-screen overlay over the live map with a center crosshair, a hint
 *  banner and a Confirm button. Empty areas carry no gesture modifiers, so map pan/zoom pass straight
 *  through to the MapLibre view below; only the banner and button consume touches. */
@Composable
internal fun ChooseOnMapOverlay(
    target: MapPick,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        Surface(
            // Theme-following surface: the old inverseSurface is INVERTED by definition, which
            // put a light banner on the dark app (user 2026-07-14).
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = MaterialTheme.shapes.medium,
            tonalElevation = 3.dp,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(12.dp)
                .fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            ) {
                Text(
                    stringResource(
                        when (target) {
                            MapPick.ORIGIN -> R.string.mapscreen_choose_origin_hint
                            MapPick.DEST -> R.string.mapscreen_choose_dest_hint
                            else -> R.string.mapscreen_choose_stop_hint
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onCancel) {
                    Icon(Sym.Close, contentDescription = stringResource(R.string.mapscreen_cancel))
                }
            }
        }
        // Pin whose tip points at the exact map center (offset up by ~half its height).
        Icon(
            Sym.Place,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .align(Alignment.Center)
                .size(44.dp)
                .offset(y = (-22).dp),
        )
        Button(
            onClick = onConfirm,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
        ) {
            Icon(Sym.Check, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
            Text(
                stringResource(
                    when (target) {
                        MapPick.ORIGIN -> R.string.mapscreen_choose_set_start
                        MapPick.DEST -> R.string.mapscreen_choose_set_dest
                        else -> R.string.mapscreen_choose_set_stop
                    },
                ),
            )
        }
    }
}

/** Full-screen search page body: saved places + recent searches, shown over an
 *  opaque background while the search box is focused (Google-style). */
@Composable
private fun SearchEntryContent(
    suggestions: List<Place>,
    localSuggestions: List<com.lampp.nmaxconnect.feature.map.ui.map.LocalSuggestion>,
    onPickLocal: (com.lampp.nmaxconnect.feature.map.ui.map.LocalSuggestion) -> Unit,
    querySuggestions: List<String> = emptyList(),
    onPickQuery: (String) -> Unit = {},
    onFillQuery: (String) -> Unit = {},
    onRemoveLocal: (com.lampp.nmaxconnect.feature.map.ui.map.LocalSuggestion) -> Unit,
    lists: List<com.lampp.nmaxconnect.feature.map.core.model.PlaceList> = emptyList(),
    onAddToList: (Place, String) -> Unit = { _, _ -> },
    onRemoveFromList: (Place, String) -> Unit = { _, _ -> },
    onCreateListWith: (Place, String) -> Unit = { _, _ -> },
    saved: List<SavedPlace>,
    /** Saved places exist and none is pinned here: say where they are, once ([SavedPinTip]). */
    savedTip: Boolean = false,
    onDismissSavedTip: () -> Unit = {},
    recents: List<RecentQuery>,
    recentPlaces: List<RecentPlace>,
    home: SavedPlace?,
    work: SavedPlace?,
    savedRoutes: List<com.lampp.nmaxconnect.feature.map.core.model.SavedRoute> = emptyList(),
    onPickSavedRoute: (com.lampp.nmaxconnect.feature.map.core.model.SavedRoute) -> Unit = {},
    onUnpinSavedRoute: (com.lampp.nmaxconnect.feature.map.core.model.SavedRoute) -> Unit = {},
    onUnpinSaved: (SavedPlace) -> Unit = {},
    assigning: ShortcutKind?,
    pickingOrigin: Boolean = false,
    pickingDest: Boolean = false,
    pickingStop: Boolean = false,
    onUseMyLocation: () -> Unit = {},
    onChooseOnMap: () -> Unit = {},
    onPickSuggestion: (Place) -> Unit,
    onPickSaved: (SavedPlace) -> Unit,
    onPickRecent: (String) -> Unit,
    onPickRecentPlace: (SavedPlace) -> Unit,
    onRemoveRecent: (String) -> Unit,
    onRemoveRecentPlace: (String) -> Unit,
    onClearRecents: () -> Unit,
    onPickShortcut: (ShortcutKind) -> Unit,
    onAssignShortcut: (ShortcutKind) -> Unit,
    onClearShortcut: (ShortcutKind) -> Unit,
    onCancelAssign: () -> Unit,
    onPinSavedAs: (SavedPlace, ShortcutKind) -> Unit,
    onRemoveSaved: (SavedPlace) -> Unit,
    onRenameSaved: (SavedPlace, String) -> Unit = { _, _ -> },
) {
    // While typing, live place suggestions take over the page (Google-style). The user's OWN
    // history + list matches (issue #180) lead, instant and offline, then the network results.
    if (localSuggestions.isNotEmpty() || suggestions.isNotEmpty() || querySuggestions.isNotEmpty()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp),
        ) {
            if (assigning != null) AssignBanner(assigning, onCancelAssign)
            if (pickingStop) PickStopBanner()
            localSuggestions.forEach { s ->
                // Menu state is keyed on the suggestion so a keystroke that rebuilds the list
                // closes any open menu instead of leaving it stranded on a different row.
                var menuOpen by remember(s) { mutableStateOf(false) }
                val place = s.place
                SuggestionRow(
                    icon = when (s.kind) {
                        com.lampp.nmaxconnect.feature.map.ui.map.LocalSuggestion.Kind.RECENT_QUERY -> Sym.History
                        com.lampp.nmaxconnect.feature.map.ui.map.LocalSuggestion.Kind.RECENT_PLACE -> Sym.Place
                        com.lampp.nmaxconnect.feature.map.ui.map.LocalSuggestion.Kind.SAVED_PLACE -> Sym.Bookmark
                    },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    label = s.label,
                    sublabel = s.sublabel,
                    onClick = { onPickLocal(s) },
                    onFill = { onFillQuery(s.label) },
                    onLongClick = { menuOpen = true },
                    trailing = {
                        SuggestionOverflow(
                            open = menuOpen,
                            onOpenChange = { menuOpen = it },
                            place = place,
                            removable = s.removable,
                            lists = lists,
                            onRemove = { onRemoveLocal(s) },
                            onAddToList = { id -> place?.let { onAddToList(it, id) } },
                            onRemoveFromList = { id -> place?.let { onRemoveFromList(it, id) } },
                            onCreateWith = { name -> place?.let { onCreateListWith(it, name) } },
                        )
                    },
                )
                Divider()
            }
            suggestions.forEach { p ->
                var menuOpen by remember(p.id) { mutableStateOf(false) }
                SuggestionRow(
                    icon = Sym.Search,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    label = p.name,
                    sublabel = p.address ?: p.category,
                    onClick = { onPickSuggestion(p) },
                    // The primary line only (the name, or the street line of an address): the
                    // arrow is for refining, and a whole "name, city, state" left nothing to
                    // refine (user 2026-09-22). Google fills the full line; we do not.
                    onFill = { onFillQuery(p.name) },
                    onLongClick = { menuOpen = true },
                    trailing = {
                        SuggestionOverflow(
                            open = menuOpen,
                            onOpenChange = { menuOpen = it },
                            place = p,
                            removable = false,
                            lists = lists,
                            onRemove = {},
                            onAddToList = { id -> onAddToList(p, id) },
                            onRemoveFromList = { id -> onRemoveFromList(p, id) },
                            onCreateWith = { name -> onCreateListWith(p, name) },
                        )
                    },
                )
                Divider()
            }
            // Bare query rows from the autocomplete ("Starbucks", "cvs pharmacy hours"): a
            // search, not a place, so a plain search icon and no overflow menu.
            querySuggestions.forEach { q ->
                SuggestionRow(
                    icon = Sym.Search,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    label = q,
                    onClick = { onPickQuery(q) },
                    onFill = { onFillQuery(q) },
                )
                Divider()
            }
        }
        return
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 8.dp),
    ) {
        if (assigning != null) AssignBanner(assigning, onCancelAssign)
        if (pickingStop) PickStopBanner()
        // When picking a directions origin, offer "Your location" at the very top to
        // reset back to live GPS (Google-style From picker).
        if (pickingOrigin) {
            SuggestionRow(
                icon = Sym.MyLocation,
                tint = MaterialTheme.colorScheme.primary,
                label = stringResource(R.string.mapscreen_your_location),
                onClick = onUseMyLocation,
            )
            Divider()
        }
        // "Choose on map" — leave the search overlay and set this endpoint by moving a crosshair
        // over the live map (or long-pressing), Google-style. Offered for both origin and stop.
        if (pickingOrigin || pickingDest || pickingStop) {
            SuggestionRow(
                icon = Sym.Place,
                tint = MaterialTheme.colorScheme.primary,
                label = stringResource(R.string.mapscreen_choose_on_map),
                onClick = onChooseOnMap,
            )
            Divider()
        }
        // Pinned Home / Work shortcuts (Google-style), above Saved. SIDE BY SIDE since issue #255:
        // two full-width rows for two words spent a third of the first screen on them, and Google
        // pairs them for the same reason.
        ShortcutPair(home, work, onPickShortcut, onAssignShortcut, onClearShortcut)
        Divider()
        // Saved routes and runs (issue #622): one tap opens the route chooser on it.
        if (savedRoutes.isNotEmpty() && !pickingOrigin && !pickingDest && !pickingStop) {
            SectionLabel(stringResource(R.string.mapscreen_section_routes))
            savedRoutes.forEach { r ->
                SuggestionRow(
                    icon = Sym.Directions,
                    tint = MaterialTheme.colorScheme.primary,
                    label = r.name,
                    onClick = { onPickSavedRoute(r) },
                    trailing = {
                        IconButton(onClick = { onUnpinSavedRoute(r) }, modifier = Modifier.dpadHighlight(CircleShape)) {
                            Icon(Sym.PushPin, contentDescription = stringResource(R.string.saved_unpin), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    sublabel = listOfNotNull(
                        if (r.isRun) androidx.compose.ui.res.pluralStringResource(R.plurals.saved_route_stops, r.stops.size, r.stops.size) else null,
                        r.destLabel.takeIf { it.isNotBlank() },
                    ).joinToString(" · ").ifBlank { null },
                )
                Divider()
            }
        }
        if (saved.isNotEmpty()) {
            SectionLabel(stringResource(R.string.mapscreen_section_saved))
            saved.forEach { sp ->
                SavedRow(sp, onPickSaved, onPinSavedAs, onRemoveSaved, onRenameSaved, onUnpinSaved)
                Divider()
            }
        } else if (savedTip) {
            SectionLabel(stringResource(R.string.mapscreen_section_saved))
            SavedPinTip(onDismissSavedTip)
            Divider()
        }
        // ONE chronological "Recent" list — Google mixes recently-viewed places and recent
        // searches by time rather than bucketing them; the icon tells them apart (pin for a
        // place you opened, clock for a query you typed).
        if (recentPlaces.isNotEmpty() || recents.isNotEmpty()) {
            // Clear recents sits beside the heading as a filled pill, where it reads as a
            // button (issue #748); it used to trail the list as plain text.
            Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionLabel(stringResource(R.string.mapscreen_section_recent)) }
                androidx.compose.material3.FilledTonalButton(onClick = onClearRecents, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp), modifier = Modifier.dpadHighlight(CircleShape)) {
                    Text(stringResource(R.string.mapscreen_clear_recents), style = MaterialTheme.typography.labelLarge)
                }
            }
            val merged: List<Any> = (recentPlaces + recents).sortedByDescending { entry ->
                when (entry) {
                    is RecentPlace -> entry.at
                    is RecentQuery -> entry.at
                    else -> 0L
                }
            }
            merged.forEach { entry ->
                // Keyed, or a row removed by its swipe hands its slid-out state to the next one.
                androidx.compose.runtime.key(entry) {
                    when (entry) {
                        is RecentPlace -> {
                            // Long-press OR the ⋮ opens the same manage menu as the typing view (issue
                            // #180): save this recent place to a list, or drop it from history. (The
                            // press-hold was previously only on the typed-suggestion rows, so the entry
                            // page (where history actually lives) had no long-press. The ⋮ opens the
                            // menu on a plain tap too, so removal works even where long-press doesn't.)
                            var menuOpen by remember(entry.place.id) { mutableStateOf(false) }
                            val p = entry.place.toPlace()
                            // A swipe toward the start drops it from history (issue #748); the ⋮ stays
                            // as the key path.
                            // Toward the end opens the row's menu, where Add to list is (issue #772).
                            // Painted in the page's own color: the theme's surface is gray on the
                            // AMOLED theme and white on the light one, and the rows read as cards.
                            SwipeActionRow(
                                onDelete = { onRemoveRecentPlace(entry.place.id) }, deleteLabel = stringResource(R.string.recent_remove),
                                onEdit = { menuOpen = true }, editLabel = stringResource(R.string.place_save_to_list), editIcon = SymOutlined.BookmarkBorder,
                                background = MaterialTheme.colorScheme.background,
                            ) {
                                SuggestionRow(
                                    icon = Sym.Place,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    label = entry.place.name,
                                    sublabel = entry.place.address,
                                    onClick = { onPickRecentPlace(entry.place) },
                                    onFill = { onFillQuery(entry.place.name) },
                                    onLongClick = { menuOpen = true },
                                    trailing = {
                                        SuggestionOverflow(
                                            open = menuOpen,
                                            onOpenChange = { menuOpen = it },
                                            place = p,
                                            removable = true,
                                            lists = lists,
                                            onRemove = { onRemoveRecentPlace(entry.place.id) },
                                            onAddToList = { id -> onAddToList(p, id) },
                                            onRemoveFromList = { id -> onRemoveFromList(p, id) },
                                            onCreateWith = { name -> onCreateListWith(p, name) },
                                        )
                                    },
                                )
                            }
                        }
                        is RecentQuery -> {
                            var menuOpen by remember(entry.query) { mutableStateOf(false) }
                            SwipeActionRow(onDelete = {
                                onRemoveRecent(entry.query)
                            }, deleteLabel = stringResource(R.string.recent_remove), background = MaterialTheme.colorScheme.background) {
                                SuggestionRow(
                                    icon = Sym.History,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    label = entry.query,
                                    onClick = { onPickRecent(entry.query) },
                                    onFill = { onFillQuery(entry.query) },
                                    onLongClick = { menuOpen = true },
                                    trailing = {
                                        SuggestionOverflow(
                                            open = menuOpen,
                                            onOpenChange = { menuOpen = it },
                                            place = null, // a typed query, not a place: only "remove from history"
                                            removable = true,
                                            lists = lists,
                                            onRemove = { onRemoveRecent(entry.query) },
                                            onAddToList = {},
                                            onRemoveFromList = {},
                                            onCreateWith = {},
                                        )
                                    },
                                )
                            }
                        }
                    }
                    Divider()
                }
            }
        }
        if (saved.isEmpty() && recents.isEmpty() && recentPlaces.isEmpty()) {
            Text(
                stringResource(R.string.mapscreen_search_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

/**
 * Home and Work side by side (issue #255).
 *
 * Each half opens its place, or arms assign when unset, with the same ⋮ menu (Change / Remove) the
 * stacked rows had - halving the height must not cost an action. An unset half reads just "Add"
 * under the label rather than a whole sentence: the label directly above it already said which one
 * it is, and the long form was the widest text on the row for no added meaning.
 */
@Composable
private fun ShortcutPair(
    home: SavedPlace?,
    work: SavedPlace?,
    onPick: (ShortcutKind) -> Unit,
    onAssign: (ShortcutKind) -> Unit,
    onClear: (ShortcutKind) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ShortcutCell(ShortcutKind.HOME, home, onPick, onAssign, onClear, Modifier.weight(1f))
        // A hairline between the two, so the pair reads as two targets and not one wide row.
        Box(
            Modifier
                .height(28.dp)
                .width(1.dp)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)),
        )
        ShortcutCell(ShortcutKind.WORK, work, onPick, onAssign, onClear, Modifier.weight(1f))
    }
}

/** One half of [ShortcutPair]. */
@Composable
private fun ShortcutCell(
    kind: ShortcutKind,
    place: SavedPlace?,
    onPick: (ShortcutKind) -> Unit,
    onAssign: (ShortcutKind) -> Unit,
    onClear: (ShortcutKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val icon = if (kind == ShortcutKind.HOME) Sym.Home else Sym.Work
    val label = stringResource(if (kind == ShortcutKind.HOME) R.string.shortcut_home else R.string.shortcut_work)
    val dark = isAppInDarkTheme()
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier
            .dpadHighlight(MaterialTheme.shapes.small)
            .clickable { if (place != null) onPick(kind) else onAssign(kind) }
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Google's tinted disc behind the glyph - at this size a bare icon beside two lines of
        // text reads as decoration rather than as the thing you press.
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = if (place != null) 0.16f else 0.10f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (place != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                place?.let { it.address ?: it.name } ?: stringResource(R.string.mapscreen_shortcut_add),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (place != null) {
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(28.dp)) {
                    Icon(
                        Sym.MoreVert,
                        contentDescription = stringResource(R.string.mapscreen_edit_shortcut, label),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp),
                    )
                }
                MapMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    item(stringResource(R.string.mapscreen_menu_change)) { menu = false; onAssign(kind) }
                    item(stringResource(R.string.mapscreen_menu_remove)) { menu = false; onClear(kind) }
                }
            }
        }
    }
}

/** A saved-place row: tap to open, ⋮ menu to pin it as Home/Work or remove it. */
@Composable
private fun SavedRow(
    place: SavedPlace,
    onPick: (SavedPlace) -> Unit,
    onPinAs: (SavedPlace, ShortcutKind) -> Unit,
    onRemove: (SavedPlace) -> Unit,
    onRename: (SavedPlace, String) -> Unit = { _, _ -> },
    onUnpin: (SavedPlace) -> Unit = {},
) {
    // Rename (issue #434): a saved lot named by its coordinates or road gets a name of yours.
    var renaming by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(place.name) }
    if (renaming) {
        com.lampp.nmaxconnect.feature.map.ui.MapDialog(
            onDismissRequest = { renaming = false },
            title = stringResource(R.string.saved_rename_title),
            confirmText = stringResource(R.string.saved_rename_action),
            onConfirm = { if (draft.isNotBlank()) onRename(place, draft); renaming = false },
            dismissText = stringResource(android.R.string.cancel),
            onDismiss = { renaming = false },
        ) {
            androidx.compose.material3.OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().dpadFieldEscape(),
            )
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .dpadHighlight(MaterialTheme.shapes.small)
            .clickable { onPick(place) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Sym.Star, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(16.dp))
        // Explicit colors: the search page is a background()-Box, not a Surface, so
        // LocalContentColor is unset and a colorless Text/Icon renders BLACK in dark
        // mode (same trap ShortcutRow documents). Match the SuggestionRow siblings.
        Text(
            place.name,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        var menu by remember { mutableStateOf(false) }
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(
                    Sym.MoreVert,
                    contentDescription = stringResource(R.string.mapscreen_saved_place_options),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            MapMenu(expanded = menu, onDismissRequest = { menu = false }) {
                item(stringResource(R.string.mapscreen_set_as_home)) { menu = false; onPinAs(place, ShortcutKind.HOME) }
                item(stringResource(R.string.mapscreen_set_as_work)) { menu = false; onPinAs(place, ShortcutKind.WORK) }
                item(stringResource(R.string.mapscreen_menu_rename)) { menu = false; renaming = true }
                item(stringResource(R.string.saved_unpin)) { menu = false; onUnpin(place) }
                item(stringResource(R.string.mapscreen_menu_remove)) { menu = false; onRemove(place) }
            }
        }
    }
}

/** A slim banner while picking a place to pin as Home/Work. */
@Composable
private fun AssignBanner(kind: ShortcutKind, onCancel: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (kind == ShortcutKind.HOME) Sym.Home else Sym.Work,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            stringResource(R.string.mapscreen_assign_shortcut_hint, kind.label.lowercase()),
            style = MaterialTheme.typography.bodyMedium,
            // Explicit color: the search page is a plain background()-Box, not a Surface, so
            // LocalContentColor is NOT set for it — a colorless Text falls back to BLACK and
            // vanishes on the dark sheet. Same convention as SuggestionRow.
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onCancel) { Text(stringResource(R.string.mapscreen_cancel)) }
    }
}

/** A quiet mode label while picking a place to add as a directions stop — without it the
 *  Add-stop picker is visually identical to plain search. The old full banner with its own
 *  Cancel button read as clutter sitting right above the Choose-on-map row (user 2026-07-14);
 *  the search bar's back arrow and hardware BACK are the way out, like every other search mode. */
@Composable
private fun PickStopBanner() {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Sym.AddLocationAlt,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            stringResource(R.string.mapscreen_pick_stop_hint),
            style = MaterialTheme.typography.labelLarge,
            // Explicit color: no Surface on the search page means no LocalContentColor.
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * In the Saved section's place for someone with saved places and none pinned, until dismissed.
 * This page listed every saved place before pins; after an update that brought them, the
 * section was empty and the places looked gone.
 */
@Composable
private fun SavedPinTip(onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(SymOutlined.Bookmarks, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(
            stringResource(R.string.search_saved_tip),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
        )
        TextButton(onClick = onDismiss, modifier = Modifier.dpadHighlight(androidx.compose.material3.ButtonDefaults.textShape)) {
            Text(stringResource(R.string.mapscreen_got_it))
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
    )
}

// combinedClickable powers the press-hold on suggestion rows (issue #180). The row still
// clicks on tap / D-pad center; long-press (touch) opens the same menu the trailing ⋮ opens,
// so D-pad keeps a key path via the button.

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SuggestionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: androidx.compose.ui.graphics.Color,
    label: String,
    onClick: () -> Unit,
    sublabel: String? = null,
    onRemove: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    /** Google's "put it in the box" arrow: the row's text goes into the search field without
     *  searching, so a long address or a name can be finished by hand (user 2026-09-22). */
    onFill: (() -> Unit)? = null,
) {
    val hasTrailing = onRemove != null || trailing != null || onFill != null
    Row(
        Modifier.fillMaxWidth().dpadHighlight(MaterialTheme.shapes.small)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 16.dp, end = if (hasTrailing) 4.dp else 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.padding(end = 12.dp), tint = tint)
        if (sublabel == null) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (hasTrailing) Modifier.weight(1f) else Modifier,
            )
        } else {
            Column(Modifier.weight(1f)) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    sublabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onFill != null) {
            com.lampp.nmaxconnect.feature.map.ui.place.HeaderCircleButton(
                Sym.NorthWest,
                stringResource(R.string.search_fill_cd),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                bg = MaterialTheme.colorScheme.onSurfaceVariant,
                size = 32.dp,
            ) { onFill() }
        }
        // A trailing slot (the ⋮ overflow + its menu) wins over the bare X when provided; both
        // are their own D-pad focus stops with a ring, reached after the row itself.
        if (trailing != null) {
            trailing()
        } else if (onRemove != null) {
            // Same circle language as the sheet headers, sized down for a list row.
            com.lampp.nmaxconnect.feature.map.ui.place.HeaderCircleButton(
                Sym.Close,
                stringResource(R.string.mapscreen_menu_remove),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                bg = MaterialTheme.colorScheme.onSurfaceVariant,
                size = 32.dp,
            ) { onRemove() }
        }
    }
}

/** The ⋮ overflow + its context menu for a search-suggestion row (issue #180): save a place
 *  to a list, or drop a history row. Opened by the ⋮ button (D-pad + touch) or a row long-press.
 *  [place] null = a bare query row (save-to-list hidden); [removable] false = not from history
 *  (remove hidden). Reuses the place sheet's list picker so the checkmark/create flow matches. */
@Composable
private fun SuggestionOverflow(
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    place: Place?,
    removable: Boolean,
    lists: List<com.lampp.nmaxconnect.feature.map.core.model.PlaceList>,
    onRemove: () -> Unit,
    onAddToList: (String) -> Unit,
    onRemoveFromList: (String) -> Unit,
    onCreateWith: (String) -> Unit,
) {
    var showSave by remember { mutableStateOf(false) }
    // Rename, for a row that is in a list (issue #736): the place sheet's menu has it too, but
    // the list's own rows are where people look for it. Same store call as the sheet's.
    val inList = place != null && lists.any { l -> l.places.any { it.matches(place.id, place.featureId) } }
    var showRename by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { onOpenChange(true) }) {
            Icon(
                Sym.MoreVert,
                contentDescription = stringResource(R.string.mapscreen_suggestion_options),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        MapMenu(expanded = open, onDismissRequest = { onOpenChange(false) }) {
            if (place != null) item(stringResource(R.string.place_save_to_list)) { onOpenChange(false); showSave = true }
            if (inList) item(stringResource(R.string.mapscreen_menu_rename)) { onOpenChange(false); showRename = true }
            if (removable) item(stringResource(R.string.mapscreen_remove_from_history)) { onOpenChange(false); onRemove() }
        }
    }
    if (showRename && place != null) {
        var draft by remember(place.id) { mutableStateOf(place.name) }
        com.lampp.nmaxconnect.feature.map.ui.MapDialog(
            onDismissRequest = { showRename = false },
            title = stringResource(R.string.saved_rename_title),
            confirmText = stringResource(R.string.saved_rename_action),
            onConfirm = { if (draft.isNotBlank()) com.lampp.nmaxconnect.feature.map.ui.SavedActions.rename?.invoke(place, draft); showRename = false },
            dismissText = stringResource(android.R.string.cancel),
            onDismiss = { showRename = false },
        ) {
            androidx.compose.material3.OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().dpadFieldEscape(),
            )
        }
    }
    if (showSave && place != null) {
        val containing = lists.filter { l -> l.places.any { it.matches(place.id, place.featureId) } }
            .mapTo(HashSet()) { it.id }
        com.lampp.nmaxconnect.feature.map.ui.place.SaveToListSheet(
            lists = lists,
            containingIds = containing,
            onToggle = { id, add -> if (add) onAddToList(id) else onRemoveFromList(id) },
            onCreateWith = { name -> onCreateWith(name) },
            onDismiss = { showSave = false },
        )
    }
}

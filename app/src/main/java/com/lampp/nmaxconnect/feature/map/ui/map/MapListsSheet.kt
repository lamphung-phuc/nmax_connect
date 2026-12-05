package com.lampp.nmaxconnect.feature.map.ui.map

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Divider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.ui.dpadFieldEscape
import com.lampp.nmaxconnect.feature.map.ui.dpadHighlight
import com.lampp.nmaxconnect.feature.map.ui.dpadLongClick
import com.lampp.nmaxconnect.feature.map.ui.icons.Sym
import com.lampp.nmaxconnect.feature.map.ui.icons.SymOutlined
import com.lampp.nmaxconnect.feature.map.ui.item
import com.lampp.nmaxconnect.feature.map.ui.theme.isAppInDarkTheme

/** Manage-lists dialog (Your lists): create, rename, restyle or delete a list;
 *  tapping one opens its places. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun ListsSheet(
    lists: List<com.lampp.nmaxconnect.feature.map.core.model.PlaceList>,
    onOpenList: (String) -> Unit,
    onCreateList: (String) -> String,
    onUpdateList: (com.lampp.nmaxconnect.feature.map.core.model.PlaceList) -> Unit,
    onDeleteList: (String) -> Unit,
    onMoveList: (String, Int) -> Unit = { _, _ -> },
    onDismiss: () -> Unit,
    vm: MapViewModel? = null,
) {
    val savedState = vm?.state?.collectAsState()
    val exportContext = androidx.compose.ui.platform.LocalContext.current // starts the one-list export's share sheet
    var editing by remember { mutableStateOf<com.lampp.nmaxconnect.feature.map.core.model.PlaceList?>(null) }
    var creating by remember { mutableStateOf(false) }
    // The Saved places picked for removing or moving to a list; null while not selecting.
    var pickedSaved by remember { mutableStateOf<Set<String>?>(null) }
    // D-pad-first initial focus (hard rule, docs/dpad.md): a raw Dialog must place focus
    // itself - land it on the New-list button so the menu opens usable with no wasted press.
    val listsAutoFocus = com.lampp.nmaxconnect.feature.map.ui.rememberDpadAutoFocus()
    // Opened from the search page, the search field keeps its focus behind this dialog, and a
    // focused field keeps the search page up over whatever is opened next. Every way out to the
    // map drops that focus first, as a pick on the search page does. Read here, outside the
    // dialog, this is the screen's focus manager rather than the dialog's.
    val screenFocus = androidx.compose.ui.platform.LocalFocusManager.current
    // Lists picked by a long press, for deleting several at once (issue #748); null while not
    // selecting. A list about to be deleted on its own waits in deletingList for the question.
    var pickedLists by remember { mutableStateOf<Set<String>?>(null) }
    var deletingList by remember { mutableStateOf<com.lampp.nmaxconnect.feature.map.core.model.PlaceList?>(null) }
    var deletingPicked by remember { mutableStateOf(false) }
    var rowHeightPx by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        // The dialog's own tone, a step above the background, so the sheet reads as a sheet in
        // the dark theme (issue #748) the way MapDialog does.
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(vertical = 16.dp).widthIn(max = 420.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val pickedNowLists = pickedLists
                    if (pickedNowLists != null) {
                        Text(
                            androidx.compose.ui.res.pluralStringResource(R.plurals.bulk_selected, pickedNowLists.size, pickedNowLists.size),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = {
                            deletingPicked = true
                        }, enabled = pickedNowLists.isNotEmpty(), modifier = Modifier.size(40.dp).dpadHighlight(CircleShape)) {
                            Icon(SymOutlined.Delete, contentDescription = stringResource(R.string.list_delete), tint = if (pickedNowLists.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { pickedLists = null }, modifier = Modifier.size(40.dp).dpadHighlight(CircleShape)) {
                            Icon(Sym.Close, contentDescription = stringResource(R.string.bulk_done), tint = MaterialTheme.colorScheme.onSurface)
                        }
                    } else {
                        Text(
                            stringResource(R.string.mapscreen_section_lists),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        // Icons alone: the words crowded the title (issue #748).
                        IconButton(onClick = { creating = true }, modifier = Modifier.focusRequester(listsAutoFocus).size(40.dp).dpadHighlight(CircleShape)) {
                            Icon(Sym.Add, contentDescription = stringResource(R.string.mapscreen_new_list), tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp))
                        }
                    }
                }
                if (lists.isEmpty()) {
                    Text(
                        stringResource(R.string.lists_empty_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    )
                }
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    itemsIndexed(lists, key = { _, l -> l.id }) { index, list ->
                        val pickedNowLists = pickedLists
                        val pickedList = pickedNowLists?.contains(list.id)
                        // Swipe toward the start to delete, toward the end to edit (issue #748); a
                        // long press or a held OK starts selecting. The handle at the end reorders
                        // by drag, and on a keypad Up and Down on it move the list and OK opens the
                        // editor.
                        val openRow = {
                            if (pickedNowLists == null) {
                                screenFocus.clearFocus(); onOpenList(list.id)
                            } else pickedLists = if (list.id in pickedNowLists) pickedNowLists - list.id else pickedNowLists + list.id
                        }
                        val selectRow = { pickedLists = (pickedNowLists ?: emptySet()) + list.id }
                        val rowFocus = remember { FocusRequester() }
                        SwipeActionRow(
                            onDelete = { if (list.places.isEmpty()) onDeleteList(list.id) else deletingList = list },
                            deleteLabel = stringResource(R.string.list_delete),
                            onEdit = { editing = list },
                            editLabel = stringResource(R.string.list_edit),
                            background = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            // The handle is the row's focus sibling, not its child: focus search
                            // never enters a focused node's own children. Focus arriving from
                            // outside the row lands on the row, never the handle, where Down would
                            // move the list instead of walking the rows.
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .onSizeChanged { rowHeightPx = it.height.toFloat() }
                                    .focusProperties { enter = { rowFocus } }
                                    .focusGroup()
                                    .padding(end = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    Modifier
                                        .weight(1f)
                                        .focusRequester(rowFocus)
                                        .dpadHighlight(MaterialTheme.shapes.small)
                                        .dpadLongClick(onClick = openRow, onLongClick = selectRow)
                                        .combinedClickable(onClick = openRow, onLongClick = selectRow)
                                        .padding(start = 20.dp, top = 12.dp, bottom = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    when (pickedList) {
                                        null -> ListIconBadge(list.icon, Color(list.color), 22.dp)
                                        true -> Icon(Sym.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                                        false -> Icon(SymOutlined.RadioButtonUnchecked, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                                    }
                                    Spacer(Modifier.width(16.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(list.name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                                        Text(
                                            androidx.compose.ui.res.pluralStringResource(R.plurals.lists_place_count, list.places.size, list.places.size),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                // Custom order (issue #343): the store's array order is the display
                                // order everywhere. The handle moves one row per row height dragged.
                                if (lists.size > 1 && pickedNowLists == null) ReorderHandle(
                                    onMove = { d -> if ((d < 0 && index > 0) || (d > 0 && index < lists.size - 1)) onMoveList(list.id, d) },
                                    onActivate = { editing = list },
                                    rowHeightPx = rowHeightPx,
                                    contentDescription = stringResource(R.string.list_reorder),
                                ) else if (pickedNowLists == null) IconButton(onClick = { editing = list }, modifier = Modifier.size(40.dp).dpadHighlight(CircleShape)) {
                                    Icon(SymOutlined.Edit, contentDescription = stringResource(R.string.list_edit), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                        Divider()
                    }
                    // The rest of what you saved (issue #622 follow-up): every starred place and
                    // every saved route, with a pin for the ones the search page should show.
                    val st = savedState?.value
                    if (st != null && st.saved.isNotEmpty()) {
                        val pickedNow = pickedSaved
                        item {
                            if (pickedNow != null) BulkBar(
                                selection = pickedNow,
                                all = st.saved.map { it.id }.toSet(),
                                bulk = remember(lists) {
                                    ListBulk(
                                        targets = lists.map { it.id to it.name },
                                        onRemove = { ids -> vm.removeSavedPlaces(ids) },
                                        onMove = { ids, to -> vm.moveSavedPlacesToList(ids, to) },
                                        onCreateList = { name -> onCreateList(name) },
                                    )
                                },
                                ink = MaterialTheme.colorScheme.onSurface,
                                onChange = { pickedSaved = it },
                                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 6.dp),
                            ) else Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) { SheetSectionLabel(stringResource(R.string.saved_sheet_places)) }
                                // The key path to selecting (a long press on a row is the touch one).
                                IconButton(onClick = { pickedSaved = emptySet() }, modifier = Modifier.padding(end = 8.dp).size(40.dp).dpadHighlight(CircleShape)) {
                                    Icon(SymOutlined.CheckCircle, contentDescription = stringResource(R.string.bulk_select), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                        items(st.saved, key = { "sp:" + it.id }) { sp ->
                            val isPicked = pickedNow?.contains(sp.id)
                            SavedSheetRow(
                                icon = when (isPicked) { null -> Sym.Star; true -> Sym.CheckCircle; false -> SymOutlined.RadioButtonUnchecked },
                                title = sp.name, sub = sp.address, pinned = sp.pinned,
                                onOpen = {
                                    if (pickedNow == null) {
                                        screenFocus.clearFocus(); onDismiss(); vm.selectSaved(sp)
                                    } else pickedSaved = if (sp.id in pickedNow) pickedNow - sp.id else pickedNow + sp.id
                                },
                                onPin = { vm.setSavedPlacePinned(sp.id, !sp.pinned) },
                                onLongPress = { pickedSaved = (pickedNow ?: emptySet()) + sp.id },
                            )
                        }
                    }
                    if (st != null && st.savedRoutes.isNotEmpty()) {
                        item { SheetSectionLabel(stringResource(R.string.saved_sheet_routes)) }
                        items(st.savedRoutes, key = { "sr:" + it.id }) { r ->
                            SavedSheetRow(
                                icon = Sym.Directions, title = r.name,
                                sub = listOfNotNull(
                                    if (r.isRun) androidx.compose.ui.res.pluralStringResource(R.plurals.saved_route_stops, r.stops.size, r.stops.size) else null,
                                    r.destLabel.takeIf { it.isNotBlank() },
                                ).joinToString(" · ").ifBlank { null },
                                pinned = r.pinned,
                                onOpen = { screenFocus.clearFocus(); onDismiss(); vm.openSavedRoute(r) },
                                onPin = { vm.setSavedRoutePinned(r.id, !r.pinned) },
                            )
                        }
                    }
                }
            }
        }
    }
    if (creating) {
        ListEditorDialog(
            initial = null,
            // The new list takes the icon, the color and the sound picked here: it used to be made
            // with the defaults whatever was chosen.
            onSave = { name, icon, color, alert ->
                val id = onCreateList(name)
                onUpdateList(com.lampp.nmaxconnect.feature.map.core.model.PlaceList(id, name.trim(), icon, color, alert = alert))
                creating = false
            },
            onDelete = null,
            onDismiss = { creating = false },
            onPreviewSound = { sound, n -> vm?.playListSound(sound, n) },
        )
    }
    editing?.let { list ->
        ListEditorDialog(
            initial = list,
            onSave = { name, icon, color, alert -> onUpdateList(list.copy(name = name, icon = icon, color = color, alert = alert)); editing = null },
            onDelete = { onDeleteList(list.id); editing = null },
            onDismiss = { editing = null },
            onPreviewSound = { sound, n -> vm?.playListSound(sound, n) },
            // This one list as a file of its own (#822): the same shape as the export of all lists.
            onExport = { vm?.exportListIntent(list.id)?.let { i -> runCatching { exportContext.startActivity(i) } }; editing = null },
        )
    }
    // A swiped list with places in it asks first; an empty one goes at once.
    deletingList?.let { list ->
        com.lampp.nmaxconnect.feature.map.ui.MapDialog(
            onDismissRequest = { deletingList = null },
            title = stringResource(R.string.list_delete_title, list.name),
            confirmText = stringResource(R.string.list_delete),
            onConfirm = { onDeleteList(list.id); deletingList = null },
            dismissText = stringResource(R.string.list_cancel),
            onDismiss = { deletingList = null },
        ) {
            Text(androidx.compose.ui.res.pluralStringResource(R.plurals.lists_place_count, list.places.size, list.places.size), style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (deletingPicked) {
        val ids = pickedLists.orEmpty()
        com.lampp.nmaxconnect.feature.map.ui.MapDialog(
            onDismissRequest = { deletingPicked = false },
            title = androidx.compose.ui.res.pluralStringResource(R.plurals.lists_delete_count, ids.size, ids.size),
            confirmText = stringResource(R.string.list_delete),
            onConfirm = { ids.forEach(onDeleteList); pickedLists = null; deletingPicked = false },
            dismissText = stringResource(R.string.list_cancel),
            onDismiss = { deletingPicked = false },
        ) {}
    }
}

/** Parking history menu (long-press the P button). Restore an older spot after an accidental
 *  overwrite; delete stale entries. Newest first; the one matching the current spot is tagged. */
@Composable
private fun ParkingHistorySheet(
    history: List<com.lampp.nmaxconnect.feature.map.core.model.ParkedSpot>,
    currentAtMillis: Long,
    onRestore: (com.lampp.nmaxconnect.feature.map.core.model.ParkedSpot) -> Unit,
    onDelete: (com.lampp.nmaxconnect.feature.map.core.model.ParkedSpot) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    val dark = isAppInDarkTheme()
    // D-pad: the sheet opens on the newest spot, never on Clear all.
    val firstSpot = com.lampp.nmaxconnect.feature.map.ui.rememberDpadAutoFocus()
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(vertical = 16.dp).widthIn(max = 420.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.parking_history_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onClearAll, modifier = Modifier.dpadHighlight(MaterialTheme.shapes.large)) {
                        Text(stringResource(R.string.parking_history_clear_all))
                    }
                }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(history, key = { it.savedAtMillis }) { entry ->
                        val isCurrent = entry.savedAtMillis == currentAtMillis
                        Row(
                            (if (entry === history.firstOrNull()) Modifier.focusRequester(firstSpot) else Modifier)
                                .fillMaxWidth()
                                .dpadHighlight(MaterialTheme.shapes.small)
                                .clickable { onRestore(entry) }
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Sym.LocalParking,
                                contentDescription = null,
                                tint = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                // DateUtils = localized relative age ("5 min ago" / "2 hours ago"),
                                // no hand-rolled English.
                                Text(
                                    android.text.format.DateUtils.getRelativeTimeSpanString(
                                        entry.savedAtMillis, System.currentTimeMillis(),
                                        android.text.format.DateUtils.MINUTE_IN_MILLIS,
                                    ).toString(),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                )
                                Text(
                                    com.lampp.nmaxconnect.feature.map.ui.formatDateTime(androidx.compose.ui.platform.LocalContext.current, entry.savedAtMillis),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (isCurrent) {
                                Text(
                                    stringResource(R.string.parking_history_current),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            } else {
                                IconButton(onClick = { onDelete(entry) }) {
                                    Icon(Sym.Delete, contentDescription = stringResource(R.string.parking_history_delete), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// The list icon set (keys stored in PlaceList.icon). Small, recognizable, Google-list-like.
private val LIST_ICONS: List<Pair<String, androidx.compose.ui.graphics.vector.ImageVector>> = listOf(
    "bookmark" to Sym.Bookmark,
    "star" to Sym.Star,
    "favorite" to Sym.Favorite,
    "flag" to Sym.Flag,
    "place" to Sym.Place,
    "restaurant" to Sym.Restaurant,
    "car" to Sym.DirectionsCar,
    "home" to Sym.Home,
    "work" to Sym.Work,
    "shopping" to Sym.ShoppingCart,
)
private val LIST_COLORS: List<Long> = listOf(
    0xFF1A73E8, 0xFF00897B, 0xFFE8710A, 0xFFD93025, 0xFF9334E6, 0xFF1E8E3E, 0xFFF9AB00, 0xFF5F6368,
)

private fun listIcon(key: String): androidx.compose.ui.graphics.vector.ImageVector =
    LIST_ICONS.firstOrNull { it.first == key }?.second ?: Sym.Bookmark

// A curated emoji palette for list icons (issue #173) — picked from a D-pad-focusable grid, so
// keypad phones (whose keyboards have no emoji) get the feature too; touch users can also type
// any emoji into the free-text field. Stored as "emoji:X" in PlaceList.icon (old payloads and
// old builds decode it fine: unknown keys fall back to the bookmark vector).
private val LIST_EMOJI = listOf(
    "❤️", "⭐", "📍", "🎯", "🍕", "🍔", "🍜", "🍣", "🌮", "☕", "🍰", "🍺",
    "🛒", "🎁", "🏖️", "⛰️", "🎡", "🎬", "🎵", "🏛️", "⛽", "🏥", "🐾", "✈️",
)

/** Renders a list's icon: the emoji itself for an "emoji:X" key, else the tinted vector. */
@Composable
private fun ListIconBadge(key: String, tint: Color, size: androidx.compose.ui.unit.Dp) {
    if (key.startsWith("emoji:")) {
        Text(key.removePrefix("emoji:"), fontSize = with(LocalDensity.current) { (size * 0.86f).toSp() })
    } else {
        Icon(listIcon(key), contentDescription = null, tint = tint, modifier = Modifier.size(size))
    }
}

/** The icon choice shared by the list editor and a saved place's own icon (issue #629): the
 *  glyph set, and an emoji tile that opens a D-pad-focusable emoji grid plus a free-type field. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun IconPicker(icon: String, color: Long, onPick: (String) -> Unit) {
    var emojiOpen by remember { mutableStateOf(false) }
    var emojiText by remember { mutableStateOf("") }
    Column {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LIST_ICONS.forEach { (key, vec) ->
                val sel = key == icon
                Surface(
                    shape = CircleShape,
                    color = if (sel) Color(color).copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                    border = if (sel) BorderStroke(2.dp, Color(color)) else null,
                    modifier = Modifier.size(44.dp).dpadHighlight(CircleShape).clickable { onPick(key) },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(vec, contentDescription = key, tint = Color(color), modifier = Modifier.size(22.dp))
                    }
                }
            }
            // Custom EMOJI icon (issue #173): the tail tile shows the picked emoji (selected
            // state) or a face, and toggles the picker grid below. The grid, not a bare text
            // field, is the primary picker so key-only phones can use it (docs/dpad.md).
            val isEmoji = icon.startsWith("emoji:")
            Surface(
                shape = CircleShape,
                color = if (isEmoji) Color(color).copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                border = if (isEmoji) BorderStroke(2.dp, Color(color)) else null,
                modifier = Modifier.size(44.dp).dpadHighlight(CircleShape).clickable { emojiOpen = !emojiOpen },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(if (isEmoji) icon.removePrefix("emoji:") else "😀", fontSize = 20.sp)
                }
            }
        }
        if (emojiOpen) {
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LIST_EMOJI.forEach { e ->
                    val sel = icon == "emoji:$e"
                    Surface(
                        shape = CircleShape,
                        color = if (sel) Color(color).copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                        border = if (sel) BorderStroke(2.dp, Color(color)) else null,
                        modifier = Modifier.size(40.dp).dpadHighlight(CircleShape).clickable { onPick("emoji:$e") },
                    ) {
                        Box(contentAlignment = Alignment.Center) { Text(e, fontSize = 18.sp) }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            // Free-type field for any emoji the grid lacks (touch keyboards have the full set).
            OutlinedTextField(
                value = emojiText,
                onValueChange = { v ->
                    emojiText = v.take(16)
                    if (emojiText.isNotBlank()) onPick("emoji:${emojiText.trim()}")
                },
                label = { Text(stringResource(R.string.list_emoji_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().dpadFieldEscape(),
            )
        }
    }
}

/** Pick a saved place's own map icon (issue #629), or go back to its list's icon. */
@Composable
internal fun PlaceIconDialog(
    placeName: String,
    initial: String?,
    color: Long,
    onSave: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var icon by remember { mutableStateOf(initial ?: "bookmark") }
    val cancelFocus = com.lampp.nmaxconnect.feature.map.ui.rememberDpadAutoFocus() // D-pad: the dialog opens on Cancel
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        val maxDialogHeight = (LocalConfiguration.current.screenHeightDp * 0.9f).dp
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(20.dp).widthIn(max = 420.dp).heightIn(max = maxDialogHeight)) {
                Text(stringResource(R.string.place_icon_title, placeName), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    IconPicker(icon, color) { icon = it }
                }
                Spacer(Modifier.height(20.dp))
                // Two rows: "Use the list's icon" beside Cancel and Save squeezed Save to one letter per line.
                TextButton(onClick = {
                    onSave(null)
                }, modifier = Modifier.dpadHighlight(MaterialTheme.shapes.large)) { Text(stringResource(R.string.place_icon_default)) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss, modifier = Modifier.focusRequester(cancelFocus).dpadHighlight(MaterialTheme.shapes.large)) {
                        Text(stringResource(R.string.list_cancel))
                    }
                    Spacer(Modifier.width(4.dp))
                    Button(onClick = {
                        onSave(icon)
                    }, modifier = Modifier.dpadHighlight(MaterialTheme.shapes.large)) { Text(stringResource(R.string.list_save)) }
                }
            }
        }
    }
}

/**
 * The parking button, above the locate button. A tap with no spot saves one here. A tap with a
 * spot set opens a small menu (Find my car, Move parking here, Earlier spots, Clear). A long
 * press opens the history. A Surface, not a FAB: the FAB's own clickable takes the press and a
 * long press never fires, so the inner Box owns both gestures.
 *
 * By keys the button is a focus stop and OK is the tap. Keys have no long press here, so with no
 * spot set and a history to open, OK asks which (docs/dpad.md, rule 3).
 */
@Composable
internal fun BoxScope.ParkingControl(state: MapUiState, vm: MapViewModel, chromeLift: androidx.compose.ui.unit.Dp) {
    val context = LocalContext.current
    val parkingSavedMsg = stringResource(R.string.map_parking_saved)
    val parkingNoFixMsg = stringResource(R.string.map_parking_no_fix)
    val parkingMovedMsg = stringResource(R.string.map_parking_moved)
    val parkingClearedMsg = stringResource(R.string.map_parking_cleared)
    val parkedCarLabel = stringResource(R.string.map_parked_car)
    val parkingSet = state.parkingSpot != null
    val hasHistory = state.parkingHistory.isNotEmpty()
    var showParkingHistory by remember { mutableStateOf(false) }
    var showParkingMenu by remember { mutableStateOf(false) }
    val save = {
        val msg = if (vm.saveParkingSpot()) parkingSavedMsg else parkingNoFixMsg
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }
    val onTap = { if (parkingSet) showParkingMenu = true else save() }
    val onOk = { if (!parkingSet && hasHistory) showParkingMenu = true else onTap() }
    // Always shown, so the spot can be saved or moved at any time.
    Surface(
        shape = mapButtonShape,
        // Same surface as the locate button, saved spot or not; the glyph carries the state.
        color = mapButtonColor(),
        contentColor = mapButtonInk(accent = if (parkingSet) MaterialTheme.colorScheme.primary else null),
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .navigationBarsPadding()
            .padding(end = 20.dp, bottom = chromeLift + 92.dp)
            .dpadHighlight(mapButtonShape),
    ) {
        Box(
            Modifier
                .size(48.dp)
                .onKeyEvent { ev ->
                    val ok = ev.key == androidx.compose.ui.input.key.Key.DirectionCenter || ev.key == androidx.compose.ui.input.key.Key.Enter
                    if (ok && ev.type == androidx.compose.ui.input.key.KeyEventType.KeyUp) { onOk(); true } else false
                }
                .focusable()
                .pointerInput(parkingSet, state.parkingHistory.size) {
                    detectTapGestures(
                        onTap = { onTap() },
                        onLongPress = { if (hasHistory) showParkingHistory = true },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Sym.LocalParking,
                contentDescription = stringResource(
                    if (parkingSet) R.string.map_parked_car else R.string.map_parking_save,
                ),
            )
            // MapMenu, not a bare DropdownMenu: a popup cannot be focused before the first
            // key press, so a key-first device gets the chooser that opens focused.
            com.lampp.nmaxconnect.feature.map.ui.MapMenu(expanded = showParkingMenu, onDismissRequest = { showParkingMenu = false }) {
                if (parkingSet) {
                    item(stringResource(R.string.map_parking_find), Sym.DirectionsCar) {
                        showParkingMenu = false; vm.showParkedCar(parkedCarLabel)
                    }
                    // "Move parking here" overwrites the spot with your live fix. The old one
                    // is kept: saveParkingSpot moves it to the history. Hidden with no fix.
                    if (state.myLocation != null) {
                        item(stringResource(R.string.map_parking_move_here), Sym.MyLocation) {
                            showParkingMenu = false
                            val msg = if (vm.saveParkingSpot()) parkingMovedMsg else parkingNoFixMsg
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                    if (state.parkingHistory.size > 1) {
                        item(stringResource(R.string.map_parking_earlier), Sym.History) {
                            showParkingMenu = false; showParkingHistory = true
                        }
                    }
                    item(stringResource(R.string.map_parking_clear), Sym.Delete) {
                        showParkingMenu = false
                        vm.clearParkingSpot()
                        Toast.makeText(context, parkingClearedMsg, Toast.LENGTH_SHORT).show()
                    }
                } else {
                    // Reached by keys only: the long press's key path.
                    item(stringResource(R.string.map_parking_save), Sym.LocalParking) {
                        showParkingMenu = false; save()
                    }
                    item(stringResource(R.string.parking_history_title), Sym.History) {
                        showParkingMenu = false; showParkingHistory = true
                    }
                }
            }
        }
    }
    if (showParkingHistory) {
        ParkingHistorySheet(
            history = state.parkingHistory,
            currentAtMillis = state.parkedAtMillis,
            onRestore = { vm.restoreParkingFromHistory(it); showParkingHistory = false },
            onDelete = { vm.deleteParkingHistoryEntry(it) },
            onClearAll = { vm.clearParkingHistory(); showParkingHistory = false },
            onDismiss = { showParkingHistory = false },
        )
    }
}

/** Create / edit a place-list: name, icon and color; Delete when editing. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ListEditorDialog(
    initial: com.lampp.nmaxconnect.feature.map.core.model.PlaceList?,
    onSave: (name: String, icon: String, color: Long, alert: String?) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
    onPreviewSound: (sound: String, name: String) -> Unit = { _, _ -> },
    onExport: (() -> Unit)? = null,
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var icon by remember { mutableStateOf(initial?.icon ?: "bookmark") }
    var color by remember { mutableStateOf(initial?.color ?: LIST_COLORS.first()) }
    var alert by remember { mutableStateOf(initial?.alert) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        // Cap the dialog to most of the screen: with the emoji grid + free-type field open the
        // content grows past a short screen, which pushed the color row and Save button off the
        // bottom with no way to reach them (issue #193). The title and the action buttons stay
        // pinned; only the middle scrolls.
        val maxDialogHeight = (LocalConfiguration.current.screenHeightDp * 0.9f).dp
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(20.dp).widthIn(max = 420.dp).heightIn(max = maxDialogHeight)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(if (initial == null) R.string.list_new_title else R.string.list_edit_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    // This one list as a file (#822), up here: a fourth control in the button row
                    // below wrapped Save letter by letter.
                    if (onExport != null) {
                        IconButton(onClick = onExport, modifier = Modifier.dpadHighlight(CircleShape)) {
                            Icon(Sym.Share, contentDescription = stringResource(R.string.list_export))
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                // The form fields scroll; `fill = false` lets the column shrink to content on tall
                // screens (no dead space) but cap + scroll on short ones so Save is always reachable.
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource(R.string.list_name_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().dpadFieldEscape(),
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(R.string.list_icon_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    IconPicker(icon, color) { icon = it }
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(R.string.list_color_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LIST_COLORS.forEach { c ->
                            val sel = c == color
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(Color(c))
                                    .then(if (sel) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                                    .dpadHighlight(CircleShape)
                                    .clickable { color = c },
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    // A sound as a drive passes one of the list's places (PassAlerts). Picking one plays it.
                    Text(stringResource(R.string.list_sound_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val choices = listOf<Pair<String?, Int>>(
                            null to R.string.list_sound_off, "ping" to R.string.list_sound_ping, "bell" to R.string.list_sound_bell,
                            "double" to R.string.list_sound_double, "low" to R.string.list_sound_low,
                            com.lampp.nmaxconnect.feature.map.core.nav.PassAlerts.NAME to R.string.list_sound_name,
                        )
                        choices.forEach { (key, label) ->
                            FilterChip(
                                selected = alert == key,
                                onClick = { alert = key; if (key != null) onPreviewSound(key, initial?.places?.firstOrNull()?.name ?: name) },
                                label = { Text(stringResource(label)) },
                                shape = androidx.compose.foundation.shape.CircleShape,
                                modifier = Modifier.dpadHighlight(androidx.compose.foundation.shape.CircleShape),
                            )
                        }
                    }
                } // end scrolling form column
                Spacer(Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onDelete != null) {
                        TextButton(onClick = onDelete, modifier = Modifier.dpadHighlight(MaterialTheme.shapes.large)) {
                            Text(stringResource(R.string.list_delete), color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss, modifier = Modifier.dpadHighlight(MaterialTheme.shapes.large)) {
                        Text(stringResource(R.string.list_cancel))
                    }
                    Spacer(Modifier.width(4.dp))
                    Button(onClick = {
                        if (name.isNotBlank()) onSave(name.trim(), icon, color, alert)
                    }, enabled = name.isNotBlank(), modifier = Modifier.dpadHighlight(MaterialTheme.shapes.large)) {
                        Text(stringResource(R.string.list_save))
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetSectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp),
    )
}

/** A row in the Saved sheet: tap opens it, the pin puts it on (or takes it off) the search page. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SavedSheetRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    sub: String?,
    pinned: Boolean,
    onOpen: () -> Unit,
    onPin: () -> Unit,
    onLongPress: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .dpadHighlight(MaterialTheme.shapes.small)
            .combinedClickable(onClick = onOpen, onLongClick = onLongPress)
            .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        IconButton(onClick = onPin, modifier = Modifier.size(40.dp).dpadHighlight(CircleShape)) {
            Icon(
                if (pinned) Sym.PushPin else SymOutlined.PushPin,
                contentDescription = stringResource(if (pinned) R.string.saved_unpin else R.string.saved_pin),
                tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

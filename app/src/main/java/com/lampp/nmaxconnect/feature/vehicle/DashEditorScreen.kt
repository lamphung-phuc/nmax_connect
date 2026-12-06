package com.lampp.nmaxconnect.feature.vehicle

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.map.DashHud
import com.lampp.nmaxconnect.core.map.DashTachometer
import com.lampp.nmaxconnect.core.map.ScaleSnap
import com.lampp.nmaxconnect.core.map.SnapGuides
import com.lampp.nmaxconnect.core.settings.BarDirection
import com.lampp.nmaxconnect.core.settings.DashItem
import com.lampp.nmaxconnect.core.settings.DashLayout
import com.lampp.nmaxconnect.core.settings.DashStat
import com.lampp.nmaxconnect.core.settings.SpeedCorner
import com.lampp.nmaxconnect.core.settings.StatLayout
import com.lampp.nmaxconnect.core.settings.ThenSide
import com.lampp.nmaxconnect.core.settings.TripPart
import com.lampp.nmaxconnect.core.settings.forDash
import com.lampp.nmaxconnect.core.settings.puckFromDash
import com.lampp.nmaxconnect.ui.components.AppScaffold
import com.lampp.nmaxconnect.ui.components.GroupedItems
import com.lampp.nmaxconnect.ui.components.GroupedRow
import com.lampp.nmaxconnect.ui.theme.NmaxConnectTheme
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun DashEditorRoute(navigateUp: () -> Unit, modifier: Modifier = Modifier, viewModel: VehicleViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    DashEditorScreen(uiState, viewModel::onAction, navigateUp, modifier)
}

/**
 * Pixel-style editor (lock screen / widget editing): the preview is the canvas. Tap or pick a card and drag it; its size
 * is a slider below, with only the picked card's options, so the list stays short.
 */
@Composable
fun DashEditorScreen(
    uiState: VehicleUiState,
    onAction: (VehicleUiAction) -> Unit,
    navigateUp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // null: the Map & cards item (map type, map details, card colours) instead of one card
    var selected by rememberSaveable { mutableStateOf<DashItem?>(DashItem.TURN) }
    var resize by remember { mutableStateOf<Resize?>(null) }
    var resizeGuides by remember { mutableStateOf<SnapGuides?>(null) }
    var previewWidth by remember { mutableIntStateOf(0) }
    val edgeScale = rememberEdgeScale(uiState, previewWidth) { resizeGuides = it }
    var dialog by remember { mutableStateOf<LayoutDialog?>(null) }
    // Edits reach the dash as they're made, so leaving without Save asks whether to put the dash back as it was.
    var entry by remember { mutableStateOf<Pair<DashLayout, String?>?>(null) }
    LaunchedEffect(uiState.dashLoaded) { if (uiState.dashLoaded && entry == null) entry = uiState.layout to uiState.activeId }
    val changed = entry.let { it != null && it.first != uiState.layout }
    var confirmLeave by remember { mutableStateOf(false) }
    val leave = { if (changed) confirmLeave = true else navigateUp() }
    BackHandler(enabled = changed) { confirmLeave = true }
    if (confirmLeave) {
        DiscardDialog(
            onDiscard = {
                entry?.let { (layout, id) -> onAction(VehicleUiAction.RestoreLayout(layout, id)) }
                confirmLeave = false
                navigateUp()
            },
            onDismiss = { confirmLeave = false },
        )
    }
    // saving ends the edit: back to the Dash tab
    LayoutDialogs(
        dialog,
        stringResource(R.string.dash_layout_default_name, uiState.saved.size + 1),
        uiState.saved,
        uiState.wazeDash,
        onAction = {
            onAction(it)
            if (it is VehicleUiAction.SaveLayout) navigateUp()
        },
    ) { dialog = null }
    val active = uiState.active
    AppScaffold(
        title = stringResource(R.string.dash_customize),
        modifier = modifier,
        navigateUp = leave,
        largeTitle = false,
        actions = {
            // the one primary action; a saved layout is updated in place, a template only ever becomes a new layout
            Button(onClick = {
                if (active == null) {
                    dialog = LayoutDialog.Save
                } else {
                    onAction(VehicleUiAction.UpdateLayout(active.id))
                    navigateUp()
                }
            }) { Text(stringResource(R.string.action_save)) }
            // Reset sits in the menu, away from Save, so a slip can't undo the rider's placements
            MoreMenu(
                canReset = uiState.anyMoved,
                onReset = { onAction(VehicleUiAction.ResetDashCards) },
                onSaveAsNew = if (active != null) ({ dialog = LayoutDialog.Save }) else null,
            )
        },
    ) {
        if (!uiState.dashLoaded) return@AppScaffold
        // Pinned, so the card being edited stays in view while its options scroll.
        stickyHeader(key = "canvas") {
            Column(Modifier.background(MaterialTheme.colorScheme.background).padding(top = 8.dp)) {
                // the dash as the bike shows it, gauge and all; with one the cards are edited in its map window
                val worn = uiState.layout.forDash()
                DashPreview(
                    uiState.display,
                    sampleCards(worn, uiState.wazeDash, uiState.wazeAlertIcons, DashTachometer.Labels.of(LocalContext.current)),
                    look = uiState.previewLook.copy(zoomButtons = worn.look.zoomButtons),
                    selected = selected,
                    onSelect = { selected = it },
                    onPlace = { item, spot, scale -> onAction(VehicleUiAction.PlaceDashCard(item, spot, scale)) },
                    onPlacePuck = { onAction(VehicleUiAction.PlacePuck(uiState.layout.puckFromDash(it))) },
                    modifier = Modifier.onSizeChanged { previewWidth = it.width },
                    resize = resize?.scale,
                    resizeGuides = resizeGuides,
                )
                Text(
                    stringResource(R.string.dash_editor_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 8.dp),
                )
                CardChips(uiState.layout, uiState.wazeDash, selected) { selected = it }
            }
        }
        item(key = "options") {
            val card = selected
            if (card == null) {
                DashLookOptions(uiState, Modifier.padding(top = 16.dp)) {
                    onAction(VehicleUiAction.SetLook(it))
                }
            } else {
                CardOptions(
                    card,
                    uiState,
                    resize,
                    { resize = it },
                    { edgeScale(card, it) },
                    onAction,
                    Modifier.padding(top = 16.dp),
                )
            }
        }
    }
}

/** The slider's size held where the card's edge meets another card, as the preview's drag snaps; [previewWidth] in px. */
@Composable
private fun rememberEdgeScale(
    uiState: VehicleUiState,
    previewWidth: Int,
    onGuides: (SnapGuides?) -> Unit,
): (DashItem, Float?) -> ScaleSnap? {
    val density = LocalDensity.current
    return { item, scale -> scale?.let { edgeScale(uiState, previewWidth, density, item, it) }.also { onGuides(it?.guides) } }
}

/** [item] at [scale] held where its edge meets another card, if one is within reach. */
private fun edgeScale(uiState: VehicleUiState, previewWidth: Int, density: Density, item: DashItem, scale: Float): ScaleSnap? {
    val framePx = uiState.display.width / previewWidth.coerceAtLeast(1).toFloat()
    // snapped on the full-size layout, as the preview's drag is (a tachometer only draws it smaller)
    val cards = sampleCards(uiState.layout.copy(tachometer = false), uiState.wazeDash)
    return with(density) {
        DashHud.edgeScale(
            item,
            scale,
            uiState.display.width,
            uiState.display.height,
            cards,
            SNAP_GAP.toPx() * framePx,
            SNAP_REACH.toPx() * framePx,
        )
    }
}

@Composable
private fun DiscardDialog(onDiscard: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dash_editor_discard_title)) },
        text = { Text(stringResource(R.string.dash_editor_discard_body)) },
        confirmButton = { TextButton(onClick = onDiscard) { Text(stringResource(R.string.dash_editor_discard)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dash_editor_keep_editing)) } },
    )
}

@Composable
private fun MoreMenu(canReset: Boolean, onReset: () -> Unit, onSaveAsNew: (() -> Unit)?) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.dash_editor_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (onSaveAsNew != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.dash_layout_save_as_new)) },
                    leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    onClick = {
                        open = false
                        onSaveAsNew()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.home_dash_reset_layout)) },
                leadingIcon = { Icon(Icons.Filled.RestartAlt, contentDescription = null) },
                enabled = canReset,
                onClick = {
                    open = false
                    onReset()
                },
            )
        }
    }
}

/**
 * Map & cards first (the look under every card), then one chip per card; a hidden card is still here, so it can be
 * picked and switched back on.
 */
@Composable
private fun CardChips(layout: DashLayout, waze: Boolean, selected: DashItem?, onSelect: (DashItem?) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = selected == null,
            onClick = { onSelect(null) },
            label = { Text(stringResource(R.string.dash_look)) },
            leadingIcon = { Icon(Icons.Filled.Layers, contentDescription = null, Modifier.size(FilterChipDefaults.IconSize)) },
        )
        DashItem.entries.filter { if (waze) it != DashItem.TRAFFIC else it !in WAZE_ONLY }.forEach { item ->
            FilterChip(
                selected = item == selected,
                onClick = { onSelect(item) },
                label = { Text(stringResource(item.label)) },
                leadingIcon = { Icon(item.icon, contentDescription = null, Modifier.size(FilterChipDefaults.IconSize)) },
                trailingIcon = if (item in layout.shown) {
                    null
                } else {
                    {
                        Icon(
                            Icons.Filled.VisibilityOff,
                            contentDescription = stringResource(R.string.dash_card_hidden),
                            Modifier.size(FilterChipDefaults.IconSize),
                        )
                    }
                },
            )
        }
    }
}

/** The picked card's options: Show and Size, then its variants as drawn tiles; switches only for what adds up (trip parts, stats). */
@Composable
@Suppress("LongParameterList", "CyclomaticComplexMethod", "LongMethod") // one block per card
private fun CardOptions(
    item: DashItem,
    uiState: VehicleUiState,
    resize: Resize?,
    onResize: (Resize?) -> Unit,
    edgeScale: (Float?) -> ScaleSnap?,
    onAction: (VehicleUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val layout = uiState.layout
    // each tile draws [item] (the Waze speed card for the limit, which rides on it) with that variant's layout
    val drawn = if (item == DashItem.LIMIT) DashItem.SPEED else item
    val alone = if (item == DashItem.LIMIT) setOf(DashItem.SPEED, DashItem.LIMIT) else setOf(item)
    val thumb: @Composable (DashLayout, Modifier) -> Unit = { variant, m ->
        val cards = sampleCards(variant.copy(shown = alone), uiState.wazeDash, uiState.wazeAlertIcons).copy(reportIcons = null)
        DashCardThumb(uiState.display, cards, drawn, uiState.previewLook, m)
    }
    val rows = buildList<@Composable () -> Unit> {
        add {
            SwitchRow(stringResource(R.string.dash_card_show), stringResource(item.body), item in layout.shown) {
                onAction(VehicleUiAction.SetCardShown(item, it))
            }
        }
        add { SizeRow(item, layout, resize, onResize, edgeScale, onAction) }
        when (item) {
            DashItem.TURN -> add {
                val current = if (layout.turnThen) layout.turnThenSide else null
                VariantRow(
                    R.string.dash_turn_then,
                    listOf(null, ThenSide.LEFT, ThenSide.RIGHT),
                    current,
                    { it.label },
                    { layout.copy(turnThen = it != null, turnThenSide = it ?: layout.turnThenSide) },
                    thumb,
                    supporting = R.string.dash_turn_then_body,
                ) { onAction(VehicleUiAction.SetTurnThen(it != null, it)) }
            }
            DashItem.TRAFFIC -> add {
                VariantRow(R.string.dash_bar_direction, BarDirection.entries, layout.trafficBar, { it.label }, {
                    layout.copy(trafficBar = it)
                }, thumb) { onAction(VehicleUiAction.SetTrafficBar(it)) }
            }
            DashItem.LIMIT -> add {
                VariantRow(R.string.dash_speed_corner, SpeedCorner.entries, layout.speedCorner, { it.label }, {
                    layout.copy(speedCorner = it)
                }, thumb) { onAction(VehicleUiAction.SetSpeedCorner(it)) }
            }
            DashItem.TRIP -> TripPart.entries.forEach { part ->
                add {
                    GroupedRow(
                        stringResource(part.label),
                        trailing = { Switch(checked = part in layout.tripParts, onCheckedChange = null) },
                        onClick = { onAction(VehicleUiAction.SetTripPart(part, part !in layout.tripParts)) },
                    )
                }
            }
            DashItem.STATS -> {
                add {
                    VariantRow(R.string.dash_stat_layout, StatLayout.entries, layout.statLayout, { it.label }, {
                        layout.copy(statLayout = it)
                    }, thumb) { onAction(VehicleUiAction.SetStatLayout(it)) }
                }
                add {
                    SwitchRow(
                        stringResource(R.string.home_dash_stat_units),
                        stringResource(R.string.home_dash_stat_units_body),
                        layout.statUnits,
                    ) { onAction(VehicleUiAction.SetDashStatUnits(it)) }
                }
                DashStat.entries.forEach { stat ->
                    add {
                        GroupedRow(
                            stringResource(stat.label),
                            leading = { Icon(stat.icon, contentDescription = null) },
                            trailing = { Switch(checked = stat in layout.statItems, onCheckedChange = null) },
                            onClick = { onAction(VehicleUiAction.SetDashStat(stat, stat !in layout.statItems)) },
                        )
                    }
                }
            }
            else -> Unit
        }
    }
    GroupedItems(count = rows.size, modifier = modifier) { rows[it]() }
}

/**
 * One option shown as its variants, each tile the card drawn that way (Pixel's widget picker): the rider picks what
 * it looks like, not a word for it.
 */
@Composable
@Suppress("LongParameterList")
private fun <T> VariantRow(
    title: Int,
    options: List<T>,
    selected: T,
    label: (T) -> Int,
    variant: (T) -> DashLayout,
    thumb: @Composable (DashLayout, Modifier) -> Unit,
    supporting: Int? = null,
    onChange: (T) -> Unit,
) {
    Column(Modifier.padding(16.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
        if (supporting != null) {
            Text(
                stringResource(supporting),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { option ->
                val on = option == selected
                val shape = MaterialTheme.shapes.medium
                val colors = MaterialTheme.colorScheme
                Column(
                    Modifier
                        .weight(1f)
                        .clip(shape)
                        .background(if (on) colors.secondaryContainer else colors.surfaceContainerHighest)
                        .border(VARIANT_BORDER, if (on) colors.primary else colors.surfaceContainerHighest, shape)
                        .selectable(selected = on, role = Role.RadioButton, onClick = { onChange(option) })
                        .padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    thumb(variant(option), Modifier.fillMaxWidth().height(VARIANT_H))
                    Text(
                        stringResource(label(option)),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (on) colors.onSecondaryContainer else colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}

private val VARIANT_H = 56.dp
private val VARIANT_BORDER = 2.dp

private val TripPart.label
    get() = when (this) {
        TripPart.TIME -> R.string.dash_trip_time
        TripPart.DISTANCE -> R.string.dash_trip_distance
        TripPart.ARRIVAL -> R.string.dash_trip_arrival
    }

@Composable
private fun SwitchRow(headline: String, supporting: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    GroupedRow(
        headline = headline,
        supporting = supporting,
        trailing = { Switch(checked = checked, onCheckedChange = null) },
        onClick = { onChange(!checked) },
    )
}

/** The slider's size while it is held ([held]), and after release until the saved layout catches up. */
internal data class Resize(val scale: Float, val held: Boolean)

/**
 * The selected card's size. A drag only redraws that card on the preview; the size is saved on release, so the dash
 * isn't redrawn on every step.
 */
@Composable
private fun SizeRow(
    item: DashItem,
    layout: DashLayout,
    resize: Resize?,
    onResize: (Resize?) -> Unit,
    edgeScale: (Float?) -> ScaleSnap?, // null: the drag ended, clear the guides
    onAction: (VehicleUiAction) -> Unit,
) {
    val saved = layout.scales[item] ?: 1f
    val scale = resize?.scale ?: saved
    val haptics = LocalHapticFeedback.current
    val spot = layout.spots[item] ?: DashHud.DEFAULT_SPOTS.getValue(item)
    LaunchedEffect(saved, resize) { if (resize?.held == false && resize.scale == saved) onResize(null) }
    var edgeHit by remember { mutableStateOf<SnapGuides?>(null) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.dash_card_size), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            SizeField(scale) { onAction(VehicleUiAction.PlaceDashCard(item, spot, it)) }
        }
        // drags freely in 1 % steps, held where an edge meets another card, else pulled onto every 50 % (a dot each); a
        // tick for each
        // the state form, the only one that takes a custom track; fed the saved or live size like the value form
        val state = remember { SliderState(scale, 0, DashHud.MIN_SCALE..DashHud.MAX_SCALE) }
        state.value = scale
        Slider(
            state,
            onValueChange = {
                val edge = edgeScale(it)
                val next = edge?.scale ?: snapScale(it)
                val tick = if (edge != null) edge.guides != edgeHit else next != scale && next % ANCHOR == 0f
                if (tick) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                edgeHit = edge?.guides
                if (next != scale) onResize(Resize(next, held = true))
            },
            onValueChangeFinished = {
                edgeHit = null
                edgeScale(null)
                onResize(Resize(scale, held = false))
                onAction(VehicleUiAction.PlaceDashCard(item, spot, scale))
            },
            track = { AnchorTrack(it) },
        )
    }
}

private val ANCHORS = (0..((DashHud.MAX_SCALE - DashHud.MIN_SCALE) / ANCHOR).roundToInt()).map {
    it * ANCHOR / (DashHud.MAX_SCALE - DashHud.MIN_SCALE)
}

/** The standard track with a dot at every 50 %, where the slider pulls the thumb. */
@Composable
private fun AnchorTrack(state: SliderState) {
    val colors = SliderDefaults.colors()
    val at = state.coercedValueAsFraction
    SliderDefaults.Track(
        sliderState = state,
        colors = colors,
        drawStopIndicator = null,
        modifier = Modifier.drawWithContent {
            drawContent()
            val r = TICK_RADIUS.toPx()
            for (f in ANCHORS) {
                if (abs(f - at) < THUMB_CLEAR) continue // the thumb's gap
                val x = (f * size.width).coerceIn(2 * r, size.width - 2 * r)
                drawCircle(if (f < at) colors.activeTickColor else colors.inactiveTickColor, r, Offset(x, size.height / 2))
            }
        },
    )
}

private val TICK_RADIUS = 2.dp
private const val THUMB_CLEAR = 0.03f

/** Typed size in %, applied on Done or when the field loses focus, clamped to the slider's range. */
@Composable
private fun SizeField(scale: Float, onScale: (Float) -> Unit) {
    val shown = (scale * PERCENT).roundToInt().toString()
    var text by remember(shown) { mutableStateOf(shown) }
    val focus = LocalFocusManager.current
    fun commit() {
        val typed = text.toIntOrNull() ?: return run { text = shown }
        val next = (typed / PERCENT.toFloat()).coerceIn(DashHud.MIN_SCALE, DashHud.MAX_SCALE)
        if (next != scale) onScale(next) else text = shown
    }
    OutlinedTextField(
        value = text,
        onValueChange = { new -> text = new.filter(Char::isDigit).take(3) },
        modifier = Modifier.width(112.dp).onFocusChanged { if (!it.isFocused) commit() },
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
        suffix = { Text("%") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
    )
}

private const val PERCENT = 100

private const val ANCHOR = 0.5f
private const val PULL = 0.04f

/** Whole percent, or the nearest 50 % anchor when within 4 % of it. */
internal fun snapScale(raw: Float): Float {
    val anchor = (raw / ANCHOR).roundToInt() * ANCHOR
    return if (abs(raw - anchor) <= PULL) anchor else (raw * PERCENT).roundToInt() / PERCENT.toFloat()
}

private val BarDirection.label
    get() = when (this) {
        BarDirection.HORIZONTAL -> R.string.dash_bar_horizontal
        BarDirection.VERTICAL -> R.string.dash_bar_vertical
    }

/** null: no Then tab. */
private val ThenSide?.label
    get() = when (this) {
        null -> R.string.dash_zoom_off
        ThenSide.LEFT -> R.string.dash_side_left
        ThenSide.RIGHT -> R.string.dash_side_right
    }

private val SpeedCorner.label
    get() = when (this) {
        SpeedCorner.TOP_LEFT -> R.string.dash_corner_top_left
        SpeedCorner.TOP_RIGHT -> R.string.dash_corner_top_right
        SpeedCorner.BOTTOM_LEFT -> R.string.dash_corner_bottom_left
        SpeedCorner.BOTTOM_RIGHT -> R.string.dash_corner_bottom_right
    }

private val StatLayout.label
    get() = when (this) {
        StatLayout.ROW -> R.string.dash_layout_row
        StatLayout.COLUMN -> R.string.dash_layout_column
        StatLayout.GRID -> R.string.dash_layout_grid
    }

@PreviewLightDark
@Composable
private fun DashEditorScreenPreview() {
    NmaxConnectTheme {
        DashEditorScreen(VehicleUiState(dashLoaded = true), onAction = {}, navigateUp = {})
    }
}

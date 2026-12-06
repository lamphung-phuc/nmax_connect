package com.lampp.nmaxconnect.feature.vehicle

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.map.DashMockup
import com.lampp.nmaxconnect.core.map.DashTachometer
import com.lampp.nmaxconnect.core.protocol.tft.DisplayModel
import com.lampp.nmaxconnect.core.settings.DashCardDesign
import com.lampp.nmaxconnect.core.settings.DashLayout
import com.lampp.nmaxconnect.core.settings.DashLook
import com.lampp.nmaxconnect.core.settings.DashPresets
import com.lampp.nmaxconnect.core.settings.MapDashPresets
import com.lampp.nmaxconnect.core.settings.SavedDashLayout
import com.lampp.nmaxconnect.core.settings.TachWindow
import com.lampp.nmaxconnect.core.settings.forDash
import com.lampp.nmaxconnect.core.settings.window
import com.lampp.nmaxconnect.core.settings.withGaugeOf
import kotlin.math.roundToInt

/** Built-in layouts and their names, in gallery order: Waze's dash has its own cards, so its own templates. */
private val WAZE_PRESETS = listOf(
    DashPresets.CITY_RIDE to R.string.dash_layout_city_ride,
    DashPresets.STANDARD to R.string.dash_layout_standard,
    DashPresets.CLASSIC to R.string.dash_layout_classic,
)
private val MAP_PRESETS = listOf(
    MapDashPresets.CITY_RIDE to R.string.dash_layout_city_ride,
    MapDashPresets.CLASSIC to R.string.dash_layout_classic,
)

private fun presets(wazeDash: Boolean) = if (wazeDash) WAZE_PRESETS else MAP_PRESETS

/** A dialog the gallery or the editor has open. */
internal sealed interface LayoutDialog {
    data object Save : LayoutDialog
    data class Rename(val layout: SavedDashLayout) : LayoutDialog
    data class Delete(val layout: SavedDashLayout) : LayoutDialog
}

/**
 * The rider's own layouts, Pixel "Wallpaper & style"-like: an unsaved current layout first (with Save), then the saved
 * ones (Edit / Rename / Delete), then New layout. Tapping one applies it; Edit opens it in the editor, whose Save then
 * updates it.
 */
@Composable
internal fun MyLayouts(
    uiState: VehicleUiState,
    onAction: (VehicleUiAction) -> Unit,
    onDialog: (LayoutDialog) -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val current = uiState.layout
    val active = uiState.active
    val unsaved = if (active != null) active.layout.withGaugeOf(current) != current else presets(uiState.wazeDash).none {
        it.first == current.cards
    }
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (unsaved) {
            item(key = "current") {
                val name = stringResource(R.string.dash_layout_unsaved)
                LayoutThumb(name, current, uiState.display, uiState.previewLook, uiState.wazeAlertIcons, selected = true, onClick = {}) {
                    IconButton(onClick = { onDialog(LayoutDialog.Save) }) {
                        Icon(Icons.Filled.Save, contentDescription = stringResource(R.string.dash_layout_save_title))
                    }
                }
            }
        }
        items(uiState.saved, key = { it.id }) { saved ->
            val selected = saved.id == uiState.activeId && saved.layout.withGaugeOf(current) == current
            val look = saved.layout.look.copy(cardDesign = uiState.look.cardDesign).forPreview(uiState.osmMap)
            LayoutThumb(saved.name, saved.layout, uiState.display, look, uiState.wazeAlertIcons, selected = selected, onClick = {
                onAction(VehicleUiAction.ApplyLayout(saved.layout, saved.id))
            }) {
                SavedMenu(saved, onDialog) {
                    onAction(VehicleUiAction.ApplyLayout(saved.layout, saved.id))
                    onEdit()
                }
            }
        }
        item(key = "new") {
            // a fresh start from what the dash shows, so the editor's Save makes a new layout
            NewLayoutTile(uiState.display) {
                onAction(VehicleUiAction.ApplyLayout(current))
                onEdit()
            }
        }
    }
}

/**
 * The app's built-in layouts, pick-only: Customize dash then edits the picked one into a new layout of the rider's own
 * (never over the template).
 */
@Composable
internal fun TemplateLayouts(uiState: VehicleUiState, onAction: (VehicleUiAction) -> Unit, modifier: Modifier = Modifier) {
    val current = uiState.layout
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(presets(uiState.wazeDash), key = { it.second }) { (layout, name) ->
            val look = uiState.previewLook.copy(zoomButtons = layout.look.zoomButtons)
            LayoutThumb(
                stringResource(name),
                layout.copy(look = look),
                uiState.display,
                look,
                uiState.wazeAlertIcons,
                selected = uiState.activeId == null && layout == current.cards,
                onClick = { onAction(VehicleUiAction.ApplyLayout(layout)) },
            )
        }
    }
}

@Composable
internal fun LayoutThumb(
    name: String,
    layout: DashLayout,
    display: DisplayModel,
    look: DashLook,
    wazeIcons: Map<String, Bitmap>,
    selected: Boolean,
    onClick: () -> Unit,
    /** No cards and a bare map with a map sign: what is picked is the gauge round it, not the layout. */
    blankMap: Boolean = false,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    // a layout's picture leaves the gauge out: the cards are what is picked there
    val worn = (if (blankMap) layout.copy(shown = emptySet()) else layout.copy(tachometer = false)).forDash()
    val tachLabels = if (layout.tachometer) DashTachometer.Labels.of(LocalContext.current) else DashTachometer.Labels.NONE
    val cards = sampleCards(worn, look.cardDesign == DashCardDesign.WAZE, wazeIcons, tachLabels)
    val full = rememberDashRender(display, cards, look.copy(zoomButtons = worn.look.zoomButtons), THUMB_W, blankMap)
    val image = remember(full) { full?.let { cropToCards(it, display) } }
    val border = if (selected) {
        BorderStroke(SELECTED_BORDER, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }
    Column(modifier.width(THUMB_W)) {
        Box(
            Modifier
                .clip(MaterialTheme.shapes.medium)
                .border(border, MaterialTheme.shapes.medium)
                .selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
        ) {
            val shape = Modifier.fillMaxWidth().aspectRatio(display.width / cardsHeight(display))
            if (image == null) {
                Box(shape.background(MaterialTheme.colorScheme.surfaceContainerHigh))
            } else {
                Image(image.asImageBitmap(), contentDescription = null, modifier = shape)
            }
            // the sign sits mid-map: in the gauge's window, or the whole map for Map only
            val window = when {
                !blankMap -> null
                layout.tachometer -> layout.tachStyle.window
                else -> TachWindow(0f, 0f, display.width.toFloat(), cardsHeight(display))
            }
            if (window != null) {
                val bias = { centre: Float, span: Float -> centre / span * 2 - 1 }
                Icon(
                    Icons.Filled.Map,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.align(
                        BiasAlignment(
                            bias(window.x + window.w / 2, display.width.toFloat()),
                            bias(window.y + window.h / 2, cardsHeight(display)),
                        ),
                    ),
                )
            }
            if (selected) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.padding(2.dp).size(16.dp))
                }
            }
        }
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                name,
                style = MaterialTheme.typography.bodyMedium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = THUMB_LABEL_INSET),
            )
            action?.invoke()
        }
    }
}

@Composable
private fun SavedMenu(saved: SavedDashLayout, onDialog: (LayoutDialog) -> Unit, onEdit: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.dash_layout_more, saved.name))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.dash_layout_edit)) },
                leadingIcon = { Icon(Icons.Filled.Tune, contentDescription = null) },
                onClick = {
                    open = false
                    onEdit()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.dash_layout_rename)) },
                leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                onClick = {
                    open = false
                    onDialog(LayoutDialog.Rename(saved))
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_delete)) },
                leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                onClick = {
                    open = false
                    onDialog(LayoutDialog.Delete(saved))
                },
            )
        }
    }
}

/** Same footprint as a thumbnail, so the row keeps its rhythm. */
@Composable
private fun NewLayoutTile(display: DisplayModel, onClick: () -> Unit) {
    val ratio = display.width / cardsHeight(display)
    Column(Modifier.width(THUMB_W)) {
        Surface(
            onClick = onClick,
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().aspectRatio(ratio),
        ) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.Add, contentDescription = null) }
        }
        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
            Text(
                stringResource(R.string.dash_layout_new),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = THUMB_LABEL_INSET),
            )
        }
    }
}

/** The open [dialog]'s content; [defaultName] fills a new layout's name. */
@Composable
@Suppress("LongParameterList") // the dialogs' state, plus the names a new name must not repeat
internal fun LayoutDialogs(
    dialog: LayoutDialog?,
    defaultName: String,
    saved: List<SavedDashLayout>,
    wazeDash: Boolean,
    onAction: (VehicleUiAction) -> Unit,
    onDismiss: () -> Unit,
) {
    // two layouts called "Standard" can't be told apart in the gallery
    val templates = presets(wazeDash).map { stringResource(it.second) }
    fun taken(except: String? = null) = (templates + saved.filter { it.id != except }.map { it.name }).map(::nameKey).toSet()
    when (dialog) {
        null -> Unit
        LayoutDialog.Save -> NameDialog(stringResource(R.string.dash_layout_save_title), defaultName, taken(), onDismiss) {
            onAction(VehicleUiAction.SaveLayout(it))
        }
        is LayoutDialog.Rename ->
            NameDialog(stringResource(R.string.dash_layout_rename), dialog.layout.name, taken(dialog.layout.id), onDismiss) {
                onAction(VehicleUiAction.RenameLayout(dialog.layout.id, it))
            }
        is LayoutDialog.Delete -> AlertDialog(
            onDismissRequest = onDismiss,
            icon = { Icon(Icons.Filled.Delete, contentDescription = null) },
            title = { Text(stringResource(R.string.dash_layout_delete_title, dialog.layout.name)) },
            confirmButton = {
                TextButton(onClick = {
                    onAction(VehicleUiAction.DeleteLayout(dialog.layout.id))
                    onDismiss()
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun NameDialog(title: String, initial: String, taken: Set<String>, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    // the whole name selected, so typing replaces the suggestion
    var name by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val duplicate = nameKey(name.text) in taken
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.dash_layout_name)) },
                isError = duplicate,
                supportingText = if (duplicate) {
                    { Text(stringResource(R.string.dash_layout_name_taken)) }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(name.text)
                    onDismiss()
                },
                enabled = name.text.isNotBlank() && !duplicate,
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private val THUMB_W = 168.dp

/** The dash between its status bar and road bar: the part a layout changes, so thumbnails show only that. */
private fun cardsHeight(display: DisplayModel) = DashMockup.PANEL_H - DashMockup.topH(display) - DashMockup.ROAD_BAR_H

private fun cropToCards(image: Bitmap, display: DisplayModel): Bitmap {
    val scale = image.height / DashMockup.PANEL_H
    val top = (DashMockup.topH(display) * scale).roundToInt()
    return Bitmap.createBitmap(image, 0, top, image.width, (cardsHeight(display) * scale).roundToInt().coerceAtMost(image.height - top))
}

/** Where a thumbnail's name starts; the section headers over the rows line up with it. */
internal val THUMB_LABEL_INSET = 4.dp
private val SELECTED_BORDER = 2.dp

/** How names are compared: "standard " and "Standard" are the same name to a rider. */
private fun nameKey(name: String) = name.trim().lowercase()

/** The layout without its look, as the templates (which keep the current look) are compared. */
// a template's zoom buttons go with its card spots (cards sit clear of them); the rest of the look is the rider's
private val DashLayout.cards get() = copy(look = DashLook(zoomButtons = look.zoomButtons)).withGaugeOf(DashLayout())

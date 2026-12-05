package com.lampp.nmaxconnect.feature.bike

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.OilBarrel
import androidx.compose.material.icons.filled.Opacity
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.maintenance.Garage
import com.lampp.nmaxconnect.core.maintenance.ServiceItem
import com.lampp.nmaxconnect.core.maintenance.ServiceRecord
import com.lampp.nmaxconnect.core.maintenance.label
import com.lampp.nmaxconnect.core.trips.RideMapSource
import com.lampp.nmaxconnect.feature.trips.SAMPLE_TRIPS
import com.lampp.nmaxconnect.feature.trips.TripRow
import com.lampp.nmaxconnect.feature.trips.TripsEmpty
import com.lampp.nmaxconnect.feature.trips.rememberTripDelete
import com.lampp.nmaxconnect.ui.components.AppScaffold
import com.lampp.nmaxconnect.ui.components.GroupedItems
import com.lampp.nmaxconnect.ui.components.GroupedRow
import com.lampp.nmaxconnect.ui.components.HelpSection
import com.lampp.nmaxconnect.ui.components.HelpSheet
import com.lampp.nmaxconnect.ui.components.SectionHeader
import com.lampp.nmaxconnect.ui.components.SwipeToReveal
import com.lampp.nmaxconnect.ui.components.TapToReveal
import com.lampp.nmaxconnect.ui.components.sectionHeader
import com.lampp.nmaxconnect.ui.theme.AppMotion
import com.lampp.nmaxconnect.ui.theme.NmaxConnectTheme
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.launch

@Composable
fun BikeRoute(
    onOpenService: (ServiceItem) -> Unit,
    onOpenTrip: (Long) -> Unit,
    onOpenTrips: () -> Unit,
    onOpenMaintenance: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: BikeViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    BikeScreen(uiState, viewModel::onAction, onOpenService, onOpenTrip, onOpenTrips, onOpenMaintenance, modifier, viewModel.maps)
}

@Composable
fun BikeScreen(
    uiState: BikeUiState,
    onAction: (BikeUiAction) -> Unit,
    onOpenService: (ServiceItem) -> Unit,
    onOpenTrip: (Long) -> Unit,
    onOpenTrips: () -> Unit,
    onOpenMaintenance: () -> Unit,
    modifier: Modifier = Modifier,
    /** Draws the newest ride's map; none in previews. */
    maps: RideMapSource? = null,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current

    fun reset(row: ServiceRow, odoKm: Double) {
        val record = ServiceRecord(odoKm, LocalDate.now().toEpochDay())
        onAction(BikeUiAction.AddRecord(row.item, record))
        scope.launch {
            snackbarHostState.showUndo(
                resources.getString(R.string.bike_service_reset_done, resources.getString(row.item.label), km(odoKm)),
                resources.getString(R.string.action_undo),
            ) { onAction(BikeUiAction.RemoveRecord(row.item, record)) }
        }
    }

    val deleteTrip = rememberTripDelete(
        snackbarHostState,
        delete = { onAction(BikeUiAction.DeleteTrip(it)) },
        restore = { onAction(BikeUiAction.RestoreTrip(it)) },
    )

    var showHelp by rememberSaveable { mutableStateOf(false) }
    var grid by rememberSaveable { mutableStateOf(false) }
    if (showHelp) HelpSheet(listOf(HelpSection(null, bikeHelpTopics)), onDismiss = { showHelp = false })
    AppScaffold(
        title = stringResource(R.string.tab_bike),
        modifier = modifier,
        snackbarHostState = snackbarHostState,
        onHelp = { showHelp = true },
        loading = !uiState.loaded,
    ) {
        item(key = "header-service") {
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.animateItem()) {
                SectionHeader(stringResource(R.string.bike_section_service), Modifier.weight(1f))
                IconButton(onClick = { grid = !grid }) {
                    Icon(
                        if (grid) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView,
                        contentDescription = stringResource(if (grid) R.string.bike_service_show_list else R.string.bike_service_show_grid),
                    )
                }
            }
        }
        item(key = "services") {
            val onReset = { row: ServiceRow -> uiState.odoKm?.let { odo -> { reset(row, odo) } } }
            ServiceSection(uiState, grid, onOpenService, onReset, onOpenMaintenance, Modifier.animateItem())
        }

        sectionHeader(R.string.trips_title)
        if (uiState.loaded) {
            item(key = "trips") {
                if (uiState.trips.isEmpty()) {
                    TripsEmpty(Modifier.animateItem())
                } else {
                    val recent = uiState.trips.take(RECENT_TRIPS)
                    GroupedItems(recent.size + 1, Modifier.animateItem()) { i ->
                        recent.getOrNull(i)?.let {
                            TripRow(it, onClick = { onOpenTrip(it.startMs) }, onDelete = { deleteTrip(it) }, maps = maps.takeIf { i == 0 })
                        }
                            ?: GroupedRow(
                                stringResource(R.string.trips_all),
                                trailing = { Text(uiState.trips.size.toString(), style = MaterialTheme.typography.labelLarge) },
                                onClick = onOpenTrips,
                            )
                    }
                }
            }
        }
    }
}

/** Maintenance: the ODO, then every part, as a grouped list or a 2-column grid, closed by the All maintenance row. */
@Composable
private fun ServiceSection(
    uiState: BikeUiState,
    grid: Boolean,
    onOpenService: (ServiceItem) -> Unit,
    onReset: (ServiceRow) -> (() -> Unit)?,
    onOpenMaintenance: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val changes = uiState.services.sumOf { it.history.size }
    AnimatedContent(grid, modifier, transitionSpec = { AppMotion.fadeThrough() }, label = "serviceView") { asGrid ->
        if (asGrid) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // null is the ODO's cell, first in the grid.
                (listOf(null) + uiState.services).chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.height(IntrinsicSize.Max)) {
                        pair.forEach { row ->
                            val cell = Modifier.weight(1f).fillMaxHeight()
                            if (row == null) OdometerTile(uiState.odoKm, cell)
                            else ServiceTile(row, { onOpenService(row.item) }, onReset(row), cell)
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    AllMaintenanceRow(changes, onOpenMaintenance)
                }
            }
        } else {
            // The ODO heads the list: every row's km left is counted from it.
            GroupedItems(uiState.services.size + 2) { i ->
                if (i == 0) return@GroupedItems OdometerContent(uiState.odoKm)
                val row = uiState.services.getOrNull(i - 1) ?: return@GroupedItems AllMaintenanceRow(changes, onOpenMaintenance)
                ServiceCard(row = row, onClick = { onOpenService(row.item) }, onReset = onReset(row))
            }
        }
    }
}

/** Closes the maintenance group like "All rides" closes the riding log: every part's logged changes, and how many. */
@Composable
private fun AllMaintenanceRow(changes: Int, onClick: () -> Unit) {
    GroupedRow(
        stringResource(R.string.maintenance_all),
        trailing = { Text(changes.toString(), style = MaterialTheme.typography.labelLarge) },
        onClick = onClick,
    )
}

/** Undo snackbar; a newer one replaces any still showing. */
internal suspend fun SnackbarHostState.showUndo(message: String, undoLabel: String, undo: () -> Unit) {
    currentSnackbarData?.dismiss()
    if (showSnackbar(message, undoLabel, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) undo()
}

@Composable
internal fun OdometerCard(odoKm: Double?, modifier: Modifier = Modifier) {
    GroupedItems(1, modifier) { OdometerContent(odoKm) }
}

@Composable
private fun OdometerContent(odoKm: Double?) {
    Column(Modifier.padding(16.dp)) {
        Text(
            stringResource(R.string.bike_section_odo),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = odoKm?.let { stringResource(R.string.bike_km, km(it)) } ?: stringResource(R.string.bike_odo_none_title),
            style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
        )
        if (odoKm == null) {
            Text(
                stringResource(R.string.bike_odo_none_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Two-line list item: icon, name and km left, then a bar from the last change (or 0 km) to the next one. Tap opens its
 * history and settings; a small reset icon at the end hints at the swipe that opens Reset ([onReset]; no hint while the
 * ODO is unknown, [onReset] null).
 */
@Composable
internal fun ServiceCard(row: ServiceRow, onClick: () -> Unit, onReset: (() -> Unit)?) {
    if (onReset == null) return ServiceListItem(row, onClick)
    val label = stringResource(row.item.label)
    SwipeToReveal(
        icon = Icons.Filled.RestartAlt,
        label = stringResource(R.string.action_reset),
        actionDescription = stringResource(R.string.bike_service_reset, label),
        revealDescription = stringResource(R.string.bike_service_reset_show, label),
        // Not destructive (there's Undo), so tonal, not error.
        containerColor = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        onAction = onReset,
        onClick = onClick,
    ) { click -> ServiceListItem(row, click) }
}

@Composable
private fun ServiceListItem(row: ServiceRow, onClick: () -> Unit) {
    ListItem(
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(row.item.label), modifier = Modifier.weight(1f))
                ServiceStatusText(row)
            }
        },
        supportingContent = { ServiceProgress(row.progress, row.overdue, Modifier.padding(top = 8.dp)) },
        leadingContent = { ServiceIcon(row.item, row.overdue) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        // TalkBack: "double-tap to open history", not just "double-tap to activate".
        modifier = Modifier.clickable(onClickLabel = stringResource(R.string.service_history_open), onClick = onClick),
    )
}

@Composable
private fun OdometerTile(odoKm: Double?, modifier: Modifier = Modifier) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier) {
        OdometerContent(odoKm)
    }
}

/**
 * Grid view: icon with the name and km left beside it. The list's reset hint sits at the end; tapping it grows Reset
 * over the tile.
 */
@Composable
private fun ServiceTile(row: ServiceRow, onClick: () -> Unit, onReset: (() -> Unit)?, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.large, color = scheme.surfaceContainerLow, modifier = modifier) {
        if (onReset == null) {
            ServiceTileContent(row, onClick)
        } else {
            val label = stringResource(row.item.label)
            TapToReveal(
                icon = Icons.Filled.RestartAlt,
                label = stringResource(R.string.action_reset),
                actionDescription = stringResource(R.string.bike_service_reset, label),
                revealDescription = stringResource(R.string.bike_service_reset_show, label),
                containerColor = scheme.secondaryContainer,
                contentColor = scheme.onSecondaryContainer,
                onAction = onReset,
                onClick = onClick,
            ) { click -> ServiceTileContent(row, click) }
        }
    }
}

@Composable
private fun ServiceTileContent(row: ServiceRow, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxSize()
            .clickable(onClickLabel = stringResource(R.string.service_history_open), onClick = onClick)
            .padding(start = 12.dp, top = 16.dp, end = 4.dp, bottom = 16.dp),
    ) {
        ServiceIcon(row.item, row.overdue)
        Column(Modifier.padding(start = 12.dp)) {
            Text(
                stringResource(row.item.label),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // A half-width tile: shrink "Còn 10.592 km" rather than wrap it.
            ServiceStatusText(row, TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = MaterialTheme.typography.labelLarge.fontSize))
        }
    }
}

@Composable
internal fun ServiceIcon(item: ServiceItem, overdue: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(40.dp)
            .background(if (overdue) scheme.errorContainer else scheme.secondaryContainer, CircleShape),
    ) {
        Icon(item.icon, contentDescription = null, tint = if (overdue) scheme.onErrorContainer else scheme.onSecondaryContainer)
    }
}

@Composable
private fun ServiceStatusText(row: ServiceRow, autoSize: TextAutoSize? = null) {
    Text(
        text = when {
            row.overdue -> stringResource(R.string.bike_service_overdue_badge)
            row.kmLeft != null -> stringResource(R.string.bike_service_left, km(row.kmLeft))
            else -> stringResource(R.string.bike_service_every, km(row.intervalKm.toDouble()))
        },
        style = MaterialTheme.typography.labelLarge,
        color = if (row.overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = if (autoSize != null) 1 else Int.MAX_VALUE,
        autoSize = autoSize,
    )
}

/** Bar with the current ODO as a dot; no dot while the ODO is unknown. */
@Composable
internal fun ServiceProgress(progress: Float?, overdue: Boolean, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val color = if (overdue) scheme.error else scheme.primary
    Layout(
        modifier = modifier,
        content = {
            LinearProgressIndicator(
                progress = { progress ?: 0f },
                color = color,
                trackColor = scheme.surfaceContainerHighest,
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
            if (progress != null) {
                Box(Modifier.size(16.dp).border(4.dp, scheme.surfaceContainerLow, CircleShape).background(color, CircleShape))
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val track = measurables[0].measure(Constraints.fixedWidth(width))
        val dot = measurables.getOrNull(1)?.measure(Constraints())
        val height = dot?.height ?: 16.dp.roundToPx()
        layout(width, height) {
            track.place(0, (height - track.height) / 2)
            dot?.place(((width * (progress ?: 0f)).roundToInt() - dot.width / 2).coerceIn(0, width - dot.width), 0)
        }
    }
}

@Composable
internal fun ServiceSettingsDialog(
    row: ServiceRow,
    odoKm: Double?,
    onDismiss: () -> Unit,
    onSave: (lastChangeKm: Double, intervalKm: Int) -> Unit,
) {
    var interval by rememberSaveable { mutableStateOf(row.intervalKm.toString()) }
    var lastChange by rememberSaveable { mutableStateOf(row.lastChangeKm.roundToLong().toString()) }
    val intervalValue = interval.toIntOrNull()?.takeIf { it in 100..100_000 }
    // A change can't be ahead of the bike's own odometer.
    val lastChangeValue = lastChange.toLongOrNull()?.takeIf { odoKm == null || it <= odoKm.roundToLong() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(row.item.label)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                KmField(interval, { interval = it }, R.string.bike_service_every_label, isError = intervalValue == null)
                KmField(lastChange, { lastChange = it }, R.string.bike_service_changed_at_label, isError = lastChangeValue == null)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(lastChangeValue!!.toDouble(), intervalValue!!) },
                enabled = lastChangeValue != null && intervalValue != null,
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun KmField(value: String, onValueChange: (String) -> Unit, label: Int, isError: Boolean) {
    var field by remember { mutableStateOf(TextFieldValue(value)) }
    var selectAll by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = field,
        onValueChange = {
            val digits = it.text.filter(Char::isDigit).take(7)
            // The tap that focuses the field also drops the cursor; keep the whole value selected so typing replaces it.
            field = if (selectAll && digits == field.text) {
                field.copy(selection = TextRange(0, digits.length))
            } else {
                TextFieldValue(digits, TextRange(minOf(it.selection.start, digits.length), minOf(it.selection.end, digits.length)))
            }
            selectAll = false
            onValueChange(digits)
        },
        label = { Text(stringResource(label)) },
        isError = isError,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.onFocusChanged { focus ->
            selectAll = focus.isFocused
            if (focus.isFocused) field = field.copy(selection = TextRange(0, field.text.length))
        },
    )
}

internal val ServiceItem.icon: ImageVector
    get() = when (this) {
        ServiceItem.ENGINE_OIL -> Icons.Filled.OilBarrel
        ServiceItem.GEAR_OIL -> Icons.Filled.Opacity
        ServiceItem.AIR_FILTER -> Icons.Filled.FilterAlt
        ServiceItem.CVT_BELT -> Icons.Filled.AllInclusive
        ServiceItem.SPARK_PLUG -> Icons.Filled.Bolt
    }

private const val RECENT_TRIPS = 3

internal fun km(value: Double) = "%,d".format(value.roundToLong())

@PreviewLightDark
@Composable
private fun BikeScreenPreview() {
    val garage = Garage(
        odoKm = 12_480.0,
        history = mapOf(
            ServiceItem.ENGINE_OIL to listOf(ServiceRecord(10_200.0)),
            ServiceItem.GEAR_OIL to listOf(ServiceRecord(3_000.0)),
        ),
    )
    NmaxConnectTheme {
        BikeScreen(bikeUiState(garage, SAMPLE_TRIPS), onAction = {
        }, onOpenService = {}, onOpenTrip = {}, onOpenTrips = {}, onOpenMaintenance = {})
    }
}

@PreviewLightDark
@Composable
private fun BikeScreenEmptyPreview() {
    NmaxConnectTheme {
        BikeScreen(bikeUiState(Garage()), onAction = {}, onOpenService = {}, onOpenTrip = {}, onOpenTrips = {}, onOpenMaintenance = {})
    }
}

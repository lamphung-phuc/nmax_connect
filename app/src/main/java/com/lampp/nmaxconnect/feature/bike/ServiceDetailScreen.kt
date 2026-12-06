package com.lampp.nmaxconnect.feature.bike

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.maintenance.Garage
import com.lampp.nmaxconnect.core.maintenance.ServiceItem
import com.lampp.nmaxconnect.core.maintenance.ServiceRecord
import com.lampp.nmaxconnect.core.maintenance.label
import com.lampp.nmaxconnect.ui.components.AppScaffold
import com.lampp.nmaxconnect.ui.components.EmptyState
import com.lampp.nmaxconnect.ui.components.GroupedItems
import com.lampp.nmaxconnect.ui.components.SwipeToReveal
import com.lampp.nmaxconnect.ui.components.sectionHeader
import com.lampp.nmaxconnect.ui.theme.NmaxConnectTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

@Composable
fun ServiceDetailRoute(item: ServiceItem, navigateUp: () -> Unit, viewModel: BikeViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ServiceDetailScreen(uiState, item, viewModel::onAction, navigateUp)
}

/** One part: where it stands, logging a change now, and every change logged, newest first. */
@Composable
fun ServiceDetailScreen(
    uiState: BikeUiState,
    item: ServiceItem,
    onAction: (BikeUiAction) -> Unit,
    navigateUp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val row = uiState.services.first { it.item == item }
    var editing by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current

    fun undoable(message: String, undo: BikeUiAction) {
        scope.launch { snackbarHostState.showUndo(message, resources.getString(R.string.action_undo)) { onAction(undo) } }
    }

    fun logChange(odoKm: Double) {
        val record = ServiceRecord(odoKm, LocalDate.now().toEpochDay())
        onAction(BikeUiAction.AddRecord(item, record))
        undoable(
            resources.getString(R.string.bike_service_reset_done, resources.getString(item.label), km(odoKm)),
            BikeUiAction.RemoveRecord(item, record),
        )
    }

    AppScaffold(
        title = stringResource(item.label),
        modifier = modifier,
        navigateUp = navigateUp,
        snackbarHostState = snackbarHostState,
    ) {
        item(key = "status") { ServiceStatus(row, onEdit = { editing = true }, Modifier.animateItem().padding(top = 8.dp)) }
        item(key = "log") {
            Button(
                onClick = { uiState.odoKm?.let(::logChange) },
                enabled = uiState.odoKm != null,
                modifier = Modifier.animateItem().fillMaxWidth().padding(top = 16.dp),
            ) {
                Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(
                    uiState.odoKm?.let { stringResource(R.string.service_log_change_at, km(it)) }
                        ?: stringResource(R.string.service_log_change),
                )
            }
        }

        sectionHeader(R.string.service_history_section)
        // Until the saved log is read every part looks empty; don't flash the empty state.
        if (!uiState.loaded) return@AppScaffold
        if (row.history.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    icon = Icons.Filled.History,
                    title = stringResource(R.string.service_history_empty_title),
                    body = stringResource(R.string.service_history_empty_body),
                    modifier = Modifier.animateItem(),
                )
            }
        } else {
            item(key = "history") {
                GroupedItems(row.history.size, Modifier.animateItem()) { i ->
                    val index = row.history.lastIndex - i
                    val record = row.history[index]
                    HistoryRow(record, previousKm = row.history.getOrNull(index - 1)?.odoKm, onRemove = {
                        onAction(BikeUiAction.RemoveRecord(item, record))
                        undoable(resources.getString(R.string.service_removed, km(record.odoKm)), BikeUiAction.AddRecord(item, record))
                    })
                }
            }
        }
    }

    if (editing) {
        ServiceSettingsDialog(row, uiState.odoKm, onDismiss = { editing = false }) { lastChangeKm, interval ->
            onAction(BikeUiAction.SaveSettings(item, lastChangeKm, interval))
            editing = false
        }
    }
}

/** Km left as the headline, the same bar as the Bike tab, then the interval and where the next change falls. */
@Composable
private fun ServiceStatus(row: ServiceRow, onEdit: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    GroupedItems(1, modifier) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = when {
                        row.kmLeft == null -> stringResource(R.string.bike_odo_none_title)
                        row.overdue -> stringResource(R.string.service_overdue_by, km(-row.kmLeft))
                        else -> stringResource(R.string.bike_service_left, km(row.kmLeft))
                    },
                    style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
                    color = if (row.overdue) scheme.error else scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onEdit, modifier = Modifier.offset(x = 12.dp)) {
                    Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.bike_service_edit))
                }
            }
            ServiceProgress(row.progress, row.overdue, Modifier.padding(top = 8.dp))
            Text(
                stringResource(R.string.service_next_at, km(row.intervalKm.toDouble()), km(row.lastChangeKm + row.intervalKm)),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/**
 * Km of the change, then its date (when known) and how far it came after the one before. With [part] (the all-parts
 * list) the part's icon and name lead and the km moves into the details; [onClick] then opens that part. A small red
 * bin at the end opens Delete, like a ride in the riding log ([onRemove]).
 */
@Composable
internal fun HistoryRow(
    record: ServiceRecord,
    previousKm: Double?,
    onRemove: () -> Unit,
    part: ServiceItem? = null,
    onClick: (() -> Unit)? = null,
) {
    val kmText = stringResource(R.string.bike_km, km(record.odoKm))
    val details = listOfNotNull(
        kmText.takeIf { part != null },
        record.epochDay?.let { LocalDate.ofEpochDay(it).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) },
        previousKm?.let { stringResource(R.string.service_after_previous, km(record.odoKm - it)) },
    )
    // Keyed by change: rows are positional, and an open Delete mustn't carry over to the change that moves up.
    key(part, record) {
        SwipeToReveal(
            icon = Icons.Filled.Delete,
            label = stringResource(R.string.action_delete),
            actionDescription = stringResource(R.string.service_remove, km(record.odoKm)),
            revealDescription = stringResource(R.string.trip_delete_show),
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            onAction = onRemove,
            onClick = onClick ?: {},
        ) { click ->
            ListItem(
                headlineContent = {
                    if (part != null) {
                        Text(stringResource(part.label))
                    } else {
                        Text(kmText, style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"))
                    }
                },
                supportingContent = details.takeIf { it.isNotEmpty() }?.let { { Text(it.joinToString(" · ")) } },
                leadingContent = part?.let { { ServiceIcon(it) } },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                // Always tappable: a tap closes an open Delete; with [onClick] it opens the part too.
                modifier = Modifier.clickable(
                    onClickLabel = onClick?.let { stringResource(R.string.service_history_open) },
                    onClick = click,
                ),
            )
        }
    }
}

@PreviewLightDark
@Composable
private fun ServiceDetailPreview() {
    val today = LocalDate.of(2026, 10, 31).toEpochDay()
    val garage = Garage(
        odoKm = 12_480.0,
        history = mapOf(
            ServiceItem.ENGINE_OIL to listOf(
                ServiceRecord(4_100.0),
                ServiceRecord(7_150.0, today - 120),
                ServiceRecord(10_200.0, today - 45),
            ),
        ),
    )
    NmaxConnectTheme { ServiceDetailScreen(bikeUiState(garage), ServiceItem.ENGINE_OIL, onAction = {}, navigateUp = {}) }
}

@PreviewLightDark
@Composable
private fun ServiceDetailEmptyPreview() {
    NmaxConnectTheme { ServiceDetailScreen(bikeUiState(Garage()), ServiceItem.CVT_BELT, onAction = {}, navigateUp = {}) }
}

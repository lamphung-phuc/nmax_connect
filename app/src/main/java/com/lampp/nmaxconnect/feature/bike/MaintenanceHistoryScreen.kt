package com.lampp.nmaxconnect.feature.bike

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.maintenance.Garage
import com.lampp.nmaxconnect.core.maintenance.ServiceItem
import com.lampp.nmaxconnect.core.maintenance.ServiceRecord
import com.lampp.nmaxconnect.ui.components.AppScaffold
import com.lampp.nmaxconnect.ui.components.EmptyState
import com.lampp.nmaxconnect.ui.components.GroupedItems
import com.lampp.nmaxconnect.ui.theme.NmaxConnectTheme
import java.time.LocalDate
import kotlinx.coroutines.launch

@Composable
fun MaintenanceHistoryRoute(onOpenService: (ServiceItem) -> Unit, navigateUp: () -> Unit, viewModel: BikeViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    MaintenanceHistoryScreen(uiState, viewModel::onAction, onOpenService, navigateUp)
}

/** One logged change of one part, with the km of that part's change before it. */
internal data class PartChange(val item: ServiceItem, val record: ServiceRecord, val previousKm: Double?)

/** Every part's changes in one list, highest km (newest) first. */
internal fun allChanges(services: List<ServiceRow>): List<PartChange> = services
    .flatMap { row -> row.history.mapIndexed { i, record -> PartChange(row.item, record, row.history.getOrNull(i - 1)?.odoKm) } }
    .sortedByDescending { it.record.odoKm }

/** Every change logged for every part, newest first; a tap opens the part, the bin removes the change (with Undo). */
@Composable
fun MaintenanceHistoryScreen(
    uiState: BikeUiState,
    onAction: (BikeUiAction) -> Unit,
    onOpenService: (ServiceItem) -> Unit,
    navigateUp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val changes = allChanges(uiState.services)

    AppScaffold(
        title = stringResource(R.string.maintenance_all),
        modifier = modifier,
        navigateUp = navigateUp,
        snackbarHostState = snackbarHostState,
        loading = !uiState.loaded,
    ) {
        if (changes.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    icon = Icons.Filled.History,
                    title = stringResource(R.string.service_history_empty_title),
                    body = stringResource(R.string.service_history_empty_body),
                    modifier = Modifier.animateItem(),
                )
            }
        } else {
            item(key = "changes") {
                GroupedItems(changes.size, Modifier.animateItem()) { i ->
                    val change = changes[i]
                    HistoryRow(
                        change.record,
                        previousKm = change.previousKm,
                        part = change.item,
                        onClick = { onOpenService(change.item) },
                        onRemove = {
                            onAction(BikeUiAction.RemoveRecord(change.item, change.record))
                            scope.launch {
                                snackbarHostState.showUndo(
                                    resources.getString(R.string.service_removed, km(change.record.odoKm)),
                                    resources.getString(R.string.action_undo),
                                ) { onAction(BikeUiAction.AddRecord(change.item, change.record)) }
                            }
                        },
                    )
                }
            }
        }
    }
}

@PreviewLightDark
@Composable
private fun MaintenanceHistoryPreview() {
    val today = LocalDate.of(2026, 10, 31).toEpochDay()
    val garage = Garage(
        odoKm = 12_480.0,
        history = mapOf(
            ServiceItem.ENGINE_OIL to listOf(ServiceRecord(7_150.0, today - 120), ServiceRecord(10_200.0, today - 45)),
            ServiceItem.SPARK_PLUG to listOf(ServiceRecord(8_000.0, today - 90)),
        ),
    )
    NmaxConnectTheme { MaintenanceHistoryScreen(bikeUiState(garage), onAction = {}, onOpenService = {}, navigateUp = {}) }
}

@PreviewLightDark
@Composable
private fun MaintenanceHistoryEmptyPreview() {
    NmaxConnectTheme { MaintenanceHistoryScreen(bikeUiState(Garage()), onAction = {}, onOpenService = {}, navigateUp = {}) }
}

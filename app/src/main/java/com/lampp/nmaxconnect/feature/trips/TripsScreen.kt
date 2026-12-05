package com.lampp.nmaxconnect.feature.trips

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.trips.RideMapSource
import com.lampp.nmaxconnect.core.trips.Trip
import com.lampp.nmaxconnect.feature.bike.showUndo
import com.lampp.nmaxconnect.ui.components.AppScaffold
import com.lampp.nmaxconnect.ui.components.EmptyState
import com.lampp.nmaxconnect.ui.components.GroupedRow
import com.lampp.nmaxconnect.ui.components.SwipeToReveal
import com.lampp.nmaxconnect.ui.theme.GroupedListShapes
import com.lampp.nmaxconnect.ui.theme.NmaxConnectTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

@Composable
fun TripsRoute(onOpenTrip: (Long) -> Unit, navigateUp: () -> Unit, viewModel: TripsViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    TripsScreen(uiState, viewModel::onAction, onOpenTrip, navigateUp, maps = viewModel.maps)
}

/** Every logged ride, newest first, each with its map ([maps]; none in previews); swipe one to the start to delete it. */
@Composable
fun TripsScreen(
    uiState: TripsUiState,
    onAction: (TripsUiAction) -> Unit,
    onOpenTrip: (Long) -> Unit,
    navigateUp: () -> Unit,
    modifier: Modifier = Modifier,
    maps: RideMapSource? = null,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var shown by rememberSaveable { mutableIntStateOf(TRIPS_PAGE) }
    val onDelete = rememberTripDelete(snackbarHostState, { onAction(TripsUiAction.Delete(it)) }, { onAction(TripsUiAction.Restore(it)) })
    AppScaffold(
        title = stringResource(R.string.trips_title),
        modifier = modifier,
        navigateUp = navigateUp,
        snackbarHostState = snackbarHostState,
    ) {
        if (!uiState.loaded) return@AppScaffold
        if (uiState.trips.isEmpty()) {
            item(key = "empty") { TripsEmpty(Modifier.animateItem()) }
        } else {
            // One group like the Bike tab's log, but one lazy item per ride so only the maps on screen are loaded; a page of
            // rides at a time, closed by Load more (or, once every ride shows, a plain "all loaded" row).
            val visible = uiState.trips.take(shown)
            val count = visible.size + 1
            itemsIndexed(visible, key = { _, trip -> trip.startMs }) { index, trip ->
                TripsGroupItem(index, count, Modifier.animateItem()) {
                    TripRow(trip, onClick = { onOpenTrip(trip.startMs) }, onDelete = { onDelete(trip) }, maps = maps)
                }
            }
            item(key = "more") {
                TripsGroupItem(visible.size, count, Modifier.animateItem()) {
                    if (visible.size < uiState.trips.size) {
                        GroupedRow(
                            stringResource(R.string.trips_load_more),
                            leading = { Icon(Icons.Filled.ExpandMore, contentDescription = null) },
                            onClick = { shown += TRIPS_PAGE },
                        )
                    } else {
                        GroupedRow(
                            stringResource(R.string.trips_all_loaded),
                            leading = { Icon(Icons.Filled.Done, contentDescription = null) },
                            trailing = { Text(uiState.trips.size.toString(), style = MaterialTheme.typography.labelLarge) },
                        )
                    }
                }
            }
        }
    }
}

/** One row of the All rides group: its place sets its corners, rows after the first sit 2 dp apart. */
@Composable
private fun TripsGroupItem(index: Int, count: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        shape = GroupedListShapes.forIndex(index, count),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.padding(top = if (index == 0) 0.dp else 2.dp),
        content = content,
    )
}

private const val TRIPS_PAGE = 10

@Composable
internal fun TripsEmpty(modifier: Modifier = Modifier) {
    EmptyState(
        icon = Icons.Filled.Route,
        title = stringResource(R.string.trips_empty_title),
        body = stringResource(R.string.trips_empty_body),
        modifier = modifier,
    )
}

/** Deletes a ride at once, with an Undo snackbar. */
@Composable
internal fun rememberTripDelete(snackbarHostState: SnackbarHostState, delete: (Trip) -> Unit, restore: (Trip) -> Unit): (Trip) -> Unit {
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    return { trip ->
        delete(trip)
        scope.launch {
            val message = resources.getString(R.string.trip_deleted)
            snackbarHostState.showUndo(message, resources.getString(R.string.action_undo)) { restore(trip) }
        }
    }
}

/**
 * The ride's map when [maps] is given, then start date and time, then distance · time · average speed. With [onDelete],
 * a small red bin at the end of the details hints at the swipe: swiping them to the start, or tapping the bin, opens a
 * Delete button there (a tap on it deletes; a tap on the row or a swipe back closes it). The map stays put.
 */
@Composable
internal fun TripRow(trip: Trip, onClick: () -> Unit, onDelete: (() -> Unit)? = null, maps: RideMapSource? = null) {
    Column {
        maps?.let { RideMapPreview(trip, it, onClick, Modifier.fillMaxWidth().height(PREVIEW_MAP_HEIGHT)) }
        if (onDelete == null) {
            TripRowText(trip, onClick)
        } else {
            // Keyed by ride: rows are positional, and an open state mustn't carry over to the ride that moves up.
            key(trip.startMs) {
                SwipeToReveal(
                    icon = Icons.Filled.Delete,
                    label = stringResource(R.string.action_delete),
                    actionDescription = stringResource(R.string.trip_delete),
                    revealDescription = stringResource(R.string.trip_delete_show),
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    onAction = onDelete,
                    onClick = onClick,
                ) { click -> TripRowText(trip, click) }
            }
        }
    }
}

@Composable
private fun TripRowText(trip: Trip, onClick: () -> Unit) {
    GroupedRow(
        headline = tripStart(trip),
        supporting = listOf(km(trip.distanceKm), duration(trip.durationMs), speed(trip.avgSpeedKmh)).joinToString(" · "),
        leading = {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
            ) {
                Icon(Icons.Filled.Route, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        },
        onClick = onClick,
    )
}

/** Home's last ride: its map ([maps]; none in previews), the date, then distance, time and average speed as large numbers. */
@Composable
fun LastTripCard(trip: Trip, onClick: () -> Unit, modifier: Modifier = Modifier, maps: RideMapSource? = null) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column {
            maps?.let { RideMapPreview(trip, it, onClick, Modifier.fillMaxWidth().height(PREVIEW_MAP_HEIGHT)) }
            Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp)) {
                Text(tripStart(trip), style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(top = 16.dp)) {
                    Stat(R.string.trip_distance, km(trip.distanceKm), Modifier.weight(1f))
                    Stat(R.string.trip_total_time, duration(trip.durationMs), Modifier.weight(1f))
                    Stat(R.string.trip_avg_speed, speed(trip.avgSpeedKmh, decimals = 0), Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun Stat(label: Int, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"), maxLines = 1)
        Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val PREVIEW_MAP_HEIGHT = 160.dp

internal fun tripStart(trip: Trip): String = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
    .format(Instant.ofEpochMilli(trip.startMs).atZone(ZoneId.systemDefault()))

@Composable
internal fun km(value: Double) = stringResource(R.string.trip_km, "%,.1f".format(value))

@Composable
internal fun speed(kmh: Double?, decimals: Int = 1) = kmh?.let { stringResource(R.string.trip_kmh, "%.${decimals}f".format(it)) } ?: "–"

@Composable
internal fun duration(ms: Long): String {
    val minutes = ms / 60_000
    return if (minutes < 60) stringResource(R.string.trip_min, minutes) else stringResource(R.string.trip_h_min, minutes / 60, minutes % 60)
}

internal val SAMPLE_TRIPS = listOf(
    Trip(1_777_966_020_000, 1_777_966_860_000, 175.0, 178.9, 3.8, 780_000, 41),
    Trip(1_777_880_000_000, 1_777_882_700_000, 160.2, 175.0, 14.6, 2_400_000, 58),
)

@PreviewLightDark
@Composable
private fun TripsScreenPreview() {
    NmaxConnectTheme { TripsScreen(TripsUiState(loaded = true, trips = SAMPLE_TRIPS), onAction = {}, onOpenTrip = {}, navigateUp = {}) }
}

@PreviewLightDark
@Composable
private fun TripsScreenEmptyPreview() {
    NmaxConnectTheme { TripsScreen(TripsUiState(loaded = true), onAction = {}, onOpenTrip = {}, navigateUp = {}) }
}

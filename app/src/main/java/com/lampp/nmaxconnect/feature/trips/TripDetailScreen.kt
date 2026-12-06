package com.lampp.nmaxconnect.feature.trips

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.trips.RideMapSource
import com.lampp.nmaxconnect.core.trips.Trip
import com.lampp.nmaxconnect.ui.components.AppScaffold
import com.lampp.nmaxconnect.ui.components.GroupedItems
import com.lampp.nmaxconnect.ui.components.sectionHeader
import com.lampp.nmaxconnect.ui.theme.NmaxConnectTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

@Composable
fun TripDetailRoute(startMs: Long, navigateUp: () -> Unit, viewModel: TripsViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK)) { uris ->
        if (uris.isNotEmpty()) viewModel.onAction(TripsUiAction.AddPhotos(startMs, uris))
    }
    // Before Android 10 the gallery needs this; the rider taps Save again once it is granted.
    val askStorage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    // Still recording: the saved copy updates every 30 s and the screen follows it. The last copy stays on
    // screen after a delete, while the screen slides away.
    val found = uiState.trips.firstOrNull { it.startMs == startMs }
    val last = remember { arrayOfNulls<Trip>(1) }
    if (found != null) last[0] = found
    val trip = found ?: last[0]
    // Re-read as a ride still being recorded saves (endMs moves); a finished one is map-matched on first open.
    val path by produceState(emptyList<GeoPoint>(), trip?.endMs) { trip?.let { value = viewModel.path(it) } }
    trip?.let {
        TripDetailScreen(
            trip = it,
            path = path,
            onAction = { action ->
                when (action) {
                    TripsUiAction.PickPhotos -> pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    is TripsUiAction.Share -> scope.launch {
                        val send = Intent(Intent.ACTION_SEND)
                            .setType("image/jpeg")
                            .putExtra(Intent.EXTRA_STREAM, viewModel.shareUri(action.image))
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(Intent.createChooser(send, null))
                    }
                    is TripsUiAction.Delete -> {
                        viewModel.onAction(action)
                        navigateUp()
                    }
                    else -> viewModel.onAction(action)
                }
            },
            loadPhoto = viewModel::loadPhoto,
            maps = viewModel.maps,
            onSave = { image ->
                val storage = Manifest.permission.WRITE_EXTERNAL_STORAGE
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                    ContextCompat.checkSelfPermission(context, storage) != PackageManager.PERMISSION_GRANTED
                ) {
                    askStorage.launch(storage)
                    null
                } else {
                    viewModel.saveToGallery(image)
                }
            },
            navigateUp = navigateUp,
        )
    }
}

/** One ride: its path on a map over when it started and ended, its numbers as tiles, then its photos. */
@Composable
fun TripDetailScreen(
    trip: Trip,
    path: List<GeoPoint>,
    onAction: (TripsUiAction) -> Unit,
    loadPhoto: suspend (String, Int) -> ImageBitmap?,
    navigateUp: () -> Unit,
    modifier: Modifier = Modifier,
    onSave: suspend (ImageBitmap) -> Boolean? = { null },
    /** The ride's map picture; none in previews. The live map is only in the share screen. */
    maps: RideMapSource? = null,
) {
    var showShare by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    if (showShare) {
        RideShareDialog(
            trip,
            path,
            loadPhoto,
            onAddPhotos = { onAction(TripsUiAction.PickPhotos) },
            onShare = { onAction(TripsUiAction.Share(it)) },
            onSave = onSave,
            onDismiss = { showShare = false },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.trip_delete_title)) },
            text = { Text(stringResource(R.string.trip_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onAction(TripsUiAction.Delete(trip))
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    val tiles = listOfNotNull(
        Tile(Icons.Filled.Speed, R.string.trip_avg_speed, speed(trip.avgSpeedKmh)),
        Tile(Icons.Filled.Route, R.string.trip_distance, km(trip.distanceKm)),
        Tile(Icons.Filled.Speed, R.string.trip_max_speed, speed(trip.maxSpeedKmh.toDouble(), decimals = 0)).takeIf { trip.maxSpeedKmh > 0 },
        Tile(Icons.Filled.Schedule, R.string.trip_total_time, duration(trip.durationMs)),
    )
    AppScaffold(
        title = tripStart(trip),
        modifier = modifier,
        navigateUp = navigateUp,
        largeTitle = false,
        actions = {
            IconButton(onClick = { showShare = true }) {
                Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.trip_share))
            }
            IconButton(onClick = { confirmDelete = true }) {
                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.trip_delete))
            }
        },
    ) {
        item(key = "times") {
            // The map joins the times card as one group; rides from before tracks were kept have none.
            val hasMap = path.size >= 2 && maps != null
            GroupedItems(if (hasMap) 2 else 1, Modifier.padding(top = 8.dp)) { i ->
                if (hasMap && i == 0 && maps != null) {
                    RideMapPreview(trip, maps, onClick = null, Modifier.fillMaxWidth().height(MAP_HEIGHT))
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(16.dp)) {
                        TimeColumn(R.string.trip_start, trip.startMs, Modifier.weight(1f))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        TimeColumn(R.string.trip_end, trip.endMs, Modifier.weight(1f), Alignment.End)
                    }
                }
            }
        }

        sectionHeader(R.string.trip_data)
        tiles.chunked(2).forEachIndexed { i, row ->
            item(key = "tiles-$i") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                    row.forEach { StatTile(it, Modifier.weight(1f)) }
                    if (row.size == 1) Column(Modifier.weight(1f)) {}
                }
            }
        }

        sectionHeader(R.string.trip_photos)
        item(key = "photos") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                trip.photos.forEach { name ->
                    key(name) { TripPhoto(name, loadPhoto, onRemove = { onAction(TripsUiAction.RemovePhoto(trip.startMs, name)) }) }
                }
                Surface(
                    onClick = { onAction(TripsUiAction.PickPhotos) },
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.size(PHOTO_SIZE),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(8.dp),
                    ) {
                        Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            stringResource(R.string.trip_add_photos),
                            style = MaterialTheme.typography.labelMedium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TripPhoto(name: String, loadPhoto: suspend (String, Int) -> ImageBitmap?, onRemove: () -> Unit) {
    Box(Modifier.size(PHOTO_SIZE).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        PhotoImage(name, loadPhoto, THUMB_PX, Modifier.matchParentSize())
        FilledTonalIconButton(onClick = onRemove, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(32.dp)) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.trip_remove_photo), modifier = Modifier.size(18.dp))
        }
    }
}

private const val MAX_PICK = 10
private val PHOTO_SIZE = 96.dp
private val MAP_HEIGHT = 160.dp // the list's height: one kept picture serves both without cropping the route

private class Tile(val icon: ImageVector, val label: Int, val value: String)

@Composable
private fun StatTile(tile: Tile, modifier: Modifier = Modifier) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier) {
        Column(Modifier.padding(16.dp)) {
            Icon(tile.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(
                stringResource(tile.label),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(tile.value, style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"))
        }
    }
}

@Composable
private fun TimeColumn(label: Int, epochMs: Long, modifier: Modifier = Modifier, align: Alignment.Horizontal = Alignment.Start) {
    val at = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
    Column(modifier, horizontalAlignment = align) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(at), style = MaterialTheme.typography.headlineSmall)
        Text(
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(at),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@PreviewLightDark
@Composable
private fun TripDetailPreview() {
    NmaxConnectTheme { TripDetailScreen(SAMPLE_TRIPS[0], path = emptyList(), onAction = {}, loadPhoto = { _, _ -> null }, navigateUp = {}) }
}

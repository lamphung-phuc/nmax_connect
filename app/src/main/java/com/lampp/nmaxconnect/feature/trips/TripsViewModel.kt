package com.lampp.nmaxconnect.feature.trips

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.trips.RideMapSource
import com.lampp.nmaxconnect.core.trips.ShareImages
import com.lampp.nmaxconnect.core.trips.Trip
import com.lampp.nmaxconnect.core.trips.TripRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class TripsUiState(
    /** False until the saved log is read, so the empty state doesn't flash. */
    val loaded: Boolean = false,
    /** Newest first. */
    val trips: List<Trip> = emptyList(),
)

sealed interface TripsUiAction {
    data class Delete(val trip: Trip) : TripsUiAction
    data class Restore(val trip: Trip) : TripsUiAction
    data class AddPhotos(val startMs: Long, val uris: List<Uri>) : TripsUiAction
    data class RemovePhoto(val startMs: Long, val name: String) : TripsUiAction

    /** Handled by the Route (photo picker). */
    data object PickPhotos : TripsUiAction

    /** Handled by the Route (share sheet). */
    data class Share(val image: ImageBitmap) : TripsUiAction
}

@HiltViewModel
class TripsViewModel @Inject constructor(
    private val repository: TripRepository,
    private val images: ShareImages,
) : ViewModel() {
    val uiState: StateFlow<TripsUiState> = repository.trips
        .map { TripsUiState(loaded = true, trips = it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TripsUiState())

    val maps: RideMapSource = repository

    init {
        // Files of rides deleted earlier: any undo snackbar for them went with the screen that showed it.
        viewModelScope.launch { repository.purgeOrphanFiles() }
    }

    fun onAction(action: TripsUiAction) {
        viewModelScope.launch {
            when (action) {
                is TripsUiAction.Delete -> repository.delete(action.trip.startMs)
                is TripsUiAction.Restore -> repository.restore(action.trip)
                is TripsUiAction.AddPhotos -> repository.addPhotos(action.startMs, action.uris)
                is TripsUiAction.RemovePhoto -> repository.removePhoto(action.startMs, action.name)
                TripsUiAction.PickPhotos, is TripsUiAction.Share -> Unit
            }
        }
    }

    suspend fun loadPhoto(name: String, maxPx: Int): ImageBitmap? = repository.loadPhoto(name, maxPx)

    suspend fun shareUri(image: ImageBitmap): Uri = images.forSharing(image.asAndroidBitmap())

    suspend fun saveToGallery(image: ImageBitmap): Boolean = images.saveToGallery(image.asAndroidBitmap())

    suspend fun path(trip: Trip): List<GeoPoint> = repository.path(trip)
}

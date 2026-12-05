package com.lampp.nmaxconnect.feature.bike

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lampp.nmaxconnect.core.maintenance.Garage
import com.lampp.nmaxconnect.core.maintenance.MaintenanceRepository
import com.lampp.nmaxconnect.core.maintenance.ServiceItem
import com.lampp.nmaxconnect.core.maintenance.ServiceRecord
import com.lampp.nmaxconnect.core.maintenance.kmLeft
import com.lampp.nmaxconnect.core.maintenance.lastChangeKm
import com.lampp.nmaxconnect.core.trips.RideMapSource
import com.lampp.nmaxconnect.core.trips.Trip
import com.lampp.nmaxconnect.core.trips.TripRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class BikeUiState(
    /** False until the saved log is read, so the empty states don't flash. */
    val loaded: Boolean = false,
    val odoKm: Double? = null,
    val services: List<ServiceRow> = ServiceItem.entries.map { ServiceRow(it, it.defaultKm) },
    /** Riding log, newest first. */
    val trips: List<Trip> = emptyList(),
)

data class ServiceRow(
    val item: ServiceItem,
    val intervalKm: Int,
    val record: ServiceRecord? = null,
    /** Every logged change, oldest first. */
    val history: List<ServiceRecord> = emptyList(),
    /** Km of the last change; 0 when never recorded. */
    val lastChangeKm: Double = 0.0,
    val kmLeft: Double? = null,
    val overdue: Boolean = false,
    /** Share of the interval ridden since the last change, 0..1; null while the ODO is unknown. */
    val progress: Float? = null,
)

sealed interface BikeUiAction {
    /** Logs a change (a reset, or the undo of a removal). */
    data class AddRecord(val item: ServiceItem, val record: ServiceRecord) : BikeUiAction

    /** Removes a logged change (from the history, or the undo of a reset). */
    data class RemoveRecord(val item: ServiceItem, val record: ServiceRecord) : BikeUiAction

    data class SaveSettings(val item: ServiceItem, val lastChangeKm: Double, val intervalKm: Int) : BikeUiAction

    data class DeleteTrip(val trip: Trip) : BikeUiAction
    data class RestoreTrip(val trip: Trip) : BikeUiAction
}

fun bikeUiState(garage: Garage, trips: List<Trip> = emptyList()) = BikeUiState(
    loaded = true,
    odoKm = garage.odoKm,
    trips = trips,
    services = ServiceItem.entries.map { item ->
        val intervalKm = garage.intervalKm(item)
        val kmLeft = garage.kmLeft(item)
        ServiceRow(
            item = item,
            intervalKm = intervalKm,
            record = garage.services[item],
            history = garage.history[item].orEmpty(),
            lastChangeKm = garage.lastChangeKm(item),
            kmLeft = kmLeft,
            overdue = (kmLeft ?: 0.0) < 0,
            progress = kmLeft?.let { (1 - it / intervalKm).toFloat().coerceIn(0f, 1f) },
        )
    },
)

@HiltViewModel
class BikeViewModel @Inject constructor(
    private val repository: MaintenanceRepository,
    private val trips: TripRepository,
) : ViewModel() {
    val maps: RideMapSource = trips

    val uiState: StateFlow<BikeUiState> = combine(repository.garage, trips.trips, ::bikeUiState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BikeUiState())

    fun onAction(action: BikeUiAction) {
        viewModelScope.launch {
            when (action) {
                is BikeUiAction.AddRecord -> repository.addRecord(action.item, action.record)
                is BikeUiAction.RemoveRecord -> repository.removeRecord(action.item, action.record)
                is BikeUiAction.SaveSettings -> repository.saveService(action.item, action.lastChangeKm, action.intervalKm)
                is BikeUiAction.DeleteTrip -> trips.delete(action.trip.startMs)
                is BikeUiAction.RestoreTrip -> trips.restore(action.trip)
            }
        }
    }
}

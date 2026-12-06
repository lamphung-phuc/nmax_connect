package com.lampp.nmaxconnect.feature.navigate

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lampp.nmaxconnect.core.bike.BikeLinkRepository
import com.lampp.nmaxconnect.core.bike.BikeLinkState
import com.lampp.nmaxconnect.core.map.OsmDashCast
import com.lampp.nmaxconnect.core.settings.AppSettingsRepository
import com.lampp.nmaxconnect.core.settings.DashMapSource
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * [dashOnly]: a drive's map belongs to the dash alone whenever the dash is linked.
 * [dashApp]: the explicit patched app (WAZE or GMAPS) that draws the dash map, so the tab hands the rider to it
 * instead of showing Map; null for OSM and AUTO. [auto]: dash map is Auto, so the OSM map shows quick-launch buttons
 * for the patched apps. [mapOnPhone]: the rider cast our own trip's map back to the phone.
 */
data class NavigateUiState(
    val dashOnly: Boolean = false,
    val dashApp: DashMapSource? = null,
    val auto: Boolean = false,
    val mapOnPhone: Boolean = false,
)

/**
 * The explicit patched app (WAZE or GMAPS) the Navigate tab hands the rider to, or null to show our map (OSM and
 * AUTO). An explicit WAZE or GMAPS keeps its Install button even when that app is missing.
 */
internal fun navigateApp(source: DashMapSource): DashMapSource? =
    source.takeIf { it == DashMapSource.WAZE || it == DashMapSource.GMAPS }

@HiltViewModel
class DashOnlyNavViewModel @Inject constructor(
    private val settings: AppSettingsRepository,
    bikeLink: BikeLinkRepository,
    private val osmCast: OsmDashCast,
) : ViewModel() {
    val uiState: StateFlow<NavigateUiState> = combine(settings.settings, bikeLink.state, osmCast.onPhone) { s, link, onPhone ->
        NavigateUiState(
            dashOnly = link is BikeLinkState.Ready,
            dashApp = navigateApp(s.dashMapSource),
            auto = s.dashMapSource == DashMapSource.AUTO,
            mapOnPhone = onPhone,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NavigateUiState())

    fun useOsm() {
        viewModelScope.launch { settings.setDashMapSource(DashMapSource.OSM) }
    }

    fun setMapOnPhone(onPhone: Boolean) {
        osmCast.set(onPhone)
    }
}

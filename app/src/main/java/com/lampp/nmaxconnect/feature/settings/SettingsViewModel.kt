package com.lampp.nmaxconnect.feature.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lampp.nmaxconnect.BuildConfig
import com.lampp.nmaxconnect.core.bike.BikeLinkRepository
import com.lampp.nmaxconnect.core.bike.BondedBike
import com.lampp.nmaxconnect.core.gmaps.GmapsModClient
import com.lampp.nmaxconnect.core.location.LocationSource
import com.lampp.nmaxconnect.core.map.AreaMap
import com.lampp.nmaxconnect.core.map.DashApps
import com.lampp.nmaxconnect.core.map.DashTarget
import com.lampp.nmaxconnect.core.map.OfflineMaps
import com.lampp.nmaxconnect.core.settings.AppSettingsRepository
import com.lampp.nmaxconnect.core.settings.AppTheme
import com.lampp.nmaxconnect.core.settings.DashMapSource
import com.lampp.nmaxconnect.core.update.AppUpdate
import com.lampp.nmaxconnect.core.update.AppUpdateState
import com.lampp.nmaxconnect.core.update.UpdateRepository
import com.lampp.nmaxconnect.core.wazenmax.WazeNmaxClient
import com.lampp.nmaxconnect.ui.components.AppPermission
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class SettingsUiState(
    val bike: BondedBike? = null,
    val autoConnect: Boolean = false,
    val version: String = "",
    /** Non-null while the bike picker dialog is open. */
    val bikeChoices: List<BondedBike>? = null,
    /** Read by the Route on resume and after a permission dialog (some are granted in system settings). */
    val granted: Set<AppPermission> = emptySet(),
    val areaMap: AreaMap = AreaMap.Unknown,
    /** The last Save area tap found no location. */
    val areaNoLocation: Boolean = false,
    /** The Developer section (bike link debug screen) only in debug builds. */
    val showDebug: Boolean = false,
    /** False until the saved bike is read, so the row doesn't flash "No bike chosen". */
    val bikeLoaded: Boolean = false,
    val theme: AppTheme = AppTheme.SYSTEM,
    val dashMapSource: DashMapSource = DashMapSource.OSM,
    /** What the dash map follows now (AUTO's live pick); null until known. */
    val dashTarget: DashTarget? = null,
    /** AUTO needs notification access to see Google Maps NMAX navigate. */
    val gmapsInstalled: Boolean = false,
    /** Read by the Route from the system (per-app language); null hides the row (Android 12 and older). */
    val language: AppLanguage? = null,
    val update: AppUpdateState = AppUpdateState.Idle,
)

sealed interface SettingsUiAction {
    data object ChangeBike : SettingsUiAction
    data class SelectBike(val bike: BondedBike) : SettingsUiAction
    data object DismissBikePicker : SettingsUiAction

    /** Blank clears the nickname. */
    data class SetBikeNickname(val name: String) : SettingsUiAction
    data class SetAutoConnect(val on: Boolean) : SettingsUiAction

    /** Saves (or re-centres) the offline map around the current position. */
    data object SaveAreaMap : SettingsUiAction
    data object DeleteAreaMap : SettingsUiAction

    /** Handled by the Route (navigation). */
    data object OpenDebug : SettingsUiAction

    data object OpenCredits : SettingsUiAction

    /** Handled by the Route: asks for [permission], or opens system settings to turn it off (apps cannot revoke their own). */
    data class TogglePermission(val permission: AppPermission) : SettingsUiAction

    data class SetTheme(val theme: AppTheme) : SettingsUiAction

    /** Intercepted by the Route: a patched app must be installed first. */
    data class SetDashMapSource(val source: DashMapSource) : SettingsUiAction

    /** Handled by the Route: the system stores it and recreates the activity. */
    data class SetLanguage(val language: AppLanguage) : SettingsUiAction

    data object CheckUpdate : SettingsUiAction

    data class InstallUpdate(val update: AppUpdate) : SettingsUiAction

    /** Closes the what's-new dialog; the row keeps showing that an update exists. */
    data object DismissUpdate : SettingsUiAction
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: AppSettingsRepository,
    private val linkRepository: BikeLinkRepository,
    private val offlineMaps: OfflineMaps,
    private val location: LocationSource,
    private val updateRepository: UpdateRepository,
    private val wazeNmax: WazeNmaxClient,
    private val gmapsMod: GmapsModClient,
    dashApps: DashApps,
) : ViewModel() {

    private val bikeChoices = MutableStateFlow<List<BondedBike>?>(null)
    private val areaNoLocation = MutableStateFlow(false)

    init {
        offlineMaps.refreshArea()
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        combine(settingsRepository.settings, dashApps.target.onStart<DashTarget?> { emit(null) }, ::Pair),
        bikeChoices,
        offlineMaps.area,
        areaNoLocation,
        updateRepository.state,
    ) { (settings, target), choices, area, noLocation, update ->
        SettingsUiState(
            bike = settings.bike,
            autoConnect = settings.autoConnect,
            version = BuildConfig.VERSION_NAME,
            bikeChoices = choices,
            areaMap = area,
            areaNoLocation = noLocation,
            showDebug = BuildConfig.DEBUG,
            bikeLoaded = true,
            theme = settings.theme,
            dashMapSource = settings.dashMapSource,
            dashTarget = target,
            gmapsInstalled = gmapsMod.host() != null,
            update = update,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        SettingsUiState(version = BuildConfig.VERSION_NAME, showDebug = BuildConfig.DEBUG),
    )

    @Suppress("CyclomaticComplexMethod") // one flat line per action
    fun onAction(action: SettingsUiAction) {
        when (action) {
            SettingsUiAction.ChangeBike -> bikeChoices.value = linkRepository.bondedCcus()
            is SettingsUiAction.SelectBike -> {
                bikeChoices.update { null }
                viewModelScope.launch { settingsRepository.setBike(action.bike) }
            }
            SettingsUiAction.DismissBikePicker -> bikeChoices.value = null
            is SettingsUiAction.SetBikeNickname -> viewModelScope.launch { settingsRepository.setBikeNickname(action.name) }
            is SettingsUiAction.SetAutoConnect -> viewModelScope.launch { settingsRepository.setAutoConnect(action.on) }
            SettingsUiAction.SaveAreaMap -> viewModelScope.launch {
                val here = location.current()
                areaNoLocation.value = here == null
                here?.let(offlineMaps::saveArea)
            }
            SettingsUiAction.DeleteAreaMap -> offlineMaps.deleteArea()
            is SettingsUiAction.SetTheme -> viewModelScope.launch { settingsRepository.setTheme(action.theme) }
            is SettingsUiAction.SetDashMapSource -> viewModelScope.launch { settingsRepository.setDashMapSource(action.source) }
            SettingsUiAction.CheckUpdate -> updateRepository.check()
            is SettingsUiAction.InstallUpdate -> updateRepository.install(action.update)
            SettingsUiAction.DismissUpdate -> updateRepository.dismiss()
            SettingsUiAction.OpenDebug,
            SettingsUiAction.OpenCredits,
            is SettingsUiAction.TogglePermission,
            is SettingsUiAction.SetLanguage,
            -> Unit
        }
    }

    fun wazeInstalled(): Boolean = wazeNmax.host() != null

    fun gmapsInstalled(): Boolean = gmapsMod.host() != null
}

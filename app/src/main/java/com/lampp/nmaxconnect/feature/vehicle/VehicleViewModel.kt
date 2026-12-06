package com.lampp.nmaxconnect.feature.vehicle

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lampp.nmaxconnect.core.bike.BikeLinkRepository
import com.lampp.nmaxconnect.core.bike.BikeLinkState
import com.lampp.nmaxconnect.core.di.IoDispatcher
import com.lampp.nmaxconnect.core.gmaps.GmapsModClient
import com.lampp.nmaxconnect.core.protocol.tft.DisplayModel
import com.lampp.nmaxconnect.core.settings.AppSettingsRepository
import com.lampp.nmaxconnect.core.settings.BarDirection
import com.lampp.nmaxconnect.core.settings.DashCardDesign
import com.lampp.nmaxconnect.core.settings.DashItem
import com.lampp.nmaxconnect.core.settings.DashLayout
import com.lampp.nmaxconnect.core.settings.DashLook
import com.lampp.nmaxconnect.core.settings.DashMapSource
import com.lampp.nmaxconnect.core.settings.DashMapType
import com.lampp.nmaxconnect.core.settings.DashSpot
import com.lampp.nmaxconnect.core.settings.DashStat
import com.lampp.nmaxconnect.core.settings.PUCK_CENTRE
import com.lampp.nmaxconnect.core.settings.SavedDashLayout
import com.lampp.nmaxconnect.core.settings.SpeedCorner
import com.lampp.nmaxconnect.core.settings.StatLayout
import com.lampp.nmaxconnect.core.settings.TachStyle
import com.lampp.nmaxconnect.core.settings.ThenSide
import com.lampp.nmaxconnect.core.settings.TripPart
import com.lampp.nmaxconnect.core.settings.withGaugeOf
import com.lampp.nmaxconnect.core.wazenmax.WazeArrows
import com.lampp.nmaxconnect.core.wazenmax.WazeNmaxClient
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class VehicleUiState(
    /** The dash's model sizes the preview. */
    val tftLink: BikeLinkState = BikeLinkState.Idle,
    /** What the dash shows now. */
    val layout: DashLayout = DashLayout(),
    val saved: List<SavedDashLayout> = emptyList(),
    /** The saved layout the dash wears, which the editor's Save updates; null for a template or a new layout. */
    val activeId: String? = null,
    /** False until the saved dash choices are read, so they don't flash their defaults. */
    val dashLoaded: Boolean = false,
    /** Editing the Waze dash layout: the preview shows Waze's map and cards. */
    val wazeDash: Boolean = false,
    /** The layout being edited also drives the OSM renderer (standard layout under OSM or Auto). */
    val osmMap: Boolean = true,
    /** Settings → Dash map is Auto: the tab lets the rider choose which of the two layouts to edit. */
    val auto: Boolean = false,
    val wazeInstalled: Boolean = false,
    val gmapsInstalled: Boolean = false,
    /** The preview's alert icons as Waze NMAX draws them, by drawable name; empty when it is not installed. */
    val wazeAlertIcons: Map<String, Bitmap> = emptyMap(),
) {
    /** Unlinked: the owner's dash, a 234 px frame under a 38 px status bar. */
    val display: DisplayModel get() = (tftLink as? BikeLinkState.Ready)?.display ?: DisplayModel.IXWW22

    /** The current layout's map base, map details, card colours and zoom buttons. */
    val look: DashLook
        get() = layout.look.copy(cardDesign = if (wazeDash) DashCardDesign.WAZE else DashCardDesign.STANDARD)

    /** [look] as the preview draws it: OSM-only map base and details stay hidden when the dash map ignores them. */
    val previewLook: DashLook get() = look.forPreview(osmMap)

    val active: SavedDashLayout? get() = saved.find { it.id == activeId }

    val anyMoved: Boolean get() = layout.spots.isNotEmpty() || layout.scales.isNotEmpty() || layout.puck != PUCK_CENTRE
}

sealed interface VehicleUiAction {
    data class SetCardShown(val item: DashItem, val on: Boolean) : VehicleUiAction
    data class SetDashStat(val stat: DashStat, val on: Boolean) : VehicleUiAction
    data class SetDashStatUnits(val on: Boolean) : VehicleUiAction
    data class SetStatLayout(val layout: StatLayout) : VehicleUiAction
    data class SetTrafficBar(val direction: BarDirection) : VehicleUiAction

    /** [side] null: keep the tab's side. */
    data class SetTurnThen(val on: Boolean, val side: ThenSide? = null) : VehicleUiAction
    data class SetTripPart(val part: TripPart, val on: Boolean) : VehicleUiAction
    data class SetSpeedCorner(val corner: SpeedCorner) : VehicleUiAction
    data class PlaceDashCard(val item: DashItem, val spot: DashSpot, val scale: Float) : VehicleUiAction
    data class PlacePuck(val spot: DashSpot) : VehicleUiAction
    data object ResetDashCards : VehicleUiAction
    data class ApplyLayout(val layout: DashLayout, val id: String? = null) : VehicleUiAction

    /** Puts the dash back exactly as it was ([layout] with its own look), as the editor's Discard does. */
    data class RestoreLayout(val layout: DashLayout, val id: String?) : VehicleUiAction
    data class SaveLayout(val name: String) : VehicleUiAction
    data class UpdateLayout(val id: String) : VehicleUiAction
    data class RenameLayout(val id: String, val name: String) : VehicleUiAction
    data class DeleteLayout(val id: String) : VehicleUiAction
    data class SetLook(val look: DashLook) : VehicleUiAction
    data class SetTachometer(val on: Boolean) : VehicleUiAction
    data class SetTachStyle(val style: TachStyle) : VehicleUiAction
    data class EditMap(val waze: Boolean) : VehicleUiAction
}

@HiltViewModel
class VehicleViewModel @Inject constructor(
    linkRepository: BikeLinkRepository,
    private val settingsRepository: AppSettingsRepository,
    private val wazeNmax: WazeNmaxClient,
    private val gmapsMod: GmapsModClient,
    savedStateHandle: SavedStateHandle,
    @ApplicationContext context: Context,
    @IoDispatcher io: CoroutineDispatcher,
) : ViewModel() {
    /** Under Auto, which of the two layouts the rider picked to edit; null on the Dash tab until they tap the switch. */
    private val editWaze = MutableStateFlow(savedStateHandle.get<Boolean>(ARG_WAZE))
    private val installedRefresh = MutableStateFlow(0)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val installed = installedRefresh
        .mapLatest { (wazeNmax.host() != null) to (gmapsMod.host() != null) }
        .flowOn(io)

    private val wazeAlertIcons = flow {
        val waze = WazeArrows(context, WazeNmaxClient.DASH_HOST)
        emit(PREVIEW_ALERT_ICONS.mapNotNull { name -> waze.drawable(name)?.let { name to it } }.toMap())
    }.flowOn(io).onStart { emit(emptyMap()) }

    val uiState: StateFlow<VehicleUiState> = combine(
        linkRepository.state,
        settingsRepository.settings,
        wazeAlertIcons,
        editWaze,
        installed,
    ) { tft, settings, icons, pick, (wazeInstalled, gmapsInstalled) ->
        val auto = settings.dashMapSource == DashMapSource.AUTO
        val effectivePick = if (auto) autoEditPick(pick, wazeInstalled, gmapsInstalled) else pick
        val waze = editsWaze(settings.dashMapSource, settings.lastDashApp, effectivePick)
        VehicleUiState(
            tftLink = tft,
            layout = settings.layout(waze),
            saved = settings.dashLayouts.filter { it.waze == waze },
            activeId = settings.layoutId(waze),
            dashLoaded = true,
            wazeDash = waze,
            osmMap = showsOsmMap(settings.dashMapSource, waze),
            auto = auto,
            wazeInstalled = wazeInstalled,
            gmapsInstalled = gmapsInstalled,
            wazeAlertIcons = icons,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), VehicleUiState())

    fun refreshInstalled() {
        installedRefresh.value++
    }

    fun onAction(action: VehicleUiAction) {
        if (action is VehicleUiAction.EditMap) {
            editWaze.value = action.waze
            return
        }
        viewModelScope.launch {
            val repo = settingsRepository
            val waze = uiState.value.wazeDash
            when (action) {
                is VehicleUiAction.SaveLayout -> repo.saveDashLayout(action.name.trim(), waze)
                is VehicleUiAction.UpdateLayout -> repo.overwriteDashLayout(action.id, waze)
                // a template places cards and zoom buttons, so it keeps the rest of the look on the dash now
                // the gauge is picked on its own tab: a layout only changes the cards and the map
                is VehicleUiAction.ApplyLayout -> repo.applyDashLayout(
                    if (action.id == null) {
                        action.layout.copy(look = uiState.value.look.copy(zoomButtons = action.layout.look.zoomButtons))
                    } else {
                        action.layout
                    }.withGaugeOf(uiState.value.layout),
                    action.id,
                    waze,
                )
                is VehicleUiAction.RestoreLayout -> repo.applyDashLayout(action.layout, action.id, waze)
                is VehicleUiAction.RenameLayout -> repo.renameDashLayout(action.id, action.name.trim())
                is VehicleUiAction.DeleteLayout -> repo.deleteDashLayout(action.id)
                else -> repo.updateDashLayout(waze) { layoutEdit(action, it) }
            }
        }
    }

    /** The current layout with [action]'s change. */
    @Suppress("CyclomaticComplexMethod") // one flat line per action
    private fun layoutEdit(action: VehicleUiAction, it: DashLayout): DashLayout = when (action) {
        is VehicleUiAction.SetCardShown -> it.copy(shown = if (action.on) it.shown + action.item else it.shown - action.item)
        is VehicleUiAction.SetDashStat -> it.copy(statItems = if (action.on) it.statItems + action.stat else it.statItems - action.stat)
        is VehicleUiAction.SetDashStatUnits -> it.copy(statUnits = action.on)
        is VehicleUiAction.SetStatLayout -> it.copy(statLayout = action.layout)
        is VehicleUiAction.SetTrafficBar -> it.copy(trafficBar = action.direction)
        is VehicleUiAction.SetTurnThen -> it.copy(turnThen = action.on, turnThenSide = action.side ?: it.turnThenSide)
        is VehicleUiAction.SetTripPart -> it.copy(tripParts = if (action.on) it.tripParts + action.part else it.tripParts - action.part)
        is VehicleUiAction.SetSpeedCorner -> it.copy(speedCorner = action.corner)
        is VehicleUiAction.PlaceDashCard -> it.copy(
            spots = it.spots + (action.item to action.spot),
            scales = it.scales + (action.item to action.scale),
        )
        is VehicleUiAction.SetLook -> it.copy(look = action.look)
        is VehicleUiAction.SetTachometer -> it.copy(tachometer = action.on)
        is VehicleUiAction.SetTachStyle -> it.copy(tachometer = true, tachStyle = action.style)
        is VehicleUiAction.PlacePuck -> it.copy(puck = action.spot)
        VehicleUiAction.ResetDashCards -> it.copy(spots = emptyMap(), scales = emptyMap(), puck = PUCK_CENTRE)
        else -> it
    }

    private companion object {
        const val ARG_WAZE = "waze"
    }
}

/** Whether the Dash tab / editor targets the Waze layout for the current Dash map [source], [last] active app, and [pick]. */
internal fun editsWaze(source: DashMapSource, last: DashMapSource, pick: Boolean?): Boolean =
    if (source == DashMapSource.AUTO) pick ?: (last == DashMapSource.WAZE) else source == DashMapSource.WAZE

/** Under Auto, an uninstalled app never becomes the pick; with neither installed, Auto falls back to OSM (standard layout). */
internal fun autoEditPick(pick: Boolean?, wazeInstalled: Boolean, gmapsInstalled: Boolean): Boolean? = when {
    wazeInstalled && gmapsInstalled -> pick
    wazeInstalled -> true
    else -> false
}

/** Whether the layout being edited drives the OSM renderer (the standard layout under OSM or Auto). */
internal fun showsOsmMap(source: DashMapSource, wazeDash: Boolean): Boolean =
    !wazeDash && (source == DashMapSource.OSM || source == DashMapSource.AUTO)

/** Drops the OSM-only map base and details when previewing a Waze or Google Maps dash, without changing what is saved. */
internal fun DashLook.forPreview(osmMap: Boolean): DashLook = if (osmMap) {
    this
} else {
    copy(mapType = DashMapType.AUTO, traffic = false)
}

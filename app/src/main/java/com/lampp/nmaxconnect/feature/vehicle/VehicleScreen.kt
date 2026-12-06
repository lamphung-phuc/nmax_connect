package com.lampp.nmaxconnect.feature.vehicle

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.bike.BikeLinkState
import com.lampp.nmaxconnect.core.map.DashTachometer
import com.lampp.nmaxconnect.core.protocol.tft.DisplayModel
import com.lampp.nmaxconnect.core.settings.DashLayout
import com.lampp.nmaxconnect.core.settings.SavedDashLayout
import com.lampp.nmaxconnect.core.settings.TachStyle
import com.lampp.nmaxconnect.core.settings.forDash
import com.lampp.nmaxconnect.ui.components.AppScaffold
import com.lampp.nmaxconnect.ui.components.HelpSection
import com.lampp.nmaxconnect.ui.components.HelpSheet
import com.lampp.nmaxconnect.ui.components.sectionHeader
import com.lampp.nmaxconnect.ui.theme.NmaxConnectTheme

@Composable
fun VehicleRoute(
    onCustomize: (Boolean) -> Unit,
    onInstall: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: VehicleViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.refreshInstalled()
        onPauseOrDispose {}
    }
    VehicleScreen(
        uiState,
        viewModel::onAction,
        onCustomize = { onCustomize(uiState.wazeDash) },
        onInstall = onInstall,
        modifier = modifier,
    )
}

/** The Dash tab: the dash as it will look, the layouts to pick from, and the way into the editor. */
@Composable
fun VehicleScreen(
    uiState: VehicleUiState,
    onAction: (VehicleUiAction) -> Unit,
    onCustomize: () -> Unit,
    onInstall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showHelp by rememberSaveable { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<LayoutDialog?>(null) }
    var missingWaze by rememberSaveable { mutableStateOf<Boolean?>(null) }
    // which picker shows; the dash wears both the gauge and the map layout, whichever tab is open
    var mapTab by rememberSaveable { mutableStateOf(false) }
    if (showHelp) HelpSheet(listOf(HelpSection(null, dashHelpTopics)), onDismiss = { showHelp = false })
    missingWaze?.let { waze ->
        MissingDashAppDialog(
            appName = stringResource(if (waze) R.string.nav_dash_app_waze else R.string.nav_dash_app_gmaps),
            onInstall = onInstall,
            onDismiss = { missingWaze = null },
        )
    }
    LayoutDialogs(
        dialog,
        stringResource(R.string.dash_layout_default_name, uiState.saved.size + 1),
        uiState.saved,
        uiState.wazeDash,
        onAction,
    ) { dialog = null }
    AppScaffold(title = stringResource(R.string.tab_vehicle), modifier = modifier, onHelp = { showHelp = true }) {
        if (!uiState.dashLoaded) return@AppScaffold
        val showMapSwitch = uiState.auto && (uiState.wazeInstalled || uiState.gmapsInstalled)
        if (showMapSwitch) {
            item(key = "mapSwitch") {
                DashMapSwitch(
                    wazeDash = uiState.wazeDash,
                    wazeInstalled = uiState.wazeInstalled,
                    gmapsInstalled = uiState.gmapsInstalled,
                    onPick = { onAction(VehicleUiAction.EditMap(it)) },
                    onMissing = { missingWaze = it },
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
        // Pinned, so a layout picked further down shows on the dash in view.
        stickyHeader(key = "dashPreview") {
            Box(Modifier.background(MaterialTheme.colorScheme.background).padding(top = 12.dp, bottom = 8.dp)) {
                val worn = uiState.layout.forDash()
                DashPreview(
                    uiState.display,
                    sampleCards(worn, uiState.wazeDash, uiState.wazeAlertIcons, DashTachometer.Labels.of(LocalContext.current)),
                    look = uiState.previewLook.copy(zoomButtons = worn.look.zoomButtons),
                )
                SmallFloatingActionButton(onClick = onCustomize, modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)) {
                    Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.dash_customize))
                }
            }
        }
        item(key = "dashMode") { DashTabs(mapTab, onSelect = { mapTab = it }) }
        if (!mapTab) {
            item(key = "tachStyle") { TachStyles(uiState, onAction, Modifier.padding(top = 16.dp)) }
        } else {
            sectionHeader(R.string.dash_my_layouts, start = THUMB_LABEL_INSET)
            item(key = "myLayouts") { MyLayouts(uiState, onAction, onDialog = { dialog = it }, onEdit = onCustomize) }
            sectionHeader(R.string.dash_templates, start = THUMB_LABEL_INSET)
            item(key = "templates") { TemplateLayouts(uiState, onAction) }
        }
    }
}

/** Map only, then each gauge style, two to a row; drawn over a blank map, since the gauge is what is picked here. */
@Composable
private fun TachStyles(uiState: VehicleUiState, onAction: (VehicleUiAction) -> Unit, modifier: Modifier = Modifier) {
    val choices = listOf(null) + TachStyle.entries
    val layout = uiState.layout

    // null: Map only
    fun picked(style: TachStyle?) = if (style == null) !layout.tachometer else layout.tachometer && style == layout.tachStyle
    fun pick(style: TachStyle?) = if (style == null) VehicleUiAction.SetTachometer(false) else VehicleUiAction.SetTachStyle(style)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (row in choices.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (style in row) {
                    LayoutThumb(
                        stringResource(style?.label ?: R.string.dash_tach_map_only),
                        layout.copy(tachometer = style != null, tachStyle = style ?: layout.tachStyle),
                        uiState.display,
                        uiState.previewLook,
                        uiState.wazeAlertIcons,
                        selected = picked(style),
                        onClick = { onAction(pick(style)) },
                        modifier = Modifier.weight(1f),
                        blankMap = true,
                    )
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

private val TachStyle.label
    get() = when (this) {
        TachStyle.L_BAR -> R.string.dash_tach_style_l_bar
        TachStyle.ARC -> R.string.dash_tach_style_arc
        TachStyle.WINGS -> R.string.dash_tach_style_wings
        TachStyle.RAMP -> R.string.dash_tach_style_ramp
        TachStyle.STRIP -> R.string.dash_tach_style_strip
    }

@Composable
private fun DashTabs(mapTab: Boolean, onSelect: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    PrimaryTabRow(selectedTabIndex = if (mapTab) 1 else 0, modifier = modifier) {
        Tab(
            selected = !mapTab,
            onClick = { onSelect(false) },
            text = { Text(stringResource(R.string.dash_tab_tachometer), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        )
        Tab(
            selected = mapTab,
            onClick = { onSelect(true) },
            text = { Text(stringResource(R.string.dash_tab_map), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        )
    }
}

/** Under Auto: picks which app's dash layout to preview and edit. A missing app looks disabled but opens its install prompt. */
@Composable
private fun DashMapSwitch(
    wazeDash: Boolean,
    wazeInstalled: Boolean,
    gmapsInstalled: Boolean,
    onPick: (Boolean) -> Unit,
    onMissing: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val defaults = SegmentedButtonDefaults.colors()
    val missingColors = SegmentedButtonDefaults.colors(
        inactiveContainerColor = defaults.disabledInactiveContainerColor,
        inactiveContentColor = defaults.disabledInactiveContentColor,
        inactiveBorderColor = defaults.disabledInactiveBorderColor,
        activeContainerColor = defaults.disabledActiveContainerColor,
        activeContentColor = defaults.disabledActiveContentColor,
        activeBorderColor = defaults.disabledActiveBorderColor,
    )
    val options = listOf(
        Triple(true, R.string.nav_dash_app_waze, wazeInstalled),
        Triple(false, R.string.nav_dash_app_gmaps, gmapsInstalled),
    )
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (waze, label, installed) ->
            SegmentedButton(
                selected = installed && waze == wazeDash,
                onClick = { if (installed) onPick(waze) else onMissing(waze) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                colors = if (installed) defaults else missingColors,
                label = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

@Composable
private fun MissingDashAppDialog(appName: String, onInstall: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dash_app_not_installed_title, appName)) },
        text = { Text(stringResource(R.string.dash_app_not_installed_body)) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onInstall()
            }) { Text(stringResource(R.string.patched_apps_install)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@PreviewLightDark
@Composable
private fun VehicleScreenPreview() {
    NmaxConnectTheme {
        VehicleScreen(
            VehicleUiState(
                tftLink = BikeLinkState.Ready(DisplayModel.IXWW22, streaming = true),
                layout = DashLayout(),
                saved = listOf(SavedDashLayout("1", "Commute", DashLayout(statUnits = false))),
                activeId = "1",
                dashLoaded = true,
            ),
            onAction = {},
            onCustomize = {},
            onInstall = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun VehicleScreenAutoPreview() {
    NmaxConnectTheme {
        VehicleScreen(
            VehicleUiState(
                tftLink = BikeLinkState.Ready(DisplayModel.IXWW22, streaming = true),
                layout = DashLayout(),
                saved = listOf(SavedDashLayout("1", "Commute", DashLayout(statUnits = false))),
                activeId = "1",
                dashLoaded = true,
                auto = true,
                wazeInstalled = false,
                gmapsInstalled = true,
            ),
            onAction = {},
            onCustomize = {},
            onInstall = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun VehicleScreenTachometerPreview() {
    NmaxConnectTheme {
        VehicleScreen(
            VehicleUiState(
                tftLink = BikeLinkState.Ready(DisplayModel.IXWW22, streaming = true),
                layout = DashLayout(tachometer = true),
                dashLoaded = true,
            ),
            onAction = {},
            onCustomize = {},
            onInstall = {},
        )
    }
}

@PreviewLightDark
@Composable
private fun MissingDashAppDialogPreview() {
    NmaxConnectTheme {
        MissingDashAppDialog(appName = "Waze NMAX", onInstall = {}, onDismiss = {})
    }
}

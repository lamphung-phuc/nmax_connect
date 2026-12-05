package com.lampp.nmaxconnect.feature.vehicle

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
        item(key = "dashMode") {
            DashModeTabs(
                tachometer = uiState.layout.tachometer,
                onSelect = { onAction(VehicleUiAction.SetTachometer(it)) },
                modifier = if (showMapSwitch) Modifier.padding(top = 4.dp) else Modifier,
            )
        }
        item(key = "dashPreview") {
            val worn = uiState.layout.forDash()
            val tachLabels = DashTachometer.Labels.of(LocalContext.current)
            val previewModifier = Modifier.padding(top = 12.dp).let {
                if (uiState.layout.tachometer) it else it.clickable(onClick = onCustomize)
            }
            DashPreview(
                uiState.display,
                sampleCards(worn, uiState.wazeDash, uiState.wazeAlertIcons, tachLabels),
                previewModifier,
                look = uiState.previewLook.copy(zoomButtons = worn.look.zoomButtons),
            )
        }
        if (!uiState.layout.tachometer) {
            item(key = "customize") {
                Button(onClick = onCustomize, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
                    Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.dash_customize))
                }
            }
            sectionHeader(R.string.dash_my_layouts, start = THUMB_LABEL_INSET)
            item(key = "myLayouts") { MyLayouts(uiState, onAction, onDialog = { dialog = it }, onEdit = onCustomize) }
            sectionHeader(R.string.dash_templates, start = THUMB_LABEL_INSET)
            item(key = "templates") { TemplateLayouts(uiState, onAction) }
        }
    }
}

@Composable
private fun DashModeTabs(tachometer: Boolean, onSelect: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    PrimaryTabRow(selectedTabIndex = if (tachometer) 1 else 0, modifier = modifier) {
        Tab(
            selected = !tachometer,
            onClick = { onSelect(false) },
            text = { Text(stringResource(R.string.dash_tab_map), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        )
        Tab(
            selected = tachometer,
            onClick = { onSelect(true) },
            text = { Text(stringResource(R.string.dash_tab_tachometer), maxLines = 1, overflow = TextOverflow.Ellipsis) },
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

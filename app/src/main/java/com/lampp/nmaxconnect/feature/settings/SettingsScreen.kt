package com.lampp.nmaxconnect.feature.settings

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Handshake
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.bike.BikeCompanion
import com.lampp.nmaxconnect.core.bike.BondedBike
import com.lampp.nmaxconnect.core.map.AreaMap
import com.lampp.nmaxconnect.core.settings.AppTheme
import com.lampp.nmaxconnect.core.settings.DashMapSource
import com.lampp.nmaxconnect.core.update.AppUpdate
import com.lampp.nmaxconnect.core.update.AppUpdateFailure
import com.lampp.nmaxconnect.core.update.AppUpdateState
import com.lampp.nmaxconnect.feature.bike.bikeHelpTopics
import com.lampp.nmaxconnect.feature.debug.debugHelpTopics
import com.lampp.nmaxconnect.feature.home.homeHelpTopics
import com.lampp.nmaxconnect.feature.navigate.navigateHelpTopics
import com.lampp.nmaxconnect.feature.vehicle.dashHelpTopics
import com.lampp.nmaxconnect.ui.components.AppPermission
import com.lampp.nmaxconnect.ui.components.AppScaffold
import com.lampp.nmaxconnect.ui.components.GroupedItems
import com.lampp.nmaxconnect.ui.components.GroupedRow
import com.lampp.nmaxconnect.ui.components.HelpSection
import com.lampp.nmaxconnect.ui.components.HelpSheet
import com.lampp.nmaxconnect.ui.components.PermissionRow
import com.lampp.nmaxconnect.ui.components.bikeId
import com.lampp.nmaxconnect.ui.components.grantedPermissions
import com.lampp.nmaxconnect.ui.components.openPermissionSettings
import com.lampp.nmaxconnect.ui.components.rememberPermissionRequest
import com.lampp.nmaxconnect.ui.components.sectionHeader
import com.lampp.nmaxconnect.ui.theme.AppMotion
import com.lampp.nmaxconnect.ui.theme.NmaxConnectTheme

@Composable
@Suppress("CyclomaticComplexMethod") // one branch per intercepted action
fun SettingsRoute(
    onOpenDebug: () -> Unit,
    onOpenCredits: () -> Unit,
    modifier: Modifier = Modifier,
    openBikePicker: Boolean = false,
    viewModel: SettingsViewModel = hiltViewModel(),
    patchedApps: PatchedAppsViewModel = hiltViewModel(),
) {
    LaunchedEffect(Unit) { if (openBikePicker) viewModel.onAction(SettingsUiAction.ChangeBike) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val apps by patchedApps.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var granted by remember { mutableStateOf(grantedPermissions(context)) }
    val requestPermission = rememberPermissionRequest { granted = grantedPermissions(context) }
    // Auto connect turns on only once the rider allows the companion pairing (its system dialog).
    val pairDialog = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK) viewModel.onAction(SettingsUiAction.SetAutoConnect(true))
    }
    // Saved on before the pairing was asked for, or the pairing was removed: off, so a tap asks for it.
    LaunchedEffect(uiState.bikeLoaded, uiState.autoConnect, uiState.bike?.mac) {
        val paired = uiState.bike?.mac?.let { BikeCompanion.isPaired(context, it) } == true
        if (uiState.bikeLoaded && uiState.autoConnect && !paired) {
            viewModel.onAction(SettingsUiAction.SetAutoConnect(false))
        }
    }
    LifecycleResumeEffect(Unit) {
        granted = grantedPermissions(context)
        // The rider may have installed or removed a patched app meanwhile.
        patchedApps.onAction(PatchedAppsUiAction.Refresh)
        onPauseOrDispose {}
    }
    val turnOnAutoConnect = {
        val mac = uiState.bike?.mac
        when {
            mac == null -> viewModel.onAction(SettingsUiAction.ChangeBike)
            BikeCompanion.isPaired(context, mac) -> viewModel.onAction(SettingsUiAction.SetAutoConnect(true))
            else -> BikeCompanion.pair(context, mac) { sender -> pairDialog.launch(IntentSenderRequest.Builder(sender).build()) }
        }
    }
    SettingsScreen(
        uiState = uiState.copy(granted = granted, language = currentLanguage(context).takeIf { languageSupported() }),
        apps = apps,
        onPatchAction = patchedApps::onAction,
        onAction = {
            when (it) {
                SettingsUiAction.OpenDebug -> onOpenDebug()
                SettingsUiAction.OpenCredits -> onOpenCredits()
                is SettingsUiAction.SetLanguage -> setLanguage(context, it.language)
                is SettingsUiAction.SetDashMapSource -> {
                    val missing = when (it.source) {
                        DashMapSource.WAZE -> !viewModel.wazeInstalled()
                        DashMapSource.GMAPS -> !viewModel.gmapsInstalled()
                        DashMapSource.AUTO, DashMapSource.OSM -> false
                    }
                    if (missing) {
                        val app = context.getString(it.source.label())
                        Toast.makeText(context, context.getString(R.string.settings_dash_map_missing, app), Toast.LENGTH_LONG).show()
                    } else {
                        viewModel.onAction(it)
                    }
                }
                is SettingsUiAction.SetAutoConnect -> if (it.on) turnOnAutoConnect() else viewModel.onAction(it)
                is SettingsUiAction.TogglePermission ->
                    if (it.permission in granted) openPermissionSettings(context, it.permission) else requestPermission(it.permission)
                else -> viewModel.onAction(it)
            }
        },
        modifier = modifier,
    )
}

@Composable
@Suppress("CyclomaticComplexMethod") // one row per setting
fun SettingsScreen(
    uiState: SettingsUiState,
    onAction: (SettingsUiAction) -> Unit,
    modifier: Modifier = Modifier,
    apps: PatchedAppsUiState = PatchedAppsUiState(),
    onPatchAction: (PatchedAppsUiAction) -> Unit = {},
) {
    var showHelp by rememberSaveable { mutableStateOf(false) }
    var showDonate by rememberSaveable { mutableStateOf(false) }
    if (showDonate) DonateDialog(onDismiss = { showDonate = false })
    (uiState.update as? AppUpdateState.Available)?.takeIf { it.open }?.let {
        UpdateDialog(
            update = it.update,
            onInstall = { onAction(SettingsUiAction.InstallUpdate(it.update)) },
            onDismiss = { onAction(SettingsUiAction.DismissUpdate) },
        )
    }
    AppScaffold(
        title = stringResource(R.string.tab_settings),
        modifier = modifier,
        onHelp = { showHelp = true },
        loading = !uiState.bikeLoaded,
    ) {
        sectionHeader(R.string.settings_section_bike)
        item { BikeGroup(uiState, onAction) }
        sectionHeader(R.string.settings_section_map)
        item { DashMapGroup(uiState, apps, onAction, onPatchAction) }
        sectionHeader(R.string.settings_section_display)
        item { DisplayGroup(uiState, onAction) }
        sectionHeader(R.string.onboarding_permissions_title)
        item {
            // Closed on each visit: one summary row, tapped open to the per-permission switches.
            var expanded by remember { mutableStateOf(false) }
            val rows = if (expanded) AppPermission.shown.size else 0
            GroupedItems(count = 1 + rows, modifier = Modifier.animateContentSize(AppMotion.spatial())) { index ->
                if (index == 0) {
                    GroupedRow(
                        headline = stringResource(
                            R.string.settings_permissions_summary,
                            AppPermission.shown.count { it in uiState.granted },
                            AppPermission.shown.size,
                        ),
                        leading = { Icon(Icons.Filled.Security, contentDescription = null) },
                        trailing = {
                            Icon(
                                if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = stringResource(
                                    if (expanded) R.string.settings_permissions_hide else R.string.settings_permissions_show,
                                ),
                            )
                        },
                        onClick = { expanded = !expanded },
                    )
                    return@GroupedItems
                }
                val permission = AppPermission.shown[index - 1]
                val granted = permission in uiState.granted
                // A tap opens a dialog or the system screen rather than flipping anything here, so a check, not a switch.
                PermissionRow(
                    permission = permission,
                    trailing = if (granted) {
                        {
                            Icon(
                                Icons.Filled.CheckCircle,
                                contentDescription = stringResource(R.string.perm_granted),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    } else {
                        null
                    },
                    onClick = { onAction(SettingsUiAction.TogglePermission(permission)) },
                )
            }
        }
        if (uiState.showDebug) {
            sectionHeader(R.string.settings_section_developer)
            item {
                GroupedItems(count = 1) {
                    GroupedRow(
                        headline = stringResource(R.string.settings_debug),
                        supporting = stringResource(R.string.settings_debug_body),
                        leading = { Icon(Icons.Filled.BugReport, contentDescription = null) },
                        onClick = { onAction(SettingsUiAction.OpenDebug) },
                    )
                }
            }
        }
        sectionHeader(R.string.settings_section_about)
        item {
            AboutGroup(
                uiState.version,
                uiState.update,
                onHelp = { showHelp = true },
                onDonate = { showDonate = true },
                onCredits = { onAction(SettingsUiAction.OpenCredits) },
                onCheckUpdate = { onAction(SettingsUiAction.CheckUpdate) },
            )
        }
    }

    if (showHelp) {
        val sections = listOfNotNull(
            HelpSection(R.string.tab_home, homeHelpTopics),
            HelpSection(R.string.tab_bike, bikeHelpTopics),
            HelpSection(R.string.tab_navigate, navigateHelpTopics),
            HelpSection(R.string.tab_vehicle, dashHelpTopics),
            HelpSection(R.string.settings_section_developer, debugHelpTopics).takeIf { uiState.showDebug },
        )
        HelpSheet(sections, onDismiss = { showHelp = false })
    }

    uiState.bikeChoices?.let { choices -> BikePickerDialog(choices, uiState.bike, onAction) }
}

/** Bike (by ID), then its options indented under it: name (once there is a bike) and auto connect. */
@Composable
private fun BikeGroup(uiState: SettingsUiState, onAction: (SettingsUiAction) -> Unit) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    val bike = uiState.bike
    val nameRow = if (bike != null) 1 else -1
    val autoRow = if (bike != null) 2 else 1
    GroupedItems(count = autoRow + 1) { index ->
        when (index) {
            0 -> GroupedRow(
                headline = bike?.let { bikeId(it) } ?: if (uiState.bikeLoaded) stringResource(R.string.home_no_bike) else "",
                supporting = stringResource(R.string.settings_bike_change),
                leading = { Icon(Icons.Filled.TwoWheeler, contentDescription = null) },
                onClick = { onAction(SettingsUiAction.ChangeBike) },
            )
            nameRow -> GroupedRow(
                headline = stringResource(R.string.settings_bike_name),
                supporting = bike?.nickname ?: stringResource(R.string.settings_bike_name_none),
                leading = { Icon(Icons.Filled.Edit, contentDescription = null) },
                onClick = { renaming = true },
                modifier = Modifier.padding(start = 16.dp),
            )
            else -> GroupedRow(
                headline = stringResource(R.string.settings_auto_connect),
                supporting = stringResource(R.string.settings_auto_connect_body),
                leading = { Icon(Icons.Filled.Autorenew, contentDescription = null) },
                trailing = { Switch(checked = uiState.autoConnect, onCheckedChange = null) },
                onClick = { onAction(SettingsUiAction.SetAutoConnect(!uiState.autoConnect)) },
                modifier = Modifier.padding(start = 16.dp),
            )
        }
    }
    if (renaming && bike != null) {
        BikeNameDialog(bike, onDismiss = { renaming = false }) {
            onAction(SettingsUiAction.SetBikeNickname(it))
            renaming = false
        }
    }
}

/** Help, donate, contact the author, credits, version (tap checks for an update). */
@Composable
@Suppress("LongParameterList") // one callback per row
private fun AboutGroup(
    version: String,
    update: AppUpdateState,
    onHelp: () -> Unit,
    onDonate: () -> Unit,
    onCredits: () -> Unit,
    onCheckUpdate: () -> Unit,
) {
    val context = LocalContext.current
    GroupedItems(count = 5) { index ->
        when (index) {
            0 -> GroupedRow(
                headline = stringResource(R.string.help),
                supporting = stringResource(R.string.settings_help_body),
                leading = { Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = null) },
                onClick = onHelp,
            )
            1 -> GroupedRow(
                headline = stringResource(R.string.settings_donate),
                supporting = stringResource(R.string.settings_donate_body),
                leading = { Icon(Icons.Filled.VolunteerActivism, contentDescription = null) },
                onClick = onDonate,
            )
            2 -> GroupedRow(
                headline = stringResource(R.string.settings_contact),
                supporting = stringResource(R.string.settings_contact_body),
                leading = { Icon(Icons.Filled.Forum, contentDescription = null) },
                // m.me opens in the browser, which hands off to Messenger when installed.
                onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, AUTHOR_CONTACT_URL.toUri())) } },
            )
            3 -> GroupedRow(
                headline = stringResource(R.string.settings_section_credits),
                supporting = stringResource(R.string.settings_credits_body),
                leading = { Icon(Icons.Filled.Handshake, contentDescription = null) },
                onClick = onCredits,
            )
            else -> {
                val busy = update == AppUpdateState.Checking ||
                    update is AppUpdateState.Downloading ||
                    update == AppUpdateState.Installing
                GroupedRow(
                    headline = stringResource(R.string.settings_version),
                    supporting = updateSupporting(version, update),
                    leading = {
                        val hasUpdate = update is AppUpdateState.Available ||
                            update is AppUpdateState.Downloading ||
                            update == AppUpdateState.Installing
                        Icon(if (hasUpdate) Icons.Filled.SystemUpdate else Icons.Filled.Info, contentDescription = null)
                    },
                    trailing = if (busy) {
                        {
                            if (update is AppUpdateState.Downloading && update.progress > 0f) {
                                CircularProgressIndicator(
                                    progress = { update.progress },
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 3.dp,
                                )
                            } else {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                            }
                        }
                    } else {
                        null
                    },
                    onClick = onCheckUpdate.takeUnless { busy },
                )
            }
        }
    }
}

@Composable
private fun updateSupporting(version: String, update: AppUpdateState): String = when (update) {
    AppUpdateState.Idle -> stringResource(R.string.settings_update_tap, version)
    AppUpdateState.Checking -> stringResource(R.string.settings_update_checking, version)
    AppUpdateState.UpToDate -> stringResource(R.string.settings_update_latest, version)
    is AppUpdateState.Available -> stringResource(R.string.settings_update_available, version, update.update.version)
    is AppUpdateState.Downloading ->
        stringResource(R.string.settings_update_downloading, version, (update.progress * 100).toInt().coerceIn(0, 100))
    AppUpdateState.Installing -> stringResource(R.string.settings_update_installing, version)
    is AppUpdateState.Failed -> when (update.reason) {
        AppUpdateFailure.CHECK_FAILED -> stringResource(R.string.settings_update_failed, version)
        AppUpdateFailure.DOWNLOAD_FAILED -> stringResource(R.string.settings_update_download_failed, version)
        AppUpdateFailure.INSTALL_CANCELLED -> stringResource(R.string.settings_update_install_cancelled, version)
        AppUpdateFailure.SIGNATURE_CONFLICT -> stringResource(R.string.settings_update_install_conflict, version)
        AppUpdateFailure.INSTALL_FAILED -> stringResource(R.string.settings_update_install_failed, version)
    }
}

/** What's new in [update], with Update starting the in-app install (or opening the link in debug builds). */
@Composable
private fun UpdateDialog(update: AppUpdate, onInstall: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.SystemUpdate, contentDescription = null) },
        title = { Text(stringResource(R.string.update_title, update.version)) },
        text = {
            Text(
                // The app's language, per-app or the phone's (the activity's configuration carries either).
                update.notesIn(LocalConfiguration.current.locales[0].language)
                    .ifEmpty { stringResource(R.string.update_no_notes) },
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            TextButton(onClick = onInstall) { Text(stringResource(R.string.update_install)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.update_later)) } },
    )
}

/** Messenger chat with the author. */
private const val AUTHOR_CONTACT_URL = "https://m.me/laamwwibu"

/** The author's MoMo VietQR; any Vietnamese bank app scans it, or imports it from Photos after Save. */
@Composable
private fun DonateDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_donate)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.settings_donate_dialog_body))
                Image(
                    painterResource(R.drawable.donate_qr),
                    contentDescription = stringResource(R.string.settings_donate_qr),
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_done)) } },
        dismissButton = {
            // MediaStore needs no permission from Android 10; older phones just show the QR.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                TextButton(onClick = {
                    val message = if (saveDonateQr(context)) R.string.settings_donate_saved else R.string.settings_donate_save_failed
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }) { Text(stringResource(R.string.settings_donate_save)) }
            }
        },
    )
}

/** Copies the bundled QR into Pictures/NmaxConnect so a bank app can pick it from the gallery (160 KB: main thread is fine). */
@RequiresApi(Build.VERSION_CODES.Q)
private fun saveDonateQr(context: Context): Boolean = runCatching {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "nmaxconnect_donate_qr.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/NmaxConnect")
    }
    val uri = checkNotNull(context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
    context.contentResolver.openOutputStream(uri).use { out ->
        context.resources.openRawResource(R.drawable.donate_qr).use { it.copyTo(checkNotNull(out)) }
    }
}.isSuccess

private const val MAX_BIKE_NAME = 24 // fits the Home card's headline on one line

/** Nickname for the saved bike;the ID is the placeholder, and saving it empty goes back to the ID. */
@Composable
private fun BikeNameDialog(bike: BondedBike, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    // Whole name selected, so typing replaces it (a String field would put the cursor at the start).
    var name by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        val current = bike.nickname.orEmpty()
        mutableStateOf(TextFieldValue(current, TextRange(0, current.length)))
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() } // keyboard up with the dialog
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_bike_name)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.text.length <= MAX_BIKE_NAME) name = it },
                placeholder = { Text(bikeId(bike)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onSave(name.text) }),
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = { onSave(name.text) }) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Offline map of the rider's area: save, progress, size, re-centre on tap, delete. Lives on the Offline maps page. */
@Composable
internal fun AreaMapRow(uiState: SettingsUiState, onAction: (SettingsUiAction) -> Unit, modifier: Modifier = Modifier) {
    val area = uiState.areaMap
    val context = LocalContext.current
    GroupedRow(
        headline = stringResource(R.string.settings_area_map),
        supporting = when {
            area == AreaMap.Unknown -> "" // keeps the row's height until the saved state is read
            uiState.areaNoLocation && area == AreaMap.None -> stringResource(R.string.settings_area_map_no_location)
            area is AreaMap.Downloading -> stringResource(R.string.settings_area_map_downloading, area.percent)
            area is AreaMap.Saved -> stringResource(R.string.settings_area_map_saved, Formatter.formatShortFileSize(context, area.bytes))
            else -> stringResource(R.string.settings_area_map_body)
        },
        leading = { Icon(Icons.Filled.DownloadForOffline, contentDescription = null) },
        trailing = if (area == AreaMap.None || area == AreaMap.Unknown) {
            null
        } else {
            {
                // The 48 dp button centres its icon 12 dp in from the edge: shift it so it lines up with plain trailing icons.
                IconButton(onClick = { onAction(SettingsUiAction.DeleteAreaMap) }, modifier = Modifier.offset(x = 12.dp)) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.settings_area_map_delete))
                }
            }
        },
        onClick = { onAction(SettingsUiAction.SaveAreaMap) }.takeUnless { area is AreaMap.Downloading || area == AreaMap.Unknown },
        modifier = modifier,
    )
}

/** Language (Android 13+) and theme rows; each opens a one-of-N dialog. */
@Composable
private fun DisplayGroup(uiState: SettingsUiState, onAction: (SettingsUiAction) -> Unit) {
    var picking by remember { mutableStateOf<Picker?>(null) }
    val language = uiState.language
    GroupedItems(count = if (language != null) 2 else 1) { index ->
        if (language != null && index == 0) {
            GroupedRow(
                headline = stringResource(R.string.settings_language),
                supporting = stringResource(language.label),
                leading = { Icon(Icons.Filled.Language, contentDescription = null) },
                onClick = { picking = Picker.LANGUAGE },
            )
        } else {
            GroupedRow(
                headline = stringResource(R.string.settings_theme),
                supporting = stringResource(uiState.theme.label()),
                leading = { Icon(Icons.Filled.Contrast, contentDescription = null) },
                onClick = { picking = Picker.THEME },
            )
        }
    }
    when (picking) {
        Picker.LANGUAGE -> ChoiceDialog(
            title = R.string.settings_language,
            options = AppLanguage.entries.map { it.label },
            selected = AppLanguage.entries.indexOf(language),
            onSelect = { onAction(SettingsUiAction.SetLanguage(AppLanguage.entries[it])) },
            onDismiss = { picking = null },
        )
        Picker.THEME -> ChoiceDialog(
            title = R.string.settings_theme,
            options = AppTheme.entries.map { it.label() },
            selected = uiState.theme.ordinal,
            onSelect = { onAction(SettingsUiAction.SetTheme(AppTheme.entries[it])) },
            onDismiss = { picking = null },
        )
        null -> Unit
    }
}

private enum class Picker { LANGUAGE, THEME }

private fun AppTheme.label() = when (this) {
    AppTheme.SYSTEM -> R.string.settings_option_system
    AppTheme.LIGHT -> R.string.settings_theme_light
    AppTheme.DARK -> R.string.settings_theme_dark
}

/** One-of-N choice: a tap selects and closes. */
@Composable
private fun ChoiceDialog(title: Int, options: List<Int>, selected: Int, onSelect: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column {
                options.forEachIndexed { index, label ->
                    GroupedRow(
                        headline = stringResource(label),
                        leading = { RadioButton(selected = index == selected, onClick = null) },
                        modifier = Modifier.selectable(index == selected, role = Role.RadioButton) {
                            onDismiss()
                            onSelect(index)
                        },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun BikePickerDialog(choices: List<BondedBike>, current: BondedBike?, onAction: (SettingsUiAction) -> Unit) {
    AlertDialog(
        onDismissRequest = { onAction(SettingsUiAction.DismissBikePicker) },
        title = { Text(stringResource(R.string.onboarding_bike_title)) },
        text = {
            if (choices.isEmpty()) {
                Text(stringResource(R.string.bike_empty_body))
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    choices.forEach { bike ->
                        val selected = bike.mac == current?.mac
                        GroupedRow(
                            headline = bikeId(bike),
                            supporting = bike.name,
                            leading = { RadioButton(selected = selected, onClick = null) },
                            modifier = Modifier.selectable(selected, role = Role.RadioButton) {
                                onAction(SettingsUiAction.SelectBike(bike))
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = { onAction(SettingsUiAction.DismissBikePicker) }) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@PreviewLightDark
@Composable
private fun SettingsScreenPreview() {
    NmaxConnectTheme {
        SettingsScreen(
            uiState = SettingsUiState(
                bike = BondedBike("NMAX 155", "00:11:22:33:44:55"),
                version = "1.0",
                granted = setOf(AppPermission.BLUETOOTH, AppPermission.LOCATION, AppPermission.DASH_NOTIFICATIONS),
                areaMap = AreaMap.Saved(42_000_000),
                language = AppLanguage.SYSTEM,
                bikeLoaded = true,
            ),
            onAction = {},
        )
    }
}

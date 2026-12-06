package com.lampp.nmaxconnect.feature.settings

import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.patcher.InstallStatus
import com.lampp.nmaxconnect.core.patcher.PatchFailure
import com.lampp.nmaxconnect.core.patcher.PatchState
import com.lampp.nmaxconnect.core.patcher.PatchTarget
import com.lampp.nmaxconnect.core.settings.DashMapSource
import com.lampp.nmaxconnect.ui.components.GroupedItems
import com.lampp.nmaxconnect.ui.components.GroupedRow
import com.lampp.nmaxconnect.ui.theme.NmaxConnectTheme
import kotlinx.coroutines.delay

/** The Map section's choices, in the order the rider reads them. */
private val DASH_MAP_ORDER = listOf(DashMapSource.AUTO, DashMapSource.GMAPS, DashMapSource.WAZE, DashMapSource.OSM)

/**
 * Who draws the dash map, one at a time. Google Maps NMAX and Waze NMAX carry an Install or Update button when they
 * need one; while one installs, its row shows the run's progress.
 */
@Composable
internal fun DashMapGroup(
    uiState: SettingsUiState,
    apps: PatchedAppsUiState,
    onAction: (SettingsUiAction) -> Unit,
    onPatchAction: (PatchedAppsUiAction) -> Unit,
) {
    val running = RunStep.current(apps.run)
    val runTarget = apps.run.runTarget()
    GroupedItems(count = DASH_MAP_ORDER.size) { index ->
        val source = DASH_MAP_ORDER[index]
        val selected = source == uiState.dashMapSource
        val need = installNeeded(source, apps.apps)
        Column {
            GroupedRow(
                headline = stringResource(source.label()),
                supporting = when {
                    need != null -> needText(need.second)
                    source == DashMapSource.AUTO && selected -> autoSupporting(uiState)
                    else -> null
                },
                leading = { RadioButton(selected = selected, onClick = null) },
                trailing = need?.let { (target, status) ->
                    {
                        FilledTonalButton(onClick = { onPatchAction(PatchedAppsUiAction.Install(target)) }, enabled = running == null) {
                            val update = status == InstallStatus.UPDATE_AVAILABLE
                            Text(stringResource(if (update) R.string.patched_apps_update else R.string.patched_apps_install))
                        }
                    }
                },
                modifier = Modifier.selectable(selected, role = Role.RadioButton) { onAction(SettingsUiAction.SetDashMapSource(source)) },
            )
            if (running != null && runTarget != null && runTarget.row() == source) {
                PatchProgress(apps.run, runTarget, apps.timing, onCancel = { onPatchAction(PatchedAppsUiAction.Dismiss) })
            }
        }
    }
    (apps.run as? PatchState.Failed)?.let { FailureDialog(it, onPatchAction) }
}

/** The app [source] needs installed or updated first, with its status. Null when ready. */
private fun installNeeded(source: DashMapSource, apps: Map<PatchTarget, InstallStatus>): Pair<PatchTarget, InstallStatus>? {
    val targets = when (source) {
        DashMapSource.GMAPS -> listOf(PatchTarget.GMAPS)
        DashMapSource.WAZE -> listOf(PatchTarget.WAZE)
        DashMapSource.AUTO, DashMapSource.OSM -> emptyList()
    }
    return targets.firstNotNullOfOrNull { target -> apps[target]?.takeIf { it != InstallStatus.INSTALLED }?.let { target to it } }
}

@Composable
private fun needText(status: InstallStatus): String = when {
    status == InstallStatus.UPDATE_AVAILABLE -> stringResource(R.string.patched_apps_update_available)
    else -> stringResource(R.string.patched_apps_not_installed)
}

/** The row a run shows under. */
private fun PatchTarget.row() = when (this) {
    PatchTarget.WAZE -> DashMapSource.WAZE
    PatchTarget.GMAPS -> DashMapSource.GMAPS
}

/**
 * Overall share and time left above a single progress bar, then a spinner with what the run is doing.
 * Phases that report no share fill by time against how long they took last time, so the bar never sits still.
 */
@Composable
private fun PatchProgress(run: PatchState, target: PatchTarget, timing: RunTiming, onCancel: () -> Unit) {
    val phase = RunPhase.current(run) ?: return
    val now by produceState(SystemClock.elapsedRealtime()) {
        while (true) {
            delay(1_000)
            value = SystemClock.elapsedRealtime()
        }
    }
    val estimate = RunProgress.estimate(
        RunPhase.of(target),
        phase,
        RunPhase.fraction(run),
        (now - timing.phaseSince).coerceAtLeast(0),
        timing::expectedMs,
    )
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 8.dp)) {
        Text(
            overallText((estimate.overall * 100).toInt(), estimate.leftMs),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        LinearProgressIndicator(
            progress = { estimate.overall },
            modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
            drawStopIndicator = {},
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(
                phaseText(run, phase),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
        }
    }
}

@Composable
private fun phaseText(run: PatchState, phase: RunPhase): String = when {
    run is PatchState.Downloading && run.progress > 0f ->
        stringResource(R.string.patched_apps_phase_download_percent, (run.progress * 100).toInt())
    else -> stringResource(phase.label)
}

@Composable
private fun overallText(percent: Int, leftMs: Long): String = when {
    leftMs < 60_000 -> stringResource(R.string.patched_apps_percent, percent) // the bar shows the last minute itself
    else -> stringResource(
        R.string.patched_apps_overall,
        percent,
        stringResource(R.string.patched_apps_left_minutes, ((leftMs + 59_999) / 60_000).toInt()),
    )
}

@Composable
private fun FailureDialog(failed: PatchState.Failed, onAction: (PatchedAppsUiAction) -> Unit) {
    // The rider stopped it on purpose: nothing to explain.
    if (failed.failure == PatchFailure.INSTALL_CANCELLED) return
    val app = stringResource(failed.target.title)
    val dismiss = { onAction(PatchedAppsUiAction.Dismiss) }
    val (body, confirm) = when (failed.failure) {
        PatchFailure.INSTALL_NOT_ALLOWED ->
            stringResource(R.string.patched_apps_error_not_allowed) to
                (R.string.patched_apps_open_settings to PatchedAppsUiAction.AllowInstall)
        PatchFailure.SIGNATURE_CONFLICT ->
            stringResource(R.string.patched_apps_error_conflict, app) to
                (R.string.patched_apps_uninstall to PatchedAppsUiAction.Uninstall(failed.target))
        PatchFailure.DOWNLOAD_FAILED ->
            stringResource(R.string.patched_apps_error_download, app) to
                (R.string.patched_apps_try_again to PatchedAppsUiAction.Install(failed.target))
        PatchFailure.UNAVAILABLE -> stringResource(R.string.patched_apps_error_unavailable, app) to null
        else ->
            listOfNotNull(stringResource(R.string.patched_apps_error_failed, app), failed.detail).joinToString("\n\n") to
                (R.string.patched_apps_try_again to PatchedAppsUiAction.Install(failed.target))
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.patched_apps_error_title, app)) },
        text = { Text(body) },
        confirmButton = {
            if (confirm != null) {
                TextButton(onClick = { onAction(confirm.second) }) { Text(stringResource(confirm.first)) }
            } else {
                TextButton(onClick = dismiss) { Text(stringResource(R.string.patched_apps_close)) }
            }
        },
        dismissButton = confirm?.let { { TextButton(onClick = dismiss) { Text(stringResource(R.string.patched_apps_close)) } } },
    )
}

internal fun DashMapSource.label() = when (this) {
    DashMapSource.OSM -> R.string.settings_dash_map_osm
    DashMapSource.WAZE -> R.string.settings_dash_map_waze
    DashMapSource.GMAPS -> R.string.settings_dash_map_gmaps
    DashMapSource.AUTO -> R.string.settings_dash_map_auto
}

/** What Auto follows right now. */
@Composable
private fun autoSupporting(uiState: SettingsUiState): String {
    val target = uiState.dashTarget
    return when {
        target?.navigating == true -> stringResource(R.string.settings_dash_map_auto_on_dash, stringResource(target.source.label()))
        else -> stringResource(R.string.settings_dash_map_auto_waiting)
    }
}

@PreviewLightDark
@Composable
private fun DashMapGroupPreview() = NmaxConnectTheme {
    DashMapGroup(
        uiState = SettingsUiState(dashMapSource = DashMapSource.WAZE),
        apps = PatchedAppsUiState(
            apps = mapOf(PatchTarget.WAZE to InstallStatus.NOT_INSTALLED, PatchTarget.GMAPS to InstallStatus.INSTALLED),
            run = PatchState.Downloading(PatchTarget.WAZE, 0.4f),
        ),
        onAction = {},
        onPatchAction = {},
    )
}

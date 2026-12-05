package com.lampp.nmaxconnect.feature.navigate

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.gmaps.GmapsModClient
import com.lampp.nmaxconnect.core.settings.DashMapSource
import com.lampp.nmaxconnect.core.wazenmax.WazeNmaxClient
import com.lampp.nmaxconnect.ui.theme.NmaxConnectTheme

/** One patched map app the Navigate tab can launch; [onOpen] is null when it is not installed. */
private data class DashAppChoice(val name: String, val icon: ImageBitmap?, val onOpen: (() -> Unit)?)

/** The other patched map app paired with [source] (WAZE <-> GMAPS). */
internal fun otherDashApp(source: DashMapSource): DashMapSource =
    if (source == DashMapSource.GMAPS) DashMapSource.WAZE else DashMapSource.GMAPS

@Composable
private fun rememberDashAppChoice(app: DashMapSource): DashAppChoice {
    val context = LocalContext.current
    val pm = context.packageManager
    val gmaps = app == DashMapSource.GMAPS
    val host = if (gmaps) GmapsModClient.GMAPS_HOST else WazeNmaxClient.DASH_HOST
    val launch = remember(host) { pm.getLaunchIntentForPackage(host) }
    val icon = remember(host) { runCatching { pm.getApplicationIcon(host).toBitmap().asImageBitmap() }.getOrNull() }
    return DashAppChoice(
        name = stringResource(if (gmaps) R.string.nav_dash_app_gmaps else R.string.nav_dash_app_waze),
        icon = icon,
        onOpen = launch?.let { { context.startActivity(it) } },
    )
}

/**
 * Navigate tab while an explicit patched app ([source] is WAZE or GMAPS) draws the dash map: the rider searches and
 * drives in that app instead, and can also launch (or install) the other patched app or switch to OpenStreetMap.
 */
@Composable
fun DashAppNavRoute(
    source: DashMapSource,
    onUseOsm: () -> Unit,
    onInstall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val chosen = rememberDashAppChoice(source)
    val other = rememberDashAppChoice(otherDashApp(source))
    DashAppNavScreen(chosen = chosen, other = other, onUseOsm = onUseOsm, onInstall = onInstall, modifier = modifier)
}

/**
 * Banner for an explicit patched app: [chosen] has the icon, title, body and primary button; [other] gets a secondary
 * button so the rider can jump to (or install) it too. "Switch to OpenStreetMap" asks before [onUseOsm].
 */
@Composable
private fun DashAppNavScreen(
    chosen: DashAppChoice,
    other: DashAppChoice,
    onUseOsm: () -> Unit,
    onInstall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmOsm by rememberSaveable { mutableStateOf(false) }
    if (confirmOsm) {
        UseOsmDialog(
            onConfirm = {
                confirmOsm = false
                onUseOsm()
            },
            onDismiss = { confirmOsm = false },
        )
    }
    Surface(color = MaterialTheme.colorScheme.surface, modifier = modifier.fillMaxSize()) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.safeDrawingPadding().padding(24.dp),
        ) {
            chosen.icon?.let {
                Image(it, contentDescription = null, modifier = Modifier.size(96.dp))
                Spacer(Modifier.height(24.dp))
            }
            Text(
                stringResource(R.string.nav_dash_app_title, chosen.name),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(
                    if (chosen.onOpen != null) R.string.nav_dash_app_body else R.string.nav_dash_app_missing,
                    chosen.name,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            DashAppButton(
                app = chosen,
                colors = ButtonDefaults.buttonColors(),
                onClick = chosen.onOpen ?: onInstall,
            )
            Spacer(Modifier.height(8.dp))
            DashAppButton(
                app = other,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary,
                ),
                onClick = other.onOpen ?: onInstall,
            )
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { confirmOsm = true }) { Text(stringResource(R.string.nav_dash_app_use_osm)) }
        }
    }
}

/** Switching the dash to OSM changes the Dash map setting, so say what it does and where to undo it. */
@Composable
private fun UseOsmDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.nav_dash_osm_confirm_title)) },
        text = { Text(stringResource(R.string.nav_dash_osm_confirm_body)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.nav_dash_osm_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Open (or, when missing, install) one patched app. */
@Composable
private fun DashAppButton(app: DashAppChoice, colors: ButtonColors, onClick: () -> Unit) {
    Button(onClick = onClick, colors = colors) {
        Icon(
            if (app.onOpen != null) Icons.AutoMirrored.Filled.OpenInNew else Icons.Filled.Download,
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.IconSize),
        )
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        val label = if (app.onOpen != null) R.string.nav_dash_app_open else R.string.patched_apps_install_app
        Text(stringResource(label, app.name))
    }
}

@PreviewLightDark
@Composable
private fun DashAppNavScreenPreview() = NmaxConnectTheme {
    DashAppNavScreen(
        chosen = DashAppChoice("Google Maps NMAX", icon = null, onOpen = {}),
        other = DashAppChoice("Waze NMAX", icon = null, onOpen = null),
        onUseOsm = {},
        onInstall = {},
    )
}

@PreviewLightDark
@Composable
private fun UseOsmDialogPreview() = NmaxConnectTheme { UseOsmDialog(onConfirm = {}, onDismiss = {}) }

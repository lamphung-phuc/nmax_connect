package com.lampp.nmaxconnect.feature.navigate

import androidx.activity.compose.LocalActivity
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lampp.nmaxconnect.MainActivity
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.gmaps.GmapsModClient
import com.lampp.nmaxconnect.core.settings.DashMapSource
import com.lampp.nmaxconnect.core.wazenmax.WazeNmaxClient
import com.lampp.nmaxconnect.feature.map.ui.MapRoot
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel
import com.lampp.nmaxconnect.feature.map.ui.settings.SettingsScreen
import com.lampp.nmaxconnect.feature.map.ui.theme.MapTheme
import com.lampp.nmaxconnect.feature.map.ui.theme.isAppInDarkTheme
import com.lampp.nmaxconnect.ui.components.RideLoading
import com.lampp.nmaxconnect.ui.theme.NmaxConnectTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The Navigate tab is Map itself, on the Activity's view model so links handled there reach it. */
@Composable
fun MapTab(onOpenVoiceLibrary: () -> Unit, onOpenSettings: () -> Unit, onOpenPatchedApps: () -> Unit) {
    val activity = LocalActivity.current as? MainActivity ?: return
    val vm: MapViewModel by activity.viewModels()
    val navVm = hiltViewModel<DashOnlyNavViewModel>()
    val navState by navVm.uiState.collectAsStateWithLifecycle()
    val navigating by remember(vm) { vm.state.map { it.navigating }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(initialValue = false)
    navState.dashApp?.let {
        DashAppNavRoute(it, onUseOsm = navVm::useOsm, onInstall = onOpenPatchedApps)
        return
    }
    MapTheme(darkTheme = isAppInDarkTheme()) {
        Box {
            MapRoot(
                vm = vm,
                onOpenVoiceLibrary = onOpenVoiceLibrary,
                onOpenSettings = onOpenSettings,
                browseButtons = {
                    if (navState.auto) {
                        AutoAppButton(DashMapSource.WAZE, onInstall = onOpenPatchedApps)
                        AutoAppButton(DashMapSource.GMAPS, onInstall = onOpenPatchedApps)
                    }
                },
            )
            AnimatedVisibility(
                visible = navState.dashOnly && navigating && !navState.mapOnPhone,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                RideLoading(stringResource(R.string.nav_dash_only)) {
                    FilledTonalButton(onClick = vm::stopNav) { Text(stringResource(R.string.nav_dash_only_end)) }
                }
            }
            if (navState.dashOnly && navigating) {
                DashCastButton(
                    onPhone = navState.mapOnPhone,
                    onToggle = { navVm.setMapOnPhone(!navState.mapOnPhone) },
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .safeDrawingPadding()
                        .padding(start = 16.dp),
                )
            }
        }
    }
}

/** Round quick-launch button for a patched map app under Auto, with an "open in new" badge in the bottom-right. */
@Composable
private fun AutoAppButton(app: DashMapSource, onInstall: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val pm = context.packageManager
    val gmaps = app == DashMapSource.GMAPS
    val host = if (gmaps) GmapsModClient.GMAPS_HOST else WazeNmaxClient.DASH_HOST
    val launch = remember(host) { pm.getLaunchIntentForPackage(host) }
    val icon = remember(host) { runCatching { pm.getApplicationIcon(host).toBitmap().asImageBitmap() }.getOrNull() }
    val name = stringResource(if (gmaps) R.string.nav_dash_app_gmaps else R.string.nav_dash_app_waze)
    AutoAppButtonFace(
        name = name,
        icon = icon,
        installed = launch != null,
        onClick = launch?.let { { context.startActivity(it) } } ?: onInstall,
        modifier = modifier,
    )
}

@Composable
private fun AutoAppButtonFace(
    name: String,
    icon: ImageBitmap?,
    installed: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(if (installed) R.string.nav_dash_app_open else R.string.patched_apps_install_app, name)
    Box(modifier = modifier.size(48.dp)) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (icon != null) {
                    Image(
                        bitmap = icon,
                        contentDescription = label,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().clip(CircleShape),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.Map,
                        contentDescription = label,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.align(Alignment.BottomEnd).size(16.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

/** Round cast FAB matching [DashCastUi]: flips our OSM trip between the dash and the phone. */
@Composable
private fun DashCastButton(onPhone: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    FloatingActionButton(
        onClick = onToggle,
        shape = CircleShape,
        containerColor = if (onPhone) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.primaryContainer,
        contentColor = if (onPhone) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onPrimaryContainer,
        elevation = FloatingActionButtonDefaults.elevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
            focusedElevation = 0.dp,
            hoveredElevation = 0.dp,
        ),
        modifier = modifier.size(56.dp),
    ) {
        Icon(
            imageVector = if (onPhone) Icons.Filled.Cast else Icons.Filled.CastConnected,
            contentDescription = stringResource(
                if (onPhone) R.string.nav_dash_cast_to_dash else R.string.nav_dash_cast_to_phone,
            ),
        )
    }
}

/** Map's settings, opened from the search bar's gear. */
@Composable
fun MapSettingsRoute(openVoiceLibrary: Boolean, navigateUp: () -> Unit, onShowMap: () -> Unit) {
    val activity = LocalActivity.current as? MainActivity ?: return
    val vm: MapViewModel by activity.viewModels()
    // The app's theme, not MapTheme: these pages sit beside Settings and should read the same.
    SettingsScreen(vm = vm, onBack = navigateUp, onShowMap = onShowMap, openVoiceLibrary = openVoiceLibrary)
}

@PreviewLightDark
@Composable
private fun MapTabPreview() = MapTab(onOpenVoiceLibrary = {}, onOpenSettings = {}, onOpenPatchedApps = {})

@PreviewLightDark
@Composable
private fun MapTabControlsPreview() = NmaxConnectTheme {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(16.dp)) {
            AutoAppButtonFace("Waze NMAX", icon = null, installed = true, onClick = {})
            DashCastButton(onPhone = false, onToggle = {})
            DashCastButton(onPhone = true, onToggle = {})
        }
    }
}

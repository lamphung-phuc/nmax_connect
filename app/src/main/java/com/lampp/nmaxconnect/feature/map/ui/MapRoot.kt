package com.lampp.nmaxconnect.feature.map.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.hilt.navigation.compose.hiltViewModel
import com.lampp.nmaxconnect.feature.map.ui.map.MapScreen
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel
import com.lampp.nmaxconnect.feature.map.ui.place.PlaceOverlays
import kotlinx.coroutines.flow.first

/**
 * Root composable. Settings is the host app's page ([com.lampp.nmaxconnect.feature.map.ui.settings.SettingsScreen]) on the
 * same [MapViewModel]; [onOpenVoiceLibrary] goes there.
 */
@Composable
fun MapRoot(
    vm: MapViewModel = hiltViewModel(),
    onOpenVoiceLibrary: () -> Unit,
    onOpenSettings: () -> Unit,
    browseButtons: @Composable ColumnScope.() -> Unit = {},
) {
    // Day/night theme clock (issue #262). ONE ticker for the whole app: the sun answer lives in
    // AppTheme.night, so every composable that asks "am I dark" reads a plain state instead of
    // running the sun math itself. A minute is far finer than the thing being detected (sunset
    // moves the boundary once a day) and costs a closed-form calculation per tick.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            // Waits while the app is in the background: the effect outlives onStop, and nothing
            // drawn needs the answer until the app is back.
            com.lampp.nmaxconnect.feature.map.ui.AppVisibility.foreground.first { it }
            com.lampp.nmaxconnect.feature.map.ui.theme.AppTheme.refreshNight()
            kotlinx.coroutines.delay(60_000L)
        }
    }

    Box {
        // The no-voice heads-up's pill: straight into the voice library.
        MapScreen(
            vm = vm,
            onOpenVoiceSettings = onOpenVoiceLibrary,
            onOpenSettings = onOpenSettings,
            browseButtons = browseButtons,
        )
        // Full-screen photo viewer + reviews page render HERE, in the activity's own edge-to-edge
        // window (not a child Dialog) — genuinely full-screen and rotation-safe. Last child = top
        // z-order, above the map + sheet + settings.
        PlaceOverlays()
    }
}

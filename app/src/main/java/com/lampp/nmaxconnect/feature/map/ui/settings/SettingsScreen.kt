package com.lampp.nmaxconnect.feature.map.ui.settings

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel
import com.lampp.nmaxconnect.feature.map.ui.settings.sections.NavigationSettingsScreen
import com.lampp.nmaxconnect.feature.map.ui.settings.sections.OfflineSettingsScreen
import com.lampp.nmaxconnect.feature.map.ui.settings.sections.SavedPlacesSettingsScreen
import com.lampp.nmaxconnect.feature.map.ui.settings.sections.VoiceSettingsScreen

// A page preview must not steal keypad focus from the page the user is leaving.
internal val LocalSettingsPageActive = androidx.compose.runtime.compositionLocalOf { true }

/** Map's settings as a host page: [onBack] leaves the hub, [onShowMap] is for the pages that hand
 *  over to the map (pick an area, replay a trip, open a saved route). */
@Composable
fun SettingsScreen(
    vm: MapViewModel,
    onBack: () -> Unit,
    onShowMap: () -> Unit,
    openVoiceLibrary: Boolean = false,
) {
    SettingsPages(vm, onBack, onShowMap, openVoiceLibrary)
}

@Composable
private fun SettingsPages(vm: MapViewModel, onBack: () -> Unit, close: () -> Unit, openVoiceLibrary: Boolean) {
    val navController = androidx.navigation.compose.rememberNavController()
    var cameFrom by rememberSaveable { mutableStateOf(SettingsSection.HUB) }
    val currentEntry by navController.currentBackStackEntryAsState()
    androidx.compose.runtime.LaunchedEffect(currentEntry) {
        val route = currentEntry?.destination?.route
        SettingsSection.entries.firstOrNull { it.route == route && it != SettingsSection.HUB }
            ?.let { cameFrom = it }
    }
    var voiceOpened by rememberSaveable { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (openVoiceLibrary && !voiceOpened) {
            voiceOpened = true
            navController.navigate(SettingsSection.VOICE.route)
        }
    }
    val toHub: () -> Unit = { navController.popBackStack(SettingsSection.HUB.route, false) }
    androidx.navigation.compose.NavHost(
        navController = navController,
        startDestination = SettingsSection.HUB.route,
        modifier = androidx.compose.ui.Modifier.fillMaxSize(),
        enterTransition = {
            com.lampp.nmaxconnect.ui.theme.AppMotion.forwardEnter
        },
        exitTransition = {
            com.lampp.nmaxconnect.ui.theme.AppMotion.forwardExit
        },
        popEnterTransition = {
            com.lampp.nmaxconnect.ui.theme.AppMotion.backwardEnter
        },
        popExitTransition = {
            com.lampp.nmaxconnect.ui.theme.AppMotion.backwardExit
        },
        // Same back-gesture motion as the app's NavHost (NmaxApp).
        predictivePopEnterTransition = { com.lampp.nmaxconnect.ui.theme.AppMotion.backGestureEnter },
        predictivePopExitTransition = { com.lampp.nmaxconnect.ui.theme.AppMotion.backGestureExit },
    ) {
        SettingsSection.entries.forEach { section ->
            composable(section.route) { entry ->
                val highlight = entry.savedStateHandle.get<String>("highlight")
                val open: (SettingsSection, String?) -> Unit = { target, label ->
                    cameFrom = target
                    navController.navigate(target.route) {
                        popUpTo(SettingsSection.HUB.route)
                        launchSingleTop = true
                    }
                    navController.currentBackStackEntry?.savedStateHandle?.set("highlight", label)
                }
                val lifecycleState by entry.lifecycle.currentStateAsState()
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalSettingsHighlight provides highlight,
                    LocalSettingsPageActive provides (lifecycleState == androidx.lifecycle.Lifecycle.State.RESUMED),
                ) {
                    when (section) {
                        SettingsSection.HUB -> SettingsHub(
                            returnTo = cameFrom.takeIf { it != SettingsSection.HUB },
                            onOpen = open,
                            onBack = onBack,
                        )
                        SettingsSection.NAVIGATION -> NavigationSettingsScreen(onBack = toHub)
                        SettingsSection.VOICE -> VoiceSettingsScreen(vm, onBack = toHub)
                        SettingsSection.OFFLINE -> OfflineSettingsScreen(vm, onBack = toHub, onCloseSettings = close)
                        SettingsSection.SAVED_PLACES -> SavedPlacesSettingsScreen(vm, onBack = toHub, onCloseSettings = close)
                    }
                }
            }
        }
    }
}

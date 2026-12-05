package com.lampp.nmaxconnect.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.Directions
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TwoWheeler
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.maintenance.ServiceItem
import com.lampp.nmaxconnect.core.places.SharedLocationInbox
import com.lampp.nmaxconnect.core.settings.AppSettingsRepository
import com.lampp.nmaxconnect.core.update.UpdateRepository
import com.lampp.nmaxconnect.feature.bike.BikeRoute
import com.lampp.nmaxconnect.feature.bike.MaintenanceHistoryRoute
import com.lampp.nmaxconnect.feature.bike.ServiceDetailRoute
import com.lampp.nmaxconnect.feature.debug.DebugLinkRoute
import com.lampp.nmaxconnect.feature.home.HomeRoute
import com.lampp.nmaxconnect.feature.navigate.MapSettingsRoute
import com.lampp.nmaxconnect.feature.navigate.MapTab
import com.lampp.nmaxconnect.feature.onboarding.OnboardingRoute
import com.lampp.nmaxconnect.feature.settings.CreditsScreen
import com.lampp.nmaxconnect.feature.settings.SettingsRoute
import com.lampp.nmaxconnect.feature.trips.TripDetailRoute
import com.lampp.nmaxconnect.feature.trips.TripsRoute
import com.lampp.nmaxconnect.feature.vehicle.DashEditorRoute
import com.lampp.nmaxconnect.feature.vehicle.VehicleRoute
import com.lampp.nmaxconnect.ui.theme.AppMotion
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.reflect.KClass
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.Serializable

@Serializable data object HomeDestination

@Serializable data object NavigateDestination

@Serializable data object BikeDestination

@Serializable data object VehicleDestination

@Serializable data object SettingsDestination

@Serializable data object DebugDestination

@Serializable data object CreditsDestination

@Serializable data class MapSettingsDestination(val voiceLibrary: Boolean = false)

@Serializable data class ServiceDestination(val item: ServiceItem)

@Serializable data object TripsDestination

@Serializable data class DashEditorDestination(val waze: Boolean)

@Serializable data object MaintenanceDestination

@Serializable data class TripDestination(val startMs: Long)

private enum class TopLevel(
    val route: Any,
    val routeClass: KClass<*>,
    val label: Int,
    val icon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    HOME(HomeDestination, HomeDestination::class, R.string.tab_home, Icons.Filled.Home, Icons.Outlined.Home),
    BIKE(BikeDestination, BikeDestination::class, R.string.tab_bike, Icons.Filled.TwoWheeler, Icons.Outlined.TwoWheeler),
    NAVIGATE(NavigateDestination, NavigateDestination::class, R.string.tab_navigate, Icons.Filled.Directions, Icons.Outlined.Directions),
    VEHICLE(VehicleDestination, VehicleDestination::class, R.string.tab_vehicle, Icons.Filled.Cast, Icons.Outlined.Cast),
    SETTINGS(SettingsDestination, SettingsDestination::class, R.string.tab_settings, Icons.Filled.Settings, Icons.Outlined.Settings),
}

enum class AppStage { LOADING, ONBOARDING, MAIN }

@HiltViewModel
class AppViewModel @Inject constructor(
    settingsRepository: AppSettingsRepository,
    private val sharedInbox: SharedLocationInbox,
    private val updateRepository: UpdateRepository,
) : ViewModel() {

    /** A shared place is waiting; the Navigate tab takes it once shown. */
    val sharePending: StateFlow<Boolean> = sharedInbox.text
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val stage: StateFlow<AppStage> = settingsRepository.settings
        .map { if (it.onboardingDone) AppStage.MAIN else AppStage.ONBOARDING }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppStage.LOADING)

    val pendingUpdates: StateFlow<Int> = updateRepository.pending

    /** A patched app's update prompt opened the app: Settings shows the Waze/Maps NMAX rows. */
    val openUpdates: StateFlow<Boolean> = updateRepository.openRequest

    fun onUpdatesOpened() = updateRepository.takeOpen()

    /** The tab is open and Map has the share; clearing lets the next share open the tab again. */
    fun onShareOpened() {
        sharedInbox.take()
    }
}

/** App root: onboarding until it's done, then the tabbed main area. */
@Composable
fun NmaxApp(viewModel: AppViewModel = hiltViewModel()) {
    val stage by viewModel.stage.collectAsStateWithLifecycle()
    val sharePending by viewModel.sharePending.collectAsStateWithLifecycle()
    val pendingUpdates by viewModel.pendingUpdates.collectAsStateWithLifecycle()
    val openUpdates by viewModel.openUpdates.collectAsStateWithLifecycle()
    AnimatedContent(targetState = stage, transitionSpec = { AppMotion.fadeThrough() }, label = "stage") {
        when (it) {
            AppStage.LOADING -> Unit // DataStore answers within a frame or two; avoids flashing onboarding
            AppStage.ONBOARDING -> OnboardingRoute()
            AppStage.MAIN -> MainArea(sharePending, pendingUpdates, viewModel::onShareOpened, openUpdates, viewModel::onUpdatesOpened)
        }
    }
}

@Composable
private fun MainArea(
    sharePending: Boolean,
    pendingUpdates: Int,
    onShareOpened: () -> Unit,
    openUpdates: Boolean,
    onUpdatesOpened: () -> Unit,
) {
    val navController = rememberNavController()
    LaunchedEffect(sharePending) {
        if (sharePending) {
            navController.navigateToTab(NavigateDestination)
            onShareOpened()
        }
    }
    LaunchedEffect(openUpdates) {
        if (openUpdates) {
            navController.navigateToTab(SettingsDestination)
            onUpdatesOpened()
        }
    }
    val entry by navController.currentBackStackEntryAsState()
    val destination = entry?.destination
    val onTab = TopLevel.entries.any { tab -> destination?.hasRoute(tab.routeClass) == true }

    Scaffold(
        bottomBar = {
            // Before the first entry is known, keep the bar shown rather than sliding it in on launch.
            AnimatedVisibility(visible = onTab || entry == null, enter = AppMotion.enterFromBottom, exit = AppMotion.exitToBottom) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    TopLevel.entries.forEach { tab ->
                        val selected = destination?.hierarchy?.any { it.hasRoute(tab.routeClass) } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = { navController.navigateToTab(tab.route) },
                            icon = {
                                val icon = if (selected) tab.icon else tab.unselectedIcon
                                if (tab == TopLevel.SETTINGS && pendingUpdates > 0) {
                                    BadgedBox(badge = { Badge() }) {
                                        Icon(icon, contentDescription = null)
                                    }
                                } else {
                                    Icon(icon, contentDescription = null)
                                }
                            },
                            label = { Text(stringResource(tab.label)) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        // Screens draw their own top bar; only the bottom bar's space is taken here.
        val bottom = PaddingValues(bottom = padding.calculateBottomPadding())
        NavHost(
            navController = navController,
            startDestination = HomeDestination,
            modifier = Modifier.padding(bottom).consumeWindowInsets(bottom),
            // Tabs are peers (fade through); Debug, a service part and rides are a level below their tab
            // (shared axis X, also on predictive back).
            enterTransition = { if (targetState.isPushed()) AppMotion.forwardEnter else AppMotion.fadeThroughEnter },
            exitTransition = { if (targetState.isPushed()) AppMotion.forwardExit else AppMotion.fadeThroughExit },
            popEnterTransition = { if (initialState.isPushed()) AppMotion.backwardEnter else AppMotion.fadeThroughEnter },
            popExitTransition = { if (initialState.isPushed()) AppMotion.backwardExit else AppMotion.fadeThroughExit },
            // The back gesture has its own pair (default: a shrinking card); it scrubs the same slide back instead.
            predictivePopEnterTransition = { if (initialState.isPushed()) AppMotion.backGestureEnter else AppMotion.fadeThroughEnter },
            predictivePopExitTransition = { if (initialState.isPushed()) AppMotion.backGestureExit else AppMotion.fadeThroughExit },
        ) {
            composable<HomeDestination> {
                HomeRoute(
                    onChooseBike = {
                        navController.navigateToTab(SettingsDestination)
                        navController.currentBackStackEntry?.savedStateHandle?.set(PICK_BIKE, true)
                    },
                    onOpenTrip = { navController.navigate(TripDestination(it)) },
                )
            }
            composable<NavigateDestination> {
                StayOnTab()
                MapTab(
                    onOpenVoiceLibrary = { navController.navigate(MapSettingsDestination(voiceLibrary = true)) },
                    onOpenSettings = { navController.navigate(MapSettingsDestination()) },
                    // Installing Waze or Google Maps NMAX lives with the dash map choice in Settings.
                    onOpenPatchedApps = { navController.navigateToTab(SettingsDestination) },
                )
            }
            composable<BikeDestination> {
                StayOnTab()
                BikeRoute(
                    onOpenService = { navController.navigate(ServiceDestination(it)) },
                    onOpenTrip = { navController.navigate(TripDestination(it)) },
                    onOpenTrips = { navController.navigate(TripsDestination) },
                    onOpenMaintenance = { navController.navigate(MaintenanceDestination) },
                )
            }
            composable<VehicleDestination> {
                StayOnTab()
                VehicleRoute(
                    onCustomize = { navController.navigate(DashEditorDestination(it)) },
                    onInstall = { navController.navigateToTab(SettingsDestination) },
                )
            }
            composable<SettingsDestination> { entry ->
                StayOnTab()
                // One shot: Home's "Choose bike" lands here with the picker already open.
                val pickBike = remember { entry.savedStateHandle.remove<Boolean>(PICK_BIKE) == true }
                SettingsRoute(
                    onOpenDebug = { navController.navigate(DebugDestination) },
                    onOpenCredits = { navController.navigate(CreditsDestination) },
                    openBikePicker = pickBike,
                )
            }
            composable<MapSettingsDestination> { entry ->
                val destination = entry.toRoute<MapSettingsDestination>()
                MapSettingsRoute(
                    openVoiceLibrary = destination.voiceLibrary,
                    navigateUp = navController::navigateUp,
                    onShowMap = { navController.navigateToTab(NavigateDestination) },
                )
            }
            composable<DashEditorDestination> { DashEditorRoute(navigateUp = navController::navigateUp) }
            composable<DebugDestination> { DebugLinkRoute(navigateUp = navController::navigateUp) }
            composable<CreditsDestination> { CreditsScreen(navigateUp = navController::navigateUp) }
            composable<ServiceDestination> { entry ->
                ServiceDetailRoute(entry.toRoute<ServiceDestination>().item, navigateUp = navController::navigateUp)
            }
            composable<MaintenanceDestination> {
                MaintenanceHistoryRoute(
                    onOpenService = { navController.navigate(ServiceDestination(it)) },
                    navigateUp = navController::navigateUp,
                )
            }
            composable<TripsDestination> {
                TripsRoute(onOpenTrip = { navController.navigate(TripDestination(it)) }, navigateUp = navController::navigateUp)
            }
            composable<TripDestination> { entry ->
                TripDetailRoute(entry.toRoute<TripDestination>().startMs, navigateUp = navController::navigateUp)
            }
        }
    }
}

/**
 * Back on a non-Home tab does nothing (tabs aren't a history to step back through). Registered before
 * the screen's own BackHandlers, so those (close search, close a card, leave routes) still win.
 */
@Composable
private fun StayOnTab() = BackHandler { }

private const val PICK_BIKE = "pickBike"

private fun NavBackStackEntry.isPushed() = PUSHED.any { destination.hasRoute(it) }

private val PUSHED = listOf(
    DashEditorDestination::class,
    DebugDestination::class,
    CreditsDestination::class,
    MapSettingsDestination::class,
    ServiceDestination::class,
    MaintenanceDestination::class,
    TripsDestination::class,
    TripDestination::class,
)

/** Standard tab switch: one copy of each tab, state saved/restored, back exits from the start tab. */
private fun NavHostController.navigateToTab(route: Any) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

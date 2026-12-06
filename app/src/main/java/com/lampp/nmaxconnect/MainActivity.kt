package com.lampp.nmaxconnect

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.lampp.nmaxconnect.core.bike.BikeLinkRepository
import com.lampp.nmaxconnect.core.bike.BikeLinkState
import com.lampp.nmaxconnect.core.bike.hasBluetoothPermission
import com.lampp.nmaxconnect.core.map.DashAppTrips
import com.lampp.nmaxconnect.core.navigation.MapBikeBridge
import com.lampp.nmaxconnect.core.navigation.NavState
import com.lampp.nmaxconnect.core.navigation.Navigator
import com.lampp.nmaxconnect.core.places.SharedLocationInbox
import com.lampp.nmaxconnect.core.settings.AppSettingsRepository
import com.lampp.nmaxconnect.core.settings.AppTheme
import com.lampp.nmaxconnect.core.update.UpdateRepository
import com.lampp.nmaxconnect.feature.map.MapHost
import com.lampp.nmaxconnect.feature.map.ui.AdaptiveDensity
import com.lampp.nmaxconnect.feature.map.ui.AppLocale
import com.lampp.nmaxconnect.feature.map.ui.AppVisibility
import com.lampp.nmaxconnect.feature.map.ui.Clock24
import com.lampp.nmaxconnect.feature.map.ui.StartView
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel
import com.lampp.nmaxconnect.feature.map.ui.theme.AppTheme as MapAppTheme
import com.lampp.nmaxconnect.feature.map.ui.theme.ThemeMode
import com.lampp.nmaxconnect.ui.navigation.NmaxApp
import com.lampp.nmaxconnect.ui.theme.NmaxConnectTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var sharedLocations: SharedLocationInbox

    @Inject lateinit var mapBikeBridge: MapBikeBridge

    @Inject lateinit var settingsRepository: AppSettingsRepository

    @Inject lateinit var linkRepository: BikeLinkRepository

    @Inject lateinit var navigator: Navigator

    @Inject lateinit var dashAppTrips: DashAppTrips

    @Inject lateinit var updateRepository: UpdateRepository

    private val themeFlow by lazy { settingsRepository.settings.map { it.theme } }

    /** Settings (onboarding done, theme) are read; until then the app has nothing to draw. */
    @Volatile private var settingsRead = false

    private val mapVm: MapViewModel by viewModels()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(AdaptiveDensity.wrap(newBase)))
    }

    override fun onResume() {
        super.onResume()
        Clock24.refresh(this)
    }

    override fun onStart() {
        super.onStart()
        AppVisibility.foreground.value = true
        updateRepository.checkIfDue()
    }

    override fun onStop() {
        super.onStop()
        AppVisibility.foreground.value = false
        StartView.saveLast(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The wordmark stays up until the first screen is known, instead of a blank frame.
        installSplashScreen().setKeepOnScreenCondition { !settingsRead }
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            settingsRepository.settings.first()
            settingsRead = true
        }
        // Only a fresh launch: after a rotation or process restore the same intent was already taken.
        if (savedInstanceState == null) autoConnect()
        connectOnTripStart()
        locateLinkOnScreen()
        AppLocale.onLocaleChanged = { recreate() }
        lifecycleScope.launch {
            if (savedInstanceState == null) {
                if (!dashAppTrips.forward(intent)) {
                    offerShared(intent)
                    MapHost.handleIntent(intent, mapVm)
                }
            } else if (dashAppTrips.host() == null) {
                MapHost.handleIntent(intent, mapVm)
            }
            mapVm.openStartView()
        }
        mapBikeBridge.attach(mapVm, this)
        if (savedInstanceState == null) mapBikeBridge.takeDashTrip(intent, mapVm)
        if (savedInstanceState == null) openUpdates(intent)
        setContent {
            val theme by themeFlow.collectAsStateWithLifecycle(AppTheme.SYSTEM)
            val dark = when (theme) {
                AppTheme.SYSTEM -> isSystemInDarkTheme()
                AppTheme.LIGHT -> false
                AppTheme.DARK -> true
            }
            // Map has no theme setting of its own: it follows the app's.
            MapAppTheme.mode.value = ThemeMode.valueOf(theme.name)
            // Status / nav bar icons follow the app theme, not the system one.
            DisposableEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            NmaxConnectTheme(darkTheme = dark) { NmaxApp() }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        lifecycleScope.launch {
            if (!dashAppTrips.forward(intent)) {
                offerShared(intent)
                MapHost.handleIntent(intent, mapVm)
            }
        }
        mapBikeBridge.takeDashTrip(intent, mapVm)
        openUpdates(intent)
    }

    /** A patched app's update prompt (PatchStartProvider.updateInfo) opens Settings. */
    private fun openUpdates(intent: Intent) {
        if (intent.action == ACTION_OPEN_UPDATES) updateRepository.requestOpen()
    }

    /** Without Bluetooth permission the Home card asks for it; the service would fail to start anyway. */
    private fun autoConnect() = lifecycleScope.launch {
        val settings = settingsRepository.settings.first()
        val bike = settings.bike
        if (settings.autoConnect && bike != null && hasBluetoothPermission(this@MainActivity)) linkRepository.start(bike.mac)
    }

    /**
     * Navigate tapped after auto-connect gave up (the rider planned for over a minute): connect again, under the
     * launch rules. A link already connecting or retrying is left alone (a restart would reset its handshake).
     * Only while on screen: Android refuses a foreground-service start from the background.
     */
    private fun connectOnTripStart() = lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.STARTED) {
            navigator.state.map { it is NavState.Active }.distinctUntilChanged()
                .drop(1) // the trip already running on (re)open: launch's autoConnect covers it
                .filter { it }
                .collect {
                    val link = linkRepository.state.value
                    if (link == BikeLinkState.Idle || link == BikeLinkState.MissingPermission) autoConnect()
                }
        }
    }

    /**
     * A link the bike started with the app closed has no location (the dash shows "Open the app"). Whenever the link is
     * up while the app is on screen, start the service again from here: it keeps the link and takes location, so the
     * dash switches to the map. Also covers the app being brought back from the background, not only a fresh launch.
     */
    private fun locateLinkOnScreen() = lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.STARTED) {
            linkRepository.state.map { it is BikeLinkState.Handshaking || it is BikeLinkState.Ready }.distinctUntilChanged()
                .filter { it }
                .collect {
                    val bike = settingsRepository.settings.first().bike
                    if (bike != null && hasBluetoothPermission(this@MainActivity)) linkRepository.start(bike.mac)
                }
        }
    }

    /** Google Maps "Share" sends text with a link; "Open with" / other apps send a `geo:` URI. */
    private fun offerShared(intent: Intent) = when (intent.action) {
        Intent.ACTION_SEND -> sharedLocations.offer(intent.getStringExtra(Intent.EXTRA_TEXT))
        Intent.ACTION_VIEW -> sharedLocations.offer(intent.dataString)
        else -> Unit
    }

    companion object {
        const val ACTION_OPEN_UPDATES = "com.lampp.nmaxconnect.OPEN_UPDATES"
    }
}

package com.lampp.nmaxconnect.core.bike

import android.Manifest
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.bike.ccu.CcuLinkRepository
import com.lampp.nmaxconnect.core.bike.ccu.DashCalls
import com.lampp.nmaxconnect.core.bike.ccu.DashMusic
import com.lampp.nmaxconnect.core.bike.ccu.DashNotificationListener
import com.lampp.nmaxconnect.core.bike.ccu.DashPhoneStatus
import com.lampp.nmaxconnect.core.bike.ccu.DashServiceDue
import com.lampp.nmaxconnect.core.bike.ccu.DashWeather
import com.lampp.nmaxconnect.core.bike.tft.DashPlaces
import com.lampp.nmaxconnect.core.di.MainImmediateDispatcher
import com.lampp.nmaxconnect.core.gmaps.GmapsModClient
import com.lampp.nmaxconnect.core.map.DashApps
import com.lampp.nmaxconnect.core.map.DashStreamer
import com.lampp.nmaxconnect.core.navigation.NavState
import com.lampp.nmaxconnect.core.navigation.Navigator
import com.lampp.nmaxconnect.core.settings.AppSettingsRepository
import com.lampp.nmaxconnect.core.settings.DashMapSource
import com.lampp.nmaxconnect.core.trips.TripRecorder
import com.lampp.nmaxconnect.core.wazenmax.WazeNmaxClient
import com.lampp.nmaxconnect.feature.map.service.NavigationService
import dagger.hilt.android.AndroidEntryPoint
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the bike links (TFT + CCU) and the map stream alive in the background
 * (FGS type connectedDevice, plus location so the map can follow GPS with the screen off).
 */
@AndroidEntryPoint
class BikeLinkService : Service() {

    @Inject lateinit var repository: BikeLinkRepository

    @Inject lateinit var ccuRepository: CcuLinkRepository

    @Inject lateinit var dashCalls: DashCalls

    @Inject lateinit var dashMusic: DashMusic

    @Inject lateinit var dashPhoneStatus: DashPhoneStatus

    @Inject lateinit var dashServiceDue: DashServiceDue

    @Inject lateinit var tripRecorder: TripRecorder

    @Inject lateinit var dashWeather: DashWeather

    @Inject lateinit var dashPlaces: DashPlaces

    @Inject lateinit var streamer: DashStreamer

    @Inject lateinit var dashApps: DashApps

    @Inject lateinit var settingsRepository: AppSettingsRepository

    @Inject lateinit var navigator: Navigator

    @Inject @MainImmediateDispatcher
    lateinit var mainDispatcher: CoroutineDispatcher

    private val scope by lazy { CoroutineScope(SupervisorJob() + mainDispatcher) }
    private var linkJob: Job? = null
    private var linkMac: String? = null
    private var located = false
    private var ccuJob: Job? = null
    private var notifyJob: Job? = null
    private var otherNavJob: Job? = null
    private var streamJob: Job? = null
    private var callsJob: Job? = null
    private var musicJob: Job? = null
    private var phoneStatusJob: Job? = null
    private var serviceDueJob: Job? = null
    private var tripJob: Job? = null
    private var weatherJob: Job? = null
    private var placesJob: Job? = null
    private var autoExitJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    /** Exported for Maps NMAX and Waze NMAX (PatchStartProvider hands them the token): other apps can't start or stop it. */
    private fun ignoredWithoutToken(intent: Intent?): Boolean {
        if (intent == null || intent.getStringExtra(EXTRA_TOKEN) == linkToken(this)) return false
        Log.w("BikeLinkService", "start without the link token ignored")
        if (notifyJob == null) { // not running: a startForegroundService must still reach startForeground
            runCatching { startForeground(withLocation = false) }
            stopSelf()
        }
        return true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (ignoredWithoutToken(intent)) return START_NOT_STICKY
        if (intent?.action == ACTION_EXIT) {
            BikePowerOnReceiver.holdOff(this)
            exitApp()
            return START_NOT_STICKY
        }
        val bikeMac = intent?.getStringExtra(EXTRA_BIKE_MAC)
        if (intent?.action == ACTION_STOP || bikeMac == null) {
            if (intent?.action == ACTION_STOP) BikePowerOnReceiver.holdOff(this)
            stopSelf()
            return START_NOT_STICKY
        }
        // A start from the background (the bike powering on) gets no GPS fixes even when Android lets the location type
        // through (the companion pairing does): claiming it drew one stale frame on the dash. Only the app on screen locates.
        val onScreen = intent.getBooleanExtra(EXTRA_ON_SCREEN, false) && flags and START_FLAG_REDELIVERY == 0
        val nowLocated = try {
            // a later start from the background must not take away the location the app on screen gave
            val withLocation = (onScreen || located) && hasLocationPermission()
            startForeground(withLocation)
            withLocation
        } catch (e: SecurityException) {
            try {
                startForeground(withLocation = false) // location FGS can't start from the background (bike powering on)
                false
            } catch (e: SecurityException) {
                stopSelf() // Bluetooth permission missing; the UI must request it first
                return START_NOT_STICKY
            }
        }
        Log.i("BikeLinkService", "foreground start, location=$nowLocated") // companion-pairing experiment: does a bike start get it?
        followGpsAgainIfLocated(nowLocated)

        // An OEM autostart block may have refused the bind when the app started; the rider may have lifted it since.
        DashNotificationListener.rebind(this)
        BikePowerOnReceiver.clearHold(this)
        repository.bikeSeen()
        startLinks(bikeMac)
        startDashFeatures()
        if (autoExitJob == null) autoExitJob = scope.launch { disconnectWhenIdle() }
        if (notifyJob == null) {
            notifyJob = scope.launch {
                repository.state.collect { state ->
                    getSystemService(NotificationManager::class.java)
                        .notify(NOTIFICATION_ID, notification(state.messageRes()))
                }
            }
        }
        if (otherNavJob == null) otherNavJob = scope.launch { watchOtherNavigating() }
        return START_REDELIVER_INTENT
    }

    private fun followGpsAgainIfLocated(nowLocated: Boolean) {
        // Started without location (the bike powering on with the app closed), now with it (app opened): GPS listeners
        // registered before never deliver, so the dash map sat on the world view. Restart the ones that follow GPS.
        // shortcut: relies on Android 14+ refusing a background location FGS; Android 12-13 start it and stay blind.
        if (nowLocated && !located) {
            streamJob?.cancel()
            streamJob = null
            tripJob?.cancel() // saves the ride and picks it up again
            tripJob = null
        }
        located = nowLocated
    }

    private fun startLinks(bikeMac: String) {
        // Every connect path lands here (app open, Connect, the bike powering on, Navigate): restarting a link the dash
        // is on drops it mid-session and it shows a connection error. A dial or a wait between retries starts over.
        val sameBike = bikeMac == linkMac
        linkMac = bikeMac
        val onDash = repository.state.value.let { it is BikeLinkState.Handshaking || it is BikeLinkState.Ready }
        if (!sameBike || linkJob?.isActive != true || !onDash) {
            linkJob?.cancel()
            linkJob = scope.launch {
                repository.run(bikeMac)
                stopSelf()
            }
        }
        // Separate job under the SupervisorJob: a CCU failure never touches the TFT link, or the reverse.
        // shortcut: assumes the CCU answers on the same paired MAC as the TFT; revisit after the bike test (roadmap Phase 6).
        if (!sameBike || ccuJob?.isActive != true) {
            ccuJob?.cancel()
            ccuJob = scope.launch { ccuRepository.run(bikeMac) }
        }
    }

    /** Phone → dash features; started once and kept across link restarts. */
    private fun startDashFeatures() {
        if (streamJob == null) streamJob = scope.launch { streamer.run(located) }
        if (callsJob == null) callsJob = scope.launch { dashCalls.run() }
        if (musicJob == null) musicJob = scope.launch { dashMusic.run() }
        if (phoneStatusJob == null) phoneStatusJob = scope.launch { dashPhoneStatus.run() }
        if (serviceDueJob == null) serviceDueJob = scope.launch { dashServiceDue.run() }
        if (tripJob == null) tripJob = scope.launch { tripRecorder.run() }
        if (weatherJob == null) weatherJob = scope.launch { dashWeather.run() }
        if (placesJob == null) placesJob = scope.launch { dashPlaces.run() }
    }

    /** App swiped away: keep a live dash or a trip, otherwise stop retrying (the bike powering on starts it again). */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (repository.state.value !is BikeLinkState.Ready && navigator.state.value !is NavState.Active) stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        getSystemService(NotificationManager::class.java).cancel(OTHER_NAV_NOTIFICATION_ID)
        scope.cancel()
        super.onDestroy()
    }

    /**
     * Auto-connect on: drop the bike link (the app stays open) once the TFT link has not been ready for [AUTO_EXIT_AFTER_MS].
     * Never during a trip: the rider may tap Navigate before the bike is on, so the clock starts when the trip ends.
     * Any sign of the bike starts the minute over: the bike turned back on near its end must not be cut off mid-reconnect
     * (its Bluetooth link is already up then, so no new power-on event would come).
     */
    private suspend fun disconnectWhenIdle() {
        combine(
            settingsRepository.settings.map { it.autoConnect }.distinctUntilChanged(),
            repository.state.map { it is BikeLinkState.Ready }.distinctUntilChanged(),
            navigator.state.map { it is NavState.Active }.distinctUntilChanged(),
            repository.bikeSeenAt,
        ) { auto, ready, trip, _ -> auto && !ready && !trip }
            .collectLatest { idle ->
                if (idle) {
                    delay(AUTO_EXIT_AFTER_MS)
                    stopSelf()
                }
            }
    }

    /** Notification "Disconnect": quit like a force stop. Services are stopped first so nothing gets restarted. */
    private fun exitApp() {
        getSystemService(NotificationManager::class.java).cancel(OTHER_NAV_NOTIFICATION_ID)
        NavigationService.stop(this)
        stopSelf()
        getSystemService(ActivityManager::class.java).appTasks.forEach { it.finishAndRemoveTask() }
        Process.killProcess(Process.myPid())
    }

    private suspend fun watchOtherNavigating() {
        val manager = ensureChannel()
        dashApps.target
            .map { target -> target.source.takeIf { target.auto && target.otherNavigating } }
            .distinctUntilChanged()
            .collect { onDash ->
                if (onDash == DashMapSource.WAZE || onDash == DashMapSource.GMAPS) {
                    manager.notify(OTHER_NAV_NOTIFICATION_ID, otherNavigatingNotification(onDash))
                } else {
                    manager.cancel(OTHER_NAV_NOTIFICATION_ID)
                }
            }
    }

    private fun ensureChannel(): NotificationManager {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.bike_link_channel), NotificationManager.IMPORTANCE_LOW),
            )
        }
        return manager
    }

    private fun otherNavigatingNotification(onDash: DashMapSource): Notification {
        ensureChannel()
        val otherIsGmaps = onDash == DashMapSource.WAZE
        val otherName = getString(if (otherIsGmaps) R.string.nav_dash_app_gmaps else R.string.nav_dash_app_waze)
        val onDashName = getString(if (otherIsGmaps) R.string.nav_dash_app_waze else R.string.nav_dash_app_gmaps)
        val otherPackage = if (otherIsGmaps) GmapsModClient.GMAPS_HOST else WazeNmaxClient.DASH_HOST
        val body = getString(R.string.bike_link_other_nav_body, onDashName)
        val openOther = packageManager.getLaunchIntentForPackage(otherPackage)?.let {
            PendingIntent.getActivity(
                this,
                OTHER_NAV_NOTIFICATION_ID,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val other = if (otherIsGmaps) DashMapSource.GMAPS else DashMapSource.WAZE
        val endOther = PendingIntent.getBroadcast(
            this,
            OTHER_NAV_NOTIFICATION_ID,
            EndOtherTripReceiver.intent(this, other),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.bike_link_other_nav_title, otherName))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setOnlyAlertOnce(true)
            .setContentIntent(openOther)
            .addAction(0, getString(R.string.bike_link_other_nav_end), endOther)
            .build()
    }

    private fun notification(textRes: Int): Notification {
        ensureChannel()
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(textRes))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                0,
                getString(R.string.action_disconnect),
                PendingIntent.getService(
                    this,
                    0,
                    intent(this).setAction(ACTION_EXIT),
                    PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()
    }

    private fun BikeLinkState.messageRes(): Int = when (this) {
        BikeLinkState.Idle, is BikeLinkState.Connecting, BikeLinkState.Handshaking -> R.string.bike_link_connecting
        is BikeLinkState.Ready -> if (streaming) R.string.bike_link_streaming else R.string.bike_link_connected
        is BikeLinkState.Retrying -> R.string.bike_link_retrying
        BikeLinkState.MissingPermission -> R.string.bike_link_missing_permission
    }

    private fun startForeground(withLocation: Boolean) {
        val type = when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> 0
            withLocation -> ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(R.string.bike_link_connecting), type)
    }

    private fun hasLocationPermission() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val CHANNEL_ID = "bike_link"
        private const val NOTIFICATION_ID = 1
        private const val OTHER_NAV_NOTIFICATION_ID = 2
        private const val EXTRA_BIKE_MAC = "bike_mac"
        private const val EXTRA_ON_SCREEN = "on_screen"
        private const val EXTRA_TOKEN = "token"
        private const val TOKEN_PREFS = "bike_link"
        private const val ACTION_STOP = "com.lampp.nmaxconnect.STOP_BIKE_LINK"
        private const val ACTION_EXIT = "com.lampp.nmaxconnect.EXIT_APP"

        /** Auto-connect: disconnect after this long without a ready TFT link, to save battery. */
        private const val AUTO_EXIT_AFTER_MS = 60_000L

        /** Caller must hold BLUETOOTH_CONNECT (API 31+) before starting. Android 12+ refuses a start
         *  once the app went to the background (auto-connect racing the user leaving): log, not crash. */
        fun start(context: Context, bikeMac: String, onScreen: Boolean = true) {
            runCatching {
                ContextCompat.startForegroundService(context, startIntent(context, bikeMac, onScreen))
            }.onFailure { Log.w("BikeLinkService", "could not start the bike link service", it) }
        }

        /** Also what [PatchStartProvider] hands the patched apps, which start it while they are on screen. */
        fun startIntent(context: Context, bikeMac: String, onScreen: Boolean): Intent =
            intent(context).putExtra(EXTRA_BIKE_MAC, bikeMac).putExtra(EXTRA_ON_SCREEN, onScreen)

        fun stop(context: Context) {
            context.startService(intent(context).setAction(ACTION_STOP))
        }

        private fun intent(context: Context) =
            Intent(context, BikeLinkService::class.java).putExtra(EXTRA_TOKEN, linkToken(context))

        /** Random per install, made on first use; only this app and the patched apps it hands an intent to know it. */
        @Synchronized
        private fun linkToken(context: Context): String {
            val prefs = context.getSharedPreferences(TOKEN_PREFS, Context.MODE_PRIVATE)
            return prefs.getString(EXTRA_TOKEN, null)
                ?: UUID.randomUUID().toString().also { prefs.edit(commit = true) { putString(EXTRA_TOKEN, it) } }
        }
    }
}

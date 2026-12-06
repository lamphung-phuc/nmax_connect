package com.lampp.nmaxconnect.core.bike

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import com.lampp.nmaxconnect.core.di.ApplicationScope
import com.lampp.nmaxconnect.core.settings.AppSettingsRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Auto connect: the dash dials the paired phone when the bike powers on, like earbuds do, so the phone sees an
 * ACL link to the bike's MAC even with the app closed. Start the link service then. Android 12+ lets a
 * BLUETOOTH_CONNECT broadcast start a foreground service from the background.
 *
 * The dash keeps redialing while the app does not answer, so after the rider's Disconnect a new ACL link is not a
 * new ride: auto connect holds off until the bike has been gone (no ACL event) for [AWAY_MS], or the rider connects.
 */
class BikePowerOnReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun settingsRepository(): AppSettingsRepository

        fun linkRepository(): BikeLinkRepository

        @ApplicationScope
        fun appScope(): CoroutineScope
    }

    override fun onReceive(context: Context, intent: Intent) {
        val connected = intent.action == BluetoothDevice.ACTION_ACL_CONNECTED
        val aclEvent = connected || intent.action == BluetoothDevice.ACTION_ACL_DISCONNECTED
        if (!aclEvent || !hasBluetoothPermission(context)) return
        val mac = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)?.address
            ?: return
        Log.i(TAG, "${intent.action?.substringAfterLast('.')} from $mac") // locked-phone test: did the event arrive at all?
        val deps = EntryPointAccessors.fromApplication(context, Deps::class.java)
        val pending = goAsync()
        deps.appScope().launch {
            try {
                val settings = deps.settingsRepository().settings.first()
                val bikeMac = settings.bike?.mac?.takeIf { it.equals(mac, ignoreCase = true) } ?: return@launch
                val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val now = System.currentTimeMillis()
                val away = now - prefs.getLong(KEY_LAST_SEEN, 0) >= AWAY_MS
                prefs.edit { putLong(KEY_LAST_SEEN, now) }
                val wanted = connected && settings.autoConnect && !(prefs.getBoolean(KEY_HELD, false) && !away)
                val linkRepository = deps.linkRepository()
                val state = linkRepository.state.value
                Log.i(TAG, "${intent.action?.substringAfterLast('.')} bike, auto=${settings.autoConnect} wanted=$wanted link=$state")
                when {
                    !wanted -> Unit
                    // Waiting between retries: dial now in the running service (a start from here would drop its location)
                    state is BikeLinkState.Retrying -> linkRepository.dialNow()
                    // Idle: the service isn't running.
                    state == BikeLinkState.Idle || state == BikeLinkState.MissingPermission ->
                        linkRepository.start(bikeMac, onScreen = false)
                    // Dialing (our own dial raises an ACL link too, a start would restart it) or on the dash: just keep it.
                    else -> linkRepository.bikeSeen()
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "BikePowerOn"
        private const val PREFS = "bike_power_on"
        private const val KEY_HELD = "held"
        private const val KEY_LAST_SEEN = "last_seen"

        /** A stop for fuel or a red light keeps the hold; a parked bike drops it. */
        private const val AWAY_MS = 2 * 60_000L

        /** The rider tapped Disconnect. Committed now: the notification's Disconnect kills the process next. */
        fun holdOff(context: Context) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit(commit = true) { putBoolean(KEY_HELD, true) }

        /** The rider tapped Disconnect and the bike has not been gone [AWAY_MS] since: auto connect stays off. */
        fun holdsOff(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return prefs.getBoolean(KEY_HELD, false) && System.currentTimeMillis() - prefs.getLong(KEY_LAST_SEEN, 0) < AWAY_MS
        }

        fun clearHold(context: Context) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY_HELD, false) }
    }
}

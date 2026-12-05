package com.lampp.nmaxconnect.core.bike

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.core.os.bundleOf
import com.lampp.nmaxconnect.MainActivity
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.gmaps.GmapsModClient
import com.lampp.nmaxconnect.core.patcher.PatchRepository
import com.lampp.nmaxconnect.core.patcher.PatchTarget
import com.lampp.nmaxconnect.core.settings.AppSettingsRepository
import com.lampp.nmaxconnect.core.trips.RelayedFixInbox
import com.lampp.nmaxconnect.core.wazenmax.WazeNmaxClient
import com.lampp.nmaxconnect.feature.map.ui.AppLocale
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Maps NMAX and Waze NMAX ask here on resume whether to start the bike link. The answer is the link service's start
 * intent, only while the saved bike's Bluetooth link is up; they start it themselves, because Android lets an app on
 * screen start another app's foreground service while NmaxConnect in the background may not. Nothing shows when the
 * bike is off. They also ask, once in a while, whether NmaxConnect has a newer build of them ([METHOD_UPDATE_INFO]), and
 * relay their GPS fixes for the trip log ([METHOD_FIX]).
 */
class PatchStartProvider : ContentProvider() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun settingsRepository(): AppSettingsRepository

        fun linkRepository(): BikeLinkRepository

        fun patchRepository(): PatchRepository

        fun relayedFixInbox(): RelayedFixInbox
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val context = context
        val caller = callingPackage
        if (context == null || caller !in PATCHED_APPS) return null
        return when (method) {
            METHOD_START_INTENT -> startIntentIfBikeOn(context, caller)?.let { bundleOf(KEY_INTENT to it) }
            METHOD_UPDATE_INFO -> updateInfo(context, caller)
            METHOD_FIX -> bundleOf(KEY_RECORDING to relayFix(context, extras))
            else -> null
        }
    }

    /**
     * The caller's newer build, if any: its manifest version (the prompt's "Later" skips that one) and the prompt's
     * text in NmaxConnect's language, plus the intent that opens NmaxConnect's Settings. Null when up to date.
     */
    @Suppress("ReturnCount") // two guard clauses, then the answer
    private fun updateInfo(context: Context, caller: String?): Bundle? {
        val target = PatchTarget.entries.firstOrNull { it.patchedPackage == caller } ?: return null
        val patches = EntryPointAccessors.fromApplication(context, Deps::class.java).patchRepository()
        // Binder thread, and the patched app asks from a background thread: a short wait for a fresh manifest is fine.
        runBlocking { withTimeoutOrNull(MANIFEST_WAIT_MS) { patches.refreshManifestIfOlder(MANIFEST_MAX_AGE_MS) } }
        val update = patches.pendingUpdate(target) ?: return null
        val text = AppLocale.wrap(context) // the rider's in-app language, not the phone's
        val app = text.getString(target.title)
        val open = Intent(context, MainActivity::class.java)
            .setAction(MainActivity.ACTION_OPEN_UPDATES)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        Log.i(TAG, "$caller asks for updates: ${update.version}")
        return bundleOf(
            KEY_VERSION to update.version,
            KEY_TITLE to text.getString(R.string.patched_update_prompt_title, app),
            KEY_MESSAGE to text.getString(R.string.patched_update_prompt_message, app),
            KEY_UPDATE to text.getString(R.string.update_install),
            KEY_LATER to text.getString(R.string.update_later),
            KEY_INTENT to open,
        )
    }

    /** A GPS fix from the patched app, for a ride whose link has no GPS of its own (started in the background). */
    private fun relayFix(context: Context, extras: Bundle?): Boolean {
        val fix = extras?.run {
            RelayedFixInbox.fixOf(
                getDouble(KEY_LAT, Double.NaN),
                getDouble(KEY_LNG, Double.NaN),
                getLong(KEY_TIME),
                getFloat(KEY_ACCURACY, Float.NaN),
                getFloat(KEY_SPEED, Float.NaN),
                getFloat(KEY_BEARING, Float.NaN),
            )
        }
        return EntryPointAccessors.fromApplication(context, Deps::class.java).relayedFixInbox().offer(fix)
    }

    private fun startIntentIfBikeOn(context: Context, caller: String?): Intent? {
        val deps = EntryPointAccessors.fromApplication(context, Deps::class.java)
        val settings = runBlocking { deps.settingsRepository().settings.first() }
        val mac = settings.bike?.mac ?: return null
        val linkRepository = deps.linkRepository()
        val state = linkRepository.state.value
        val autoConnect = settings.autoConnect
        val heldOff = BikePowerOnReceiver.holdsOff(context)
        val bikeConnected = hasBluetoothPermission(context) && isAclConnected(context, mac)
        // Waiting between retries: the running service dials now, as on the bike's own wake-up
        if (state is BikeLinkState.Retrying && shouldStart(autoConnect, heldOff, linkIdle = true, bikeConnected)) {
            linkRepository.dialNow()
        }
        val linkIdle = state == BikeLinkState.Idle || state == BikeLinkState.MissingPermission
        val start = shouldStart(autoConnect, heldOff, linkIdle, bikeConnected)
        Log.i(TAG, "$caller asks: auto=${settings.autoConnect} link=$state start=$start")
        return if (start) BikeLinkService.startIntent(context, mac, onScreen = true) else null
    }

    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? =
        null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        private const val TAG = "PatchStart"
        const val METHOD_START_INTENT = "startIntent"
        const val KEY_INTENT = "intent"
        const val METHOD_UPDATE_INFO = "updateInfo"
        const val KEY_VERSION = "version"
        const val KEY_TITLE = "title"
        const val KEY_MESSAGE = "message"
        const val KEY_UPDATE = "update"
        const val KEY_LATER = "later"
        const val METHOD_FIX = "fix"
        const val KEY_RECORDING = "recording"
        const val KEY_LAT = "lat"
        const val KEY_LNG = "lng"
        const val KEY_TIME = "time"
        const val KEY_ACCURACY = "accuracy"
        const val KEY_SPEED = "speed"
        const val KEY_BEARING = "bearing"
        private const val MANIFEST_WAIT_MS = 5_000L
        private const val MANIFEST_MAX_AGE_MS = 15L * 60 * 1000
        private val PATCHED_APPS = setOf(GmapsModClient.GMAPS_HOST, WazeNmaxClient.DASH_HOST)

        /** The same rules as [BikePowerOnReceiver], plus a running link needs no start. */
        internal fun shouldStart(autoConnect: Boolean, heldOff: Boolean, linkIdle: Boolean, bikeConnected: Boolean) =
            autoConnect && !heldOff && linkIdle && bikeConnected

        /** Hidden BluetoothDevice.isConnected (the ACL link): the dash's own dial is no GATT or profile link the public API lists. */
        @SuppressLint("MissingPermission")
        private fun isAclConnected(context: Context, mac: String): Boolean = runCatching {
            val device = context.getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(mac)
            BluetoothDevice::class.java.getMethod("isConnected").invoke(device) as Boolean
        }.onFailure { Log.w(TAG, "isConnected unreadable", it) }.getOrDefault(false)
    }
}

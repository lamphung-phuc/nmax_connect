package com.lampp.nmaxconnect.core.gmaps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import android.view.Surface
import com.lampp.nmaxconnect.core.di.IoDispatcher
import com.lampp.nmaxconnect.core.wazenmax.WazeSnapshot
import com.lampp.nmaxconnect.gmaps.IGmapsDash
import com.lampp.nmaxconnect.gmaps.IGmapsNavListener
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Tracks active holders of Maps' single [IGmapsDash.setNavListener] slot so closing one binding (e.g. a dash session)
 * does not silence another (e.g. [GmapsModClient.navigating]). Idempotent per holder across service rebinds.
 */
internal class NavListenerUsers {
    private val holders = HashSet<Any>()

    @Synchronized
    fun register(holder: Any) {
        holders.add(holder)
    }

    /** Removes [holder]; returns true only when it was the last active holder. */
    @Synchronized
    fun unregister(holder: Any): Boolean = holders.remove(holder) && holders.isEmpty()
}

/**
 * Our patched Google Maps ([GMAPS_HOST]) exposes a bound service that renders its live map into a Surface we give
 * it, the same way [com.lampp.nmaxconnect.core.wazenmax.WazeNmaxClient] drives our patched Waze. The Maps-side patch
 * (the `IGmapsDash` service) is built separately in the gmap-patch worktree; until it ships, [host] is null and the
 * dash falls back to the OSM map.
 */
@Singleton
class GmapsModClient @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private val _nav = MutableStateFlow<WazeSnapshot?>(null)
    private val navUsers = NavListenerUsers()

    /**
     * Maps' own navigation state while a [session] or [navigating] binding is up and the patch has the data API
     * (API 2), read as a Waze snapshot; null otherwise (the dash then falls back to Maps' notification).
     */
    val nav: StateFlow<WazeSnapshot?> = _nav.asStateFlow()

    private val navListener = object : IGmapsNavListener.Stub() {
        override fun onNav(snapshot: Bundle) {
            _nav.value = WazeSnapshot.of(snapshot)
        }
    }

    /** Package of the patched Maps if it exposes the dash service; null otherwise. */
    fun host(): String? =
        context.packageManager.queryIntentServices(Intent(ACTION_BIND), 0)
            .map { it.serviceInfo.packageName }.firstOrNull { it == GMAPS_HOST }

    /**
     * Binds the patched Maps, attaches [surface] for it to render its map into, and emits whether the map is on the
     * dash: from API 3 Maps hands it over only while it navigates and the rider has not taken it back to the phone
     * (asked once a second); false while away. Detaches and unbinds on close.
     */
    fun session(surface: Surface, width: Int, height: Int, dpi: Int): Flow<Boolean> = callbackFlow {
        val host = host()
        if (host == null) {
            close()
            return@callbackFlow
        }
        trySend(false) // show the waiting card until Maps draws for the dash
        val holder = Any()
        val service = MutableStateFlow<IGmapsDash?>(null)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                val s = IGmapsDash.Stub.asInterface(binder)
                try {
                    if (s.apiVersion < MIN_API) {
                        Log.w(TAG, "patched Maps dash API ${s.apiVersion} is too old")
                        close()
                        return
                    }
                    service.value = s
                    zoomer = s
                    s.attachDashSurface(surface, width, height, dpi)
                    if (s.apiVersion >= NAV_API) registerNavListener(holder, s)
                    trySend(s.apiVersion < ON_DASH_API) // API 3 says itself once a second
                } catch (e: RemoteException) {
                    Log.w(TAG, "patched Maps service lost; waiting for the rebind", e)
                }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                service.value = null // a stale zoomer just fails its call until the rebind
                _nav.value = null
                trySend(false)
            }

            override fun onNullBinding(name: ComponentName) {
                close()
            }
        }
        val isBound = bind(host, connection)
        if (!isBound) close()
        launch(ioDispatcher) {
            while (true) {
                delay(SHOWN_POLL_MS)
                val s = service.value ?: continue
                remote { if (s.apiVersion >= ON_DASH_API) s.isMapOnDash else true }?.let { trySend(it) }
            }
        }
        awaitClose {
            if (zoomer === service.value) zoomer = null // a newer session's stays
            releaseNavListener(holder, service.value)
            service.value?.let { remote { it.detachDashSurface() } }
            if (isBound) context.unbindService(connection)
        }
    }.distinctUntilChanged()

    /**
     * Whether patched Maps is navigating, from its nav data API without attaching a dash surface. Emits null while
     * unbound, when Maps NMAX is not installed, or when the patch is below [NAV_API] (so the caller falls back to the
     * notification); otherwise whether the latest snapshot reports navigating.
     */
    fun navigating(): Flow<Boolean?> = callbackFlow {
        trySend(null)
        val host = host()
        if (host == null) {
            close()
            return@callbackFlow
        }
        val holder = Any()
        val service = MutableStateFlow<IGmapsDash?>(null)
        val hasNavApi = MutableStateFlow(false)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                val s = IGmapsDash.Stub.asInterface(binder)
                try {
                    if (s.apiVersion < NAV_API) {
                        Log.w(TAG, "patched Maps API ${s.apiVersion} has no nav data API")
                        hasNavApi.value = false
                        close()
                        return
                    }
                    service.value = s
                    registerNavListener(holder, s)
                    hasNavApi.value = true
                } catch (e: RemoteException) {
                    Log.w(TAG, "patched Maps service lost; waiting for the rebind", e)
                }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                service.value = null
                hasNavApi.value = false
                _nav.value = null
            }

            override fun onNullBinding(name: ComponentName) {
                hasNavApi.value = false
                close()
            }
        }
        val isBound = bind(host, connection)
        if (!isBound) {
            close()
            return@callbackFlow
        }
        launch(ioDispatcher) {
            combine(hasNavApi, _nav) { ready, snap -> if (ready) snap?.navigating ?: false else null }
                .collect { trySend(it) }
        }
        awaitClose {
            releaseNavListener(holder, service.value)
            context.unbindService(connection)
        }
    }.distinctUntilChanged()

    private fun bind(host: String, connection: ServiceConnection): Boolean = try {
        context.bindService(Intent(ACTION_BIND).setPackage(host), connection, Context.BIND_AUTO_CREATE)
    } catch (e: SecurityException) {
        Log.w(TAG, "bind refused", e)
        false
    }

    private fun registerNavListener(holder: Any, service: IGmapsDash) {
        navUsers.register(holder)
        service.setNavListener(navListener)
        navService = service
    }

    private fun releaseNavListener(holder: Any, service: IGmapsDash?) {
        if (!navUsers.unregister(holder)) return
        navService = null
        service?.let { remote { if (it.apiVersion >= NAV_API) it.setNavListener(null) } }
        _nav.value = null
    }

    /** The service of a binding that listens to Maps' navigation ([session] or [navigating]), for [stopNavigation]. */
    @Volatile private var navService: IGmapsDash? = null

    /** Ends Maps' trip through an open binding (Auto keeps one while Maps navigates); false with none or below API 5. */
    fun stopNavigation(): Boolean = navService?.let { s -> remote { s.apiVersion >= STOP_API && s.stopNavigation() } } == true

    /** The service of the latest open [session], for [zoom]. */
    @Volatile private var zoomer: IGmapsDash? = null

    /**
     * One zoom step on the dash map through an open [session]; false with no session, the map on the phone, or a
     * patched Maps older than API 4.
     */
    fun zoom(zoomIn: Boolean): Boolean = zoomer?.let { s -> remote { s.zoom(zoomIn) } } == true

    /** null while the patched Maps is away (it rebinds). */
    private inline fun <T> remote(call: () -> T): T? = try {
        call()
    } catch (e: RemoteException) {
        Log.d(TAG, "patched Maps away", e)
        null
    }

    companion object {
        const val TAG = "GmapsModClient"

        /** Our patched Google Maps (gmap-patch worktree), the only host that can draw the map for the dash. */
        const val GMAPS_HOST = "app.morphe.android.apps.maps.nmaxconnect"
        const val ACTION_BIND = "com.lampp.nmaxconnect.gmaps.action.BIND"
        const val MIN_API = 1
        const val NAV_API = 2
        const val ON_DASH_API = 3
        const val STOP_API = 5
        private const val SHOWN_POLL_MS = 1_000L
    }
}

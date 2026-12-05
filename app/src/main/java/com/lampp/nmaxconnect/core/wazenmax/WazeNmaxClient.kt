package com.lampp.nmaxconnect.core.wazenmax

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
import com.lampp.nmaxconnect.waze.IWazeDash
import com.lampp.nmaxconnect.waze.IWazeDashListener
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch

/** Our Waze NMAX build's service (`tools/waze-patch`): Waze's live navigation snapshots and its map as frames. */
@Singleton
class WazeNmaxClient @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    /** The service of the latest open session, for [report]. */
    private val reporter = AtomicReference<IWazeDash?>()

    /** [DASH_HOST] when an installed Waze NMAX exposes the service; null otherwise. */
    fun host(): String? =
        context.packageManager.queryIntentServices(Intent(ACTION_BIND), 0)
            .map { it.serviceInfo.packageName }.firstOrNull { it == DASH_HOST }

    /**
     * Binds, attaches [surface] (if any) for Waze to render into, and emits the snapshot then every update. Ends when
     * Waze NMAX refuses the caller; a dead service is rebound by Android and the surface attached again. With a
     * surface, [WazeSnapshot.onDash] follows the rider's Dash/Phone button in Waze (asked once a second).
     */
    fun session(surface: Surface?, width: Int, height: Int, dpi: Int): Flow<WazeSnapshot> = callbackFlow {
        val host = host()
        if (host == null) {
            close()
            return@callbackFlow
        }
        var service: IWazeDash? = null
        val last = AtomicReference<WazeSnapshot?>()
        val shown = AtomicBoolean(true)
        fun send(s: WazeSnapshot) {
            last.set(s)
            trySend(s.copy(onDash = shown.get()))
        }
        val listener = object : IWazeDashListener.Stub() {
            override fun onUpdate(snapshot: Bundle) {
                send(WazeSnapshot.of(snapshot))
            }
        }
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                val s = IWazeDash.Stub.asInterface(binder)
                try {
                    if (s.apiVersion < MIN_API) {
                        Log.w(TAG, "Waze NMAX API ${s.apiVersion} is too old")
                        close()
                        return
                    }
                    service = s
                    reporter.set(s)
                    surface?.let { s.attachDashSurface(it, width, height, dpi) }
                    s.registerListener(listener)
                    send(WazeSnapshot.of(s.snapshot))
                } catch (e: SecurityException) {
                    Log.w(TAG, "Waze NMAX refused NmaxConnect", e)
                    close()
                } catch (e: RemoteException) {
                    Log.w(TAG, "Waze NMAX service lost; waiting for the rebind", e)
                }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                service?.let { reporter.compareAndSet(it, null) }
                service = null
                // Waze died mid-trip: its last snapshot would keep Auto on a dead map; the rebind sends the real state
                last.get()?.takeIf { it.navigating }?.let { send(it.copy(navigating = false)) }
            }

            override fun onNullBinding(name: ComponentName) {
                close()
            }
        }
        val bound = try {
            context.bindService(Intent(ACTION_BIND).setPackage(host), connection, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            Log.w(TAG, "bind refused", e)
            false
        }
        if (!bound) close()
        if (surface != null) {
            launch(ioDispatcher) {
                followShown({ service }) { now -> if (shown.getAndSet(now) != now) last.get()?.let { trySend(it.copy(onDash = now)) } }
            }
        }
        awaitClose {
            service?.let { reporter.compareAndSet(it, null) }
            try {
                service?.run {
                    if (surface != null) detachDashSurface() // global in Waze: would take another session's surface
                    unregisterListener(listener)
                }
            } catch (e: RemoteException) {
                Log.w(TAG, "Waze NMAX already gone", e)
            } catch (e: SecurityException) {
                Log.w(TAG, "Waze NMAX refused NmaxConnect", e)
            }
            if (bound) context.unbindService(connection)
        }
    }

    /** Asks once a second where the rider has Waze's map (its Dash/Phone button). */
    private suspend fun followShown(service: () -> IWazeDash?, onShown: (Boolean) -> Unit) {
        while (true) {
            delay(SHOWN_POLL_MS)
            dashShown(service())?.let(onShown)
        }
    }

    /** Where the rider has Waze's map; null while the service is away. */
    private fun dashShown(service: IWazeDash?): Boolean? = try {
        service?.isDashShown
    } catch (e: RemoteException) {
        Log.d(TAG, "Waze NMAX away; asking again", e)
        null
    } catch (e: SecurityException) {
        Log.d(TAG, "Waze NMAX refused NmaxConnect", e)
        null
    }

    /**
     * Drops a Waze report of [type] (RtAlertItem.Type: 1 police, 2 accident, 3 traffic jam, 5 hazard) where the rider
     * is, through an open [session]. False with no session, or a Waze NMAX older than API 2 or that refused.
     */
    fun report(type: Int): Boolean = try {
        reporter.get()?.report(type) == true
    } catch (e: RemoteException) {
        Log.w(TAG, "report $type: Waze NMAX away", e)
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "report $type refused", e)
        false
    }

    /** Zooms Waze's map one step through an open [session]; false with no session or a Waze NMAX older than API 3. */
    fun zoom(zoomIn: Boolean): Boolean = try {
        reporter.get()?.zoom(zoomIn) == true
    } catch (e: RemoteException) {
        Log.w(TAG, "zoom: Waze NMAX away or older than API 3", e)
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "zoom refused", e)
        false
    }

    /** Ends Waze's trip through an open [session] (Auto keeps one while Waze navigates); false with none or below API 4. */
    fun stopNavigation(): Boolean = try {
        reporter.get()?.takeIf { it.apiVersion >= STOP_API }?.stopNavigation() == true
    } catch (e: RemoteException) {
        Log.w(TAG, "stop: Waze NMAX away", e)
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "stop refused", e)
        false
    }

    /** Whether Waze is navigating, from a session that leaves the map on the phone. */
    fun navigating(): Flow<Boolean> = session(null, 0, 0, 0).map { it.navigating }.onStart { emit(false) }.distinctUntilChanged()

    companion object {
        const val TAG = "WazeNmaxClient"

        /** Our Waze NMAX build (`tools/waze-patch`): Google's Waze with the dash service added. */
        const val DASH_HOST = "com.lampp.wazenmax"
        const val ACTION_BIND = "com.lampp.nmaxconnect.waze.action.BIND"
        const val MIN_API = 1
        const val STOP_API = 4
        private const val SHOWN_POLL_MS = 1_000L
    }
}

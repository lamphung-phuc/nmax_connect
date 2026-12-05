package com.lampp.nmaxconnect.core.bike

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.lampp.nmaxconnect.core.di.ApplicationScope
import com.lampp.nmaxconnect.core.di.IoDispatcher
import com.lampp.nmaxconnect.core.gmaps.GmapsModClient
import com.lampp.nmaxconnect.core.settings.DashMapSource
import com.lampp.nmaxconnect.core.wazenmax.WazeNmaxClient
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * "End that trip" on the "still navigating" notice: ends the trip of the patched app that is off the dash. A broadcast,
 * not a [BikeLinkService] start, so the link service's redelivered start intent stays the bike's. When the stop is
 * refused (an older patch) the notice stays; tapping it opens the app.
 */
@AndroidEntryPoint
class EndOtherTripReceiver : BroadcastReceiver() {
    @Inject lateinit var wazeNmax: WazeNmaxClient

    @Inject lateinit var gmapsMod: GmapsModClient

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    @Inject
    @IoDispatcher
    lateinit var io: CoroutineDispatcher

    override fun onReceive(context: Context, intent: Intent) {
        val app = intent.getStringExtra(EXTRA_APP)?.let { name -> DashMapSource.entries.find { it.name == name } } ?: return
        val pending = goAsync()
        scope.launch(io) {
            try {
                val ended = if (app == DashMapSource.WAZE) wazeNmax.stopNavigation() else gmapsMod.stopNavigation()
                Log.i(TAG, "end $app's trip: ${if (ended) "asked" else "refused"}")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "EndOtherTrip"
        private const val EXTRA_APP = "app"

        fun intent(context: Context, app: DashMapSource): Intent =
            Intent(context, EndOtherTripReceiver::class.java).putExtra(EXTRA_APP, app.name)
    }
}

package com.lampp.nmaxconnect.core.bike.ccu

import android.content.Context
import android.os.SystemClock
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.maintenance.MaintenanceRepository
import com.lampp.nmaxconnect.core.maintenance.dueItems
import com.lampp.nmaxconnect.core.maintenance.label
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Service reminders on the dash (DDT 303), once per ride. The dash can't remove or replace a message, so a link
 * that comes back within [RIDE_GAP_MS] of dropping is the same ride and sends nothing new.
 */
@Singleton
class DashServiceDue @Inject constructor(
    @ApplicationContext private val context: Context,
    private val ccu: CcuLinkRepository,
    private val maintenance: MaintenanceRepository,
) {
    suspend fun run() {
        var downAt = -RIDE_GAP_MS // never linked: the first link starts a ride
        var sentThisRide = false
        ccu.status.map { (it as? CcuStatus.Linked)?.state is CcuLinkState.Ready }.distinctUntilChanged().collectLatest { ready ->
            val now = SystemClock.elapsedRealtime()
            if (!ready) {
                downAt = now
                return@collectLatest
            }
            if (now - downAt >= RIDE_GAP_MS) sentThisRide = false
            if (sentThisRide) return@collectLatest
            delay(ODO_WAIT_MS) // the ODO from this link, not the last ride's
            val garage = maintenance.garage.first()
            val odo = ccu.vehicle.value?.odometerKm ?: garage.odoKm
            sentThisRide = garage.dueItems(odo).all { (item, kmLeft) ->
                ccu.sendNotification(notification(item.ordinal, item.label, kmLeft))
            }
        }
    }

    private fun notification(index: Int, label: Int, kmLeft: Double) = DashNotification(
        id = ID_BASE + index,
        isCall = false,
        title = context.getString(R.string.dash_service_title, context.getString(label)),
        detail = if (kmLeft < 0) {
            context.getString(R.string.dash_service_overdue, km(abs(kmLeft)))
        } else {
            context.getString(R.string.dash_service_due_in, km(kmLeft))
        },
    )

    private fun km(value: Double) = "%,d".format(value.roundToLong())

    private companion object {
        const val RIDE_GAP_MS = 10 * 60_000L
        const val ODO_WAIT_MS = 5_000L
        const val ID_BASE = 0x5E0000
    }
}

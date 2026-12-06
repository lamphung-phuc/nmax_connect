package com.lampp.nmaxconnect.core.map

import com.lampp.nmaxconnect.core.protocol.tft.TftMessages

/**
 * What the dash's own bottom bar was last sent: nav mode (2), ETA (1) as minute of the day, road name (3). Each
 * [update] gives only what changed. The dash drops the bar whenever it starts a map stream (55, back from its
 * notification, call or menu screens) and shows its "Road" placeholder, so a new stream or session must [forget].
 */
internal class DashBottomBar {
    private var navMode: Boolean? = null
    private var eta: Int? = null
    private var road: String? = null

    val navModeOn: Boolean get() = navMode == true

    fun forget() {
        navMode = null
        eta = null
        road = null
    }

    /** [arrivalMinute] null or [street] null: keep what the dash shows. */
    fun update(mode: Boolean, arrivalMinute: Int?, street: String?): List<ByteArray> = buildList {
        if (mode != navMode) {
            add(TftMessages.navigationStatus(mode))
            navMode = mode
            eta = null // nav mode on wants the ETA after it
        }
        if (arrivalMinute != null && arrivalMinute != eta) {
            add(TftMessages.eta(arrivalMinute / 60, arrivalMinute % 60))
            eta = arrivalMinute
        }
        if (street != null && street != road) {
            add(TftMessages.currentRoadName(street))
            road = street
        }
    }
}

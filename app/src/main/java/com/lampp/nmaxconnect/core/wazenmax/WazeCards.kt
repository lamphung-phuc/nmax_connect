package com.lampp.nmaxconnect.core.wazenmax

import com.lampp.nmaxconnect.core.map.AlertKind
import com.lampp.nmaxconnect.core.map.DashAlert
import com.lampp.nmaxconnect.core.map.DashCards
import com.lampp.nmaxconnect.core.map.DashGuidance
import com.lampp.nmaxconnect.core.map.DashLane
import com.lampp.nmaxconnect.core.map.DashTrip
import com.lampp.nmaxconnect.core.map.dashDistanceText
import com.lampp.nmaxconnect.core.navigation.BarPiece
import com.lampp.nmaxconnect.core.navigation.Jam
import com.lampp.nmaxconnect.core.navigation.TurnIcons
import com.lampp.nmaxconnect.core.navigation.congestionOf
import com.lampp.nmaxconnect.core.navigation.trafficBar

private const val TFT_LEFT = 34
private const val TFT_RIGHT = 35
private const val TFT_SLIGHT_LEFT = 6
private const val TFT_SLIGHT_RIGHT = 7
private const val TFT_SHARP_LEFT = 32
private const val TFT_SHARP_RIGHT = 33
private const val TFT_ROUNDABOUT = 14
private const val LIMIT_CHANGE = 8
private const val LIMIT_EARLY_M = 50 // the sign shows the new limit this close to where it starts
private const val RAIL_ROWS = 3

/**
 * Waze's turn code (com.waze.jni.protos.navigate.Instruction.Type, Waze 5.27) → TFT turn icon (docs/bike-protocol.md
 * §3.3); unknown codes read as straight on. The dash has one roundabout icon, so every roundabout variant shares it.
 */
internal fun wazeTurnIcon(turn: Int): Int = when (turn) {
    1, 27 -> TFT_LEFT // TURN_LEFT, PREPARE_TURN_LEFT
    2, 28 -> TFT_RIGHT
    3, 17, 22, 29 -> TFT_SLIGHT_LEFT // KEEP_LEFT, EXIT_LEFT, SLIGHT_LEFT, PREPARE_EXIT_LEFT
    4, 18, 24, 30 -> TFT_SLIGHT_RIGHT
    23 -> TFT_SHARP_LEFT
    25 -> TFT_SHARP_RIGHT
    20 -> TurnIcons.U_TURN_LEFT // U_TURN: Vietnam drives on the right
    in 6..15 -> TFT_ROUNDABOUT // ROUNDABOUT_ENTER … ROUNDABOUT_EXIT_U
    16, 19, 31 -> TurnIcons.ARRIVE // APPROACHING_DESTINATION, WAYPOINT_DELAY, APPROACHING_STOP_POINT
    else -> TurnIcons.STRAIGHT // 5 CONTINUE_STRAIGHT, 21 LAST_DIRECTION, 26 ENTER_HOV_LANE
}

/** Waze's alert code → the rail's icon; codes we don't draw get the generic warning. */
internal fun wazeAlertKind(type: Int): AlertKind = when (type) {
    2, 42, 43, 44, 45, 46 -> AlertKind.SPEED_CAMERA
    3 -> AlertKind.RED_LIGHT_CAMERA
    40 -> AlertKind.PENALTY_CAMERA
    61, 75 -> AlertKind.TRAFFIC_LIGHT
    1 -> AlertKind.POLICE
    LIMIT_CHANGE -> AlertKind.LIMIT_CHANGE
    56 -> AlertKind.BUMP
    57 -> AlertKind.SCHOOL
    else -> AlertKind.OTHER
}

/** The lowest set bit of a lane's recommended directions, else of its allowed ones: the one arrow the dash draws. */
private fun WazeLane.arrow(): Int = Integer.lowestOneBit(if (recommended != 0) recommended else directions)

/**
 * [base]'s layout, stats and palette with the turn, trip, speed, limit, alert and lane cards filled from Waze; no turn,
 * trip or lane card unless navigating. An average-speed zone heads the alert rail.
 */
internal fun WazeSnapshot.toCards(base: DashCards, thenLabel: String, minutesText: (Int) -> String): DashCards {
    val guiding = navigating && turn != 0
    val turnCard = if (guiding) {
        DashGuidance(
            icon = wazeTurnIcon(turn),
            arrow = turnArrow,
            distance = dashDistanceText(turnDistanceM.toDouble()),
            street = nextStreet.ifBlank { currentStreet },
            thenIcon = thenTurn.takeIf { it != 0 }?.let(::wazeTurnIcon),
            thenLabel = thenLabel,
            thenArrow = thenArrow.takeIf { thenTurn != 0 },
        )
    } else {
        null
    }
    val tripCard = if (navigating && (etaMinutes != null || remainingM != null)) {
        DashTrip(
            timeLeft = etaMinutes?.let(minutesText) ?: "--",
            distanceLeft = remainingM?.let { dashDistanceText(it.toDouble()) } ?: "--",
            arrival = etaClock.ifBlank { "--:--" },
        )
    } else {
        null
    }
    return base.copy(
        turn = turnCard,
        trip = tripCard,
        speedKmh = speedKmh,
        traffic = tripBar(),
        speedLimitKmh = limit(),
        overspeed = overspeed,
        alerts = rail(),
        lanes = if (navigating) lanes.filter { it.directions != 0 }.map { DashLane(it.arrow(), it.recommended != 0) } else emptyList(),
    )
}

/** The trip bar from the route's jams while navigating; null without route traffic (Waze). */
private fun WazeSnapshot.tripBar(): List<BarPiece>? {
    val total = routeM?.takeIf { navigating && it > 0 } ?: return null
    val slow = jams.filter { it.level > 0 && it.lengthM > 0 }
        .map { Jam(it.startM.toDouble(), (it.startM + it.lengthM).toDouble(), congestionOf(it.level)) }
    return trafficBar(total.toDouble(), riddenM.toDouble(), slow)
}

/** The road's limit, or the next one when a limit change is just ahead. */
private fun WazeSnapshot.limit(): Int? =
    alerts.firstOrNull { it.type == LIMIT_CHANGE && it.value > 0 && it.distanceM <= LIMIT_EARLY_M }?.value
        ?: speedLimit.takeIf { it > 0 }

/** An average-speed zone (left in it, recommended speed) first, then Waze's nearest alerts. */
private fun WazeSnapshot.rail(): List<DashAlert> {
    val zone = DashAlert(
        AlertKind.AVERAGE_ZONE,
        avgRemainingM?.let { dashDistanceText(it.toDouble()) } ?: "--",
        avgRecommendedKmh?.toString(),
    ).takeIf { avgZone }
    val ahead = alerts.map {
        // Waze's own speed-drop icon already shows the new limit
        val newLimit = it.value.takeIf { v -> it.type == LIMIT_CHANGE && v > 0 && it.icon == null }?.toString()
        DashAlert(wazeAlertKind(it.type), dashDistanceText(it.distanceM.toDouble()), newLimit, it.icon)
    }
    return (listOfNotNull(zone) + ahead).take(RAIL_ROWS)
}

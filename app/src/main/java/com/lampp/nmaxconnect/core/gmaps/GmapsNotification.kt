package com.lampp.nmaxconnect.core.gmaps

import android.graphics.Bitmap
import com.lampp.nmaxconnect.core.wazenmax.WazeSnapshot
import java.time.LocalTime

/**
 * The patched Google Maps' navigation notification, the only nav data Maps gives out (no data API): [title] is the
 * instruction ("Turn left onto X"), [subText] the arrival ("Arrive 19:19"), [critical] the status-bar chip (the
 * distance to the turn), [progress] of [progressMax] the metres ridden of the route, [arrow] its picture of the turn.
 */
data class GmapsNotification(
    val title: String,
    val text: String = "",
    val subText: String = "",
    val critical: String = "",
    val progress: Int = 0,
    val progressMax: Int = 0,
    val arrow: Bitmap? = null,
)

/**
 * Maps' notification as a [WazeSnapshot], so the Waze card mapping and dash bottom bar serve it unchanged. Turn and
 * street come from the instruction's English or Vietnamese wording; anything unread is straight on. The current road
 * is only known when the instruction is to keep on it.
 */
internal fun GmapsNotification.toSnapshot(now: LocalTime, speedKmh: Int?): WazeSnapshot {
    val instruction = listOf(title, text).firstOrNull { it.isNotBlank() && distanceM(it) == null } ?: title
    val turn = turnCode(instruction)
    val street = street(instruction)
    val arrival = clock(subText)
    return WazeSnapshot(
        navigating = true,
        speedKmh = speedKmh,
        turn = turn,
        turnDistanceM = listOf(critical, text, title).firstNotNullOfOrNull(::distanceM) ?: 0,
        currentStreet = if (turn == STRAIGHT) street else "",
        nextStreet = street,
        etaClock = arrival?.let { "%02d:%02d".format(it.hour, it.minute) }.orEmpty(),
        etaMinutes = arrival?.let { Math.floorMod(it.toSecondOfDay() / 60 - now.toSecondOfDay() / 60, MINUTES_PER_DAY) },
        remainingM = (progressMax - progress).takeIf { progressMax > 0 && it >= 0 },
    )
}

private const val STRAIGHT = 5
private const val MINUTES_PER_DAY = 24 * 60

// Waze turn codes (WazeCards.wazeTurnIcon); first match wins, so the specific wordings go before plain left/right.
private val TURNS = listOf(
    Regex("""u-turn|quay đầu""") to 20,
    Regex("""roundabout|vòng xuyến|bùng binh""") to 6,
    Regex("""sharp left|gấp sang trái""") to 23,
    Regex("""sharp right|gấp sang phải""") to 25,
    Regex("""(slight|keep|exit) left|chếch sang trái|(đi|giữ) (về )?bên trái""") to 3,
    Regex("""(slight|keep|exit) right|chếch sang phải|(đi|giữ) (về )?bên phải""") to 4,
    Regex("""\bleft\b|trái""") to 1,
    Regex("""\bright\b|phải""") to 2,
    Regex("""destination|arrive|điểm đến|đến nơi""") to 16,
)

internal fun turnCode(instruction: String): Int {
    val s = instruction.lowercase()
    return TURNS.firstOrNull { it.first.containsMatchIn(s) }?.second ?: STRAIGHT
}

private val STREET = Regex("""\b(?:onto|toward|towards|on|vào|về phía|hướng về|hướng)\s+(.+)$""", RegexOption.IGNORE_CASE)

internal fun street(instruction: String): String = STREET.find(instruction)?.groupValues?.get(1)?.trim().orEmpty()

private val DISTANCE = Regex("""(\d+(?:[.,]\d+)?)\s*(km|m|mi|ft)\b""", RegexOption.IGNORE_CASE)

internal fun distanceM(s: String): Int? {
    val m = DISTANCE.find(s) ?: return null
    val value = m.groupValues[1].replace(',', '.').toDouble()
    val metres = when (m.groupValues[2].lowercase()) {
        "km" -> value * 1000
        "mi" -> value * 1609.344
        "ft" -> value * 0.3048
        else -> value
    }
    return metres.toInt()
}

private val CLOCK = Regex("""(\d{1,2}):(\d{2})\s*([ap])?\.?\s*m?""", RegexOption.IGNORE_CASE)

internal fun clock(s: String): LocalTime? {
    val m = CLOCK.find(s) ?: return null
    val hour = m.groupValues[1].toInt()
    val pm = m.groupValues[3].equals("p", ignoreCase = true)
    val h24 = if (m.groupValues[3].isEmpty()) hour else hour % 12 + if (pm) 12 else 0
    return LocalTime.of(h24 % 24, m.groupValues[2].toInt())
}

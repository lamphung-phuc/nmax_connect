package com.lampp.nmaxconnect.feature.map.ui

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Distance-unit preference. Backed by Compose state so reads inside composables
 * (via [formatDistance]) recompose when it flips, and persisted so it sticks.
 * Defaults to metric everywhere.
 */
object Units {
    val imperial = mutableStateOf(false)

    fun init(context: Context) {
        imperial.value = prefs(context).getBoolean(KEY, false)
    }

    fun set(context: Context, value: Boolean) {
        imperial.value = value
        prefs(context).edit().putBoolean(KEY, value).apply()
    }

    private fun prefs(c: Context) = c.getSharedPreferences("map_units", Context.MODE_PRIVATE)
    private const val KEY = "imperial"
}

fun formatDistance(meters: Double): String =
    if (Units.imperial.value) {
        val feet = meters * 3.28084
        // Google-style feet: 50 ft steps at/above 100 ft, 10 ft steps below (min 10, never "0 ft").
        if (feet < 1000) "${if (feet < 100) maxOf(10, (feet / 10).roundToInt() * 10) else (feet / 50).roundToInt() * 50} ft"
        else String.format(Locale.US, "%.1f mi", meters / 1609.344)
    } else {
        if (meters < 1000) "${meters.roundToInt()} m"
        else String.format(Locale.US, "%.1f km", meters / 1000.0)
    }

/** An area in the user's units: sq ft, acres, sq mi, or m², hectares, km². */
fun formatArea(m2: Double): String =
    if (Units.imperial.value) {
        val sqft = m2 * 10.7639
        when {
            sqft < 43_560 / 4 -> String.format(Locale.US, "%,d sq ft", sqft.roundToInt())
            m2 < 2_589_988 -> String.format(Locale.US, "%.1f acres", sqft / 43_560)
            else -> String.format(Locale.US, "%.1f sq mi", m2 / 2_589_988)
        }
    } else when {
        m2 < 10_000 -> String.format(Locale.US, "%,d m\u00B2", m2.roundToInt())
        m2 < 1_000_000 -> String.format(Locale.US, "%.1f ha", m2 / 10_000)
        else -> String.format(Locale.US, "%.1f km\u00B2", m2 / 1_000_000)
    }

fun formatDuration(seconds: Double): String {
    val totalMin = (seconds / 60.0).roundToInt()
    val h = totalMin / 60
    val m = totalMin % 60
    // English keeps its own short form ("6 h 16 min"). Every other language takes the platform's
    // units, so Japanese reads "6 時間 16 分" beside Google's transit times instead of "6 h 16 min"
    // (issue #674). Any failure falls back to the English form.
    val locale = AppLocale.effective()
    if (locale.language != "en") {
        runCatching {
            val f = android.icu.text.MeasureFormat.getInstance(locale, android.icu.text.MeasureFormat.FormatWidth.SHORT)
            val hours = android.icu.util.Measure(h, android.icu.util.MeasureUnit.HOUR)
            val mins = android.icu.util.Measure(maxOf(m, if (totalMin < 1) 1 else 0), android.icu.util.MeasureUnit.MINUTE)
            return when {
                totalMin < 1 -> "<" + f.formatMeasures(mins)
                h == 0 -> f.formatMeasures(mins)
                m == 0 -> f.formatMeasures(hours)
                else -> f.formatMeasures(hours, mins)
            }
        }
    }
    if (totalMin < 1) return "<1 min"
    if (totalMin < 60) return "$totalMin min"
    return if (m == 0) "$h h" else "$h h $m min"
}

/** Current speed as a (value, unit) pair for the speedometer, e.g. (65, "mph") —
 *  imperial vs metric follows the [Units] preference. */
fun formatSpeed(metersPerSecond: Float): Pair<Int, String> =
    if (Units.imperial.value) {
        (metersPerSecond * 2.236936).roundToInt() to "mph"
    } else {
        (metersPerSecond * 3.6).roundToInt() to "km/h"
    }

/** The device's 12/24-hour clock SETTING (Settings > System > Date & time), which is separate
 *  from the locale: a US-English phone set to 24-hour shows "19:42" everywhere else and used to
 *  show "7:42 PM" here (issue #357). Read at startup and on every resume. */
object Clock24 {
    val on = mutableStateOf(false)

    fun refresh(context: Context) {
        on.value = android.text.format.DateFormat.is24HourFormat(context)
    }
}

/** Wall-clock arrival time for a trip [remainingSeconds] from now, e.g. "7:42 PM" or "19:42",
 *  following the device's 12/24-hour setting, the way Google shows ETA during navigation. */
fun formatArrivalClock(remainingSeconds: Double): String {
    val arrival = java.time.LocalTime.now().plusSeconds(remainingSeconds.toLong())
    val fmt = if (Clock24.on.value) java.time.format.DateTimeFormatter.ofPattern("HH:mm")
    else java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT)
    return arrival.format(fmt)
}

/** A wall-clock time [epochMs] in the phone's zone, "9:23 AM" or "09:23" by the 12/24-hour
 *  setting, like [formatArrivalClock]. */
fun formatClock(epochMs: Long): String {
    val t = java.time.Instant.ofEpochMilli(epochMs).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
    val fmt = if (Clock24.on.value) java.time.format.DateTimeFormatter.ofPattern("HH:mm")
    else java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT)
    return t.format(fmt)
}

/** "Sep 7, 7:42 PM" / "7 Sep, 19:42": a saved trip's or log's timestamp in the device's own date
 *  and time formats. */
fun formatDateTime(context: Context, epochMs: Long): String {
    val d = java.util.Date(epochMs)
    return android.text.format.DateFormat.getMediumDateFormat(context).format(d) + ", " +
        android.text.format.DateFormat.getTimeFormat(context).format(d)
}

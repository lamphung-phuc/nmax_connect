package com.lampp.nmaxconnect.feature.map.ui

import android.content.Context
import com.lampp.nmaxconnect.feature.map.core.model.LatLng

/** A map view: the point at the middle of the screen and the zoom. */
data class StartCamera(val center: LatLng, val zoom: Double) {
    fun encode(): String = "${center.lat},${center.lng},$zoom"

    companion object {
        /** A view from raw numbers, or null when they are not a place on the map. The longitude
         *  is wrapped: a world view panned past the date line reports one beyond 180. */
        fun of(lat: Double, lng: Double, zoom: Double): StartCamera? {
            if (lat.isNaN() || lng.isNaN() || zoom.isNaN() || lat < -90.0 || lat > 90.0 || lng.isInfinite()) return null
            return StartCamera(LatLng(lat, ((lng + 180.0).mod(360.0)) - 180.0), zoom.coerceIn(0.0, 22.0))
        }

        /** Reads [encode]'s text. */
        fun parse(s: String?): StartCamera? {
            val p = s?.split(",") ?: return null
            if (p.size != 3) return null
            return of(p[0].toDoubleOrNull() ?: return null, p[1].toDoubleOrNull() ?: return null, p[2].toDoubleOrNull() ?: return null)
        }
    }
}

/**
 * Where the map opens. A null [center] is the map's own world view and a null [zoom] the usual
 * street zoom. [hold] keeps the map there instead of following the phone's position until the
 * locate button is tapped, or, with [untilFix], until the first fix arrives.
 */
data class Start(
    val center: LatLng?,
    val zoom: Double? = null,
    val hold: Boolean = false,
    val untilFix: Boolean = false,
)

/**
 * The view the map is showing now ([live], written by the map each time it settles) and the one
 * it was left on, kept in `map_location` (which no backup carries) for the next launch.
 */
object StartView {
    /** The street zoom a start on a stand-in view opens at when it carries none. */
    const val HOME_ZOOM = 15.5

    /** The view the map is showing now, written by the map each time it settles. Memory only. */
    @Volatile var live: StartCamera? = null

    /** The view the map was left on, from an earlier run. */
    fun last(context: Context): StartCamera? = StartCamera.parse(location(context).getString(KEY_LAST, null))

    /** Keeps [live] for the next launch. Called when the app leaves the screen, not per pan. */
    fun saveLast(context: Context) {
        val text = live?.encode() ?: return
        val p = location(context)
        if (p.getString(KEY_LAST, null) != text) p.edit().putString(KEY_LAST, text).apply()
    }

    private fun location(c: Context) = c.getSharedPreferences("map_location", Context.MODE_PRIVATE)
    private const val KEY_LAST = "last_view"
}

/**
 * Where the map opens: the phone's position. Null when [taken] says the camera already belongs
 * to something: an intent that opened its own place or route (a link from another app, a shared
 * place, a pinned trip), or a drive that is running.
 *
 * [locationOn] is whether fixes can arrive (permission granted, a provider switched on) and
 * [fix] the last known position, which may be old. With location on it opens on [fix] and
 * follows it; with location off, or with no fix yet, it opens on [last], the view the map was
 * left on, and waits there for the first fix.
 */
fun startFor(taken: Boolean, locationOn: Boolean, fix: LatLng?, last: StartCamera?): Start? {
    if (taken) return null
    val standIn = last?.let { Start(it.center, it.zoom, hold = true, untilFix = true) }
    return if (locationOn) fix?.let { Start(it) } ?: standIn ?: Start(null)
    else standIn ?: Start(fix)
}

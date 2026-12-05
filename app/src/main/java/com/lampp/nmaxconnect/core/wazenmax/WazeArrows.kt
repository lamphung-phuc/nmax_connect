package com.lampp.nmaxconnect.core.wazenmax

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log

/**
 * Waze's own picture for a turn code: the drawable its nav bar shows (com.waze.navbar's right-hand-traffic table, Waze
 * 5.27). Codes it draws nothing for (slight and sharp turns, prepare, waypoint) are null and keep our arrows.
 */
internal fun wazeArrowName(turn: Int): String? = WAZE_ARROWS[turn]

private val WAZE_ARROWS = mapOf(
    1 to "big_direction_left",
    2 to "big_direction_right",
    3 to "big_direction_exit_left", // KEEP_LEFT
    17 to "big_direction_exit_left", // EXIT_LEFT
    4 to "big_direction_exit_right",
    18 to "big_direction_exit_right",
    5 to "big_direction_forward",
    6 to "big_directions_roundabout", // ROUNDABOUT_ENTER
    7 to "big_directions_roundabout",
    8 to "big_directions_roundabout_l", // ROUNDABOUT_LEFT, then its EXIT_ form
    9 to "big_directions_roundabout_l",
    10 to "big_directions_roundabout_s",
    11 to "big_directions_roundabout_s",
    12 to "big_directions_roundabout_r",
    13 to "big_directions_roundabout_r",
    14 to "big_directions_roundabout_u",
    15 to "big_directions_roundabout_u",
    16 to "big_direction_end", // APPROACHING_DESTINATION
    20 to "big_directions_uturn",
    26 to "big_direction_hov",
    31 to "big_direction_stop", // APPROACHING_STOP_POINT
)

/** Loads Waze's drawables from the installed Waze NMAX ([host]), each once; null when it has none. */
internal class WazeArrows(private val context: Context, private val host: String) {
    private val cache = HashMap<String, Bitmap?>()

    /** [wazeArrowName]'s picture. */
    fun of(turn: Int): Bitmap? = wazeArrowName(turn)?.let(::drawable)

    /** Any of Waze's drawables by name, e.g. an alert icon. */
    fun drawable(name: String): Bitmap? = synchronized(cache) { cache.getOrPut(name) { load(name) } }

    private fun load(name: String): Bitmap? = runCatching {
        val res = context.packageManager.getResourcesForApplication(host)
        // Waze NMAX keeps Waze's resource package name
        val id = res.getIdentifier(name, "drawable", WAZE_RES_PACKAGE).takeIf { it != 0 }
            ?: res.getIdentifier(name, "drawable", host)
        if (id == 0) null else BitmapFactory.decodeResource(res, id)
    }.onFailure { Log.w(TAG, "no Waze drawable $name", it) }.getOrNull()

    private companion object {
        const val TAG = "WazeArrows"
        const val WAZE_RES_PACKAGE = "com.waze"
    }
}

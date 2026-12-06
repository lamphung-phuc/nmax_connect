package com.lampp.nmaxconnect.feature.map.ui

import android.content.Context
import androidx.compose.runtime.mutableStateOf

/**
 * Developer-only: when on, the map shows a small badge reporting the building-overlay state
 * (OFF / none in region / hidden because OSM is dense / DRAWING) so the auto-suppression can be
 * verified at a glance. Off by default; a testing aid, not shipped-on.
 */
object BuildingDebug {
    val on = mutableStateOf(false)

    fun init(context: Context) {
        on.value = prefs(context).getBoolean(KEY, false)
    }

    fun set(context: Context, value: Boolean) {
        on.value = value
        prefs(context).edit().putBoolean(KEY, value).apply()
    }

    private fun prefs(c: Context) = c.getSharedPreferences("map_settings", Context.MODE_PRIVATE)
    private const val KEY = "bldg_overlay_debug"
}

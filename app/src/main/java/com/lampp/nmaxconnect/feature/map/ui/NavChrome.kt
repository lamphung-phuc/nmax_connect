package com.lampp.nmaxconnect.feature.map.ui

import android.content.Context
import androidx.compose.runtime.mutableStateOf

/** Drives start north-up and flat instead of heading-up (issue #612, pref `nav_north_up`, off).
 *  The map's compass still toggles it during a drive. */
object NavNorthUp {
    val on = mutableStateOf(false)

    fun init(context: Context) {
        on.value = prefs(context).getBoolean(KEY, false)
    }

    fun set(context: Context, value: Boolean) {
        on.value = value
        prefs(context).edit().putBoolean(KEY, value).apply()
    }

    private fun prefs(c: Context) = c.getSharedPreferences("map_settings", Context.MODE_PRIVATE)
    private const val KEY = "nav_north_up"
}

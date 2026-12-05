package com.lampp.nmaxconnect.feature.map.ui

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import com.lampp.nmaxconnect.feature.map.core.data.tiles.MapStyle

/**
 * Which OpenFreeMap style the basemap loads (pref `map_look`, issue #750), now only the Map look
 * on Liberty; light, dark and satellite are the layers panel's. A process-wide holder like [MapColors].
 */
object MapLook {
    val style = mutableStateOf(MapStyle.DEFAULT)

    fun init(context: Context) {
        style.value = MapStyle.fromKey(prefs(context).getString(KEY, null)) ?: MapStyle.DEFAULT
    }

    private fun prefs(c: Context) = c.getSharedPreferences("map_settings", Context.MODE_PRIVATE)
    private const val KEY = "map_look"
}

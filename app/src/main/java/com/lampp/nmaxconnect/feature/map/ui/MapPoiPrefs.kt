package com.lampp.nmaxconnect.feature.map.ui

import android.content.Context
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf

/**
 * Map-POI visibility + sizing preferences (user 2026-07-15). Same reactive-object pattern as
 * [Buildings3d]: Compose state the map layer reads live, persisted in map_settings.
 *
 * - [showPois]: master switch for EVERY business layer on the browse map: the ambient place
 *   layer, the open (Overture) places layer, and the OSM fallback business POIs. It predates the
 *   open layer, and forgetting to extend it there was issue #597 - once the open source became the
 *   default, turning the switch off still left those places drawn.
 *   Off = a clean basemap; searched results, transit stops and traffic controls still show
 *   (they have their own switches/behavior).
 * - [showTransit]: the canonical GTFS stop icons (and their per-viewport fetch).
 * - [showCivic]: parks, schools and civic places inside the ambient pool - the "not really a
 *   business" tier; off = the ambient layer shows businesses only.
 * - [iconScale]: multiplies the POI icon/label sizes on the map. Exists for low-density screens
 *   (a 1024x600 car head unit renders the fixed-px bitmaps physically huge); phones stay at 1.0.
 */
object MapPoiPrefs {
    val showPois = mutableStateOf(true)
    val showTransit = mutableStateOf(true)
    val showCivic = mutableStateOf(true)
    val iconScale = mutableFloatStateOf(1.0f)

    /** Where the businesses on the browse map come from, one of [SOURCE_OPEN] (the Overture places
     *  layer where a region file covers the view, Google only on tap, works offline), [SOURCE_GOOGLE]
     *  (the ambient fan-out on every pan, nothing offline) or [SOURCE_BOTH] (the open layer draws the
     *  map and one Google fetch per settled view fills in what it lacks). Outside any region file all
     *  three behave like Google. Always Google: the picker is gone, so a saved `map_places_source` is ignored. */
    val placesSource = mutableStateOf(SOURCE_GOOGLE)

    /** The open places layer is on the map (open data or both). */
    val openPlaces: Boolean get() = placesSource.value != SOURCE_GOOGLE

    /** The open places layer alone owns the map's businesses where it covers the view. */
    val openPlacesOnly: Boolean get() = placesSource.value == SOURCE_OPEN

    /** A region download also pulls the Map places archive covering it (on by default), so the
     *  map's businesses draw offline. Off keeps places streaming-only, which is free when online. */
    val placesWithDownloads = mutableStateOf(true)

    /** Tapping a place on the Map data layer looks its listing up on Google (hours, reviews, photos).
     *  Off: the sheet shows only what the tile carries and nothing about the tap reaches Google, for
     *  people who want Google kept to search and directions. */
    val lookupTappedPlaces = mutableStateOf(true)

    /** Map data mode: also draw the shops, restaurants and other businesses mapped in
     *  OpenStreetMap (they are already in the streamed basemap tiles, hidden by default because
     *  the baked places cover businesses better). Doubles of a Map place are dropped by name.
     *  ON by default since 2026-09-17: what OSM adds is what nothing else has, and a double is
     *  dropped anyway, so the only cost is OSM's own stale rows. */
    val osmBusinesses = mutableStateOf(true) // no longer a setting (2026-09-23): always on for older archives

    fun init(context: Context) {
        val p = prefs(context)
        showPois.value = p.getBoolean(KEY_POIS, true)
        showTransit.value = p.getBoolean(KEY_TRANSIT, true)
        showCivic.value = p.getBoolean(KEY_CIVIC, true)
        iconScale.floatValue = p.getFloat(KEY_SCALE, 1.0f)
        placesWithDownloads.value = p.getBoolean(KEY_PLACES_WITH_DOWNLOADS, true)
        lookupTappedPlaces.value = p.getBoolean(KEY_LOOKUP_TAPPED, true)
        navTapPlaces.value = p.getBoolean(KEY_NAV_TAP_PLACES, false)
    }

    /** Drive navigation: show the places you would divert for (fuel, food, coffee, charging) and let
     *  a tap on one offer it as a stop. Off by default - nav hides places on purpose, both for the
     *  frame rate and for a readable map. Turning it on needs the master places switch, so it turns
     *  that on too and remembers it did, and putting it back off undoes exactly that. */
    val navTapPlaces = mutableStateOf(false)

    private fun prefs(c: Context) = c.getSharedPreferences("map_settings", Context.MODE_PRIVATE)
    private const val KEY_POIS = "map_show_pois"
    private const val KEY_TRANSIT = "map_show_transit_stops"
    private const val KEY_CIVIC = "map_show_civic_pois"
    private const val KEY_SCALE = "map_poi_icon_scale"
    private const val KEY_PLACES_WITH_DOWNLOADS = "offline_places_with_downloads"
    private const val KEY_LOOKUP_TAPPED = "map_places_google_lookup"
    private const val KEY_NAV_TAP_PLACES = "map_places_nav_tap"
    const val SOURCE_OPEN = "open"
    const val SOURCE_GOOGLE = "google"
}

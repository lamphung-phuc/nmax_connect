package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.remember
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory

@Composable
@NonRestartableComposable // reads stay in MapCanvas's recompose scope, as before the move
internal fun MapCanvasState.SensorWarmEffects(
    context: Context,
    navMode: Boolean,
    topographyOn: Boolean,
    navTapPlaces: Boolean,
    satelliteOn: Boolean,
    satDeep: Int,
) {
    val motionProvider = remember { com.lampp.nmaxconnect.feature.map.core.location.MotionProvider(context) }
    LaunchedEffect(navMode) {
        worldAccel[0] = 0f
        worldAccel[1] = 0f
        if (!navMode) return@LaunchedEffect
        motionProvider.worldAccel().collect { a ->
            worldAccel[0] = a[0]
            worldAccel[1] = a[1]
        }
    }

    // Declutter POIs during turn-by-turn (Google-style): POI labels re-run symbol collision on
    // every nav camera rotate/zoom and pop in and out at zoom thresholds. Hide ALL POI tiers
    // while navigating (keeping even the top rank still left labels flickering at the threshold)
    // for a clean nav map, and restore on exit. Keyed on styleRef so it re-applies after a style
    // (re)load (dark/light flip), which recreates the layers at default visibility.
    // Drive start: the places layers stay off through the fly-in (see placesNavHold). Its own
    // effect, keyed on the drive alone: a style reload mid-hold rebuilds the layers through
    // applyOpenPlacesHidden, which reads the flag, and ending the drive early releases it.
    // The building-overlay gate during a drive. Its other triggers are camera-idle events, which
    // a follow camera never produces, so a drive that began from the route overview (below z16,
    // where the gate does nothing) kept the footprints hidden to the end: a street OSM has no
    // buildings for drew none (user 2026-09-30). Asked every few seconds; the gate itself probes
    // only when the car has entered a new ~550 m cell.
    LaunchedEffect(navMode) {
        if (!navMode) return@LaunchedEffect
        ovlGateKey[0] = ""
        kotlinx.coroutines.delay(NAV_OVL_FIRST_MS)
        while (true) {
            ovlGateHook[0]?.invoke()
            kotlinx.coroutines.delay(NAV_OVL_TICK_MS)
        }
    }
    LaunchedEffect(navMode) {
        if (!navMode) return@LaunchedEffect
        placesNavHold = true
        styleRef?.let { applyOpenPlacesHidden(it) }
        try {
            kotlinx.coroutines.delay(NAV_PLACES_HOLD_MS)
        } finally {
            placesNavHold = false
            styleRef?.let { applyOpenPlacesHidden(it) }
        }
    }
    LaunchedEffect(navMode, styleRef, topographyOn) {
        val style = styleRef ?: return@LaunchedEffect
        val vis = if (navMode) Property.NONE else Property.VISIBLE
        runCatching {
            listOf("poi_r1", "poi_r7", "poi_r20", "poi_transit").forEach { id ->
                style.getLayer(id)?.setProperties(PropertyFactory.visibility(vis))
            }
        }
        // This write races applyData's ambient/search suppression of the same layers: forcing
        // VISIBLE on nav end while its gate still says NONE left doubled icons until the next
        // state flip. Nulling the gate makes the next applyData frame re-assert the right value.
        lastOsmPoiVis = null; lastPreviewTransitHidden = null
        lastPoiFuelOnly = null
        // Stop signs + lights are a NAV aid from z15.4 — a hair UNDER the nav camera's 15.5 zoom
        // floor, so they can't blink out at highway speed (the old 16 sat above the floor and the
        // icons vanished exactly when the auto-zoom pulled back, half of issue #248). On the browse
        // map they used to hold back until 17.5, which is nearly on top of a junction: zooming in
        // while browsing showed nothing until you were practically parked (user 2026-09-18), so
        // they moved to the fetch zoom (16). That proved too early once every street was named
        // (user 2026-10-03): browsing now shows them from CONTROLS_BROWSE_SHOW_ZOOM, where the
        // scale bar reads about 50 ft, Google's level. The fetch stays at 16, so they are already
        // loaded when the zoom reaches them.
        runCatching {
            val minZ = if (navMode) 15.4f else CONTROLS_BROWSE_SHOW_ZOOM
            (style.getLayer(CONTROLS_LAYER))?.minZoom = minZ
            (style.getLayer(CONTROLS_CLAIM_LAYER))?.minZoom = minZ
        }
        // Bus-stop icons + their name labels are browse furniture, not a driving aid — hide the
        // canonical GTFS stops layer during turn-by-turn (user drive 2026-07-14) and restore on
        // exit. The per-viewport stop FETCH is also skipped while navigating (MapViewModel).
        runCatching {
            style.getLayer(TRANSIT_STOPS_LAYER)
                ?.setProperties(PropertyFactory.visibility(if (navMode) Property.NONE else Property.VISIBLE))
        }
        // CAR-MODE strip (drive nav only, 2026-07-16 - the battery report): basemap highway
        // shields (a wall of badges including the other carriageway's; the banner's chips carry
        // the route refs), bike/trail accent lines, hillshade, the transit-lines accent, and the
        // address-overlay number layers (their minZoom arms at 17 during slow nav, fetching tiles
        // for labels nobody reads while driving - the VM also skips their per-viewport refresh
        // while navigating). Every one is a plain-visibility layer with no competing owner, so a blanket
        // restore on nav end is safe (ensureTransit adds/removes its layer by the toggle - a
        // missing layer just no-ops here).
        //
        // THE HILLSHADE IS NOT IN THAT LIST, and must not be (issue #261). It is the one layer
        // here whose visibility has a SECOND owner - the Settings > Map "Topography" toggle,
        // which ensureTopography applies to a layer that is always present. This effect runs at
        // startup with navMode false, so a blanket restore turned terrain relief ON for everyone
        // regardless of the pref; flipping the toggle then hid it "correctly" and the bug looked
        // session-specific. Restore it to the TOGGLE instead, and key the effect on it so a flip
        // mid-drive is not lost.
        val dvis = if (navMode) Property.NONE else Property.VISIBLE
        runCatching {
            ensureTopography(style, topographyOn && !(navMode))
        }
        val driveSet = navMode && navTapPlaces
        if (driveSet != placesNavDriveSet) {
            placesNavDriveSet = driveSet
            applyOpenPlacesHidden(style)
        }
        if (placesNavFuelOnly != (navMode && !navTapPlaces)) {
            placesNavFuelOnly = navMode && !navTapPlaces
            applyOpenPlacesHidden(style)
        }
        runCatching {
            (
                listOf(
                    "highway-shield-non-us", "highway-shield-us-interstate", "road_shield_us",
                    "map-bikeroutes", "map-trails", TRANSIT_LAYER,
                    // Neighborhood/hamlet titles (2026-07-16): the read-by-nobody label tier.
                    // WATER names deliberately STAY (user 2026-07-16: liked them, and rivers are
                    // real landmarks - Google keeps major water names in nav too; a viewport has
                    // a handful at most, so the cost is noise). Town/city/state stay likewise.
                    "label_other", "label_village",
                    // One-way arrows (2026-09-29): a symbol every few dozen meters along every
                    // one-way street from z16, the nav zoom; the route line says which way to go.
                    "road_one_way_arrow", "road_one_way_arrow_opposite",
                ).mapNotNull { style.getLayer(it) } +
                    style.layers.filter { it.id.startsWith("map-addr-") }
                ).forEach { it.setProperties(PropertyFactory.visibility(dvis)) }
        }
    }

    // Open building-footprint overlays (Microsoft, ODbL — PMTiles): render each region's footprints in a fill
    // layer BENEATH the OSM `building` layer, so it only fills GAPS where OSM is thin (a suburb the Microsoft→OSM
    // import missed) — OSM draws on top where it has data. Each entry is a full `pmtiles://` URI: `file://` for a
    // downloaded region (offline), or `https://` for the region in view that isn't downloaded — MapLibre 11.7+
    // streams that one via PMTiles HTTP range requests, fetching only the visible tiles, so footprints appear
    // with no download. Keyed on styleRef (re-add after a style reload) + darkTheme (fill matches the themed OSM
    // building color, indistinguishable from a real OSM footprint).
    // ---- Idle building warm-up (2026-07-23) ----------------------------------------------------
    // Zooming to street level waited a beat for the building-overlay PMTiles range-fetches (the
    // z15/16 footprint tiles only start downloading once the camera is already there). When the
    // browse map has been SITTING STILL a moment at a mid zoom, warm the landing area ahead of
    // time: an off-screen MapSnapshotter render of ONLY the overlay sources at z16 pulls exactly
    // those tiles through MapLibre's shared ambient cache (the same file source the live map
    // reads - the Android Auto renderer already relies on that sharing), so the later zoom paints
    // from cache. Disk cache, not RAM; one warm per area bucket; canceled the moment the camera
    // moves; browse-map only. The 2.5 s idle delay keeps it far behind the POI fetch and the
    // overlay gate probes, so it never competes with visible work.
    DisposableEffect(Unit) {
        onDispose {
            warmPending[0]?.let { warmHandler.removeCallbacks(it) }
            warmSnapshotter[0]?.cancel(); warmSnapshotter[0] = null
        }
    }

    // Deep satellite imagery (issue #244): the base source is capped at z19, so past that the
    // renderer stretched the z19 tile. Where the VM's availability probe found deeper Esri tiles,
    // a second raster layer serves them; where Esri tops out, Google's imagery tiles fill the deep
    // zooms instead. Both slot directly above the base imagery, below the ghost roads + labels.
    LaunchedEffect(satelliteOn, satDeep, styleRef) {
        val style = styleRef ?: return@LaunchedEffect
        // -1 is the Google imagery fallback where Esri tops out.
        runCatching { ensureSatelliteDeep(style, satelliteOn, satDeep) }
    }
}

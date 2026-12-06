package com.lampp.nmaxconnect.feature.map.ui.map

import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer

/** The textField for a road-name label: the local `name`, as Vietnamese road signs and Google in
 *  Vietnam show it (issue #738). The nav voice and banner keep the name:latin data. */
internal fun roadLabelTextField(): Expression = Expression.get("name")

/** The textField for a PLACE label (country, state, city, town, village): the local `name` alone,
 *  one name per place (issue #598), not Liberty's name:latin over name:nonlatin. */
private fun placeLabelTextField(): Expression = Expression.get("name")

/** Liberty's `place` source-layer labels, coarsest first, plus its shop and transit labels
 *  (2026-09-22): those stacked name:latin over name:nonlatin, two lines per shop in Tokyo, the
 *  local line unreadable to an English reader and twice the text to place in the densest views. */
private val PLACE_LABEL_LAYERS = listOf(
    "label_country_1", "label_country_2", "label_country_3", "label_state",
    "label_city_capital", "label_city", "label_town", "label_village", "label_other",
    "poi_r1", "poi_r7", "poi_r20", "poi_transit",
    // Seas, oceans, lakes and rivers (issue #619): Liberty labels them name:latin like places.
    "water_name_point_label", "water_name_line_label", "waterway_line_label",
    // The same layers under the ids OpenFreeMap's Fiord and Dark (Black in the app) looks use (Bright and
    // Positron share Liberty's).
    "place_continent", "place_country_major", "place_country_minor", "place_country_other", "place_state",
    "place_city_large", "place_city", "place_town", "place_village", "place_suburb", "place_other", "water_name",
)

/** The road name layers, under Liberty's ids and under Fiord's and Dark's. */
internal val ROAD_LABEL_LAYERS =
    listOf("highway-name-path", "highway-name-minor", "highway-name-major", "highway_name_other", "highway_name_motorway")

internal fun applyPlaceLabelLanguage(style: StyleLayers) {
    val field = placeLabelTextField()
    PLACE_LABEL_LAYERS.forEach { id ->
        runCatching { style.getLayer(id)?.setProperties(PropertyFactory.textField(field)) }
    }
}

/** Route shields: Google-style bitmaps over the sprite's outline-only ones plus text-fit on the
 *  three shield layers, see [RoadShields]. Runs after the theme pass on every style (re)load. */
internal fun emphasizeShields(context: android.content.Context, style: Style) {
    RoadShields.install(style, context.resources.displayMetrics.density, basemapSrc(style))
}

/** The style JSON with its `openmaptiles` vector source pointed at [archive] (a `pmtiles://file://`
 *  URI of a planetiler bake in the same OpenMapTiles schema OpenFreeMap serves), so an installed
 *  region draws from disk. Same layers, same look; only the source changes. Null = unchanged. */
internal fun withLocalBasemap(context: android.content.Context, json: String, archive: String?): String {
    if (archive == null) return json
    return runCatching {
        val root = org.json.JSONObject(json)
        // Drop the online source and point every layer at a NEW id the builder adds programmatically.
        // Re-using the id "openmaptiles" for the local archive loaded nothing past the z0 tile while
        // the identical URI under a fresh id loaded everything (device, 2026-09-14); the old id is
        // referenced by the road-name dictionary and the hillshade guard, which stay online-only.
        root.getJSONObject("sources").remove("openmaptiles")
        val layers = root.getJSONArray("layers")
        var moved = 0
        localBasemapLayerIds.clear()
        for (i in 0 until layers.length()) {
            val l = layers.getJSONObject(i)
            if (l.optString("source") == "openmaptiles") { l.put("source", LOCAL_BASEMAP_SRC); localBasemapLayerIds += l.getString("id"); moved++ }
            // The glyph pack on disk carries the live style's stack names (Noto Sans Regular / Italic /
            // Bold, Roboto composited over them); the bundled Liberty asset asks for Roboto stacks.
            l.optJSONObject("layout")?.let { lay ->
                val tf = lay.optJSONArray("text-font") ?: return@let
                val out = org.json.JSONArray()
                for (k in 0 until tf.length()) out.put(com.lampp.nmaxconnect.feature.map.offline.GlyphPackStore.stackName(tf.getString(k)))
                lay.put("text-font", out)
            }
        }
        // Text layout needs every glyph range it touches and the sprite to RESOLVE; with no signal a
        // remote host never answers and every tile with a label stays incomplete (the whole map
        // blank, 2026-09-14). The glyph pack and the sprite live in files/ (asset:// hung the same
        // way), so both are served from disk here whenever the pack is installed.
        val glyphs = com.lampp.nmaxconnect.feature.map.offline.GlyphPackStore.glyphUrl(context)
        if (glyphs != null) root.put("glyphs", glyphs)
        com.lampp.nmaxconnect.feature.map.offline.GlyphPackStore.spriteUrl(context)?.let { root.put("sprite", it) }
        android.util.Log.i("MapBasemap", "style tile source -> ${archive.substringAfterLast('/')} ($moved layers re-pointed)")
        root.toString()
    }.getOrElse { android.util.Log.w("MapBasemap", "style rewrite failed", it); json }
}

/**
 * Residential streets, wider and named earlier (user 2026-09-18).
 *
 * The style Map renders is OpenFreeMap's Liberty, where a minor road is invisible below z13.5,
 * 2.5 px at z14, and its NAME does not place until z15. Beside Google at the same visible area the
 * town reads as a sketch: the grid is there but thin, and you have to zoom another step to find out
 * what any of it is called. Remember that our zoom number reads about one lower than Google's for
 * the same extent (512 px tiles), so "z14 here" is their z15.
 *
 * Two levers, both needed. Wider lines make the grid legible sooner; the label minzoom is what
 * actually puts names on it, since a symbol layer draws nothing above its own floor however fat the
 * line underneath is. Paths keep their higher floor: a trail name at town zoom is clutter.
 *
 * This costs frames - every label is glyph layout plus a collision pass over four anchors - so it
 * is the kind of change to check with `scripts/map-fps.sh` if a dense city starts feeling worse.
 */

/**
 * ROADS AT THEIR REAL WIDTH (user 2026-10-03, "Google's streets are so much fatter"). Liberty grows a
 * road's line 1.2x per zoom level while the map itself doubles, so the closer you zoom the thinner
 * every street gets next to the buildings beside it. Measured on a 4a against Google Maps at the same
 * visible area in a downtown grid: Google's streets about 45 px across at a scale where a block is
 * about 400 px, near the street's true width; Liberty's minor road a third of that.
 *
 * Each class gets a real-world width ([ROAD_WIDTH_M]) drawn at whichever is wider, that or Liberty's
 * own line (so the overview zooms are unchanged), capped at [ROAD_WIDTH_CAP_DP]. Meters become dp
 * at 40 degrees latitude (MapLibre's 512 px tiles: 78271.517 x cos(lat) / 2^z meters per dp); a
 * style expression cannot read the latitude, and 40 is the middle of where most people live. A
 * casing keeps Liberty's border (casing minus fill) around the wider fill. Roads, bridges and tunnels
 * of a class share one curve, so a bridge never pinches the road it carries. The minor street name
 * floor stays at 13.5 (2026-09-18). `roadWidthScale` (calibration dial or `debug.map.tune`) scales
 * the real widths; 0 puts Liberty's back.
 */
private val ROAD_BASE = mapOf(
    // Liberty's own curves (exponential 1.2), fill then casing. "minor" is "street" on bridges.
    // Minor: the 2026-09-18 curve (visible from z12.5, fatter through the town zooms), not Liberty's.
    "minor" to (floatArrayOf(12.5f, 0f, 13f, 0.7f, 14f, 1.6f, 16f, 3f, 20f, 12f) to floatArrayOf(12f, 0.8f, 13f, 2.4f, 14f, 6f, 16f, 11.5f, 20f, 20f)),
    "service_track" to (floatArrayOf(13f, 0f, 14f, 1.3f, 16f, 2f, 20f, 6f) to floatArrayOf(15f, 1f, 16f, 4f, 20f, 11f)),
    "link" to (floatArrayOf(12.5f, 0f, 13f, 1f, 14f, 1.6f, 20f, 9f) to floatArrayOf(12f, 1f, 13f, 3f, 14f, 4f, 20f, 15f)),
    "motorway_link" to (floatArrayOf(12.5f, 0f, 13f, 1f, 14f, 1.6f, 20f, 9f) to floatArrayOf(12f, 1f, 13f, 3f, 14f, 4f, 20f, 15f)),
    "secondary_tertiary" to (floatArrayOf(6.5f, 0f, 8f, 0.4f, 20f, 10f) to floatArrayOf(8f, 1.5f, 20f, 17f)),
    "trunk_primary" to (floatArrayOf(5f, 0f, 7f, 0.6f, 20f, 14f) to floatArrayOf(5f, 0.4f, 6f, 0.7f, 7f, 1.75f, 20f, 22f)),
    "motorway" to (floatArrayOf(5f, 0f, 7f, 1f, 20f, 18f) to floatArrayOf(5f, 0.4f, 6f, 0.7f, 7f, 1.75f, 20f, 22f)),
)

/** Drawn width per class, meters: about half the real road, to match Google's browse map (streets
 *  2 dp at z14, sampled on a Redmi Note 14 Pro+ 2026-11-05). */
private val ROAD_WIDTH_M = mapOf(
    "minor" to 5.0, "service_track" to 2.5, "link" to 5.0, "motorway_link" to 6.0,
    "secondary_tertiary" to 8.0, "trunk_primary" to 11.0, "motorway" to 16.0,
)

/** One carriageway of a divided road (OMT `oneway` set), meters. Minor and service roads keep their
 *  width: a one-way street there is a whole street, not half a road. */
private val ROAD_ONEWAY_WIDTH_M = mapOf(
    "link" to 4.0, "motorway_link" to 5.0,
    "secondary_tertiary" to 6.0, "trunk_primary" to 8.0, "motorway" to 10.0,
)
private val ROAD_WIDTH_CAP_DP = mapOf(
    "minor" to 34.0, "service_track" to 14.0, "link" to 28.0, "motorway_link" to 28.0,
    "secondary_tertiary" to 42.0, "trunk_primary" to 52.0, "motorway" to 62.0,
)

/** Street-name spacing along a line (Liberty leaves MapLibre's 250): at 250 most blocks of a town
 *  grid carried no name at street zoom while Google names every street; 140 names each block's street
 *  once or twice without repeating it down the screen (4a, 2026-10-03). */
private const val ROAD_NAME_SPACING_PX = 140.0

private fun expInterp(stops: FloatArray, z: Double, base: Double = 1.2): Double {
    if (z <= stops[0]) return stops[1].toDouble()
    var i = 0
    while (i + 2 < stops.size) {
        val z0 = stops[i].toDouble(); val v0 = stops[i + 1].toDouble()
        val z1 = stops[i + 2].toDouble(); val v1 = stops[i + 3].toDouble()
        if (z <= z1) {
            val t = (Math.pow(base, z - z0) - 1) / (Math.pow(base, z1 - z0) - 1)
            return v0 + (v1 - v0) * t
        }
        i += 2
    }
    return stops[stops.size - 1].toDouble()
}

/** Meters per dp at zoom 0 and 40 degrees latitude (MapLibre's 512 px tiles), see [widenStreets]. */
private val M_PER_DP_Z0 = 78271.517 * Math.cos(Math.toRadians(40.0))

private fun roadWidthScale(): Double = (
    com.lampp.nmaxconnect.feature.map.ui.AppTune.local("roadWidthScale")
        ?: com.lampp.nmaxconnect.feature.map.core.config.CalibrationStore.latest.tune("roadWidthScale", 1.0)
    ).coerceIn(0.0, 3.0)

/** A line's width by zoom: the wider of [base] (dp stops, exponential 1.5) and [realM] meters at
 *  [roadWidthScale], capped at [capDp], less [minus] (dp) at each zoom. Stops every half level. */
internal fun realWidthCurve(base: FloatArray, realM: Double, capDp: Double, minus: (Double) -> Double = { 0.0 }): Expression {
    val m = realM * roadWidthScale()
    val stops = (10..40).map { it / 2.0 }.map { z ->
        val w = maxOf(expInterp(base, z, 1.5), if (m > 0) minOf(capDp, m / (M_PER_DP_Z0 / Math.pow(2.0, z))) else 0.0)
        Expression.stop(z.toFloat(), (w - minus(z)).coerceAtLeast(0.0).toFloat())
    }.toTypedArray()
    return Expression.interpolate(Expression.linear(), Expression.zoom(), *stops)
}

/** Street-name spacing by zoom (2026-10-03, issue #655): [base] px up to z16, widening to
 *  [ROAD_NAME_SPACING_CLOSE_PX] by z18. Up close a block fills most of the screen, so 140 px repeated
 *  each name several times along it, and in a dense downtown the extra labels were part of what
 *  took a 50 m-scale pan under 60 fps. */
private fun roadNameSpacingExpr(base: Float): Expression {
    val close = (com.lampp.nmaxconnect.feature.map.ui.AppTune.local("roadNameSpacingClose") ?: ROAD_NAME_SPACING_CLOSE_PX).toFloat().coerceAtLeast(base)
    // Past z18 the spacing keeps growing (2026-10-04, same issue): the tiles stop at z14, so at z20
    // one tile is 64 screens wide and every road in it repeated its name every 300 px along its
    // whole length, on screen or not. Measured on the 4a over downtown Montreal at z20.5: 23 fps,
    // 46 with street names hidden, while hiding the business icons gained 3.
    val far = (com.lampp.nmaxconnect.feature.map.ui.AppTune.local("roadNameSpacingMax") ?: ROAD_NAME_SPACING_MAX_PX).toFloat().coerceAtLeast(close)
    return Expression.interpolate(
        Expression.linear(), Expression.zoom(),
        Expression.stop(16f, base), Expression.stop(18f, close),
        Expression.stop(19f, close + (far - close) * 0.2f), Expression.stop(20f, close + (far - close) * 0.55f), Expression.stop(21f, far),
    )
}
private const val ROAD_NAME_SPACING_MAX_PX = 1500.0
private const val ROAD_NAME_SPACING_CLOSE_PX = 300.0

internal fun widenStreets(style: StyleLayers) {
    val scale = roadWidthScale()
    val edges = roadEdgesOn() && !com.lampp.nmaxconnect.feature.map.ui.MapColors.classic()
    fun edgeFloor(z: Double): Double = if (!edges) 0.0 else ((z - 13.5) / 2.5).coerceIn(0.0, 1.0) * ROAD_EDGE_DP * 2
    val oneway = Expression.neq(Expression.coalesce(Expression.get("oneway"), Expression.literal(0)), Expression.literal(0))
    runCatching {
        for ((cls, curves) in ROAD_BASE) {
            val (fillBase, casingBase) = curves
            val twoWayM = ROAD_WIDTH_M.getValue(cls) * scale
            val oneWayM = (ROAD_ONEWAY_WIDTH_M[cls] ?: ROAD_WIDTH_M.getValue(cls)) * scale
            val cap = ROAD_WIDTH_CAP_DP.getValue(cls)
            val zs = (10..40).map { it / 2.0 } // z5 .. z20 every half level
            fun fillAt(z: Double, realM: Double): Double {
                val lib = expInterp(fillBase, z)
                if (lib <= 0.0 || realM <= 0.0) return lib
                return maxOf(lib, minOf(cap, realM / (M_PER_DP_Z0 / Math.pow(2.0, z))))
            }
            fun casingAt(z: Double, realM: Double): Double {
                // Both edges together, never under the edge floor once the road edges are drawn.
                val border = maxOf((expInterp(casingBase, z) - expInterp(fillBase, z)).coerceAtLeast(0.0), edgeFloor(z))
                return if (expInterp(fillBase, z) <= 0.0) expInterp(casingBase, z) else fillAt(z, realM) + border
            }

            // A one-way piece of a major class is usually one carriageway of a divided road, which
            // OSM draws as two ways: each at the whole road's width made a blob twice the road with
            // the route along one side of it (2026-10-03).
            fun byOneway(two: Double, one: Double): Expression =
                if (Math.abs(two - one) < 0.05) Expression.literal(two.toFloat())
                else Expression.switchCase(oneway, Expression.literal(one.toFloat()), Expression.literal(two.toFloat()))
            val fillStops = zs.map { z -> Expression.stop(z.toFloat(), byOneway(fillAt(z, twoWayM), fillAt(z, oneWayM))) }.toTypedArray()
            val casingStops = zs.map { z -> Expression.stop(z.toFloat(), byOneway(casingAt(z, twoWayM), casingAt(z, oneWayM))) }.toTypedArray()
            val fillW = Expression.interpolate(Expression.linear(), Expression.zoom(), *fillStops)
            val casingW = Expression.interpolate(Expression.linear(), Expression.zoom(), *casingStops)
            val names = if (cls == "minor") listOf("road_minor", "bridge_street", "tunnel_minor", "tunnel_street")
            else listOf("road_$cls", "bridge_$cls", "tunnel_$cls")
            for (n in names) {
                (style.getLayer(n) as? LineLayer)?.setProperties(PropertyFactory.lineWidth(fillW))
                (style.getLayer(n + "_casing") as? LineLayer)?.setProperties(PropertyFactory.lineWidth(casingW))
            }
        }
        // The names themselves. 15 is a full step past where the streets are legible.
        style.getLayer("highway-name-minor")?.minZoom = 13.5f
        val spacing = (com.lampp.nmaxconnect.feature.map.ui.AppTune.local("roadNameSpacing") ?: ROAD_NAME_SPACING_PX).toFloat()
        listOf("highway-name-minor", "highway-name-major").forEach { id ->
            (style.getLayer(id) as? SymbolLayer)?.setProperties(PropertyFactory.symbolSpacing(roadNameSpacingExpr(spacing)))
        }
    }
}

/** Night road edges (2026-10-03), as Google's NAVIGATION map draws them (sampled on the 4a in a
 *  Dubai interchange): every road gets a near-black edge. By day roads have none, as on Google's
 *  browse map (`applyLight` hides the casings). Dial `roadEdge` 0 turns it off. */
private val EDGE_MOTORWAY =
    listOf("road_motorway_casing", "road_motorway_link_casing", "bridge_motorway_casing", "bridge_motorway_link_casing")
private val EDGE_STREET = listOf(
    "road_trunk_primary_casing", "bridge_trunk_primary_casing",
    "road_secondary_tertiary_casing", "bridge_secondary_tertiary_casing",
    "road_minor_casing", "road_link_casing", "bridge_street_casing", "bridge_link_casing"
)
private val EDGE_SERVICE = listOf("road_service_track_casing", "bridge_service_track_casing")

private fun roadEdgesOn() = (com.lampp.nmaxconnect.feature.map.ui.AppTune.local("roadEdge") ?: com.lampp.nmaxconnect.feature.map.core.config.CalibrationStore.latest.tune("roadEdge", 1.0)) > 0.0

/** Each edge's width from street zoom in, dp (Google's: 2 to 3 px on a 2.75x screen). */
private const val ROAD_EDGE_DP = 1.0

internal fun applyRoadEdges(style: StyleLayers) {
    if (!roadEdgesOn()) return
    (EDGE_MOTORWAY + EDGE_STREET + EDGE_SERVICE).forEach { style.getLayer(it)?.setProperties(PropertyFactory.lineColor("#07090e")) }
}

/** The per-theme colors of Map's own symbol and dot layers, on every look. */
internal fun applyMapLayerColors(style: StyleLayers, dark: Boolean, amoled: Boolean) {
    // Ambient Google-POI labels match the ICON's category color, Google-style: saturated in light,
    // pastel tints in dark (see PoiIcons.labelColor). Search-result pins stay plain (Google does too).
    (style.getLayer(AMBIENT_LAYER) as? SymbolLayer)?.setProperties(
        PropertyFactory.textColor(PoiIcons.ambientLabelColor(dark || amoled)),
        PropertyFactory.textHaloColor(if (amoled) "#000000" else if (dark) "#11161C" else "#FFFFFF"),
    )
    style.layers.filter { it.id.startsWith("map-places-") }.forEach { l ->
        (l as? SymbolLayer)?.setProperties(
            PropertyFactory.textColor(PoiIcons.ambientLabelColor(dark || amoled)),
            PropertyFactory.textHaloColor(if (amoled) "#000000" else if (dark) "#11161C" else "#FFFFFF"),
        )
        (l as? CircleLayer)?.setProperties(
            PropertyFactory.circleStrokeColor(if (amoled) "#000000" else if (dark) "#162640" else "#f4f4f6"),
        )
    }
    // Canonical GTFS stop names take the TRANSIT category color per theme - blue in light,
    // its pastel tint in dark, the same grammar every POI label follows. The creation-time
    // colors in ensureLayers were hardcoded for dark (no theme there) and read as gray with
    // a navy halo on the light map (issue #71 follow-up, 2026-07-14).
    (style.getLayer(TRANSIT_STOPS_LAYER) as? SymbolLayer)?.setProperties(
        PropertyFactory.textColor(PoiIcons.labelColorFor("transit", dark || amoled)),
        PropertyFactory.textHaloColor(if (amoled) "#000000" else if (dark) "#11161C" else "#FFFFFF"),
    )
    // Search-result labels stay NEUTRAL ink - Google doesn't category-tint result labels the
    // way it tints ambient POI labels (the red pin is the result signal, not the text color).
    (style.getLayer(MARKERS_LAYER) as? SymbolLayer)?.setProperties(
        PropertyFactory.textColor(if (dark || amoled) "#E8EAED" else "#3C4043"),
        PropertyFactory.textHaloColor(if (amoled) "#000000" else if (dark) "#11161C" else "#FFFFFF"),
    )
    // The mini-dot tier wears a land-colored ring so dots read as crisp beads per theme.
    (style.getLayer(AMBIENT_DOT_LAYER) as? CircleLayer)?.setProperties(
        PropertyFactory.circleStrokeColor(if (dark) "#162640" else "#f4f4f6"),
    )
}

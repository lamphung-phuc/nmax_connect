package com.lampp.nmaxconnect.feature.map.ui.map

import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer

/** What an OpenFreeMap look other than Liberty gets: the label language (names on the map, the
 *  romanized road names) and the colors of Map's own layers per theme. No palette, road widths,
 *  icons or twin fills: the look stays the style's own. */
internal fun applyLookTheme(style: StyleLayers, dark: Boolean) {
    applyPlaceLabelLanguage(style)
    ROAD_LABEL_LAYERS.forEach { id ->
        runCatching { style.getLayer(id)?.setProperties(PropertyFactory.textField(roadLabelTextField())) }
    }
    applyMapLayerColors(style, dark, amoled = false)
}

/** The app's map look on a map Map doesn't own (the bike dash). [style] must be Liberty. */
fun applyMapLook(context: android.content.Context, style: Style, dark: Boolean) {
    ensureLayers(style, painted = true)
    PoiIcons.addTo(context, style)
    applyMapTheme(StyleHost(style), dark)
}

/**
 * The bike dash's map choices on a host map already dressed by [applyMapLook]: satellite imagery and Google traffic.
 * The host's 3D buildings stay hidden: the dash rides tilted at z15-17, where they hide the road ahead.
 */
fun applyDashLayers(style: Style, satellite: Boolean, traffic: Boolean) {
    runCatching { ensureSatellite(style, satellite) }
    runCatching { ensureTraffic(style, traffic) }
    style.getLayer("building-3d")?.setProperties(PropertyFactory.visibility(Property.NONE))
}

internal fun applyMapTheme(style: StyleLayers, dark: Boolean, amoled: Boolean = false) {
    val basemapSource = basemapSrc(style) ?: return
    // Two compiled color sets, picked in Settings -> Appearance (MapColors): "modern" is the
    // Google-app pixel-sampled palette, "classic" the archived pre-sample look (SPEC 6.2md).
    val classic = com.lampp.nmaxconnect.feature.map.ui.MapColors.classic()
    val contrast = com.lampp.nmaxconnect.feature.map.ui.MapColors.contrast()
    when {
        amoled -> applyAmoled(style)
        dark && classic -> applyClassicDark(style)
        dark && contrast -> applyDark(style, CONTRAST_DARK)
        dark -> applyDark(style)
        classic -> applyClassicLight(style)
        else -> applyLight(style) // Contrast by day draws as Modern
    }
    widenStreets(style)
    if (dark && !classic && !contrast && !amoled) applyRoadEdges(style)
    // Country and city names in the reader's language (issue #598). Here rather than in the four
    // palette functions: the text does not change with the colors, and a language change recreates
    // the activity, which reloads the style and runs this again.
    applyPlaceLabelLanguage(style)
    PoiIcons.applyToLiberty(style, dark || amoled)
    applyMapLayerColors(style, dark, amoled)
    // Hide Liberty's dashed clutter that Google doesn't draw: footpaths/sidewalks,
    // park outlines, and the railroad cross-tie hatching (the solid rail line stays). All
    // read as weird stray dashes.
    listOf(
        "road_path_pedestrian", "bridge_path_pedestrian", "bridge_path_pedestrian_casing", "tunnel_path_pedestrian",
        "park_outline",
        "road_major_rail_hatching", "road_transit_rail_hatching",
        "bridge_major_rail_hatching", "bridge_transit_rail_hatching",
        "tunnel_major_rail_hatching", "tunnel_transit_rail_hatching",
    ).forEach { style.getLayer(it)?.setProperties(PropertyFactory.visibility(Property.NONE)) }
    // Path NAMES only for the paths that are drawn (issue #655, 2026-10-04). Liberty names every
    // class=path way, footways and indoor corridors included, while the lines above are hidden and
    // only trails, bridleways and bike paths are drawn back. Downtown Montreal's underground city
    // is thousands of named corridors: at z20.5 on the 4a the map panned at 26 fps, 43 with this
    // one layer hidden. Pedestrian streets keep their names (they are streets).
    (style.getLayer("highway-name-path") as? SymbolLayer)?.setFilter(
        Expression.all(
            Expression.eq(Expression.get("class"), Expression.literal("path")),
            Expression.match(
                Expression.get("subclass"), Expression.literal(false),
                Expression.stop("path", true), Expression.stop("bridleway", true),
                Expression.stop("cycleway", true), Expression.stop("pedestrian", true),
            ),
            Expression.neq(Expression.coalesce(Expression.get("indoor"), Expression.literal(0)), Expression.literal(1)),
        ),
    )
    // Country and state/province borders (discussion #353, 2026-09-09). They were hidden with
    // the clutter above since July, but Google draws both: countries as a thin solid gray
    // line, states and provinces dashed and lighter, from about zoom 4. What Google does NOT
    // draw at these zooms is county and city limits, which on these tiles are admin levels
    // 5 and 6 of the same layer and were the stray-dash mess the hide was really for, so the
    // layer's filter is narrowed to levels 3 and 4 instead of hidden. Colors per theme: the
    // style's own dark gray vanished on the dark map.
    val borderInk = if (dark) "#8C95A3" else "#9AA0A6"
    (style.getLayer("boundary_2") as? LineLayer)?.setProperties(
        PropertyFactory.visibility(Property.VISIBLE),
        PropertyFactory.lineColor(borderInk),
        PropertyFactory.lineOpacity(
            Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(0, 0.5f), Expression.stop(4, 1f)),
        ),
        PropertyFactory.lineWidth(
            Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(3, 0.8f), Expression.stop(6, 1.2f), Expression.stop(12, 2f)),
        ),
    )
    (style.getLayer("boundary_3") as? LineLayer)?.let { l ->
        l.setFilter(
            Expression.all(
                Expression.gte(Expression.get("admin_level"), Expression.literal(3)),
                Expression.lte(Expression.get("admin_level"), Expression.literal(4)),
                Expression.neq(Expression.get("maritime"), Expression.literal(1)),
                Expression.neq(Expression.get("disputed"), Expression.literal(1)),
                Expression.not(Expression.has("claimed_by")),
            ),
        )
        l.minZoom = 4f
        l.setProperties(
            PropertyFactory.visibility(Property.VISIBLE),
            PropertyFactory.lineColor(if (dark) "#6F7887" else "#B4B8BC"),
            PropertyFactory.lineDasharray(arrayOf(3f, 2f)),
            PropertyFactory.lineWidth(
                Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(4, 0.8f), Expression.stop(8, 1.2f), Expression.stop(12, 1.6f)),
            ),
        )
    }
    (style.getLayer("boundary_disputed") as? LineLayer)?.setProperties(
        PropertyFactory.visibility(Property.VISIBLE),
        PropertyFactory.lineColor(borderInk),
    )
}

/** Known-fragile GPU stacks start in compatibility (TextureView) rendering from the FIRST
 *  launch - no crashes needed to learn. Unisoc-built devices identify themselves in
 *  Build.HARDWARE ("ums*" for the ums512/T618 class, "sp98*" for older Spreadtrum) and pair
 *  budget Mali GPUs with drivers documented to crash GL apps ON ANDROID 14 (libGLES_mali.so
 *  faults; issue #95's tablet is a ums512 on 14). ANDROID-14-SCOPED on purpose: the same ums512
 *  silicon on older Android renders fine through SurfaceView (car head units run this chip on
 *  Android 10 with no crashes), and defaulting THOSE into TextureView would be a pointless perf
 *  downgrade on exactly the weakest GPUs. Pre-14 fragile devices are covered by the two-crash
 *  sentinel instead. This only sets the DEFAULT - an explicit Developer-toggle choice (the
 *  "texture_render" pref) beats it either way. */
internal fun fragileGpuDefault(): Boolean =
    android.os.Build.VERSION.SDK_INT >= 34 &&
        (
            android.os.Build.HARDWARE.startsWith("ums") ||
                android.os.Build.HARDWARE.startsWith("sp98") ||
                android.os.Build.SOC_MANUFACTURER.contains("unisoc", ignoreCase = true)
            )

/** Google-style 3D building geometry, shared by all four palettes. Extrusions start a zoom level
 *  AFTER the flat footprints (z17 vs 16): at ~500ft Manhattan towers leaned over and BURIED the
 *  roads (user 2026-07-17) - that band now gets flat fills only, roads stay visible. From z17 the
 *  buildings grow in (30% -> full height by z19, Google's grow-as-you-approach), and the vertical
 *  gradient shades extrusion sides darker toward the base so same-colored faces read as discrete
 *  buildings instead of one merged blob (the palettes had shut side shading off entirely).
 *  Starting 3D later is also the cheapest frame win in exactly the dense views that lag: one less
 *  zoom level of the most fragment-expensive layer the map draws. */
private fun applyBuilding3dGeometry(style: StyleLayers) {
    style.getLayer("building-3d")?.setMinZoom(17f)
    style.getLayer("building-3d")?.setProperties(
        PropertyFactory.fillExtrusionVerticalGradient(true),
        PropertyFactory.fillExtrusionHeight(
            Expression.interpolate(
                Expression.linear(), Expression.zoom(),
                Expression.stop(17f, Expression.product(Expression.get("render_height"), Expression.literal(0.3f))),
                Expression.stop(19f, Expression.get("render_height")),
            ),
        ),
        PropertyFactory.fillExtrusionBase(
            Expression.interpolate(
                Expression.linear(), Expression.zoom(),
                Expression.stop(17f, Expression.product(Expression.get("render_min_height"), Expression.literal(0.3f))),
                Expression.stop(19f, Expression.get("render_min_height")),
            ),
        ),
    )
}

internal fun applyLight(style: StyleLayers) {
    // Road-name labels get a wide white halo so they stay readable over the dotted walk
    // line / route line beneath them (dark path does the same; see the symbol pass there),
    // and the BOLD font stack - Google boldens street names on the map (user 2026-07-11).
    listOf("highway-name-path", "highway-name-minor", "highway-name-major").forEach {
        style.getLayer(it)?.setProperties(
            PropertyFactory.textField(roadLabelTextField()), // romanize for a Latin-script UI (issue #184)
            PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
            PropertyFactory.textHaloColor("#ffffff"),
            PropertyFactory.textHaloWidth(1.9f),
        )
    }
    // Sampled from the Google Maps app on a Redmi Note 14 Pro+ in Hanoi, 2026-11-05: land #f4f4f6,
    // streets and arterials one pale #d9e0e6 with no edge, trunk roads and motorways #93a3ba,
    // water #9fd8eb, vegetation #ccead2, busy-area tan #f6efe5. Older samples: buildings
    // #e8e9ed (outline #d6d9e6), trails #7fcdb0.
    val land = "#f4f4f6"
    style.getLayer("background")?.setProperties(PropertyFactory.backgroundColor(land))
    style.getLayer("water")?.setProperties(PropertyFactory.fillColor("#93dbee")) // renders as the sampled #9fd8eb
    style.getLayer("park")?.setProperties(PropertyFactory.fillColor("#ccead2"), PropertyFactory.fillOpacity(1f))
    style.getLayer("landcover_grass")?.setProperties(PropertyFactory.fillColor("#ccead2"), PropertyFactory.fillOpacity(1f))
    style.getLayer("landcover_wood")?.setProperties(PropertyFactory.fillColor("#ccead2"), PropertyFactory.fillOpacity(1f))
    // Buildings (OSM footprints, already in the Liberty tiles — no key/data needed).
    // The old #e2e3e6 was a hair off the #e8eaed land, so they were ~invisible; give
    // them a touch more gray + a subtle outline so they read like Google's at z15+.
    style.getLayer("building")?.setProperties(
        PropertyFactory.fillColor("#e8e9ed"),
        PropertyFactory.fillOutlineColor("#d6d9e6"),
    )
    // Show footprints from neighborhood zoom (Liberty hid them until ~z16-17, so
    // residential houses only appeared when zoomed way in; Google shows them earlier).
    // The bundled `building` FILL layer is minzoom 13 / maxzoom 14, and MapLibre `maxzoom`
    // is EXCLUSIVE — so `setMinZoom(14f)` alone collapsed its range to empty (14 ≤ z < 14)
    // and the crisp flat footprints NEVER painted (only the faint building-3d extrusion
    // showed → the "sparse residential" look). Re-open the top with setMaxZoom so the flat
    // fill+outline draws from z14 up (overzoomed z14 tiles fill z15+).
    style.getLayer("building")?.setMinZoom(16f) // Google-like: footprints only when zoomed in close (~250ft scale), not at neighborhood zoom
    style.getLayer("building")?.setMaxZoom(24f)
    style.getLayer("building-3d")?.setProperties(
        PropertyFactory.fillExtrusionColor("#e8e9ed"),
        PropertyFactory.fillExtrusionOpacity(1f),
    )
    applyBuilding3dGeometry(style)
    // Neutralize the tan/yellow landuse fills (residential/commercial/school/…) into
    // the land — Google keeps these flat, not colored blobs.
    // pitch/track keep their OWN color (the sports-field accent set beside the map-pitch
    // twin below) - the neutralize loop covered them and hid the tint (found at a park with
    // ball courts, 2026-07-11).
    val greens = setOf("park", "landcover_grass", "landcover_wood", "landuse_pitch", "landuse_track")
    style.layers.forEach { layer ->
        if (layer is FillLayer && layer.id !in greens &&
            (layer.id.startsWith("landuse") || layer.id.startsWith("landcover"))
        ) {
            layer.setProperties(PropertyFactory.fillColor(land))
        }
    }
    // Liberty fills wetlands with a fern-hatch pattern and pedestrian plazas with a
    // dotted one — Google shows both flat. Clear the pattern so the flat fill shows.
    style.getLayer("map-wetland")?.setProperties(PropertyFactory.fillColor("#ccead2"), PropertyFactory.fillOpacity(1f))
    style.getLayer("map-plaza")?.setProperties(PropertyFactory.fillColor("#dbe0e8")) // pedestrian/parking surface, sampled
    style.getLayer("map-commercial")?.setProperties(PropertyFactory.fillColor("#f6efe5"), PropertyFactory.fillOpacity(1f)) // tan, sampled
    // Sports fields: P9-sampled #a9eac2 (Toomey Field + the tennis center both read it).
    style.getLayer("map-pitch")?.setProperties(PropertyFactory.fillColor("#a9eac2"), PropertyFactory.fillOpacity(1f))
    listOf("landuse_pitch", "landuse_track").forEach { // Liberty's own pitch layers sit ABOVE the twin and covered it
        style.getLayer(it)?.setProperties(PropertyFactory.fillColor("#a9eac2"), PropertyFactory.fillOpacity(1f))
    }
    // Institutional campuses (schools/universities) wear a warm pale gray distinct from
    // the city land in the Google app (#f0eded, P9-sampled at UC Davis 2026-07-11).
    style.getLayer("landuse_school")?.setProperties(PropertyFactory.fillColor("#f0eded"), PropertyFactory.fillOpacity(1f))
    style.getLayer("map-trails")?.setProperties(PropertyFactory.lineColor("#7fcdb0")) // sampled
    style.getLayer("map-bikeroutes")?.setProperties(PropertyFactory.lineColor("#007b8b")) // Google's bike teal (light)
    // Roads: one pale fill for every street, blue-gray for trunk roads and motorways, no casings.
    val street = "#d9e0e6"
    val expressway = "#93a3ba"
    listOf("road_motorway", "road_motorway_link", "bridge_motorway", "bridge_motorway_link", "tunnel_motorway", "tunnel_motorway_link").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor(expressway))
    }
    listOf("road_trunk_primary", "bridge_trunk_primary", "tunnel_trunk_primary").forEach {
        style.getLayer(it)?.setProperties(
            PropertyFactory.lineColor(
                Expression.switchCase(
                    Expression.eq(Expression.get("class"), Expression.literal("trunk")),
                    Expression.color(android.graphics.Color.parseColor(expressway)),
                    Expression.color(android.graphics.Color.parseColor(street)),
                ),
            ),
        )
    }
    listOf(
        "road_secondary_tertiary", "bridge_secondary_tertiary", "tunnel_secondary_tertiary",
        "road_minor", "road_link", "bridge_street", "bridge_link", "tunnel_minor", "tunnel_link",
        "road_service_track", "bridge_service_track", "tunnel_service_track"
    ).forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor(street))
    }
    // Hidden, not land-colored: a land-colored casing draws a pale rim over parks and water.
    style.layers.filter { it is LineLayer && it.id.endsWith("_casing") && listOf("road_", "bridge_", "tunnel_").any(it.id::startsWith) }
        .forEach { it.setProperties(PropertyFactory.lineOpacity(0f)) }
    // Terrain relief: a soft warm-gray shadow, subtle so hills read as depth, not dirt.
    style.getLayer(HILLSHADE_LAYER)?.setProperties(
        PropertyFactory.hillshadeExaggeration(0.32f),
        PropertyFactory.hillshadeShadowColor(arrayOf("#6b7280")),
        PropertyFactory.hillshadeHighlightColor(arrayOf("#ffffff")),
        PropertyFactory.hillshadeAccentColor("#9aa0a6"),
    )
}

/** Google-Maps-dark-ish palette applied over the OpenMapTiles layers. */

/** The colors one night palette needs; [applyDark] paints Liberty with them. */
internal class DarkPalette(
    val land: String, val water: String, val green: String, val pitch: String,
    val minor: String, val service: String, val major: String, val motorway: String,
    val building: String, val buildingLine: String,
    val other: String, val commercial: String, val plaza: String,
    val label: String, val halo: String, val trails: String, val bike: String,
    val hillShadow: String, val hillHighlight: String, val hillExaggeration: Float,
)

/** Modern dark: every value pixel-sampled from the Google app on a Pixel 9, 2026-07-11 (land
 *  #162640, water #000d2a, vegetation #0d3847, buildings #1c3b69 with a #2e3d6d edge, minor roads
 *  #3d5a77, service roads a darker #2a4056, arterials and motorways #476789). */
internal val MODERN_DARK = DarkPalette(
    land = "#162640", water = "#000d2a", green = "#0d3847", pitch = "#0d4956",
    minor = "#3d5a77", service = "#2a4056", major = "#476789", motorway = "#476789",
    building = "#1c3b69", buildingLine = "#2e3d6d",
    other = "#2a3546", commercial = "#1c2638", plaza = "#2a3546",
    label = "#c3cad6", halo = "#1a2230", trails = "#167055", bike = "#1f8f9c",
    hillShadow = "#0a1018", hillHighlight = "#3a4a68", hillExaggeration = 0.45f,
)

/** Contrast dark (Map colors > Contrast): cool slate land, slate-blue buildings a few steps
 *  lighter, warm tan streets, a light motorway and white labels, so the road network reads at a
 *  glance from a mount. Set against a street-map night style on the Davis fixture at z12.5 and
 *  z15.5 (land #293a4c, buildings #445976, labels near white), with Map's own greens and water. */
internal val CONTRAST_DARK = DarkPalette(
    land = "#293a4c", water = "#1d2a3a", green = "#22413f", pitch = "#255250",
    minor = "#7e7a60", service = "#5e5f55", major = "#a39d7c", motorway = "#9db1cb",
    building = "#445976", buildingLine = "#5a7094",
    other = "#34465a", commercial = "#2f4256", plaza = "#3a4d62",
    label = "#eef1f5", halo = "#293a4c", trails = "#4a9a70", bike = "#35a7b8",
    hillShadow = "#141c27", hillHighlight = "#5a7094", hillExaggeration = 0.4f,
)

internal fun applyDark(style: StyleLayers, p: DarkPalette = MODERN_DARK) {
    style.getLayer("background")?.setProperties(PropertyFactory.backgroundColor(p.land))
    style.getLayer("water")?.setProperties(PropertyFactory.fillColor(p.water))
    style.getLayer("waterway_river")?.setProperties(PropertyFactory.lineColor(p.water))
    // Vegetation clearly lighter than the land (the Google app's dark is a teal green).
    style.getLayer("park")?.setProperties(PropertyFactory.fillColor(p.green), PropertyFactory.fillOpacity(1f))
    style.getLayer("landcover_grass")?.setProperties(PropertyFactory.fillColor(p.green), PropertyFactory.fillOpacity(0.9f))
    style.getLayer("landcover_wood")?.setProperties(PropertyFactory.fillColor(p.green), PropertyFactory.fillOpacity(0.95f))
    listOf(
        "road_minor", "road_secondary_tertiary", "road_link",
        "bridge_street", "bridge_secondary_tertiary", "bridge_link"
    ).forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor(p.minor))
    }
    // Alleys, driveways and service roads are a darker tier than residential streets.
    listOf("road_service_track", "bridge_service_track").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor(p.service))
    }
    listOf("road_trunk_primary", "bridge_trunk_primary").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor(p.major))
    }
    listOf("road_motorway", "road_motorway_link", "bridge_motorway", "bridge_motorway_link").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor(p.motorway))
    }
    // Casings blend into the night land so roads are clean (no hard outline), like
    // Google dark; the lighter road fills still read against the dark land.
    listOf(
        "road_motorway_casing", "road_motorway_link_casing", "road_trunk_primary_casing",
        "road_secondary_tertiary_casing", "road_minor_casing", "road_link_casing", "road_service_track_casing",
        "bridge_motorway_casing", "bridge_trunk_primary_casing", "bridge_secondary_tertiary_casing",
        "bridge_street_casing", "bridge_link_casing"
    ).forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor(p.land))
    }
    // Buildings a touch lighter than the land plus a lit edge, so they read in dark mode
    // instead of melting into the ground (same reasoning as the light path).
    style.getLayer("building")?.setProperties(
        PropertyFactory.fillColor(p.building),
        PropertyFactory.fillOutlineColor(p.buildingLine),
    )
    style.getLayer("building")?.setMinZoom(16f) // Google-like: footprints only when zoomed in close (~250ft scale)
    style.getLayer("building")?.setMaxZoom(24f) // re-open the maxzoom:14 clamp (see light path, which was collapsing the flat fill to empty)
    style.getLayer("building-3d")?.setProperties(
        PropertyFactory.fillExtrusionColor(p.building),
        PropertyFactory.fillExtrusionOpacity(1f),
    )
    applyBuilding3dGeometry(style)
    // Greens we keep as-is; every OTHER landuse/landcover fill (commercial, school,
    // retail, industrial, sand, ...) must go dark too, or it stays a jarring cream
    // patch in dark mode.
    // pitch/track keep their OWN color (the sports-field accent set beside the map-pitch
    // twin below): the neutralize loop covered them and hid the tint.
    val greens = setOf("park", "landcover_grass", "landcover_wood", "landuse_pitch", "landuse_track")
    style.layers.forEach { layer ->
        when {
            layer is SymbolLayer -> layer.setProperties(
                PropertyFactory.textColor(p.label),
                PropertyFactory.textHaloColor(p.halo),
                // Road names get a WIDER halo than the 1.1 blanket: the dotted walk line and
                // the route line run right under them, and at 1.1 the text drowned in the dots.
                // The halo is the "underlay tint"; Google does the same.
                PropertyFactory.textHaloWidth(if (layer.id.startsWith("highway-name")) 1.9f else 1.1f),
            )
            layer is FillLayer && layer.id !in greens &&
                (layer.id.startsWith("landuse") || layer.id.startsWith("landcover")) ->
                layer.setProperties(PropertyFactory.fillColor(p.other), PropertyFactory.fillOpacity(0.5f))
        }
    }
    // Street names in BOLD (Google boldens them): a dedicated pass AFTER the blanket loop so
    // only the road-name layers get the Bold stack, not every label.
    listOf("highway-name-path", "highway-name-minor", "highway-name-major").forEach {
        style.getLayer(it)?.setProperties(
            PropertyFactory.textField(roadLabelTextField()), // romanize for a Latin-script UI (issue #184)
            PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
        )
    }
    // Drop the wetland fern-hatch + pedestrian-plaza patterns (flat, like Google dark).
    style.getLayer("map-wetland")?.setProperties(PropertyFactory.fillColor(p.green), PropertyFactory.fillOpacity(0.9f))
    style.getLayer("map-plaza")?.setProperties(PropertyFactory.fillColor(p.plaza))
    style.getLayer("map-commercial")?.setProperties(PropertyFactory.fillColor(p.commercial), PropertyFactory.fillOpacity(1f)) // twin exists for light
    style.getLayer("map-pitch")?.setProperties(PropertyFactory.fillColor(p.pitch), PropertyFactory.fillOpacity(1f)) // sports fields
    listOf("landuse_pitch", "landuse_track").forEach { // Liberty's own pitch layers sit ABOVE the twin and covered it
        style.getLayer(it)?.setProperties(PropertyFactory.fillColor(p.pitch), PropertyFactory.fillOpacity(1f))
    }
    style.getLayer("map-trails")?.setProperties(PropertyFactory.lineColor(p.trails)) // park foot trails
    style.getLayer("map-bikeroutes")?.setProperties(PropertyFactory.lineColor(p.bike)) // bike teal, lightened for the dark land
    // Airports: Liberty's aeroway layers carry light-map colors (a pale area, near-white runways)
    // and no pass reached them, so every airport drew as a light block on the dark map.
    style.getLayer("aeroway_fill")?.setProperties(PropertyFactory.fillColor(p.commercial), PropertyFactory.fillOpacity(1f))
    listOf("aeroway_runway", "aeroway_taxiway").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor(p.service))
    }
    // Terrain relief for the night palette: deep shadows and a cool highlight so ridges catch
    // a little moonlight (a touch stronger than light).
    style.getLayer(HILLSHADE_LAYER)?.setProperties(
        PropertyFactory.hillshadeExaggeration(p.hillExaggeration),
        PropertyFactory.hillshadeShadowColor(arrayOf(p.hillShadow)),
        PropertyFactory.hillshadeHighlightColor(arrayOf(p.hillHighlight)),
        PropertyFactory.hillshadeAccentColor(p.hillShadow),
    )
}

/**
 * AMOLED / true-black map palette: layers pure-black #000000 land, water, dark-gray road network,
 * and pure-black halos on top of [applyDark] so every layer applyDark themes that applyAmoled does
 * not touch (boundaries, rail, aeroways, campus fills, untouched labels) inherits the dark styling
 * instead of falling back to Liberty's light defaults.
 * Called from applyMapTheme when ThemeMode.AMOLED is active.
 */
internal fun applyAmoled(style: StyleLayers) {
    applyDark(style)

    val black = "#000000"
    style.getLayer("background")?.setProperties(PropertyFactory.backgroundColor(black))
    style.getLayer("water")?.setProperties(PropertyFactory.fillColor("#04080C"))
    style.getLayer("waterway_river")?.setProperties(PropertyFactory.lineColor("#04080C"))
    style.getLayer("park")?.setProperties(PropertyFactory.fillColor("#050E0A"), PropertyFactory.fillOpacity(1f))
    style.getLayer("landcover_grass")?.setProperties(PropertyFactory.fillColor("#050E0A"), PropertyFactory.fillOpacity(1f))
    style.getLayer("landcover_wood")?.setProperties(PropertyFactory.fillColor("#050E0A"), PropertyFactory.fillOpacity(1f))
    listOf(
        "road_minor", "road_secondary_tertiary", "road_link",
        "bridge_street", "bridge_secondary_tertiary", "bridge_link"
    ).forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor("#1A1D22"))
    }
    listOf("road_service_track", "bridge_service_track").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor("#111418"))
    }
    listOf("road_trunk_primary", "bridge_trunk_primary").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor("#22262C"))
    }
    listOf("road_motorway", "road_motorway_link", "bridge_motorway", "bridge_motorway_link").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor("#22262C"))
    }
    // Casings are pure black so road edges vanish against the land — maximizes pixel-off area.
    listOf(
        "road_motorway_casing", "road_motorway_link_casing", "road_trunk_primary_casing",
        "road_secondary_tertiary_casing", "road_minor_casing", "road_link_casing", "road_service_track_casing",
        "bridge_motorway_casing", "bridge_trunk_primary_casing", "bridge_secondary_tertiary_casing",
        "bridge_street_casing", "bridge_link_casing"
    ).forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor(black))
    }
    style.getLayer("building")?.setProperties(
        PropertyFactory.fillColor("#0A0C0F"),
        PropertyFactory.fillOutlineColor("#14171A"),
    )
    style.getLayer("building-3d")?.setProperties(
        PropertyFactory.fillExtrusionColor("#0A0C0F"),
    )
    val greens = setOf("park", "landcover_grass", "landcover_wood", "landuse_pitch", "landuse_track")
    style.layers.forEach { layer ->
        when {
            layer is SymbolLayer -> layer.setProperties(
                PropertyFactory.textColor("#D0D4DC"),
                PropertyFactory.textHaloColor(black),
            )
            layer is FillLayer && layer.id !in greens &&
                (layer.id.startsWith("landuse") || layer.id.startsWith("landcover")) ->
                layer.setProperties(PropertyFactory.fillColor(black), PropertyFactory.fillOpacity(1f))
        }
    }
    style.getLayer("map-wetland")?.setProperties(PropertyFactory.fillColor(black), PropertyFactory.fillOpacity(1f))
    style.getLayer("map-plaza")?.setProperties(PropertyFactory.fillColor("#0A0C0F"))
    style.getLayer("map-commercial")?.setProperties(PropertyFactory.fillColor(black), PropertyFactory.fillOpacity(1f))
    style.getLayer("map-pitch")?.setProperties(PropertyFactory.fillColor("#050E0A"), PropertyFactory.fillOpacity(1f))
    listOf("landuse_pitch", "landuse_track").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.fillColor("#050E0A"), PropertyFactory.fillOpacity(1f))
    }
    style.getLayer("map-trails")?.setProperties(PropertyFactory.lineColor("#1A3A28"))
    style.getLayer("map-bikeroutes")?.setProperties(PropertyFactory.lineColor("#0D2D36"))
    style.getLayer("aeroway_fill")?.setProperties(PropertyFactory.fillColor("#0A0C0F"), PropertyFactory.fillOpacity(1f))
    listOf("aeroway_runway", "aeroway_taxiway").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor("#1A1D22"))
    }
    style.getLayer(HILLSHADE_LAYER)?.setProperties(
        PropertyFactory.hillshadeExaggeration(0.3f),
        PropertyFactory.hillshadeShadowColor(arrayOf(black)),
        PropertyFactory.hillshadeHighlightColor(arrayOf("#1A2030")),
        PropertyFactory.hillshadeAccentColor(black),
    )
}

/**
 * CLASSIC light: the archived pre-pixel-sample palette (commit 071c6c3, kept in
 * SPEC section 6.2) - clean white road fills with faded casings, soft-yellow
 * motorways, true greens, warm-gray land. Selectable in Settings -> Appearance;
 * the twin layers that arrived after the archive (trails/bike/pitch/commercial)
 * get harmonious colors so nothing renders unstyled.
 */
internal fun applyClassicLight(style: StyleLayers) {
    listOf("highway-name-path", "highway-name-minor", "highway-name-major").forEach {
        style.getLayer(it)?.setProperties(
            PropertyFactory.textField(roadLabelTextField()), // romanize for a Latin-script UI (issue #184)
            PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
            PropertyFactory.textHaloColor("#ffffff"),
            PropertyFactory.textHaloWidth(1.9f),
        )
    }
    val land = "#f2f1ee"
    val white = "#ffffff"
    style.getLayer("background")?.setProperties(PropertyFactory.backgroundColor(land))
    style.getLayer("water")?.setProperties(PropertyFactory.fillColor("#90daee"))
    style.getLayer("park")?.setProperties(PropertyFactory.fillColor("#cfeccd"), PropertyFactory.fillOpacity(1f))
    style.getLayer("landcover_grass")?.setProperties(PropertyFactory.fillColor("#d3f8e2"), PropertyFactory.fillOpacity(1f))
    style.getLayer("landcover_wood")?.setProperties(PropertyFactory.fillColor("#c9f2da"), PropertyFactory.fillOpacity(1f))
    style.getLayer("building")?.setProperties(
        PropertyFactory.fillColor("#dde1e7"),
        PropertyFactory.fillOutlineColor("#c4c9d1"),
    )
    style.getLayer("building")?.setMinZoom(16f) // Google-like: footprints only when zoomed in close (~250ft scale), not at neighborhood zoom
    style.getLayer("building")?.setMaxZoom(24f)
    style.getLayer("building-3d")?.setProperties(
        PropertyFactory.fillExtrusionColor("#dde1e7"),
        PropertyFactory.fillExtrusionOpacity(0.9f),
    )
    applyBuilding3dGeometry(style)
    // Classic neutralizes every non-green landuse into the land (no campus/commercial tints).
    val greens = setOf("park", "landcover_grass", "landcover_wood")
    style.layers.forEach { layer ->
        if (layer is FillLayer && layer.id !in greens &&
            (layer.id.startsWith("landuse") || layer.id.startsWith("landcover"))
        ) {
            layer.setProperties(PropertyFactory.fillColor(land))
        }
    }
    style.getLayer("map-wetland")?.setProperties(PropertyFactory.fillColor("#cdeff0"), PropertyFactory.fillOpacity(1f))
    style.getLayer("map-plaza")?.setProperties(PropertyFactory.fillColor("#ededed"))
    // Post-archive twins, colored to sit quietly in the classic look: commercial/pitch blend
    // into the land (classic had no tint for them), trails keep green, bike paths keep teal.
    style.getLayer("map-commercial")?.setProperties(PropertyFactory.fillColor(land), PropertyFactory.fillOpacity(1f))
    style.getLayer("map-pitch")?.setProperties(PropertyFactory.fillColor("#d3f8e2"), PropertyFactory.fillOpacity(1f))
    listOf("landuse_pitch", "landuse_track").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.fillColor("#d3f8e2"), PropertyFactory.fillOpacity(1f))
    }
    style.getLayer("map-trails")?.setProperties(PropertyFactory.lineColor("#7fcdb0"))
    style.getLayer("map-bikeroutes")?.setProperties(PropertyFactory.lineColor("#007b8b"))
    listOf("road_motorway", "road_motorway_link", "bridge_motorway", "bridge_motorway_link").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor("#f9d27a"))
    }
    listOf("road_motorway_casing", "road_motorway_link_casing", "bridge_motorway_casing", "bridge_motorway_link_casing").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor("#f0b85a"))
    }
    listOf("road_trunk_primary", "bridge_trunk_primary").forEach { style.getLayer(it)?.setProperties(PropertyFactory.lineColor(white)) }
    listOf("road_trunk_primary_casing", "bridge_trunk_primary_casing").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor("#dadde2"))
    }
    listOf("road_secondary_tertiary", "bridge_secondary_tertiary").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor(white))
    }
    listOf("road_secondary_tertiary_casing", "bridge_secondary_tertiary_casing").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor("#e4e6ea"))
    }
    listOf("road_minor", "road_link", "road_service_track", "bridge_street", "bridge_link", "bridge_service_track").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor(white))
    }
    listOf("road_minor_casing", "road_link_casing", "road_service_track_casing", "bridge_street_casing", "bridge_link_casing", "bridge_service_track_casing").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor(land))
    }
    style.getLayer(HILLSHADE_LAYER)?.setProperties(
        PropertyFactory.hillshadeExaggeration(0.32f),
        PropertyFactory.hillshadeShadowColor(arrayOf("#6b7280")),
        PropertyFactory.hillshadeHighlightColor(arrayOf("#ffffff")),
        PropertyFactory.hillshadeAccentColor("#9aa0a6"),
    )
}

/** CLASSIC dark: the archived pre-pixel-sample night palette (see applyClassicLight). */
internal fun applyClassicDark(style: StyleLayers) {
    // Classic dark = a NEUTRAL charcoal-slate identity, deliberately UNLIKE Modern's Google-navy
    // dark (Modern pixel-samples #162640 land / #1c3b69 buildings / blue roads). The two used to
    // differ, but once Modern was re-sampled to Google's blue, classic's old #242f3e blue-gray read
    // the same (user 2026-07-12: "classic looks bluish like modern, houses too"). So classic goes
    // warm-neutral: slate land, GRAY buildings (no blue houses), muted-amber motorways echoing the
    // classic-light yellow, its true greens kept - a clearly separate look from Google's night navy.
    val land = "#2b2f36" // neutral dark slate, not navy
    style.getLayer("background")?.setProperties(PropertyFactory.backgroundColor(land))
    style.getLayer("water")?.setProperties(PropertyFactory.fillColor("#2f4a63")) // steel blue, still reads as water
    style.getLayer("waterway_river")?.setProperties(PropertyFactory.lineColor("#2f4a63"))
    style.getLayer("park")?.setProperties(PropertyFactory.fillColor("#2c4a34"), PropertyFactory.fillOpacity(1f))
    style.getLayer("landcover_grass")?.setProperties(PropertyFactory.fillColor("#2c4a34"), PropertyFactory.fillOpacity(0.9f))
    style.getLayer("landcover_wood")?.setProperties(PropertyFactory.fillColor("#274330"), PropertyFactory.fillOpacity(0.95f))
    listOf(
        "road_minor", "road_secondary_tertiary", "road_link", "road_service_track",
        "bridge_street", "bridge_secondary_tertiary", "bridge_link", "bridge_service_track"
    ).forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor("#565b64")) // neutral gray, not blue-gray
    }
    listOf("road_trunk_primary", "bridge_trunk_primary").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor("#6a707b"))
    }
    listOf("road_motorway", "road_motorway_link", "bridge_motorway", "bridge_motorway_link").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor("#9c7f4f")) // muted amber = classic yellow, dark-adjusted
    }
    listOf(
        "road_motorway_casing", "road_motorway_link_casing", "road_trunk_primary_casing",
        "road_secondary_tertiary_casing", "road_minor_casing", "road_link_casing", "road_service_track_casing",
        "bridge_motorway_casing", "bridge_trunk_primary_casing", "bridge_secondary_tertiary_casing",
        "bridge_street_casing", "bridge_link_casing"
    ).forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor(land))
    }
    style.getLayer("building")?.setProperties(
        PropertyFactory.fillColor("#383d45"), // warm neutral gray - kills the "blue houses"
        PropertyFactory.fillOutlineColor("#464c56"),
    )
    style.getLayer("building")?.setMinZoom(16f) // Google-like: footprints only when zoomed in close (~250ft scale), not at neighborhood zoom
    style.getLayer("building")?.setMaxZoom(24f)
    style.getLayer("building-3d")?.setProperties(
        PropertyFactory.fillExtrusionColor("#383d45"),
        PropertyFactory.fillExtrusionOpacity(0.9f),
    )
    applyBuilding3dGeometry(style)
    val greens = setOf("park", "landcover_grass", "landcover_wood")
    style.layers.forEach { layer ->
        when {
            layer is SymbolLayer -> layer.setProperties(
                PropertyFactory.textColor("#cdd0d6"),
                PropertyFactory.textHaloColor("#1e2228"),
                PropertyFactory.textHaloWidth(if (layer.id.startsWith("highway-name")) 1.9f else 1.1f),
            )
            layer is FillLayer && layer.id !in greens &&
                (layer.id.startsWith("landuse") || layer.id.startsWith("landcover")) ->
                layer.setProperties(PropertyFactory.fillColor("#31363f"), PropertyFactory.fillOpacity(0.5f))
        }
    }
    // Street names bold, same rule as every other palette pass.
    listOf("highway-name-path", "highway-name-minor", "highway-name-major").forEach {
        style.getLayer(it)?.setProperties(
            PropertyFactory.textField(roadLabelTextField()), // romanize for a Latin-script UI (issue #184)
            PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
        )
    }
    style.getLayer("map-wetland")?.setProperties(PropertyFactory.fillColor("#26403c"), PropertyFactory.fillOpacity(0.9f))
    style.getLayer("map-plaza")?.setProperties(PropertyFactory.fillColor("#31363f"))
    // Post-archive twins (see applyClassicLight): blend or keep their semantic color.
    style.getLayer("map-commercial")?.setProperties(PropertyFactory.fillColor("#31363f"), PropertyFactory.fillOpacity(0.5f))
    style.getLayer("map-pitch")?.setProperties(PropertyFactory.fillColor("#2c4a34"), PropertyFactory.fillOpacity(1f))
    listOf("landuse_pitch", "landuse_track").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.fillColor("#2c4a34"), PropertyFactory.fillOpacity(1f))
    }
    style.getLayer("map-trails")?.setProperties(PropertyFactory.lineColor("#167055"))
    style.getLayer("map-bikeroutes")?.setProperties(PropertyFactory.lineColor("#1f8f9c"))
    style.getLayer("aeroway_fill")?.setProperties(PropertyFactory.fillColor("#31363f"), PropertyFactory.fillOpacity(1f))
    listOf("aeroway_runway", "aeroway_taxiway").forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.lineColor("#565b64"))
    }
    style.getLayer(HILLSHADE_LAYER)?.setProperties(
        PropertyFactory.hillshadeExaggeration(0.4f),
        PropertyFactory.hillshadeShadowColor(arrayOf("#0b0d10")),
        PropertyFactory.hillshadeHighlightColor(arrayOf("#4a4d55")),
        PropertyFactory.hillshadeAccentColor("#0b0d10"),
    )
}

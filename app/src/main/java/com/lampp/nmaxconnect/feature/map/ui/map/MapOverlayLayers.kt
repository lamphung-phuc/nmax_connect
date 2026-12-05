package com.lampp.nmaxconnect.feature.map.ui.map

import android.graphics.Canvas
import android.graphics.Paint
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.HillshadeLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterDemSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val DEM_SRC = "map-dem"
internal const val HILLSHADE_LAYER = "map-hillshade"

// Keyless open elevation tiles (AWS Open Data, terrarium-encoded) — no key, and
// no CORS to worry about on native. Gives Google-style terrain relief.
private const val TERRARIUM_TILES = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"

private const val TRAFFIC_SRC = "map-traffic-src"
private const val TRAFFIC_LAYER = "map-traffic"

// Rail-highlight layer (train + subway/tram), drawn over the basemap's own transportation lines.
internal const val TRANSIT_LAYER = "map-transit"
private const val TRANSIT_RAIL = "#7E57C2" // heavy rail — purple
private const val TRANSIT_SUBWAY = "#12B5A5" // subway / light rail / tram — teal

// Google's LIVE traffic, as a raster overlay (congestion-colored roads +
// incidents) — the web map's own `/maps/vt` tile, which is a public, keyless PNG
// on www.google.com (the same host we already scrape). The trimmed `pb` (no map
// version epoch, so it doesn't rot): `!2straffic` = the traffic layer, `!1e2` =
// overlay, `!5m1!5f4` = a 1024px image, since a 256px one blurs on a phone screen.
// Standard XYZ tile coords (`!1i{z}!2i{x}!3i{y}`).
internal const val TRAFFIC_TILES =
    "https://www.google.com/maps/vt/pb=!1m4!1m3!1i{z}!2i{x}!3i{y}!2m9!1e2!2straffic!3i999999" +
        "!4m2!1sincidents!2s1!4m2!1sincidents_text!2s1!3m8!2sen!3sus!5e1105!12m4!1e68!2m2!1sset!2sRoadmap!4e0!5m1!5f4"

/**
 * Subtle terrain relief like Google Maps, from the keyless open **terrarium** DEM
 * (AWS Open Data — no key; native fetch, so no CORS concern). Inserted just under
 * the road layers so roads + labels stay crisp on top, and capped at z16 so it's
 * terrain context for the overview/regional view and gone at street level. The
 * per-theme colors/strength are set in [applyLight]/[applyDark]. Verified in a
 * MapLibre GL JS harness before shipping (same render engine as MapLibre Native).
 */
internal fun ensureHillshade(style: Style) {
    if (style.getSource(DEM_SRC) == null) {
        val tiles = TileSet("2.2.0", TERRARIUM_TILES)
        tiles.encoding = "terrarium" // else MapLibre decodes the elevation as mapbox-RGB → garbage
        style.addSource(RasterDemSource(DEM_SRC, tiles, 256))
    }
    if (style.getLayer(HILLSHADE_LAYER) == null) {
        val hs = HillshadeLayer(HILLSHADE_LAYER, DEM_SRC).withProperties(
            PropertyFactory.hillshadeExaggeration(0.32f),
            PropertyFactory.hillshadeShadowColor(arrayOf("#6b7280")),
            PropertyFactory.hillshadeHighlightColor(arrayOf("#ffffff")),
            PropertyFactory.hillshadeAccentColor("#9aa0a6"),
            // OFF by default (Google doesn't shade terrain unless you ask) - the Topography toggle
            // flips it via ensureTopography. Added hidden so a fresh style starts flat.
            PropertyFactory.visibility(Property.NONE),
        )
        hs.setMaxZoom(16f)
        // Below the first road layer → above water/landuse (so terrain shades the
        // land) but under roads + labels (which stay readable).
        val firstRoad = style.layers.firstOrNull { it.id.startsWith("road") }?.id
        if (firstRoad != null) style.addLayerBelow(hs, firstRoad) else style.addLayer(hs)
    }
}

/** Show/hide the terrain-relief hillshade per the Settings > Map "Topography" toggle. Mirrors
 *  ensureTraffic/ensureTransit: called from applyData on every recomposition, so flipping the pref
 *  re-applies without a style reload. The DEM raster + layer already exist (ensureHillshade); this
 *  only flips visibility, so turning it OFF costs nothing and stops the DEM tiles fetching. */
internal fun ensureTopography(style: Style, on: Boolean) {
    style.getLayer(HILLSHADE_LAYER)?.setProperties(
        PropertyFactory.visibility(if (on) Property.VISIBLE else Property.NONE),
    )
}

/** Toggle Google's live-traffic raster overlay. Inserted below the route line +
 *  labels so they stay on top; keyless public tiles, removed cleanly when off. */
internal fun ensureTraffic(style: Style, on: Boolean) {
    val present = style.getLayer(TRAFFIC_LAYER) != null
    if (on && !present) {
        if (style.getSource(TRAFFIC_SRC) == null) {
            // Real tiles up to z18: the closure and roadworks icons are baked into the raster, so
            // MapLibre stretching a z16 tile doubled them per zoom step. Issue #800 capped this at
            // z16 for Google throttling z17+ tiles into bare patches; 64 parallel z18 tiles came
            // back clean on 2026-11-06, so if the patches return, drop this to 17.
            style.addSource(RasterSource(TRAFFIC_SRC, TileSet("2.2.0", TRAFFIC_TILES).apply { maxZoom = 18f }, 256))
        }
        val layer = RasterLayer(TRAFFIC_LAYER, TRAFFIC_SRC).withProperties(
            // Subdue it: it's a browse-only overlay now (nav uses the per-segment route
            // line), and Google's baked tiles paint free-flow green everywhere — at
            // full opacity that buries the basemap and reads as noise. ~0.6 keeps the
            // red/amber congestion legible while the green recedes.
            PropertyFactory.rasterOpacity(0.6f),
            // Google's tiles expire while you drive, and a replaced tile used to pop: the old one
            // vanished and the new one appeared on the next frame, which reads as the whole
            // congestion layer flickering (user 2026-09-18). MapLibre cross-fades a tile over its
            // predecessor for this long; the default 300 ms is still a blink on a full-screen
            // overlay, and traffic has no detail that a slower fade can smear.
            PropertyFactory.rasterFadeDuration(900f),
        )
        // Below the labels, ABOVE the buildings. "Below the first symbol layer" used to put it
        // under Liberty's building fills: the first symbol is the one-way arrow, which sits
        // before `building` / `building-3d` in the style, so at street zoom the gray footprints
        // (and the 3D extrusions) painted over the congestion colors (issue #521). Anchoring on
        // the topmost building layer keeps POI icons and labels on top and the buildings under.
        // With satellite on, anchor above the imagery instead - the raster otherwise buries the
        // traffic tiles entirely.
        val satTop = style.getLayer(SAT_ROADS_LAYER) ?: style.getLayer(SAT_LAYER)
        val buildingTop = style.getLayer("building-3d") ?: style.getLayer("building")
        val firstSymbol = style.layers.firstOrNull { it is SymbolLayer }?.id
        when {
            satTop != null -> style.addLayerAbove(layer, satTop.id)
            buildingTop != null -> style.addLayerAbove(layer, buildingTop.id)
            firstSymbol != null -> style.addLayerBelow(layer, firstSymbol)
            else -> style.addLayer(layer)
        }
    } else if (!on && present) {
        style.removeLayer(TRAFFIC_LAYER)
        style.getSource(TRAFFIC_SRC)?.let { runCatching { style.removeSource(it) } }
    }
}

/** Highlight rail lines (heavy rail + subway/light-rail/tram) drawn from the basemap's own
 *  `transportation` source-layer (OpenMapTiles `class` = rail / transit), Google-transit-layer style.
 *  No new data or network — just a colored LineLayer over the existing tiles, inserted below the first
 *  symbol layer so station/road labels stay on top. No-op if the basemap isn't OpenMapTiles (e.g. a
 *  MapTiler variant whose source id differs, or the demo style); removed cleanly when off. */
internal fun ensureTransit(style: Style, on: Boolean, metro: Boolean = true, trains: Boolean = true) {
    val present = style.getLayer(TRANSIT_LAYER) != null
    // Which kinds the plain highlight draws: the Settings choice, less a kind the colored lines
    // already cover in this view. Set every call, the layer may outlive the choice.
    (style.getLayer(TRANSIT_LAYER) as? LineLayer)?.let { l ->
        if (on) l.setFilter(
            Expression.any(
                Expression.all(Expression.literal(trains), Expression.eq(Expression.get("class"), Expression.literal("rail"))),
                Expression.all(Expression.literal(metro), Expression.eq(Expression.get("class"), Expression.literal("transit"))),
            ),
        )
    }
    if (on && !present) {
        val basemapSource = basemapSrc(style) ?: return
        val layer = LineLayer(TRANSIT_LAYER, basemapSource).apply {
            setSourceLayer("transportation")
            // class = "rail" (heavy rail) or "transit" (subway / light_rail / tram / monorail).
            setFilter(
                Expression.any(
                    Expression.all(Expression.literal(trains), Expression.eq(Expression.get("class"), Expression.literal("rail"))),
                    Expression.all(Expression.literal(metro), Expression.eq(Expression.get("class"), Expression.literal("transit"))),
                ),
            )
            setProperties(
                // Subways/trams a brighter teal, heavy rail a purple — both read on light AND dark maps.
                PropertyFactory.lineColor(
                    Expression.match(
                        Expression.get("class"),
                        Expression.literal("transit"), Expression.literal(TRANSIT_SUBWAY),
                        Expression.literal(TRANSIT_RAIL),
                    ),
                ),
                PropertyFactory.lineWidth(
                    Expression.interpolate(
                        Expression.linear(), Expression.zoom(),
                        Expression.stop(8, 1.0f), Expression.stop(13, 2.4f), Expression.stop(16, 4.2f),
                    ),
                ),
                PropertyFactory.lineOpacity(0.9f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            )
        }
        // Above the satellite raster when imagery is on (the raster otherwise buries this -
        // same anchor bug the building overlay had); below the labels either way.
        val satTop = style.getLayer(SAT_ROADS_LAYER) ?: style.getLayer(SAT_LAYER)
        val bridge = topBridgeLayer(style)
        val firstSymbol = style.layers.firstOrNull { it is SymbolLayer }?.id
        when {
            satTop != null -> style.addLayerAbove(layer, satTop.id)
            bridge != null -> style.addLayerAbove(layer, bridge)
            firstSymbol != null -> style.addLayerBelow(layer, firstSymbol)
            else -> style.addLayer(layer)
        }
    } else if (!on && present) {
        runCatching { style.removeLayer(TRANSIT_LAYER) }
    }
}

/** The basemap's topmost bridge layer. Transit lines go above it: under the bridges' casing and
 *  fill, a line crossing a river on a bridge vanished for the length of the bridge (#648). */
private fun topBridgeLayer(style: Style): String? =
    style.layers.lastOrNull { it.id.startsWith("bridge_") }?.id

private const val TRANSIT_LINES_SRC = "map-transit-lines-src"
private const val TRANSIT_LINES_LAYER = "map-transit-lines"
private var lastTransitLines: List<com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapLine>? = null

/**
 * Rail track in each line's own color (discussion #648), from the open transit data. One
 * feature per line color on a stretch: where several lines share the track (a trunk under an
 * avenue) each gets its own strand, side by side, by a line offset that grows with zoom. A
 * line with no color of its own takes the plain highlight's color for its kind. Drawn where the
 * plain highlight is, under the labels. The source is rebuilt only when the list changes.
 */
internal fun ensureTransitLines(style: Style, lines: List<com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapLine>, metro: Boolean, trains: Boolean, dark: Boolean = true) {
    runCatching { ensureTransitLabels(style, lines, metro, dark) }
    val src = style.getSourceAs<GeoJsonSource>(TRANSIT_LINES_SRC)
    if (lines.isEmpty()) {
        if (src != null) {
            runCatching { style.removeLayer(TRANSIT_LINES_LAYER) }
            runCatching { style.removeSource(TRANSIT_LINES_SRC) }
        }
        lastTransitLines = null
        return
    }
    if (src == null || lines !== lastTransitLines) {
        val features = ArrayList<Feature>(lines.size * 2)
        for (l in lines) {
            val geom = LineString.fromLngLats(l.points.map { Point.fromLngLat(it.lng, it.lat) })
            val isMetro = l.kind == com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.Kind.METRO
            val colors = l.colors.ifEmpty { listOf(if (isMetro) TRANSIT_SUBWAY else TRANSIT_RAIL) }
            colors.forEachIndexed { i, c ->
                features += Feature.fromGeometry(geom).apply {
                    addStringProperty("color", c)
                    addStringProperty("kind", if (isMetro) "metro" else "train")
                    // Strand position across the track, centered: -0.5 and 0.5 for two lines, -1, 0, 1 for three.
                    addNumberProperty("slot", i - (colors.size - 1) / 2.0)
                }
            }
        }
        val fc = FeatureCollection.fromFeatures(features)
        if (src == null) style.addSource(GeoJsonSource(TRANSIT_LINES_SRC, fc, GeoJsonOptions().withMaxZoom(14))) else src.setGeoJson(fc)
        lastTransitLines = lines
    }
    val filter = Expression.any(
        Expression.all(Expression.literal(metro), Expression.eq(Expression.get("kind"), Expression.literal("metro"))),
        Expression.all(Expression.literal(trains), Expression.eq(Expression.get("kind"), Expression.literal("train"))),
    )
    val existing = style.getLayer(TRANSIT_LINES_LAYER) as? LineLayer
    if (existing != null) { existing.setFilter(filter); return }
    fun width(z: Float) = when { z <= 8f -> 1.2f; z <= 11f -> 2.0f; z <= 14f -> 3.2f; else -> 4.6f }
    val layer = LineLayer(TRANSIT_LINES_LAYER, TRANSIT_LINES_SRC).apply {
        setFilter(filter)
        setProperties(
            PropertyFactory.lineColor(Expression.toColor(Expression.get("color"))),
            PropertyFactory.lineWidth(
                Expression.interpolate(
                    Expression.linear(), Expression.zoom(),
                    Expression.stop(8, width(8f)), Expression.stop(11, width(11f)), Expression.stop(14, width(14f)), Expression.stop(17, width(17f)),
                ),
            ),
            // Each strand sits one line-width from the next.
            PropertyFactory.lineOffset(
                Expression.interpolate(
                    Expression.linear(), Expression.zoom(),
                    Expression.stop(8, Expression.product(Expression.get("slot"), Expression.literal(width(8f)))),
                    Expression.stop(11, Expression.product(Expression.get("slot"), Expression.literal(width(11f)))),
                    Expression.stop(14, Expression.product(Expression.get("slot"), Expression.literal(width(14f)))),
                    Expression.stop(17, Expression.product(Expression.get("slot"), Expression.literal(width(17f)))),
                ),
            ),
            PropertyFactory.lineOpacity(0.95f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
    }
    val satTop = style.getLayer(SAT_ROADS_LAYER) ?: style.getLayer(SAT_LAYER)
    val accent = style.getLayer(TRANSIT_LAYER)
    val bridge = topBridgeLayer(style)
    val firstSymbol = style.layers.firstOrNull { it is SymbolLayer }?.id
    when {
        accent != null -> style.addLayerAbove(layer, accent.id)
        satTop != null -> style.addLayerAbove(layer, satTop.id)
        bridge != null -> style.addLayerAbove(layer, bridge)
        firstSymbol != null -> style.addLayerBelow(layer, firstSymbol)
        else -> style.addLayer(layer)
    }
}

private const val TRANSIT_LABELS_SRC = "map-transit-labels-src"
private const val TRANSIT_LABELS_LAYER = "map-transit-labels"
private const val TRANSIT_PILL_PREFIX = "map-transit-pill-"
private var lastTransitLabels: List<com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapLine>? = null
private var lastTransitPillDark: Boolean? = null

/** Black text on a light line color (the N Q R W yellow), white on everything else. */
private fun transitInk(hex: String): String {
    val c = runCatching { android.graphics.Color.parseColor(hex) }.getOrDefault(0xFF9AA0A6.toInt())
    fun lin(v: Int) = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
    val lum = 0.2126 * lin(android.graphics.Color.red(c)) + 0.7152 * lin(android.graphics.Color.green(c)) + 0.0722 * lin(android.graphics.Color.blue(c))
    // The text color with the better contrast against the fill (WCAG ratio), so mid tones go white.
    return if ((lum + 0.05) / 0.05 > 1.05 / (lum + 0.05) * 1.6) "#000000" else "#FFFFFF"
}

/** One pill image per line color: filled with the color, a thin rim in the map's land color so it
 *  separates from the same-colored strand under it. Stretchable, so the text sizes it. */
private fun ensureTransitPill(style: Style, hex: String, dark: Boolean): String {
    val id = TRANSIT_PILL_PREFIX + hex.removePrefix("#").lowercase() + if (dark) "-d" else "-l"
    if (style.getImage(id) != null) return id
    val d = android.content.res.Resources.getSystem().displayMetrics.density
    val w = (30 * d).toInt(); val h = (22 * d).toInt(); val r = 7 * d
    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val rim = android.graphics.RectF(0.5f * d, 0.5f * d, w - 0.5f * d, h - 0.5f * d)
    c.drawRoundRect(
        rim, r + 0.5f * d, r + 0.5f * d,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) 0xFF202124.toInt() else 0xFFFFFFFF.toInt()
        }
    )
    val fill = android.graphics.RectF(2f * d, 2f * d, w - 2f * d, h - 2f * d)
    val fc = runCatching { android.graphics.Color.parseColor(hex) }.getOrDefault(0xFF9AA0A6.toInt())
    c.drawRoundRect(fill, r - d, r - d, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fc })
    style.addImage(
        id, bmp,
        listOf(org.maplibre.android.maps.ImageStretches(r + 2 * d, w - r - 2 * d)),
        listOf(org.maplibre.android.maps.ImageStretches(r + 2 * d, h - r - 2 * d)),
        org.maplibre.android.maps.ImageContent(6 * d, 4 * d, w - 6 * d, h - 4 * d),
    )
    return id
}

/** The [from, to] fraction of a polyline, by length. */
private fun lineSlice(pts: List<LatLng>, from: Double, to: Double): List<LatLng> {
    if (pts.size < 2) return pts
    val cum = DoubleArray(pts.size)
    for (i in 1 until pts.size) cum[i] = cum[i - 1] + pts[i - 1].distanceTo(pts[i])
    val total = cum.last().takeIf { it > 0 } ?: return pts
    fun at(m: Double): LatLng {
        val i = cum.indexOfFirst { it >= m }.let { if (it <= 0) 1 else it }
        val seg = (cum[i] - cum[i - 1]).takeIf { it > 0 } ?: return pts[i]
        val t = (m - cum[i - 1]) / seg
        return LatLng(pts[i - 1].lat + (pts[i].lat - pts[i - 1].lat) * t, pts[i - 1].lng + (pts[i].lng - pts[i - 1].lng) * t)
    }
    val a = total * from; val b = total * to
    return listOf(at(a)) + pts.indices.filter { cum[it] > a && cum[it] < b }.map { pts[it] } + listOf(at(b))
}

/**
 * The metro lines' letters along their track (#648): lines that share a color share a strand
 * (the B, D, F and M are all orange), so only the letter tells them apart. One label per stretch,
 * at its middle, on a dark pill so every line color reads (yellow too), each letter in its own
 * line's color through a format expression over the feature's `n0..n5` / `c0..c5`. From z13, and
 * placed below the business icons so they keep their spots.
 */
private fun ensureTransitLabels(style: Style, lines: List<com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapLine>, metro: Boolean, dark: Boolean) {
    val src = style.getSourceAs<GeoJsonSource>(TRANSIT_LABELS_SRC)
    val labeled = if (metro) lines.filter { it.labels.isNotEmpty() } else emptyList()
    if (labeled.isEmpty()) {
        if (src != null) {
            runCatching { style.removeLayer(TRANSIT_LABELS_LAYER) }
            runCatching { style.removeSource(TRANSIT_LABELS_SRC) }
        }
        lastTransitLabels = null
        return
    }
    // BADGES IN THE LINE'S OWN COLOR (user 2026-10-03). Letters in the line color on a white pill
    // were unreadable for the light colors (the yellow N Q R W, the orange B D F M); the pill is
    // now filled with the line color and the letters are black or white by contrast, the MTA
    // bullet look, the same in both themes. A pill has one fill, so a stretch several colors
    // share gets one pill per color, each at the middle of its own share of the stretch.
    if (src == null || lines !== lastTransitLabels || lastTransitPillDark != dark) {
        val features = ArrayList<Feature>()
        for (l in labeled) {
            val groups = l.labels.groupBy { it.second }.entries.toList()
            groups.forEachIndexed { gi, (color, members) ->
                val part = if (groups.size == 1) l.points else lineSlice(l.points, gi.toDouble() / groups.size, (gi + 1.0) / groups.size)
                if (part.size < 2) return@forEachIndexed
                features += Feature.fromGeometry(LineString.fromLngLats(part.map { Point.fromLngLat(it.lng, it.lat) })).apply {
                    addStringProperty("n", members.joinToString("  ") { it.first }) // two spaces: one read as a run of letters
                    addStringProperty("ink", transitInk(color))
                    addStringProperty("pill", ensureTransitPill(style, color, dark))
                }
            }
        }
        val fc = FeatureCollection.fromFeatures(features)
        if (src == null) style.addSource(GeoJsonSource(TRANSIT_LABELS_SRC, fc, GeoJsonOptions().withMaxZoom(16))) else src.setGeoJson(fc)
        lastTransitLabels = lines
        lastTransitPillDark = dark
    }
    if (style.getLayer(TRANSIT_LABELS_LAYER) != null) return
    val layer = SymbolLayer(TRANSIT_LABELS_LAYER, TRANSIT_LABELS_SRC).withProperties(
        PropertyFactory.textField(Expression.get("n")),
        PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
        PropertyFactory.textSize(12.5f),
        PropertyFactory.textColor(Expression.toColor(Expression.get("ink"))),
        PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_LINE_CENTER),
        PropertyFactory.iconImage(Expression.get("pill")),
        PropertyFactory.iconTextFit(Property.ICON_TEXT_FIT_BOTH),
        PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_VIEWPORT),
        PropertyFactory.textRotationAlignment(Property.TEXT_ROTATION_ALIGNMENT_VIEWPORT),
        PropertyFactory.textPadding(6f),
    ).apply { setMinZoom(13f) }
    when {
        style.getLayer(AMBIENT_LAYER) != null -> style.addLayerBelow(layer, AMBIENT_LAYER)
        else -> style.addLayer(layer)
    }
}

private const val SAT_SRC = "map-sat-src"
private const val SAT_LAYER = "map-sat"
private const val SAT_ROADS_LAYER = "map-sat-roads"

// Esri World Imagery, the openly usable satellite tile service (attribution shown by the map UI
// while the layer is on). z/y/x order; 19 is the safe global max.
private const val SAT_TILES = "https://services.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"

private const val SAT_DEEP_LAYER = "map-sat-deep"
private const val SAT_DEEP_SRC = "map-sat-deep-src" // suffixed with the provider+level so a change swaps cleanly

// Google's imagery tiles (the same keyless surface the rest of the app scrapes) - the DEEP-ZOOM
// FALLBACK only, used where Esri's native coverage stops at z19. Outside cities Google upsamples
// rather than 404s, so the fallback never paints holes; true 404s (open ocean) fall back to the
// overzoomed parent tile like any failed raster fetch.
private const val SAT_G_TILES = "https://mt1.google.com/vt/lyrs=s&x={x}&y={y}&z={z}"
private const val SAT_DEEP_MIN_ZOOM = 18.6f // = the cross-fade's first stop; below it the layer was invisible yet loading tiles

/** The deep-imagery layer for the current area: Esri at its probed native max level, or the Google
 *  fallback to z21. The source id carries provider+level, so moving between areas with different
 *  coverage tears the stale source down instead of stretching its old cap. Idempotent like
 *  [ensureSatellite]; `deep == 0` (or satellite off) removes everything. */
internal fun ensureSatelliteDeep(style: Style, on: Boolean, deep: Int) {
    val wantId = when {
        !on || deep == 0 -> null
        deep == -1 -> "$SAT_DEEP_SRC-g"
        else -> "$SAT_DEEP_SRC-esri-$deep"
    }
    val current = style.getLayer(SAT_DEEP_LAYER)
    val currentSrc = style.sources.firstOrNull { it.id.startsWith(SAT_DEEP_SRC) }?.id
    if (currentSrc == wantId && (current != null) == (wantId != null)) return
    if (current != null) style.removeLayer(current)
    style.sources.filter { it.id.startsWith(SAT_DEEP_SRC) }.forEach { runCatching { style.removeSource(it) } }
    if (wantId == null) return
    val base = style.getLayer(SAT_LAYER) ?: return // base imagery must exist to sit on
    val tiles = if (deep == -1) SAT_G_TILES else SAT_TILES
    val max = if (deep == -1) 21f else deep.toFloat()
    style.addSource(RasterSource(wantId, TileSet("2.2.0", tiles).apply { maxZoom = max }, 256))
    val layer = RasterLayer(SAT_DEEP_LAYER, wantId).withProperties(
        // Same dim + desaturate as the base imagery so labels stay readable (see ensureSatellite).
        PropertyFactory.rasterBrightnessMax(0.80f),
        PropertyFactory.rasterSaturation(-0.1f),
        // CROSS-FADE the deep tiles in over ~a zoom level instead of popping: Esri's z20+ metro
        // tiles come from a DIFFERENT capture program (newer aerials) than the z17-19 satellite
        // mosaic, so the handover is an era/lighting flip in the data itself - Google's app has
        // the same seam and hides it exactly this way. Below the fade the base (era A) shows
        // through; by z19.6 the deep capture (era B) fully owns the view.
        PropertyFactory.rasterOpacity(
            Expression.interpolate(
                Expression.linear(), Expression.zoom(),
                Expression.stop(18.6f, 0f),
                Expression.stop(19.6f, 1f),
            ),
        ),
    )
    layer.minZoom = SAT_DEEP_MIN_ZOOM
    style.addLayerAbove(layer, base.id)
}

/** Satellite imagery under the SYMBOL stack: the raster covers the vector fills and road lines,
 *  but every label, POI, route line and Map layer keeps drawing on top (hybrid look). Same
 *  add/remove idempotence as [ensureTransit]; removing restores the vector map untouched. */
internal fun ensureSatellite(style: Style, on: Boolean) {
    val present = style.getLayer(SAT_LAYER) != null
    if (on && !present) {
        if (style.getSource(SAT_SRC) == null) {
            style.addSource(RasterSource(SAT_SRC, TileSet("2.2.0", SAT_TILES).apply { maxZoom = 19f }, 256))
        }
        val layer = RasterLayer(SAT_LAYER, SAT_SRC).withProperties(
            // Dim + desaturate a touch so the white-halo labels stay readable over bright
            // roofs/concrete (Google's hybrid does the same; full-brightness imagery drowned
            // street names, user 2026-07-13).
            PropertyFactory.rasterBrightnessMax(0.80f),
            PropertyFactory.rasterSaturation(-0.1f),
        )
        // Anchor ABOVE the building stack: that's where the basemap's geometry ends and its
        // labels begin. "Below the first symbol layer" was wrong - Liberty interleaves a low
        // symbol layer beneath the road/building fills, so the raster sank under half the
        // geometry and blue footprints + roads drew on top of the photo (user 2026-07-13).
        val geomTop = style.getLayer("building-3d") ?: style.getLayer("building")
        when {
            geomTop != null -> style.addLayerAbove(layer, geomTop.id)
            else -> style.layers.lastOrNull { it !is SymbolLayer }?.let { style.addLayerAbove(layer, it.id) }
                ?: style.addLayer(layer)
        }
        // Ghost roads over the photo (Google hybrid does this): a single translucent white line
        // layer from the basemap's transportation source, above the raster, below the labels -
        // without it the road network disappears into tree cover and the map stops being
        // navigable as a map (user 2026-07-13).
        // Re-seat the overlay lines above the fresh raster: they were anchored for the vector
        // map and the raster would bury them (transit lines vanished under imagery, user
        // 2026-07-13). Removing here lets this same pass's ensureTraffic/ensureTransit re-add
        // them with the satellite-aware anchor.
        runCatching { style.removeLayer(TRANSIT_LAYER) }
        runCatching { style.removeLayer(TRAFFIC_LAYER) }
        // Drawings and custom maps the same way (issue #816): their fills and lines re-seat above
        // the raster, from the sources that still hold them.
        for (id in listOf(SHAPES_FILL, SHAPES_LINE)) runCatching { style.removeLayer(id) }
        if (style.getSource(SHAPES_SRC) != null) runCatching { ensureShapeLayers(style) }
        if (style.getLayer(SAT_ROADS_LAYER) == null && basemapSrc(style) != null) {
            val roads = LineLayer(SAT_ROADS_LAYER, basemapSrc(style) ?: "openmaptiles").apply {
                setSourceLayer("transportation")
                setProperties(
                    // Freeways read YELLOW like the Google app's hybrid layer; everything else
                    // stays the translucent white (user 2026-07-13).
                    PropertyFactory.lineColor(
                        Expression.match(
                            Expression.get("class"),
                            Expression.literal("motorway"), Expression.literal("#F7DD7C"),
                            Expression.literal("trunk"), Expression.literal("#F7DD7C"),
                            Expression.literal("#FFFFFF"),
                        ),
                    ),
                    PropertyFactory.lineOpacity(
                        Expression.match(
                            Expression.get("class"),
                            Expression.literal("motorway"), Expression.literal(0.55f),
                            Expression.literal("trunk"), Expression.literal(0.50f),
                            Expression.literal(0.38f),
                        ),
                    ),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    PropertyFactory.lineWidth(
                        Expression.interpolate(
                            Expression.exponential(1.5f), Expression.zoom(),
                            Expression.stop(
                                8,
                                Expression.match(
                                    Expression.get("class"),
                                    Expression.literal("motorway"), Expression.literal(1.6f),
                                    Expression.literal("trunk"), Expression.literal(1.4f),
                                    Expression.literal(0.6f),
                                )
                            ),
                            Expression.stop(
                                18,
                                Expression.match(
                                    Expression.get("class"),
                                    Expression.literal("motorway"), Expression.literal(14f),
                                    Expression.literal("trunk"), Expression.literal(12f),
                                    Expression.literal("primary"), Expression.literal(10f),
                                    Expression.literal(7f),
                                )
                            ),
                        ),
                    ),
                )
            }
            style.addLayerAbove(roads, SAT_LAYER)
        }
    } else if (!on && present) {
        runCatching { style.removeLayer(SAT_LAYER) }
        runCatching { style.removeLayer(SAT_ROADS_LAYER) }
        runCatching { ensureSatelliteDeep(style, false, 0) } // deep imagery rides the base layer off
    }
}

/**
 * Satellite label treatment: EVERY text on the map goes white with a robust black halo -
 * street names already got this look, and over imagery it's the only combination that reads
 * on both dark tree cover and bright rooftops (Google hybrid does the same for POIs, cities,
 * water, everything). Runs AFTER applyMapTheme/applyToLiberty so it overrides the category
 * tints; the satellite toggle reloads the style (styleKey carries sat=), so switching back
 * restores the normal palette from a clean slate. Shield layers are skipped - their text
 * sits INSIDE a shield icon and white-on-white would erase the route number.
 */
internal fun applySatelliteLabels(style: Style) {
    style.layers.forEach { layer ->
        if (layer !is SymbolLayer) return@forEach
        if (layer.id.contains("shield")) return@forEach
        layer.setProperties(
            PropertyFactory.textColor("#FFFFFF"),
            PropertyFactory.textHaloColor("#000000"),
            PropertyFactory.textHaloWidth(1.8f),
        )
    }
}

private const val SHAPES_SRC = "map-shapes-src"
internal const val SHAPES_FILL = "map-shapes-fill"
internal const val SHAPES_LINE = "map-shapes-line"
private const val SHAPES_LABEL = "map-shapes-label"
private const val SHAPES_AREA_LABEL = "map-shapes-area-label"
// The shape being drawn and its points: a source of their own, so moving a point uploads one shape.

/**
 * The source and layers of [ensureShapes], added together once per style. Under every label: the
 * saved areas' fill, then the outlines and lines. On top: the shapes' names (along a line, in the
 * middle of an area).
 */
private fun ensureShapeLayers(style: Style) {
    if (style.getSource(SHAPES_SRC) == null) {
        style.addSource(GeoJsonSource(SHAPES_SRC, GeoJsonOptions().withMaxZoom(16)))
    }
    if (style.getLayer(SHAPES_LINE) != null) return
    // Above the satellite imagery when it is on: anchored under the labels alone, the lines and
    // fills sat under the raster and a drawing showed as bare points (issue #816). The satellite
    // toggle drops these four layers and calls back here, so they re-seat on the fresh raster.
    val satTop = style.getLayer(SAT_ROADS_LAYER) ?: style.getLayer(SAT_LAYER)
    val below = firstSymbolLayerId(style)
    val isArea = Expression.eq(Expression.get("area"), Expression.literal(true))
    fun fill(id: String, src: String) = FillLayer(id, src).withFilter(isArea).withProperties(
        PropertyFactory.fillColor(Expression.toColor(Expression.get("fill"))),
        PropertyFactory.fillOpacity(Expression.get("fillOpacity")),
    )
    fun line(id: String, src: String) = LineLayer(id, src).withProperties(
        PropertyFactory.lineColor(Expression.toColor(Expression.get("color"))),
        PropertyFactory.lineOpacity(Expression.get("opacity")),
        PropertyFactory.lineWidth(Expression.get("width")),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    )
    var anchor = satTop?.id
    for (l in listOf(
        fill(SHAPES_FILL, SHAPES_SRC),
        line(SHAPES_LINE, SHAPES_SRC),
    )) {
        when {
            anchor != null -> { style.addLayerAbove(l, anchor); anchor = l.id } // in order, each on the last
            below != null -> style.addLayerBelow(l, below)
            else -> style.addLayer(l)
        }
    }
    if (style.getLayer(SHAPES_LABEL) != null) return // the labels and the dots sit on top already
    fun label(id: String, area: Boolean) = SymbolLayer(id, SHAPES_SRC)
        .withFilter(if (area) isArea else Expression.not(isArea))
        .withProperties(
            PropertyFactory.textField(Expression.get("name")),
            PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
            PropertyFactory.textSize(12f),
            PropertyFactory.textColor(Expression.toColor(Expression.get("color"))),
            PropertyFactory.textHaloColor("#FFFFFF"), PropertyFactory.textHaloWidth(1.4f),
            PropertyFactory.symbolPlacement(if (area) Property.SYMBOL_PLACEMENT_POINT else Property.SYMBOL_PLACEMENT_LINE),
        ).apply { minZoom = 12f }
    style.addLayer(label(SHAPES_LABEL, area = false)); style.addLayer(label(SHAPES_AREA_LABEL, area = true))
}

/** One shape as a feature: an area when closed with three points or more, else a line. [idx] is
 *  what a tap on it hands to `onShapeTap`. */
private fun shapeFeature(s: com.lampp.nmaxconnect.feature.map.core.model.MapShape, idx: Int): Feature? {
    fun hex(c: Long) = String.format("#%06X", c and 0xFFFFFF)
    fun alpha(c: Long) = ((c shr 24) and 0xFF) / 255f
    val pts = s.pts.chunked(2).mapNotNull { if (it.size == 2) Point.fromLngLat(it[1], it[0]) else null }
    if (pts.size < 2) return null
    val f = if (s.closed && pts.size >= 3) {
        val ring = if (pts.first() == pts.last()) pts else pts + pts.first()
        Feature.fromGeometry(org.maplibre.geojson.Polygon.fromLngLats(listOf(ring)))
    } else Feature.fromGeometry(LineString.fromLngLats(pts))
    f.addBooleanProperty("area", s.closed && pts.size >= 3)
    f.addNumberProperty("idx", idx)
    f.addStringProperty("name", s.name)
    f.addStringProperty("color", hex(s.color)); f.addNumberProperty("opacity", alpha(s.color).coerceAtLeast(0.35f))
    f.addNumberProperty("width", s.width)
    val fillC = s.fill ?: s.color
    f.addStringProperty("fill", hex(fillC)); f.addNumberProperty("fillOpacity", if (s.fill != null) alpha(fillC).coerceIn(0.08f, 0.7f) else 0f)
    return f
}

/**
 * The lines and areas of imported custom maps (Google My Maps, issue #669) and of saved drawings,
 * in their own colors. One GeoJSON source, rebuilt when the set changes.
 */
internal fun ensureShapes(style: Style, shapes: List<com.lampp.nmaxconnect.feature.map.core.model.MapShape>) {
    if (style.getLayer(SHAPES_LINE) == null) {
        if (shapes.isEmpty() && style.getSource(SHAPES_SRC) == null) return
        ensureShapeLayers(style)
    }
    val features = shapes.mapNotNull { s -> shapeFeature(s, shapes.indexOf(s)) }
    (style.getSource(SHAPES_SRC) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(features))
}

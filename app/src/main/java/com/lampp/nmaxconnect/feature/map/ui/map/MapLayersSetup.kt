package com.lampp.nmaxconnect.feature.map.ui.map

import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource

private const val PIN_IMG = "map-pin"
private const val PARKING_IMG = "map-parking-img"

// The style light for extrusions. 0 draws every face in the palette color (no wall reads as a
// wall); at 0.25 a roof stays within ~1% of the palette on the dark map and ~3% under it on the
// light one, and walls facing away from the light draw up to 25% darker.
private const val B3D_LIGHT = 0.25f
private const val TRANSIT_STOP_IMG = "map-transit-stop"
private const val ACCURACY_LAYER = "map-me-accuracy"
private const val PREVIEW_LAYER = "map-preview"

/** [painted] is whether the style that loaded is painted as the Map look (the look, or the
 *  Liberty asset standing in for one offline). */
internal fun ensureLayers(style: Style, painted: Boolean) {
    // Kill the style light: MapLibre lights fill-extrusion faces toward white (default
    // intensity 0.5), so at z16+ the building-3d tops rendered ~40% brighter than the
    // palette (#1c3b69 became #2e5590) while Google keeps buildings the SAME color at
    // every zoom (pixel-proven side by side, user 2026-07-11). Intensity 0 makes the
    // extrusion render its set color verbatim; the vertical-gradient flags on the
    // building-3d layers (applyLight/applyDark) kill the remaining side shading.
    // Since 2026-09-30 the intensity is B3D_LIGHT, not 0: low enough that roofs keep the palette
    // color, high enough that walls shade (user: "no shading", every tower one flat blob).
    runCatching { style.light?.setIntensity(B3D_LIGHT) }
    // FLAT vegetation, like Google (user 2026-07-11). Two parts. (1) Liberty's wetland +
    // pedestrian-plaza layers ship with a fill-PATTERN (fern hatch / dots), and setting
    // fill-pattern to an empty literal does NOT clear it on device (both themes tried - the
    // repeating icons kept rendering). So the patterned originals are hidden outright and
    // clean flat twins take their place; applyLight/applyDark color the twins.
    // The twins belong to the Map look: the palette functions color them, and on another look
    // nothing would, so they would draw black.
    val twins = painted
    if (twins) {
        style.getLayer("landcover_wetland")?.setProperties(PropertyFactory.visibility(Property.NONE))
        style.getLayer("road_area_pattern")?.setProperties(PropertyFactory.visibility(Property.NONE))
    }
    if (twins && style.getLayer("map-wetland") == null && style.getLayer("landcover_wetland") != null) {
        val wet = FillLayer("map-wetland", basemapSrc(style) ?: "openmaptiles").withSourceLayer("landcover")
            .withFilter(Expression.eq(Expression.get("class"), "wetland"))
        wet.minZoom = 12f
        style.addLayerAbove(wet, "landcover_wetland")
        val plaza = FillLayer("map-plaza", basemapSrc(style) ?: "openmaptiles").withSourceLayer("transportation")
            .withFilter(
                Expression.match(
                    Expression.geometryType(), Expression.literal(false),
                    Expression.stop("Polygon", true), Expression.stop("MultiPolygon", true),
                ),
            )
        // Guard the anchor itself: this block is gated on landcover_wetland existing, but a
        // Liberty drift could drop road_area_pattern alone and the addLayerAbove would throw
        // on every style load (review 2026-07-11).
        if (style.getLayer("road_area_pattern") != null) style.addLayerAbove(plaza, "road_area_pattern")
    }
    // Sports fields (pitch/playground/track/stadium) get their own accent fill - the Google
    // app tints them a touch lighter than the surrounding park (dark #0d4956 vs #0d3847,
    // sampled on the P9 side-by-side 2026-07-11). Drawn above the vegetation fills.
    if (twins && style.getLayer("map-pitch") == null && style.getLayer("park") != null) {
        val pitch = FillLayer("map-pitch", basemapSrc(style) ?: "openmaptiles").withSourceLayer("landuse")
            .withFilter(
                Expression.match(
                    Expression.get("class"), Expression.literal(false),
                    Expression.stop("pitch", true), Expression.stop("playground", true),
                    Expression.stop("track", true), Expression.stop("stadium", true),
                ),
            )
        pitch.minZoom = 13f
        style.addLayerAbove(pitch, "park")
    }
    // Commercial/retail blocks: the Google APP tints them cream in light mode (sampled
    // #fdf9ef on the P9, 2026-07-11) - Liberty ships no layer for those classes at all,
    // so this twin draws them; dark mode paints it the other-landuse navy (no change).
    if (twins && style.getLayer("map-commercial") == null && style.getLayer("park") != null) {
        val comm = FillLayer("map-commercial", basemapSrc(style) ?: "openmaptiles").withSourceLayer("landuse")
            .withFilter(
                Expression.match(
                    Expression.get("class"), Expression.literal(false),
                    Expression.stop("commercial", true), Expression.stop("retail", true),
                ),
            )
        comm.minZoom = 12f
        style.addLayerAbove(comm, "park")
    }
    // Park TRAILS, Google-style green lines (dark #167055, sampled 2026-07-11).
    // Liberty's own path layers stay hidden (class path+pedestrian = every sidewalk, the
    // June "weird walking tracks" clutter); this twin keeps ONLY the deliberate FOOT trail
    // network - subclass path/bridleway - and skips footway/steps/pedestrian. Dedicated bike
    // paths (subclass cycleway) get their OWN teal layer below (Google's bike-route accent).
    if (twins && style.getLayer("map-trails") == null && style.getLayer("road_minor") != null) {
        val pathWidth = Expression.interpolate(
            Expression.exponential(1.4f), Expression.zoom(),
            Expression.stop(14f, 0.7f), Expression.stop(16f, 1.6f), Expression.stop(19f, 4f),
        )
        val trails = LineLayer("map-trails", basemapSrc(style) ?: "openmaptiles").withSourceLayer("transportation")
            .withFilter(
                Expression.all(
                    Expression.match(
                        Expression.geometryType(), Expression.literal(false),
                        Expression.stop("LineString", true), Expression.stop("MultiLineString", true),
                    ),
                    Expression.eq(Expression.get("class"), Expression.literal("path")),
                    Expression.match(
                        Expression.get("subclass"), Expression.literal(false),
                        Expression.stop("path", true), Expression.stop("bridleway", true),
                    ),
                ),
            )
        trails.minZoom = 14f
        trails.setProperties(PropertyFactory.lineWidth(pathWidth), PropertyFactory.lineCap(Property.LINE_CAP_ROUND))
        // Under the real streets so a trail crossing merges beneath the road, like Google.
        style.addLayerBelow(trails, "road_minor")

        // Dedicated bike paths (OSM highway=cycleway) in Google's teal accent. NB the keyless
        // OMT tiles carry off-street cycleways only; ON-STREET painted lanes (cycleway=lane on
        // a road) aren't in the tile schema - those need an Overpass layer (see ROADMAP).
        val bike = LineLayer("map-bikeroutes", basemapSrc(style) ?: "openmaptiles").withSourceLayer("transportation")
            .withFilter(
                Expression.all(
                    Expression.match(
                        Expression.geometryType(), Expression.literal(false),
                        Expression.stop("LineString", true), Expression.stop("MultiLineString", true),
                    ),
                    Expression.eq(Expression.get("class"), Expression.literal("path")),
                    Expression.eq(Expression.get("subclass"), Expression.literal("cycleway")),
                ),
            )
        bike.minZoom = 14f
        bike.setProperties(PropertyFactory.lineWidth(pathWidth), PropertyFactory.lineCap(Property.LINE_CAP_ROUND))
        style.addLayerBelow(bike, "road_minor")
    }
    // (2) The OSM poi tiers scatter park/garden/tree icons across every wood - Google keeps
    // forests flat color. Rebuild each tier's rank-band filter with vegetation excluded.
    applyPoiTierFilters(style, fuelOnly = false)

    if (style.getImage(ME_ARROW_IMG) == null) style.addImage(ME_ARROW_IMG, arrowBitmap())
    if (style.getImage(NAV_PUCK_IMG) == null) style.addImage(NAV_PUCK_IMG, navPuckBitmap())

    // Terrain relief — only over the OpenMapTiles basemap (the keyless path).
    if (basemapSrc(style) != null) ensureHillshade(style)

    // House numbers at high zoom. OpenFreeMap's tiles carry the OpenMapTiles
    // "housenumber" source-layer; the Liberty style just doesn't draw it.
    // Guarded to the openmaptiles vector source so other styles don't error.
    if (basemapSrc(style) != null && style.getLayer("map-housenumber") == null) {
        style.addLayer(
            SymbolLayer("map-housenumber", basemapSrc(style) ?: "openmaptiles").apply {
                setSourceLayer("housenumber")
                // OpenFreeMap DOES serve the OMT `housenumber` source-layer (verified against the
                // live TileJSON + z14 tiles), so this renders where OSM has `addr:housenumber`.
                // Numbers only when close, in lockstep with the address-overlay layers: 17.5 still
                // carpeted whole blocks in numbers (user 2026-07-13) and 16 carpeted the map
                // (2026-07-06), but a hard 19 read as "this app has no house numbers" to people who
                // zoomed in and gave up short of it (issue #257). Keep in lockstep with map-addr.
                setMinZoom(houseNumberMinZoom())
                setProperties(
                    PropertyFactory.textField(Expression.get("housenumber")),
                    PropertyFactory.textOpacity(houseNumberFade()),
                    PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                    PropertyFactory.textSize(10f),
                    PropertyFactory.textColor("#8a8a8a"),
                    PropertyFactory.textHaloColor("#ffffff"),
                    PropertyFactory.textHaloWidth(1f),
                    // Same as the map-addr overlay: numbers yield to everything but never occupy
                    // the collision index — cheaper placement at street zoom, and they can't evict
                    // a business icon whatever the layer order.
                    PropertyFactory.textIgnorePlacement(true),
                )
            },
        )
    }

    if (style.getSource(ROUTE_SRC) == null) {
        // lineMetrics → line-progress works, so we can gray the *traversed* part of the
        // route behind the vehicle (Google-style) with a line-gradient.
        style.addSource(GeoJsonSource(ROUTE_SRC, GeoJsonOptions().withLineMetrics(true)))
        // Insert the route line BELOW the basemap's first label layer (Google-style) so road
        // names and POI text stay legible *on top* of it, instead of being painted over.
        val routeLine = LineLayer(ROUTE_LAYER, ROUTE_SRC).withProperties(
            PropertyFactory.lineColor("#1F6FEB"),
            // Zoom-scaled like Google's stripe (user 2026-07-15: "the blue stripe looks bigger
            // in Google") - a constant 6 px reads THIN at nav zooms (17-18.5) where Google
            // draws it fat over the road. Browse zooms barely change.
            PropertyFactory.lineWidth(routeWidth()),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        // The route must draw ABOVE road + BRIDGE geometry (else a bridge paints over it — the "blue line
        // vanishes on a bridge" bug) but BELOW text labels. In Liberty the FIRST symbol layer is
        // `road_one_way_arrow` (idx ~61), which sits BELOW the `bridge_*` layers (~63-82) — anchoring there
        // hid the route on bridges. Anchor instead to the first symbol AFTER the last bridge (a real label),
        // falling back to the first symbol / top if a style has no bridge layers.
        val lastBridge = style.layers.indexOfLast { it.id.startsWith("bridge_") }
        val firstLabel = (if (lastBridge >= 0) style.layers.drop(lastBridge + 1) else style.layers)
            .firstOrNull { it is SymbolLayer }?.id
        if (firstLabel != null) style.addLayerBelow(routeLine, firstLabel) else style.addLayer(routeLine)
        // The route preview's traffic stretches, each its own exact line over the route (see
        // ROUTE_TRAFFIC_SRC). Hidden outside the preview.
        style.addSource(GeoJsonSource(ROUTE_TRAFFIC_SRC))
        style.addLayerAbove(
            LineLayer(ROUTE_TRAFFIC_LAYER, ROUTE_TRAFFIC_SRC).withProperties(
                PropertyFactory.lineColor(Expression.toColor(Expression.get("color"))),
                PropertyFactory.lineWidth(routeWidth()),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                PropertyFactory.visibility(Property.NONE),
            ),
            ROUTE_LAYER,
        )
        // The nav ahead-suffix line (see ROUTE_AHEAD_SRC) — added after ROUTE_LAYER under the same
        // label anchor, so it draws ON TOP of the full (traversed-gray) line during nav.
        style.addSource(GeoJsonSource(ROUTE_AHEAD_SRC, GeoJsonOptions().withLineMetrics(true)))
        val routeAhead = LineLayer(ROUTE_AHEAD_LAYER, ROUTE_AHEAD_SRC).withProperties(
            PropertyFactory.lineColor("#1F6FEB"),
            PropertyFactory.lineWidth(routeWidth()),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            PropertyFactory.visibility(Property.NONE),
        )
        if (firstLabel != null) style.addLayerBelow(routeAhead, firstLabel) else style.addLayer(routeAhead)
        // The far-tail twin (AUDIT FIX 9): identical paint, uploaded once per window advance.
        style.addSource(GeoJsonSource(ROUTE_TAIL_SRC, GeoJsonOptions().withLineMetrics(true)))
        val routeTail = LineLayer(ROUTE_TAIL_LAYER, ROUTE_TAIL_SRC).withProperties(
            PropertyFactory.lineColor("#1F6FEB"),
            PropertyFactory.lineWidth(routeWidth()),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            PropertyFactory.visibility(Property.NONE),
        )
        style.addLayerBelow(routeTail, ROUTE_AHEAD_LAYER)
        // The cut piece: identical paint, drawn ABOVE the ahead line (it paints the driven part of
        // the ahead line gray and owns the seam under the arrow; its per-frame change is paint only).
        style.addSource(GeoJsonSource(ROUTE_CUT_SRC, GeoJsonOptions().withLineMetrics(true)))
        val routeCut = LineLayer(ROUTE_CUT_LAYER, ROUTE_CUT_SRC).withProperties(
            PropertyFactory.lineColor("#1F6FEB"),
            PropertyFactory.lineWidth(routeWidth()),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            PropertyFactory.visibility(Property.NONE),
        )
        style.addLayerAbove(routeCut, ROUTE_AHEAD_LAYER)
        // Second copies (see ROUTE_CUT_SRC_B), each directly above its twin: tail B under the
        // ahead lines, ahead B under both cuts, cut B on top.
        fun twin(src: String, id: String) = run {
            style.addSource(GeoJsonSource(src, GeoJsonOptions().withLineMetrics(true)))
            LineLayer(id, src).withProperties(
                PropertyFactory.lineColor("#1F6FEB"),
                PropertyFactory.lineWidth(routeWidth()),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                PropertyFactory.visibility(Property.NONE),
            )
        }
        style.addLayerAbove(twin(ROUTE_TAIL_SRC_B, ROUTE_TAIL_LAYER_B), ROUTE_TAIL_LAYER)
        style.addLayerAbove(twin(ROUTE_AHEAD_SRC_B, ROUTE_AHEAD_LAYER_B), ROUTE_AHEAD_LAYER)
        style.addLayerAbove(twin(ROUTE_CUT_SRC_B, ROUTE_CUT_LAYER_B), ROUTE_CUT_LAYER)
        // A copy is shown by its opacity going 0.004 -> 1. Opacity animates over 300 ms by default
        // while the other copy hides at once, so every swap dipped and faded the route back in
        // (user 2026-10-02): no transition on any of the six.
        for (id in arrayOf(ROUTE_CUT_LAYER, ROUTE_CUT_LAYER_B, ROUTE_AHEAD_LAYER, ROUTE_AHEAD_LAYER_B, ROUTE_TAIL_LAYER, ROUTE_TAIL_LAYER_B)) {
            (style.getLayer(id) as? LineLayer)?.lineOpacityTransition = org.maplibre.android.style.layers.TransitionOptions(0, 0)
        }
        // The outlines, one per piece on the piece's own source, all BELOW the lowest piece so an
        // outline's round cap never draws across another piece's fill. Each starts like its piece.
        // Dial `routeOutline` 0 leaves them out (read at style load).
        val outlines = (com.lampp.nmaxconnect.feature.map.ui.AppTune.local("routeOutline") ?: com.lampp.nmaxconnect.feature.map.core.config.CalibrationStore.latest.tune("routeOutline", 1.0)) > 0.0
        for (id in arrayOf(ROUTE_LAYER, ROUTE_TAIL_LAYER, ROUTE_TAIL_LAYER_B, ROUTE_AHEAD_LAYER, ROUTE_AHEAD_LAYER_B, ROUTE_CUT_LAYER, ROUTE_CUT_LAYER_B)) {
            if (!outlines) break
            val fill = style.getLayer(id) as? LineLayer ?: continue
            val ol = LineLayer(id + ROUTE_OUTLINE_SUFFIX, fill.sourceId).withProperties(
                PropertyFactory.lineWidth(routeOutlineWidth()),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                PropertyFactory.lineGradient(routeOutlineGradient(0f, false)),
                PropertyFactory.visibility(fill.visibility.value ?: Property.VISIBLE),
            )
            ol.lineOpacityTransition = org.maplibre.android.style.layers.TransitionOptions(0, 0)
            style.addLayerBelow(ol, ROUTE_LAYER)
        }
    }
    // Grayed, tappable alternate routes — drawn BELOW the active line (Google-style).
    if (style.getSource(ALT_ROUTE_SRC) == null) {
        style.addSource(GeoJsonSource(ALT_ROUTE_SRC))
        val alt = LineLayer(ALT_ROUTE_LAYER, ALT_ROUTE_SRC).withProperties(
            PropertyFactory.lineColor("#9AA0A6"),
            PropertyFactory.lineWidth(altRouteWidth()),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        // Below the selected route's outline too, or a shared stretch loses the outline.
        val under = if (style.getLayer(ROUTE_LAYER + ROUTE_OUTLINE_SUFFIX) != null) ROUTE_LAYER + ROUTE_OUTLINE_SUFFIX else ROUTE_LAYER
        if (style.getLayer(under) != null) style.addLayerBelow(alt, under)
        else style.addLayer(alt)
        // The outline: a thin line each side of the fill (line-gap-width = the fill's width). A
        // gray fill alone sank into a dense street grid, whose roads are a blue-gray of about the
        // same weight (discussion #639).
        val edge = LineLayer(ALT_ROUTE_EDGE_LAYER, ALT_ROUTE_SRC).withProperties(
            PropertyFactory.lineColor("#4C7FD6"),
            PropertyFactory.lineWidth(ALT_ROUTE_EDGE_WIDTH),
            PropertyFactory.lineGapWidth(altRouteEdgeGap()),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        style.addLayerAbove(edge, ALT_ROUTE_LAYER)
    }
    if (style.getImage(PIN_IMG) == null) style.addImage(PIN_IMG, pinBitmap())
    if (style.getSource(MARKERS_SRC) == null) {
        style.addSource(GeoJsonSource(MARKERS_SRC, GeoJsonOptions().withMaxZoom(18)))
        // Search results, Google's treatment: every result is a RED marker that keeps its
        // category glyph (rated food places get the wide rating bubble instead - see PoiIcons),
        // and the pins COLLIDE by rank instead of stacking - in a dense downtown the best
        // results keep their pins and the rest collapse to the little red dots below, expanding
        // back into pins as you zoom in. Labels sit under the pin and yield when crowded.
        PoiIcons.addResultDot(style)
        style.addLayer(
            SymbolLayer(MARKERS_DOTS_LAYER, MARKERS_SRC).withProperties(
                PropertyFactory.iconImage(PoiIcons.RESULT_DOT_IMG),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
        )
        style.addLayer(
            SymbolLayer(MARKERS_LAYER, MARKERS_SRC).withProperties(
                PropertyFactory.iconImage(Expression.get("icon")),
                // 1.15 is the calibrated size and it survived a full re-litigation (2026-07-20):
                // a "too big" report led to 0.92 ("a little small"), then 1.0 ("kinda small"),
                // before the real culprit surfaced - satellite mode was on, and the white pin
                // backings over imagery read much heavier than the same bitmaps on the vector
                // basemap. On the vector map 1.15 was right all along. Don't re-shrink this over
                // a satellite-mode size report; car screens scale it via the Settings icon-size
                // multiplier (the poiIconScale effect re-applies it with sc baked in).
                PropertyFactory.iconSize(1.15f),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconAllowOverlap(false),
                PropertyFactory.iconIgnorePlacement(false),
                PropertyFactory.iconPadding(2f),
                PropertyFactory.symbolSortKey(Expression.get("rank")),
                PropertyFactory.textField(Expression.get("name")),
                PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                PropertyFactory.textSize(13f),
                // Labels try BELOW the pin first, then the pin's right side, then its left —
                // a below-only anchor made crowded results drop labels (or sit on a neighbor's
                // dot) when the space under the pin was taken; a side slot usually still fits.
                // (Anchor semantics: TOP = text below the point, LEFT = text right of it.)
                PropertyFactory.textVariableAnchor(
                    arrayOf(Property.TEXT_ANCHOR_TOP, Property.TEXT_ANCHOR_LEFT, Property.TEXT_ANCHOR_RIGHT),
                ),
                PropertyFactory.textRadialOffset(0.7f),
                PropertyFactory.textJustify(Property.TEXT_JUSTIFY_AUTO),
                PropertyFactory.textMaxWidth(7f),
                PropertyFactory.textOptional(true),
                PropertyFactory.textAllowOverlap(false),
                PropertyFactory.textColor("#3C4043"),
                PropertyFactory.textHaloColor("#FFFFFF"),
                PropertyFactory.textHaloWidth(0.9f),
            ),
        )
    }
    // The saved parking spot: one teal "P" pin above the search pins, tappable.
    if (style.getImage(PARKING_IMG) == null) style.addImage(PARKING_IMG, parkingBitmap())
    if (style.getSource(PARKING_SRC) == null) {
        style.addSource(GeoJsonSource(PARKING_SRC, GeoJsonOptions().withMaxZoom(12)))
        style.addLayer(
            SymbolLayer(PARKING_LAYER, PARKING_SRC).withProperties(
                PropertyFactory.iconImage(PARKING_IMG),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconAllowOverlap(true),
                // Always drawn, and it CLAIMS its spot: a POI label or icon under the pin is
                // dropped instead of drawn half-covered (ignorePlacement=true let everything
                // pile up underneath; user 2026-09-14, "the pins shouldn't cover things").
                PropertyFactory.iconIgnorePlacement(false),
            ),
        )
    }
    // Saved places while browsing (issue #171): every list place + quick-save draws its list's
    // icon on the map so a saved spot sticks out with no search needed. Sparse, deliberate
    // objects: from SAVED_PIN_FULL_ZOOM they always render (allowOverlap), like the parking pin.
    // Farther out the pins shrink and a pile collapses to the ones that fit (issue #791).
    if (style.getSource(SAVED_SRC) == null) {
        style.addSource(GeoJsonSource(SAVED_SRC, GeoJsonOptions().withMaxZoom(12)))
        style.addLayer(
            SymbolLayer(SAVED_LAYER, SAVED_SRC).withProperties(
                PropertyFactory.iconImage(Expression.get(SAVED_ICON_PROP)),
                PropertyFactory.iconSize(savedPinSize(1f)),
                PropertyFactory.iconAllowOverlap(
                    Expression.step(Expression.zoom(), Expression.literal(false), Expression.stop(SAVED_PIN_FULL_ZOOM, Expression.literal(true))),
                ),
                PropertyFactory.iconIgnorePlacement(false), // claims its spot, see the parking pin
                // The place's name under the pin from SAVED_LABEL_ZOOM (issue #823); the pin stays
                // when the name finds no room. The dark palette recolors every symbol layer's text.
                PropertyFactory.textField(Expression.step(Expression.zoom(), Expression.literal(""), Expression.stop(SAVED_LABEL_ZOOM, Expression.get("name")))),
                PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                PropertyFactory.textSize(12f),
                PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
                PropertyFactory.textOffset(arrayOf(0f, 1.6f)),
                PropertyFactory.textMaxWidth(8f),
                PropertyFactory.textOptional(true),
                PropertyFactory.textColor("#3C4043"),
                PropertyFactory.textHaloColor("#FFFFFF"),
                PropertyFactory.textHaloWidth(1.3f),
            ),
        )
    }
    // Ambient Google POIs: small category dots (the same `map-poi-<group>` images as the OSM POIs,
    // so they read as native map POIs) + a decluttered label. Sits just under the search pins +
    // location dot. Labels themed per-mode in applyLight/applyDark.
    if (style.getSource(AMBIENT_SRC) == null) {
        // AUDIT FIX 8 (2026-07-15): point sources cap their internal tile pyramid at z12
        // (the accuracy circle at 14) - geojson-vt re-cuts the source into tiles at every
        // integer zoom crossed during a flight, and points gain nothing past z12. Strictly
        // less re-cut + placement invalidation per zoom change; line sources keep full
        // depth for vertex precision.
        // EXCEPT the ambient source (2026-09-16, measured): it holds up to a few hundred named
        // places, and past its maxzoom every visible overscaled tile lays out the WHOLE parent
        // tile's features again, so at street zoom a dense city paid for the pool many times over.
        // In Midtown on the 4a (Both mode, same scrub): maxzoom 12 -> 22 fps one zoom step in and
        // 30 fps at the browse zoom; 18 -> 43 and 51. Hiding the layer entirely gave 51 and 60, so
        // this layer was the single biggest cost there. Sparse point sources keep 12.
        style.addSource(GeoJsonSource(AMBIENT_SRC, GeoJsonOptions().withMaxZoom(18)))
        style.addLayerBelow(
            SymbolLayer(AMBIENT_LAYER, AMBIENT_SRC).withProperties(
                PropertyFactory.iconImage(Expression.get("icon")),
                // Data-driven size by prominence: low-signal dots ~0.78, anchor stores (Safeway ~7,
                // malls ~9) up to ~1.3 — bigger + more legible, Google-style, at zero per-frame CPU.
                PropertyFactory.iconSize(
                    Expression.interpolate(
                        Expression.linear(), Expression.get("prominence"),
                        Expression.stop(0.0, 0.78f), Expression.stop(8.0, 1.3f),
                    ),
                ),
                // DECLUTTER like Google: let the dots collide (hide when they'd overlap) instead of
                // stacking. allowOverlap+ignorePlacement were TRUE, so every ambient POI drew on top
                // of its neighbors — a pile at tight zooms. Collision + padding spaces them; more
                // appear as you zoom in. (Sorted by rank so the prominent ones win the slot.)
                // Collide below z17; from z17 (a strip of shops fills the screen) every Google pin
                // draws. In Both mode the open layers sit above this one and claim placement
                // first, so Google's extras for the shops the open layer thinned were losing the
                // collision to the open icons and labels beside them and never appeared (device,
                // 2026-09-15). Google's own map shows every pin at these zooms.
                PropertyFactory.iconAllowOverlap(
                    Expression.step(Expression.zoom(), Expression.literal(false), Expression.stop(17f, Expression.literal(true))),
                ),
                PropertyFactory.iconIgnorePlacement(false),
                PropertyFactory.iconPadding(1.5f),
                PropertyFactory.symbolSortKey(Expression.get("sort")),
                // LABEL DENSITY copies Google (user 2026-07-14): at browse zooms Google names only
                // the prominent places and lets the rest be bare icons/dots, with more named as you
                // close in - and even at z17 a chunk stays icon-only (A/B'd against the gmaps app on
                // the same downtown frame: ~7 named at z15, ~13 + bare dots at z17). Tiered by
                // zoom x prominence; thresholds map through ambientProminence (ln(reviews+1) x rating
                // factor): 6.0 ~ 400+ reviews, 5.0 ~ 120+, 3.0 ~ 20+. (7.0 was tried and named ZERO
                // downtown - the anchors mostly sit 6-7.) This is ALSO a frame win in
                // dense areas - every label is collision work with four candidate anchors, and an
                // EMPTY textField skips label placement entirely (a textOpacity of 0 would still
                // place and collide it, paying the cost invisibly).
                PropertyFactory.textField(
                    Expression.step(
                        Expression.zoom(),
                        // below z15.5: only true landmarks (malls, big-box, the 1000-review anchors)
                        Expression.switchCase(
                            Expression.gte(Expression.get("prominence"), Expression.literal(6.0)),
                            Expression.get("name"),
                            Expression.literal(""),
                        ),
                        // z15.5+: established places join
                        Expression.stop(
                            15.5f,
                            Expression.switchCase(
                                Expression.gte(Expression.get("prominence"), Expression.literal(5.0)),
                                Expression.get("name"),
                                Expression.literal(""),
                            ),
                        ),
                        // z16.5+ (street level): any real business; 0-review junk stays a bare dot
                        Expression.stop(
                            16.5f,
                            Expression.switchCase(
                                Expression.gte(Expression.get("prominence"), Expression.literal(3.0)),
                                Expression.get("name"),
                                Expression.literal(""),
                            ),
                        ),
                        // z17.5+ (single-lot zoom): everything visible gets its name
                        Expression.stop(17.5f, Expression.get("name")),
                    ),
                ),
                PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                PropertyFactory.textSize(
                    Expression.interpolate(
                        Expression.linear(), Expression.get("prominence"),
                        Expression.stop(0.0, 11f), Expression.stop(8.0, 14f),
                    ),
                ),
                // Google-style label placement. PREFER just to the LEFT of the icon; when that would
                // collide with a neighbor, FALL BACK to sitting UNDER the icon — text-variable-anchor
                // picks the first anchor (right = text left of point, top = text below point) that fits,
                // and hides the label (textOptional) only if neither does. The radial offset is the
                // center→text-edge gap in ems; 1.4 sits the label right up against the dot (was 2.7 → 2.0 →
                // 1.4 across "too far" reports) while still clearing it. justify=auto so the left form
                // right-justifies and the under form centers. (Tune from a device glance if it crowds the dot.)
                // Four anchor slots (left of the icon, right of it, below, above) instead of the
                // old two — with only left/below to try, a crowded block DROPPED labels (or let
                // one sit on a neighbor's dot) when both slots were taken; a third/fourth side
                // usually still fits. Icons still collide by design; this only helps the labels
                // of the icons that DO render find a clear side (user 2026-07-10).
                PropertyFactory.textVariableAnchor(
                    arrayOf(
                        Property.TEXT_ANCHOR_RIGHT, Property.TEXT_ANCHOR_LEFT,
                        Property.TEXT_ANCHOR_TOP, Property.TEXT_ANCHOR_BOTTOM,
                    ),
                ),
                PropertyFactory.textRadialOffset(1.4f),
                PropertyFactory.textJustify(Property.TEXT_JUSTIFY_AUTO),
                PropertyFactory.textMaxWidth(7f),
                PropertyFactory.textOptional(true),
                PropertyFactory.textAllowOverlap(false),
                PropertyFactory.textColor("#3C4043"),
                PropertyFactory.textHaloColor("#FFFFFF"),
                PropertyFactory.textHaloWidth(0.9f),
            ),
            MARKERS_LAYER,
        )
        // The DOT TIER, Google-style: every ambient place also draws as a small category-
        // colored circle UNDER the icon layer. Icons collide and only the prominent
        // survive a crowded view - the losers used to VANISH; now their dot still marks
        // them (tap works, the rect query reads any layer carrying the index prop), and
        // zooming in upgrades dots to icons as collision slots free up. Circles skip the
        // collision engine entirely, so 140 of them cost ~nothing on a weak GPU (the
        // icon that renders on top simply covers its own dot - the colored dot is the
        // marker bitmap's center). Radius scales gently with prominence.
        // Under the basemap's labels, not over them: circles skip collision, so a dot drawn
        // above the symbol layers could sit on a street name or a POI label. Below the first
        // symbol layer every label's halo covers its dot instead (user 2026-09-14, "small dots
        // should never cover a large POI text or icon").
        style.addLayerBelow(
            CircleLayer(AMBIENT_DOT_LAYER, AMBIENT_SRC).withProperties(
                PropertyFactory.circleColor(Expression.toColor(Expression.get("dotColor"))),
                PropertyFactory.circleRadius(
                    Expression.interpolate(
                        Expression.linear(), Expression.get("prominence"),
                        Expression.stop(0.0, 2.6f), Expression.stop(8.0, 4.2f),
                    ),
                ),
                PropertyFactory.circleStrokeWidth(1.2f),
                PropertyFactory.circleStrokeColor("#FFFFFF"),
                PropertyFactory.circleOpacity(0.92f),
            ),
            firstSymbolLayerId(style) ?: AMBIENT_LAYER,
        )
    }
    // Traffic controls (OSM `highway=traffic_signals`/`stop`): non-interactive icons drawn at high zoom
    // BENEATH the POI dots + pins. Two images keyed by the feature "icon" prop; collision (allowOverlap
    // false) keeps a dense grid of lights legible instead of a pile. minZoom matches the fetch gate.
    if (style.getImage(SIGNAL_IMG) == null) style.addImage(SIGNAL_IMG, trafficLightBitmap())
    if (style.getImage(STOP_IMG) == null) style.addImage(STOP_IMG, stopSignBitmap())
    if (style.getImage(RAILX_IMG) == null) style.addImage(RAILX_IMG, railCrossingBitmap())
    if (style.getImage(HUMP_IMG) == null) style.addImage(HUMP_IMG, speedHumpBitmap())
    if (style.getSource(CONTROLS_SRC) == null) {
        // MAXZOOM MATTERS MORE THAN IT LOOKS (the ambient layer's 22 -> 51 fps lesson, 2026-09-16,
        // applied to the rest of the dense point sources 2026-09-18). Past a GeoJSON source's
        // maxzoom every visible overscaled tile lays out ALL of its parent tile's features, so a
        // source holding hundreds of points and drawn several zooms above its maxzoom re-places the
        // lot, every frame. These three are the dense ones: up to CONTROLS_ROUTE_CAP (800) controls
        // along a drive, a city's transit stops, and a screenful of result pins.
        style.addSource(GeoJsonSource(CONTROLS_SRC, GeoJsonOptions().withMaxZoom(18)))
        // A third bigger than they were (user 2026-09-18, from a drive): a stop sign or a light is
        // something you act on in the next few seconds, and at the old size they read as map dust
        // next to the road shields.
        val controlsSize = Expression.interpolate(
            Expression.linear(), Expression.zoom(),
            Expression.stop(15.5f, 0.98f),
            Expression.stop(17f, 1.37f),
            Expression.stop(19f, 1.95f),
        )
        // The VISIBLE controls draw ABOVE the route lines and the bridge geometry but BELOW the
        // basemap text and every Map POI layer. They used to sit at the very BOTTOM of the
        // symbol stack (under the bridges and both blue lines), so the route stripe painted
        // straight over the lights and stop signs along the drive - the icons that matter most
        // in nav were the most covered (user 2026-07-15; Google draws its signals ON the route
        // line). Street names can't be stomped by the move: the CLAIM twin below already places
        // an always-on collision box at every sign, so labels dodge sign positions no matter
        // where the visible icons paint. They still always draw (allowOverlap + ignorePlacement):
        // sparse, one per junction.
        val firstSymbol = style.layers.firstOrNull { it is SymbolLayer }?.id
        val visible = SymbolLayer(CONTROLS_LAYER, CONTROLS_SRC).apply {
            setMinZoom(16f)
            setProperties(
                PropertyFactory.iconImage(Expression.get("icon")),
                // Zoom-scaled so they read at nav zoom (~16-17.5) and grow as you zoom in — the flat 0.55
                // was too small to spot, especially tilted in nav (user 2026-07-06 wanted them bigger).
                PropertyFactory.iconSize(controlsSize),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.iconPadding(2f),
                PropertyFactory.iconOffset(
                    Expression.switchCase(
                        Expression.has(CONTROL_NUDGE_PROP), Expression.literal(arrayOf(-12f, 12f)),
                        Expression.literal(arrayOf(0f, 0f)),
                    ),
                ),
            )
        }
        // Above the CUT piece too (the 400 m of route around the arrow, drawn over the ahead line):
        // anchored on the ahead line alone, the lights and stops nearest the driver were exactly
        // the ones painted over (user drive 2026-09-16).
        when {
            style.getLayer(ROUTE_CUT_LAYER_B) != null -> style.addLayerAbove(visible, ROUTE_CUT_LAYER_B)
            style.getLayer(ROUTE_CUT_LAYER) != null -> style.addLayerAbove(visible, ROUTE_CUT_LAYER)
            style.getLayer(ROUTE_AHEAD_LAYER) != null -> style.addLayerAbove(visible, ROUTE_AHEAD_LAYER)
            firstSymbol != null -> style.addLayerBelow(visible, firstSymbol)
            else -> style.addLayerBelow(visible, AMBIENT_LAYER)
        }
        // An INVISIBLE claim twin sits where the visible layer used to (above the basemap
        // labels, below Map's own pins/POIs): it places first with a real collision box, so
        // street names shift away from sign positions instead of printing right next to or on
        // one. Map's own layers are above it and place before it, so it can never evict a POI.
        style.addLayerBelow(
            SymbolLayer(CONTROLS_CLAIM_LAYER, CONTROLS_SRC).apply {
                setMinZoom(16f)
                setProperties(
                    PropertyFactory.iconImage(Expression.get("icon")),
                    PropertyFactory.iconSize(controlsSize),
                    PropertyFactory.iconOpacity(0f),
                    PropertyFactory.iconAllowOverlap(true), // always claims (never yields itself)
                    PropertyFactory.iconIgnorePlacement(false), // ...and others must dodge the claim
                    PropertyFactory.iconPadding(2f),
                    PropertyFactory.iconOffset(
                        Expression.switchCase(
                            Expression.has(CONTROL_NUDGE_PROP), Expression.literal(arrayOf(-12f, 12f)),
                            Expression.literal(arrayOf(0f, 0f)),
                        ),
                    ),
                )
            },
            AMBIENT_LAYER,
        )
    }
    // Canonical GTFS transit stops (Transitous). One icon per station (bays dedupe in the VM);
    // replaces the OSM basemap bus icons wherever this layer has coverage (poi_transit filter flips
    // in applyData). Drawn above the ambient POIs (and above the flock layer, which yields to both).
    if (style.getImage(TRANSIT_STOP_IMG) == null) style.addImage(TRANSIT_STOP_IMG, transitStopBitmap())
    if (style.getSource(TRANSIT_STOPS_SRC) == null) {
        style.addSource(GeoJsonSource(TRANSIT_STOPS_SRC, GeoJsonOptions().withMaxZoom(18)))
        // Deliberately a touch smaller than the POI markers (stops are dense), but not tiny -
        // the first cut (0.62-1.2) read too small on device (user 2026-07-13).
        val stopSize = Expression.interpolate(
            Expression.linear(), Expression.zoom(),
            Expression.stop(15f, 0.78f),
            Expression.stop(17f, 1.1f),
            Expression.stop(19f, 1.4f),
        )
        style.addLayer(
            SymbolLayer(TRANSIT_STOPS_LAYER, TRANSIT_STOPS_SRC).apply {
                // One step closer than the stops are FETCHED (user 2026-09-22, Midtown at 1000 ft was
                // a carpet of bus badges; Google holds them back too). The fetch still starts at
                // TRANSIT_STOPS_MIN_ZOOM (15) on purpose: while stops are loaded the basemap's own
                // OSM bus icons stay hidden, so z15 shows neither instead of the basemap's.
                setMinZoom(16f)
                setProperties(
                    PropertyFactory.iconImage(TRANSIT_STOP_IMG),
                    PropertyFactory.iconSize(stopSize),
                    // The flock pattern (2026-07-20, car-screen "icons bump into the text" report):
                    // the badge never yields itself (allowOverlap), but with ignorePlacement TRUE it
                    // also never claimed a collision box, so later-placed labels (ambient POI names,
                    // street names) printed straight under/over it. ignorePlacement FALSE keeps the
                    // badge always-drawn while text finds a clear spot around it.
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(false),
                    PropertyFactory.iconPadding(2f),
                    PropertyFactory.textField(Expression.get("name")),
                    PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                    PropertyFactory.textSize(10.5f),
                    PropertyFactory.textOptional(true),
                    PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
                    PropertyFactory.textOffset(arrayOf(0f, 1.1f)),
                    PropertyFactory.textColor("#7f8ba0"),
                    PropertyFactory.textHaloColor("#0e1626"),
                    PropertyFactory.textHaloWidth(1.1f),
                    // Google-style: bare badges from z15, NAMES only from z17 (user 2026-07-13) -
                    // a stop every block meant a wall of gray text at street zoom. Opacity step,
                    // not a second layer: the label still participates in collision (textOptional
                    // keeps the icon when a name can't fit), it's just invisible until close.
                    PropertyFactory.textOpacity(
                        Expression.step(Expression.zoom(), Expression.literal(0f), Expression.stop(17f, 1f)),
                    ),
                )
            },
        )
    }
    if (style.getSource(ACCURACY_SRC) == null) {
        style.addSource(GeoJsonSource(ACCURACY_SRC, GeoJsonOptions().withMaxZoom(14)))
        // The accuracy halo: a translucent disc drawn at the fix's REAL uncertainty radius, so an
        // approximate-only permission (or a weak network fix) reads as "somewhere in this
        // blob" instead of a falsely-precise dot. A polygon in meters, so it scales with zoom.
        style.addLayer(
            FillLayer(ACCURACY_LAYER, ACCURACY_SRC).withProperties(
                PropertyFactory.fillColor("#4285F4"),
                // 0.22 + a real edge line: 0.12-0.15 vanished into the dark basemap's own blue.
                PropertyFactory.fillOpacity(0.22f),
            ),
        )
        style.addLayer(
            LineLayer(ACCURACY_LAYER + "-edge", ACCURACY_SRC).withProperties(
                PropertyFactory.lineColor("#4285F4"),
                PropertyFactory.lineOpacity(0.8f),
                PropertyFactory.lineWidth(1.5f),
            ),
        )
    }
    if (style.getSource(ME_SRC) == null) {
        style.addSource(GeoJsonSource(ME_SRC, GeoJsonOptions().withMaxZoom(12)))
        // Heading beam first so it sits BENEATH the dot (Google order): the
        // translucent cone fans out from under the dot in the facing direction.
        style.addLayer(
            SymbolLayer(ME_ARROW_LAYER, ME_SRC).withProperties(
                PropertyFactory.iconImage(ME_ARROW_IMG),
                PropertyFactory.iconRotate(Expression.get("bearing")),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
        )
        // The location dot on top — Google's location blue with a white ring.
        style.addLayer(
            CircleLayer(ME_LAYER, ME_SRC).withProperties(
                PropertyFactory.circleColor("#4285F4"),
                PropertyFactory.circleRadius(7f),
                PropertyFactory.circleStrokeColor("#FFFFFF"),
                PropertyFactory.circleStrokeWidth(3f),
            ),
        )
    }

    // Highlight dot for the step being previewed from the directions list.
    if (style.getSource(PREVIEW_SRC) == null) {
        style.addSource(GeoJsonSource(PREVIEW_SRC))
        style.addLayer(
            CircleLayer(PREVIEW_LAYER, PREVIEW_SRC).withProperties(
                PropertyFactory.circleColor("#1F6FEB"),
                PropertyFactory.circleRadius(9f),
                PropertyFactory.circleStrokeColor("#FFFFFF"),
                PropertyFactory.circleStrokeWidth(3f),
            ),
        )
    }
}

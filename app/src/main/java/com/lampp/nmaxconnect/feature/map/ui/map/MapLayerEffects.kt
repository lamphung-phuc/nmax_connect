package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

@Composable
@NonRestartableComposable // reads stay in MapCanvas's recompose scope, as before the move
internal fun MapCanvasState.LayerEffects(
    stopPins: List<LatLng>,
    destinationPin: LatLng?,
    candidatePin: LatLng?,
    context: Context,
    navMode: Boolean,
    transitLines: List<com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapLine>,
    transitOn: Boolean,
    transitMetro: Boolean,
    transitTrains: Boolean,
    darkTheme: Boolean,
    accentMetro: Boolean,
    accentTrains: Boolean,
    shapes: List<com.lampp.nmaxconnect.feature.map.core.model.MapShape>,
    addressOverlays: List<String>,
    satelliteOn: Boolean,
    poiIconScale: Float,
    poiLabelScale: Float,
) {
    // Styles from builds that drew the speed-limit overlay may still hold its layers.
    LaunchedEffect(styleRef) {
        val style = styleRef ?: return@LaunchedEffect
        runCatching { style.layers.filter { it.id.startsWith("map-ms-") }.forEach { style.removeLayer(it) } }
        runCatching { style.sources.filter { it.id.startsWith("map-ms-src-") }.forEach { style.removeSource(it) } }
    }
    // House-number labels from the open ADDRESS overlay (OpenAddresses PMTiles of points): a SymbolLayer of the
    // `number` field, STREAMED for the region in view — fills in house numbers where OSM has no `addr:housenumber`
    // (the same gap the building overlay fills for footprints). Matched to the basemap `map-housenumber` style
    // (Noto Sans 10, gray + white halo). minZoom 19 so numbers only appear when truly close (~50 ft scale) and
    // collision thins dense blocks. INSERTED BELOW the controls CLAIM layer (which sits below the ambient POI
    // icons) — NOT addLayer/top: MapLibre places symbols TOPMOST-LAYER-FIRST, so numbers stacked above the
    // ambient layer grabbed their collision boxes before the business icons placed, EVICTING them at z16+
    // (device-reproduced: Applebee's icon on the "5710" building vanished the moment numbers appeared; small
    // neighbors survived because the prominence-scaled big icons collide the most). Below the icons, numbers
    // place last and yield — Google's exact behavior (a house number never displaces a business icon).
    // Numbered stop pins: one teal pin per intermediate stop, numbered in visit order. The
    // whole feature set re-uploads whenever the list (or its order) changes, so a reorder in
    // the stops editor re-numbers the map immediately. Icons register on demand per number.
    LaunchedEffect(stopPins, destinationPin, candidatePin, styleRef) {
        val style = styleRef ?: return@LaunchedEffect
        runCatching {
            if (stopPins.isEmpty() && destinationPin == null && candidatePin == null) {
                style.getLayer(STOPNUM_LAYER)?.let { style.removeLayer(it) }
                style.getSource(STOPNUM_SRC)?.let { style.removeSource(it) }
                return@LaunchedEffect
            }
            val feats = stopPins.mapIndexed { i, p ->
                PoiIcons.ensureStopNumberIcon(style, i + 1)
                Feature.fromGeometry(Point.fromLngLat(p.lng, p.lat)).apply {
                    addStringProperty("icon", "map-stopnum-${i + 1}")
                }
            } + listOfNotNull(
                destinationPin?.let { d ->
                    val key = PoiIcons.ensureDestinationPin(style, context)
                    Feature.fromGeometry(Point.fromLngLat(d.lng, d.lat)).apply { addStringProperty("icon", key) }
                },
                candidatePin?.let { c ->
                    val key = PoiIcons.ensureStopNumberIcon(style, PoiIcons.CANDIDATE_PIN, context)
                    Feature.fromGeometry(Point.fromLngLat(c.lng, c.lat)).apply { addStringProperty("icon", key) }
                },
            )
            val existing = style.getSource(STOPNUM_SRC) as? GeoJsonSource
            if (existing != null) {
                existing.setGeoJson(FeatureCollection.fromFeatures(feats))
            } else {
                style.addSource(GeoJsonSource(STOPNUM_SRC, FeatureCollection.fromFeatures(feats)))
            }
            if (style.getLayer(STOPNUM_LAYER) == null) {
                val layer = SymbolLayer(STOPNUM_LAYER, STOPNUM_SRC).withProperties(
                    PropertyFactory.iconImage(Expression.get("icon")),
                    PropertyFactory.iconSize(0.9f),
                    PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM), // tip marks the stop
                    PropertyFactory.iconAllowOverlap(true), // a handful of pins, always visible
                    PropertyFactory.iconIgnorePlacement(true),
                )
                // Beside the result markers in the stack: above the route line and geometry,
                // below the basemap labels the markers already sit under.
                when {
                    style.getLayer(MARKERS_LAYER) != null -> style.addLayerAbove(layer, MARKERS_LAYER)
                    else -> style.addLayer(layer)
                }
            }
        }
    }

    val driveNavNow = navMode
    LaunchedEffect(transitLines, transitOn, transitMetro, transitTrains, styleRef, driveNavNow, darkTheme) {
        val style = styleRef ?: return@LaunchedEffect
        runCatching {
            ensureTransitLines(style, if (transitOn && !driveNavNow) transitLines else emptyList(), transitMetro, transitTrains, darkTheme)
        }
        runCatching { ensureTransit(style, transitOn, accentMetro, accentTrains) }
    }
    LaunchedEffect(shapes, styleRef) {
        val style = styleRef ?: return@LaunchedEffect
        runCatching { ensureShapes(style, shapes) }.onFailure { android.util.Log.w("MapShapes", "shapes: ${it.message}") }
    }
    // Turn arrows on the route at the turns ahead (issue #804), during a drive alone.
    val turnArrows = com.lampp.nmaxconnect.feature.map.ui.TurnArrows.arrows.value
    LaunchedEffect(turnArrows, navMode, styleRef) {
        val style = styleRef ?: return@LaunchedEffect
        runCatching {
            ensureTurnArrows(style, if (navMode) turnArrows else emptyList())
        }.onFailure { android.util.Log.w("MapTurnArrows", "arrows: ${it.message}") }
    }
    LaunchedEffect(addressOverlays, styleRef, darkTheme, satelliteOn) {
        val style = styleRef ?: return@LaunchedEffect
        runCatching { style.layers.filter { it.id.startsWith("map-addr-") }.forEach { style.removeLayer(it) } }
        runCatching { style.sources.filter { it.id.startsWith("map-addr-src-") }.forEach { style.removeSource(it) } }
        // The overlay statewide data covers what OSM has too — hide the basemap number layer while the overlay
        // is active, or the SAME address renders twice at a slight offset (device-seen: "5611" / "5607" doubled).
        runCatching {
            val numbers = style.getLayer("map-housenumber") ?: return@runCatching
            val wasHidden = numbers.visibility.value == Property.NONE
            numbers.setProperties(PropertyFactory.visibility(if (addressOverlays.isEmpty()) Property.VISIBLE else Property.NONE))
            // Shown again: its box stood still while it was hidden. Moved here it costs nothing
            // more, the visibility change re-lays out the tiles in this frame anyway.
            if (wasHidden && addressOverlays.isEmpty()) {
                mapRef?.let { m -> restrictHouseNumbers(m, m.projection.visibleRegion.latLngBounds, houseNumberBox) }
            }
        }
        // Over satellite imagery: white-with-black-halo like every other label (these layers
        // mount AFTER applySatelliteLabels' style-load sweep, so they style themselves).
        val txt = if (satelliteOn) "#ffffff" else if (darkTheme) "#9aa0a6" else "#8a8a8a"
        val halo = if (satelliteOn) "#000000" else if (darkTheme) "#1b2432" else "#ffffff"
        prefetchStreamed(addressOverlays)
        addressOverlays.forEachIndexed { i, uri ->
            runCatching {
                val srcId = "map-addr-src-$i"
                style.addSource(overlaySource(srcId, uri) ?: return@runCatching)
                val layer =
                    SymbolLayer("map-addr-$i", srcId).apply {
                        setSourceLayer("address") // tippecanoe layer name (build-address-region.sh: -l address)
                        // The archive carries tiles only at z16-17, and MapLibre's pmtiles path never
                        // cold-fetches a tile clamped 2+ levels below the camera - a layer minZoom of 19
                        // meant a cold source (fresh launch, zoom straight in) fetched nothing, silently,
                        // until some lower-zoom browse made tiles resident. So the layer arms at 17
                        // (in-zoom-range is what drives fetching) and the 50 ft UX gate lives in the
                        // TEXT FIELD: empty below z19, the number at 19+. Empty text means no symbols
                        // exist below the gate at all - an opacity-0 gate was tried first and worked,
                        // but it left every number doing invisible placement work each frame in the
                        // densest band on the map.
                        //
                        // The gate was a hard 19 (~50 ft) until issue #257: people zoomed in
                        // "closely" on a residential street, saw street names but no numbers, and
                        // concluded the feature did not exist. 18.3 is roughly one zoom step out -
                        // still close enough that a block does not carpet itself in numbers (which
                        // is what 17.5 did, user 2026-07-13), but reachable by an ordinary zoom-in.
                        // The last stretch FADES (see textOpacity) so they arrive rather than pop.
                        setMinZoom(17f)
                        setProperties(
                            PropertyFactory.textField(
                                Expression.step(
                                    Expression.zoom(), Expression.literal(""),
                                    Expression.stop(houseNumberMinZoom(), Expression.get("number")),
                                ),
                            ),
                            PropertyFactory.textOpacity(houseNumberFade()),
                            PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                            PropertyFactory.textSize(10f),
                            PropertyFactory.textColor(txt),
                            PropertyFactory.textHaloColor(halo),
                            PropertyFactory.textHaloWidth(if (satelliteOn) 1.8f else 1f),
                            // Numbers still YIELD to icons/labels (allow-overlap stays false), but they
                            // never enter the collision index themselves: nothing needs to dodge a house
                            // number, and keeping hundreds of them out of the index makes each placement
                            // pass at street zoom cheaper (they're the densest symbols on screen there).
                            PropertyFactory.textIgnorePlacement(true),
                        )
                    }
                // Anchor to the CLAIM twin, which sits where the visible controls layer used to
                // (above the basemap labels, below the ambient icons). Anchoring to the VISIBLE
                // controls layer broke the moment it moved to the bottom of the symbol stack
                // (2026-07-09): the numbers sank with it, below bridge geometry and the building
                // extrusions - drawn "under the buildings", and yielding to every basemap label
                // so only the odd out-of-footprint number survived.
                when {
                    style.getLayer(CONTROLS_CLAIM_LAYER) != null -> style.addLayerBelow(layer, CONTROLS_CLAIM_LAYER)
                    style.getLayer(AMBIENT_LAYER) != null -> style.addLayerBelow(layer, AMBIENT_LAYER)
                    else -> style.addLayer(layer) // defensive - top is better than absent
                }
            }
        }
    }

    // "3D buildings" setting → the basemap's building-3d fill-extrusion layer (z16+).
    // Extrusion is the most fragment-expensive thing the map draws, so this is the direct
    // lever for zoomed-in pan stutter on weaker GPUs. applyLight/applyDark color the layer
    // but never touch visibility, so this effect owns it (re-applied on style reload too).
    // Extrusions also hide while SATELLITE imagery is on: the gray 3D boxes drew on top of the
    // photo roofs (they sit above the raster in the layer stack) - wrong-looking AND the most
    // fragment-expensive thing on screen (user 2026-07-13).
    // Also forced off DURING NAV (2026-07-17): the tilted nav camera at z16+ is exactly where
    // extrusion's per-pixel cost peaks, for scenery nobody studies mid-drive - the battery lever.
    // And only while the map is TILTED (2026-09-30): seen straight down, the perspective camera
    // leans every tower away from the screen center and over the streets beside it (Midtown),
    // with nothing a top-down view gains from it; flat, the footprints draw alone, as Google's do.
    // The change fades (opacity transition) so tilting does not pop the buildings in.
    // The tilt gate is PAINT ONLY once the layer has been shown on a style: flat, it stays visible
    // at opacity 0, which MapLibre skips at render. A visibility change re-lays out every basemap
    // tile, which a gate on visibility pays twice per tilt. It is hidden outright only with the
    // setting off and in a drive, where the car-mode strip above re-lays out the basemap in the
    // same frame anyway. A walk or a ride keeps it at opacity 0.
    val b3dKeep = com.lampp.nmaxconnect.feature.map.ui.Buildings3d.on.value && !satelliteOn && !driveNavNow
    val buildings3d = b3dKeep && !navMode && tilted3d.value
    LaunchedEffect(buildings3d, b3dKeep, styleRef) {
        runCatching {
            val style = styleRef ?: return@runCatching
            val l = style.getLayer("building-3d") as? FillExtrusionLayer ?: return@runCatching
            l.fillExtrusionOpacityTransition = org.maplibre.android.style.layers.TransitionOptions(B3D_FADE_MS, 0)
            val inStyle = b3dStyle[0] === style // visible on this style, drawn or at opacity 0
            when {
                buildings3d -> {
                    l.setProperties(PropertyFactory.visibility(Property.VISIBLE), PropertyFactory.fillExtrusionOpacity(1f))
                    b3dStyle[0] = style; b3dRaised[0] = true
                }
                // Flat again: a paint change, and the next tilt is one too.
                inStyle && b3dKeep -> {
                    l.setProperties(PropertyFactory.fillExtrusionOpacity(0f))
                    b3dRaised[0] = false
                }
                // On screen and no longer wanted: fade, then hide.
                inStyle && b3dRaised[0] -> {
                    b3dStyle[0] = null; b3dRaised[0] = false
                    l.setProperties(PropertyFactory.fillExtrusionOpacity(0f))
                    kotlinx.coroutines.delay(B3D_FADE_MS + 60)
                    // By id on the style: the layer object is not kept across the wait.
                    style.getLayer("building-3d")?.setProperties(PropertyFactory.visibility(Property.NONE))
                }
                // Nothing drawn (never shown on this style, or at opacity 0): no fade to play, and
                // the opacity is left at 0 so the next show fades in from nothing.
                else -> {
                    b3dStyle[0] = null; b3dRaised[0] = false
                    l.setProperties(PropertyFactory.visibility(Property.NONE), PropertyFactory.fillExtrusionOpacity(0f))
                }
            }
        }
    }

    // POI icon-size multiplier (user 2026-07-15): re-set the size expressions with the scale
    // baked in. The base curves live at layer creation; this re-applies them scaled on style
    // (re)load and whenever the Settings value changes. Low-density screens (car head units)
    // render the fixed-px bitmaps physically huge - a 0.7x here is the fix that doesn't touch
    // phones (their default stays 1.0).
    LaunchedEffect(styleRef, poiIconScale, poiLabelScale) {
        val st = styleRef ?: return@LaunchedEffect
        val sc = poiIconScale
        val lc = poiLabelScale
        runCatching {
            st.getLayer(AMBIENT_LAYER)?.setProperties(
                PropertyFactory.iconSize(
                    Expression.interpolate(
                        Expression.linear(), Expression.get("prominence"),
                        Expression.stop(0.0, 0.78f * sc), Expression.stop(8.0, 1.3f * sc),
                    ),
                ),
                PropertyFactory.textSize(
                    Expression.interpolate(
                        Expression.linear(), Expression.get("prominence"),
                        Expression.stop(0.0, 11f * lc), Expression.stop(8.0, 14f * lc),
                    ),
                ),
            )
            st.getLayer(AMBIENT_DOT_LAYER)?.setProperties(
                PropertyFactory.circleRadius(
                    Expression.interpolate(
                        Expression.linear(), Expression.get("prominence"),
                        Expression.stop(0.0, 2.6f * sc), Expression.stop(8.0, 4.2f * sc),
                    ),
                ),
            )
            listOf("poi_r1", "poi_r7", "poi_r20").forEach { id ->
                st.getLayer(id)?.setProperties(PropertyFactory.iconSize(0.8f * sc))
            }
            st.getLayer(TRANSIT_STOPS_LAYER)?.setProperties(
                PropertyFactory.iconSize(
                    Expression.interpolate(
                        Expression.linear(), Expression.zoom(),
                        Expression.stop(15f, 0.78f * sc), Expression.stop(17f, 1.1f * sc), Expression.stop(19f, 1.4f * sc),
                    ),
                ),
                PropertyFactory.textSize(10.5f * lc),
            )
            val controlsScaled = Expression.interpolate(
                Expression.linear(), Expression.zoom(),
                Expression.stop(15.5f, 0.98f * sc), Expression.stop(17f, 1.37f * sc), Expression.stop(19f, 1.95f * sc),
            )
            st.getLayer(CONTROLS_LAYER)?.setProperties(PropertyFactory.iconSize(controlsScaled))
            st.getLayer(CONTROLS_CLAIM_LAYER)?.setProperties(PropertyFactory.iconSize(controlsScaled))
            // Layers the first cut MISSED (2026-07-20, car-screen report "POIs still a bit large
            // sometimes"): search-result pins/rating bubbles, the collapsed result dots, saved-place
            // pins and the flock badges all kept their fixed-px size while everything around them
            // shrank - on a low-density head unit exactly these (a gas search, a saved spot) were
            // the "sometimes" giants. Base values mirror layer creation; keep them in lockstep.
            st.getLayer(MARKERS_LAYER)?.setProperties(
                PropertyFactory.iconSize(1.15f * sc),
                PropertyFactory.textSize(13f * lc),
            )
            st.getLayer(MARKERS_DOTS_LAYER)?.setProperties(PropertyFactory.iconSize(sc))
            // 1.35x: measured on the Davis fixture at browse zoom, a typical POI icon's disc is 65 px
            // on screen and a prominent one 77; the list pin was 48 at 1x and 60 at 1.25x, so it read
            // smaller than every icon beside it (issue #618). 1.35x puts its ringed disc at 65.
            st.getLayer(SAVED_LAYER)?.setProperties(PropertyFactory.iconSize(savedPinSize(sc)))
        }
    }
}

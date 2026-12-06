package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.nav.RouteShields
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

@Composable
@NonRestartableComposable // reads stay in MapCanvas's recompose scope, as before the move
internal fun MapCanvasState.OverlayEffects(
    buildingOverlays: List<String>,
    darkTheme: Boolean,
    routeBubbles: List<RouteBubble>,
    context: Context,
    osmBusinesses: Boolean,
    navExitCallout: Pair<LatLng, String>?,
    navMode: Boolean,
    navTurnCallout: Pair<LatLng, String>?,
    navShields: List<RouteShields.Shield>,
    hideCivic: Boolean,
    placesOneSet: Boolean,
    placesPending: Boolean,
    placesOverlays: List<String>,
    ambientClosed: List<MapMarker>,
    onOpenPlaceClosed: (id: String) -> Unit,
    hiddenOpenPlaceIds: Set<String>,
) {
    LaunchedEffect(buildingOverlays, styleRef, darkTheme) {
        val style = styleRef ?: return@LaunchedEffect
        // runCatching the enumerations too: the style can die between the null-check and this walk
        // (theme flip mid-effect), and a dead style throws on ANY access, not just mutation.
        runCatching { style.layers.filter { it.id.startsWith("map-ovl-") }.forEach { style.removeLayer(it) } }
        runCatching { style.sources.filter { it.id.startsWith("map-ovl-src-") }.forEach { style.removeSource(it) } }
        // MUST equal the OSM `building` fill/outline in applyDark/applyLight AND
        // applyClassicDark/applyClassicLight, or the Microsoft-only footprints read as a second
        // building color beside the OSM ones. This pair is keyed on darkTheme but ALSO has to honor
        // the Modern/Classic palette: it was hardcoded to Modern, so switching to Classic left the
        // overlay houses Google-navy while the OSM ones went gray ("houses still bluish in classic",
        // user 2026-07-12). MapColors.current() feeds the styleKey, so a palette switch reloads the
        // style and re-runs this effect; reading classic() here picks up the new palette.
        val classic = com.lampp.nmaxconnect.feature.map.ui.MapColors.classic()
        val contrast = com.lampp.nmaxconnect.feature.map.ui.MapColors.contrast()
        val fill = when {
            classic && darkTheme -> "#383d45" // == applyClassicDark building
            classic -> "#dde1e7" // == applyClassicLight building
            contrast && darkTheme -> CONTRAST_DARK.building
            darkTheme -> MODERN_DARK.building
            else -> "#e2e3e9" // == applyLight building
        }
        val line = when {
            classic && darkTheme -> "#464c56"
            contrast && darkTheme -> CONTRAST_DARK.buildingLine
            darkTheme -> MODERN_DARK.buildingLine
            else -> "#c4c9d1" // classic-light + modern-light share this outline
        }
        val below = runCatching { style.getLayer("building")?.id }.getOrNull() // beneath OSM buildings so they win wherever OSM has them
        prefetchStreamed(buildingOverlays)
        buildingOverlays.forEachIndexed { i, uri ->
            runCatching {
                val srcId = "map-ovl-src-$i"
                style.addSource(overlaySource(srcId, uri) ?: return@runCatching) // pmtiles://file:// straight to MapLibre, https:// through Map's reader
                val layer = FillLayer("map-ovl-$i", srcId).apply {
                    setSourceLayer("building") // the tippecanoe layer name (build-overlay-region.sh: -l building)
                    setMinZoom(16f) // match the OSM `building` layer: footprints only at close (Google-like ~250ft) zoom, where the density gate can also compare accurately
                    // Born HIDDEN. The density gate reveals the overlay only after it has confirmed
                    // OSM is actually sparse here. Visible-by-default did it the other way round -
                    // MS painted immediately on every load and got yanked once the gate caught up
                    // ("loading ms first then pulling it away", user 2026-07-17). Worst case now is
                    // a beat with no footprints in a true gap, which reads as normal tile loading.
                    setProperties(
                        PropertyFactory.fillColor(fill),
                        PropertyFactory.fillOutlineColor(line),
                        PropertyFactory.visibility(Property.NONE),
                    )
                }
                if (below != null) style.addLayerBelow(layer, below) else style.addLayer(layer)
            }
        }
        ovlGateKey[0] = "" // fresh layers -> stale verdict; next idle/render pass re-evaluates
    }

    // The open-data places layer (Overture PMTiles): one symbol layer plus one dot layer per source,
    // dressed like the Google ambient layer (same icon images by group, the same prominence-driven
    // size) so the switch is invisible. Density is decided by RANK, not by collision alone: the bake
    // ranks every place against its neighbors inside a ~400 m cell (`rank`) and a ~1.6 km cell
    // (`crank`), and at each zoom only the top few per cell get an icon and fewer still a label;
    // the rest draw as small category-colored dots, the way Google thins a downtown to its
    // landmarks at z15 and fills in the shops as you zoom. A strong prominence (a hospital, a
    // supermarket, a branded chain) bypasses the rank so a lone landmark is never demoted by a
    // busier neighbor. The tile minzoom (bake) already leaves the long tail out of the z13-z16
    // tiles, so this is a cheap second cut on what the tile carries.
    // Route time bubbles (chooser experiment). Their own effect rather than applyData: they change
    // only when the route set or the selection does, never per recomposition.
    LaunchedEffect(routeBubbles, styleRef, darkTheme) {
        val style = styleRef ?: return@LaunchedEffect
        // Experiment off (or no chooser open) on a fresh style: add nothing, so the default map is unchanged.
        if (routeBubbles.isEmpty() && style.getSource(ROUTE_BUBBLE_SRC) == null) return@LaunchedEffect
        runCatching {
            val d = context.resources.displayMetrics.density
            val sel = android.graphics.Color.parseColor("#1A73E8")
            // Google keeps the other routes' bubbles WHITE with dark text in both themes.
            val surf = 0xFFFFFFFF.toInt()
            val edge = 0xFFDADCE0.toInt()
            addRouteBubbleImage(style, ROUTE_BUBBLE_SEL_IMG, sel, sel, d)
            addRouteBubbleImage(style, ROUTE_BUBBLE_ALT_IMG, surf, edge, d)
            if (style.getSource(ROUTE_BUBBLE_SRC) == null) {
                style.addSource(GeoJsonSource(ROUTE_BUBBLE_SRC))
                val layer = SymbolLayer(ROUTE_BUBBLE_LAYER, ROUTE_BUBBLE_SRC).withProperties(
                    PropertyFactory.textField(Expression.get("label")),
                    PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
                    PropertyFactory.textSize(13f),
                    PropertyFactory.textLineHeight(1.15f),
                    PropertyFactory.textJustify(Property.TEXT_JUSTIFY_CENTER),
                    PropertyFactory.textColor(
                        Expression.switchCase(
                            Expression.get("sel"), Expression.color(android.graphics.Color.WHITE),
                            Expression.color(0xFF202124.toInt())
                        ),
                    ),
                    PropertyFactory.iconImage(
                        Expression.switchCase(Expression.get("sel"), Expression.literal(ROUTE_BUBBLE_SEL_IMG), Expression.literal(ROUTE_BUBBLE_ALT_IMG)),
                    ),
                    PropertyFactory.iconTextFit(Property.ICON_TEXT_FIT_BOTH),
                    PropertyFactory.textAnchor(Property.TEXT_ANCHOR_BOTTOM),
                    PropertyFactory.textOffset(arrayOf(0f, -0.9f)), // the tail hangs below onto the route
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.textAllowOverlap(true),
                    PropertyFactory.symbolSortKey(Expression.switchCase(Expression.get("sel"), Expression.literal(0), Expression.literal(1))),
                    PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_VIEWPORT),
                    PropertyFactory.textRotationAlignment(Property.TEXT_ROTATION_ALIGNMENT_VIEWPORT),
                )
                style.addLayer(layer) // on top: a bubble must never hide under a place icon
            }
            val fc = FeatureCollection.fromFeatures(
                routeBubbles.map { b ->
                    Feature.fromGeometry(Point.fromLngLat(b.at.lng, b.at.lat)).apply {
                        addStringProperty("label", b.label)
                        addBooleanProperty("sel", b.selected)
                        addNumberProperty(ALT_INDEX_PROP, b.index)
                    }
                },
            )
            style.getSourceAs<GeoJsonSource>(ROUTE_BUBBLE_SRC)?.setGeoJson(fc)
        }
    }
    // The open places source is on but its lookup (the manifest, on a cold start) has not answered:
    // keep OSM's business icons down meanwhile, or they flash up and vanish again when the source
    // lands (user 2026-09-17). A lookup that answers with nothing hands them back.
    osmBusinessesOn = osmBusinesses
    // The exit callout's one feature (or none). Cheap enough to push on every change of the
    // maneuver; the layer itself is built with the rest of the nav labels.
    LaunchedEffect(navExitCallout, styleRef, navMode) {
        val style = styleRef ?: return@LaunchedEffect
        val src = style.getSourceAs<GeoJsonSource>(NAV_EXIT_SRC) ?: return@LaunchedEffect
        val c = navExitCallout.takeIf { navMode }
        src.setGeoJson(
            if (c == null) FeatureCollection.fromFeatures(emptyList())
            else FeatureCollection.fromFeatures(
                listOf(
                    Feature.fromGeometry(Point.fromLngLat(c.first.lng, c.first.lat)).apply {
                        addStringProperty("name", c.second)
                    },
                ),
            ),
        )
    }
    LaunchedEffect(navTurnCallout, styleRef, navMode) {
        val style = styleRef ?: return@LaunchedEffect
        // The source is made with the nav labels, which can land a moment after nav starts.
        var src = style.getSourceAs<GeoJsonSource>(NAV_TURN_SRC)
        var waits = 0
        while (src == null && navMode && waits++ < 20) {
            kotlinx.coroutines.delay(250)
            src = style.getSourceAs<GeoJsonSource>(NAV_TURN_SRC)
        }
        if (src == null) return@LaunchedEffect
        val c = navTurnCallout.takeIf { navMode }
        src.setGeoJson(
            if (c == null) FeatureCollection.fromFeatures(emptyList())
            else FeatureCollection.fromFeature(
                Feature.fromGeometry(Point.fromLngLat(c.first.lng, c.first.lat)).apply { addStringProperty("name", c.second) },
            ),
        )
    }
    // ROUTE SHIELDS: the number of the road being driven, on the route line (RouteShields). The
    // basemap's own shield layers are hidden in a drive, so without these the driven road has no
    // number on the map. A handful of points per route, uploaded once.
    LaunchedEffect(navShields, styleRef, navMode) {
        val style = styleRef ?: return@LaunchedEffect
        val shields = navShields.takeIf { navMode }.orEmpty()
        if (shields.isEmpty() && style.getSource(NAV_SHIELD_SRC) == null) return@LaunchedEffect
        runCatching {
            ensureNavShieldLayer(style)
            style.getSourceAs<GeoJsonSource>(NAV_SHIELD_SRC)?.setGeoJson(
                FeatureCollection.fromFeatures(
                    shields.map { sh ->
                        val kind = when (sh.type) {
                            com.lampp.nmaxconnect.feature.map.core.nav.ShieldType.INTERSTATE -> "us-interstate"
                            com.lampp.nmaxconnect.feature.map.core.nav.ShieldType.US_ROUTE -> "us-highway"
                            com.lampp.nmaxconnect.feature.map.core.nav.ShieldType.STATE -> "us-state"
                            com.lampp.nmaxconnect.feature.map.core.nav.ShieldType.GENERIC -> "road"
                        }
                        Feature.fromGeometry(Point.fromLngLat(sh.at.lng, sh.at.lat)).apply {
                            addStringProperty("icon", "map-shield-${kind}_${sh.text.length.coerceIn(1, 6)}")
                            addStringProperty("text", sh.text)
                            addBooleanProperty("light", sh.type == com.lampp.nmaxconnect.feature.map.core.nav.ShieldType.INTERSTATE)
                        }
                    },
                ),
            )
        }
    }
    LaunchedEffect(hideCivic, styleRef) {
        placesHideCivic = hideCivic
        styleRef?.let { runCatching { applyOpenPlacesHidden(it) } }
    }
    LaunchedEffect(placesOneSet, styleRef) {
        osmOneSet = placesOneSet
        lastOsmPoiVis = null; lastPreviewTransitHidden = null // applyData re-decides the basemap point layers' visibility
        styleRef?.let { st -> if (placesOneSet) OSM_POI_LAYERS.forEach { id -> st.getLayer(id)?.setProperties(PropertyFactory.visibility(Property.NONE)) } }
    }
    LaunchedEffect(placesPending, styleRef, osmBusinesses) {
        val style = styleRef ?: return@LaunchedEffect
        val hide = (placesOverlays.isNotEmpty() || placesPending) && !osmBusinesses
        if (hide != osmHideBusiness) {
            osmHideBusiness = hide
            fillLast[0] = Double.NaN // the fill-in pass now has businesses to dedupe: run it on the next idle
            applyPoiTierFilters(style, lastPoiFuelOnly ?: false)
        }
    }
    ambientClosedNow = ambientClosed
    openPlaceClosedCb = onOpenPlaceClosed
    // poiIconScale is a KEY, not just a value read inside: these layers are rebuilt from scratch
    // here, so a size baked in at creation is the only one they ever get, and a settings change has
    // to rebuild them to take effect (user 2026-09-18, on a head unit).
    // A newly closed place only changes the filter: re-creating every places source for it (it was
    // a key of the effect below) reloaded every places tile and flashed the layer.
    LaunchedEffect(hiddenOpenPlaceIds, styleRef) {
        if (openHiddenIds == hiddenOpenPlaceIds) return@LaunchedEffect
        openHiddenIds = hiddenOpenPlaceIds
        styleRef?.let { runCatching { applyOpenPlacesHidden(it) } }
    }
}

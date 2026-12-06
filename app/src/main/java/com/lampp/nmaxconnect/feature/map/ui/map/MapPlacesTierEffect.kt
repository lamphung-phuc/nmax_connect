package com.lampp.nmaxconnect.feature.map.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer

@Composable
@NonRestartableComposable
internal fun MapCanvasState.PlacesTierEffect(
    placesOverlays: List<String>,
    darkTheme: Boolean,
    poiIconScale: Float,
    poiLabelScale: Float,
    hiddenOpenPlaceIds: Set<String>,
    placesPending: Boolean,
    osmBusinesses: Boolean,
) {
    LaunchedEffect(placesOverlays, styleRef, darkTheme, poiIconScale, poiLabelScale) {
        val style = styleRef ?: return@LaunchedEffect
        // A pin whose Google listing came back permanently closed (Overture lags Google by months)
        // is filtered out of both tiers the moment the tap resolved, and stays out across restarts.
        openHiddenIds = hiddenOpenPlaceIds
        openDisplacedIds = emptySet() // fresh sources/style: the dedupe recomputes on its next pass
        val hiddenFilter = if (hiddenOpenPlaceIds.isEmpty()) null else Expression.not(
            Expression.`in`(Expression.get("id"), Expression.literal(hiddenOpenPlaceIds.toTypedArray<Any>())),
        )
        runCatching { style.layers.filter { it.id.startsWith("map-places-") }.forEach { style.removeLayer(it) } }
        runCatching { style.sources.filter { it.id.startsWith("map-places-src-") }.forEach { style.removeSource(it) } }
        prefetchStreamed(placesOverlays)
        placesOverlays.forEachIndexed { i, uri ->
            runCatching {
                val srcId = "map-places-src-$i"
                style.addSource(overlaySource(srcId, uri) ?: return@runCatching)
                // "top `n` in the cell, or prominent enough on its own" -> the value, else nothing.
                // COALESCE the rank to 0 so a tile baked before the property existed passes the
                // test instead of failing it: `frank` (the per-block icon budget) only appears in
                // archives baked from 2026-09-16, and without this an older region drew NO icons
                // at all past z17.5 until it was rebaked.
                fun topOr(rankProp: String, n: Int, prom: Double, value: Expression) = Expression.switchCase(
                    Expression.any(
                        Expression.lte(Expression.coalesce(Expression.get(rankProp), Expression.literal(0)), Expression.literal(n)),
                        Expression.gte(Expression.get("prominence"), Expression.literal(prom)),
                        // A LANDMARK the bake admitted (its own per-cell budget: Bryant Park, Grand
                        // Central, a hospital) always gets its icon and name at the zoom it arrives.
                        Expression.eq(Expression.coalesce(Expression.get("landmark"), Expression.literal(0)), Expression.literal(1)),
                    ),
                    value, Expression.literal(""),
                )
                val icon = Expression.get("icon") // "map-poi-<group>", baked
                // A Latin-script UI reads the baked English name where the place has one (name_en,
                // carried from OSM for a non-Latin name, 2026-09-22), else the local name.
                val name = if (uiWantsLatinLabels()) Expression.coalesce(Expression.get("name_en"), Expression.get("name"))
                else Expression.get("name")
                // The per-block icon budget. `frank` is the ~100 m rank; an archive baked before it
                // existed falls back to the 400 m `rank` with a 4x looser cut (it used to pass every
                // place, so a pre-frank city drew every tenant from z17.5, measured in Midtown).
                // From z19.5 the budget is `openIconCapMax` per block, not unlimited: a diamond-
                // district block holds hundreds of jewellers.
                val iconCapMax = com.lampp.nmaxconnect.feature.map.ui.AppTune.value("openIconCapMax", 40.0).toInt()
                // Street-zoom budget per 400 m cell (2026-09-17, against Google Maps on the same
                // Midtown blocks: Google drew ~15 icons where Map drew ~25, and this layer was the
                // largest remaining frame cost there, 45 -> 58 fps when hidden). Google holds a dense
                // block back until you are close; these are the dials.
                val rankZ16 = com.lampp.nmaxconnect.feature.map.ui.AppTune.value("openRankZ16", 3.0).toInt()
                val promZ16 = com.lampp.nmaxconnect.feature.map.ui.AppTune.value("openPromZ16", 5.5)
                val rankZ17 = com.lampp.nmaxconnect.feature.map.ui.AppTune.value("openRankZ17", 8.0).toInt()
                val promZ17 = com.lampp.nmaxconnect.feature.map.ui.AppTune.value("openPromZ17", 5.0)
                fun blockBudget(n: Int, prom: Double, value: Expression) = Expression.switchCase(
                    Expression.any(
                        Expression.switchCase(
                            Expression.has("frank"),
                            Expression.lte(Expression.get("frank"), Expression.literal(n)),
                            Expression.lte(Expression.coalesce(Expression.get("rank"), Expression.literal(0)), Expression.literal(n * 4)),
                        ),
                        Expression.gte(Expression.get("prominence"), Expression.literal(prom)),
                    ),
                    value, Expression.literal(""),
                )
                // GENERIC tenants stay dots in dense blocks (2026-09-16, measured in Midtown: dozens
                // of gray office pins and small-practice health pins per block, one per tenant of a
                // tower, which both crowded taps and cost frames). A place in the default or health
                // group gets an icon or label only if it is among the top `openGenericBlockTop` of its
                // ~100 m block (`frank`, or the 400 m `rank` with a 4x cut on older archives) or
                // prominent on its own; the rest draw as dots. A suburban office or clinic is usually
                // the top of its block, so it keeps its icon.
                val genericCap = com.lampp.nmaxconnect.feature.map.ui.AppTune.value("openGenericBlockTop", 3.0)
                val genericMinProm = com.lampp.nmaxconnect.feature.map.ui.AppTune.value("openGenericMinProminence", 4.0)

                // A shop's own counters (its pharmacy, its coffee bar, a Redbox, a Coinstar, the
                // brand's fuel kiosk out in the lot) are baked with `tenant` = 1 and only reach the
                // z17 tiles. They stay DOTS until 18.5, so the store keeps the block's icon and its
                // insides fill in when you are right on top of them (user 2026-09-17: a Safeway
                // showing as a pharmacy, a sushi counter and a Coinstar).
                fun unlessTenant(value: Expression) = Expression.switchCase(
                    Expression.all(
                        Expression.eq(Expression.coalesce(Expression.get("tenant"), Expression.literal(0)), Expression.literal(1)),
                        // A store's own fuel station is still a place you drive to, so it keeps its pin.
                        Expression.neq(Expression.get("group"), Expression.literal("fuel")),
                    ),
                    Expression.literal(""), value,
                )
                fun unlessCrowdedGeneric(value: Expression) = Expression.switchCase(
                    Expression.all(
                        Expression.match(
                            Expression.get("group"), Expression.literal(false),
                            Expression.stop("default", true), Expression.stop("health", true),
                        ),
                        Expression.lt(Expression.get("prominence"), Expression.literal(genericMinProm)),
                        Expression.switchCase(
                            Expression.has("frank"),
                            Expression.gt(Expression.get("frank"), Expression.literal(genericCap)),
                            Expression.gt(Expression.coalesce(Expression.get("rank"), Expression.literal(0)), Expression.literal(genericCap * 4)),
                        ),
                    ),
                    Expression.literal(""), value,
                )
                // In a PACKED area the same low-ranked generic places are not drawn at all, dot
                // included (user 2026-10-04, after issue #655: downtown Montreal and Manhattan are a
                // carpet of gray office dots). "Packed" is the place's rank in its ~400 m cell: past
                // `openGenericHideRank` there are that many better-ranked places around it. A home
                // office on a residential street or a tenant in a business park ranks far above
                // that in its cell and stays. Zoomed right in they come back: dots from
                // GENERIC_REVEAL_ZOOM, pins and names from GENERIC_ICON_ZOOM. Search finds them at any zoom.
                val genericHideRank = com.lampp.nmaxconnect.feature.map.ui.AppTune.value("openGenericHideRank", GENERIC_HIDE_RANK)
                val packedGeneric = Expression.all(
                    // Only where the archive says which rows are landmarks or named buildings
                    // (`mark`, baked from 2026-10-04): a famous tower's own listing is often a
                    // low-ranked "corporate office", and it must never be one of the hidden.
                    Expression.has("mark"),
                    Expression.neq(Expression.get("mark"), Expression.literal(1)),
                    Expression.neq(Expression.coalesce(Expression.get("landmark"), Expression.literal(0)), Expression.literal(1)),
                    Expression.match(
                        Expression.get("group"), Expression.literal(false),
                        Expression.stop("default", true), Expression.stop("health", true),
                    ),
                    Expression.lt(Expression.get("prominence"), Expression.literal(genericMinProm)),
                    Expression.gt(Expression.coalesce(Expression.get("rank"), Expression.literal(0)), Expression.literal(genericHideRank)),
                )
                val labelCap = com.lampp.nmaxconnect.feature.map.ui.AppTune.value("openLabelCap", 20.0).toInt()
                val iconCapNear = com.lampp.nmaxconnect.feature.map.ui.AppTune.value("openIconCapNear", 8.0).toInt()
                val iconCapClose = com.lampp.nmaxconnect.feature.map.ui.AppTune.value("openIconCapClose", 16.0).toInt()

                // Dots come in by rank too, Google-style: none at z14 (icons only), the top six
                // per 400 m cell at z15, the top fifteen at z16, everything from z17. Opacity, not
                // a filter: a hidden dot still costs nothing, and MapLibre filters cannot read
                // the zoom. Tap queries only see drawn dots either way.
                fun dotsAbove(n: Int) = Expression.switchCase(
                    Expression.lte(Expression.get("rank"), Expression.literal(n)),
                    Expression.literal(0.92f), Expression.literal(0f),
                )
                val dotsUnlessPacked = Expression.switchCase(packedGeneric, Expression.literal(0f), Expression.literal(0.92f))
                val dots = CircleLayer("map-places-dots-$i", srcId).apply {
                    setSourceLayer("places")
                    setMinZoom(15f)
                    setProperties(
                        PropertyFactory.circleColor(PoiIcons.groupColor()),
                        PropertyFactory.circleRadius(
                            Expression.interpolate(
                                Expression.linear(), Expression.get("prominence"),
                                Expression.stop(0.0, 2.2f * poiIconScale), Expression.stop(8.0, 3.6f * poiIconScale),
                            ),
                        ),
                        PropertyFactory.circleStrokeWidth(1.2f),
                        PropertyFactory.circleStrokeColor(if (darkTheme) "#162640" else "#f4f4f6"),
                        PropertyFactory.circleOpacity(
                            Expression.step(
                                Expression.zoom(),
                                dotsAbove(6),
                                Expression.stop(16f, dotsAbove(15)),
                                Expression.stop(17f, dotsUnlessPacked),
                                Expression.stop(GENERIC_REVEAL_ZOOM, Expression.literal(0.92f)),
                            ),
                        ),
                        PropertyFactory.circleStrokeOpacity(
                            Expression.step(
                                Expression.zoom(),
                                dotsAbove(6),
                                Expression.stop(16f, dotsAbove(15)),
                                Expression.stop(17f, dotsUnlessPacked),
                                Expression.stop(GENERIC_REVEAL_ZOOM, Expression.literal(0.92f)),
                            ),
                        ),
                    )
                }
                val layer = SymbolLayer("map-places-$i", srcId).apply {
                    setSourceLayer("places") // tippecanoe layer name (tools/build-places-region.sh: -l places)
                    // z11/z12 tiles carry only the landmarks (airports, hospitals, universities,
                    // malls: `landmark` + `xrank` in the bake), the ones Google keeps drawing
                    // zoomed out, so below z13 everything present gets an icon and a label.
                    setMinZoom(11f)
                    setProperties(
                        PropertyFactory.iconImage(
                            Expression.step(
                                Expression.zoom(),
                                icon,
                                Expression.stop(13f, topOr("crank", 2, 6.0, icon)),
                                Expression.stop(15f, topOr("rank", 1, 5.0, icon)),
                                // Prominence escapes tightened 2026-09-16 (4.0 -> 5.0 at z16, 3.0 -> 4.5 at
                                // z17): a Manhattan 400 m cell holds 3,000+ places and any shop with a
                                // website scores about 4, so the old escape drew hundreds per block.
                                Expression.stop(16f, topOr("rank", rankZ16, promZ16, icon)),
                                Expression.stop(17f, topOr("rank", rankZ17, promZ17, icon)),
                                // FULL-FAT ICON BUDGET at street zoom (user 2026-09-16: "have a
                                // limit to the full fat POIs period if too many are on screen...
                                // minimizing to little circle dots is an alternative if we are too
                                // crowded"). `frank` is the place's rank inside a ~100 m cell, so
                                // these are per-block budgets that OPEN UP as you zoom: the best
                                // eight per block get an icon at 17.5, sixteen at 18.5, everything
                                // from 19.5. A place below the cut still draws as a dot (the dots
                                // tier is unfiltered from z17), which is the "see more later when
                                // we zoom in" behavior rather than a place disappearing.
                                Expression.stop(17.5f, unlessTenant(unlessCrowdedGeneric(blockBudget(iconCapNear, 6.0, icon)))),
                                Expression.stop(18.5f, unlessCrowdedGeneric(blockBudget(iconCapClose, 5.0, icon))),
                                Expression.stop(19.5f, unlessCrowdedGeneric(blockBudget(iconCapMax, 4.5, icon))),
                                // Right on top of a building its offices get their pins too.
                                Expression.stop(GENERIC_ICON_ZOOM, blockBudget(iconCapMax, 4.5, icon)),
                            ),
                        ),
                        // Scaled like every other icon layer. Without this the open places layer
                        // was the ONE thing that ignored the icon-size setting and the low-density
                        // correction, so on a car screen the businesses drew huge while the road
                        // shields and street names beside them were tiny (user 2026-09-18).
                        PropertyFactory.iconSize(
                            Expression.interpolate(
                                Expression.linear(), Expression.get("prominence"),
                                Expression.stop(0.0, 0.78f * poiIconScale), Expression.stop(8.0, 1.3f * poiIconScale),
                            ),
                        ),
                        // Collide below z18; from z18 (about 40 ft) every icon draws even on top of a
                        // neighbor. Overture stacks a building's tenants on one parcel point, so
                        // with collision on, the shop under a stack never appeared at any zoom (user
                        // 2026-09-15: a sandwich shop missing at 20 ft). The bake also spreads such
                        // stacks a few meters; this is the belt for archives baked before that.
                        PropertyFactory.iconAllowOverlap(
                            Expression.step(Expression.zoom(), Expression.literal(false), Expression.stop(18f, Expression.literal(true))),
                        ),
                        PropertyFactory.iconIgnorePlacement(false),
                        PropertyFactory.iconPadding(1.5f),
                        PropertyFactory.symbolSortKey(Expression.subtract(Expression.literal(10f), Expression.get("prominence"))),
                        // Every icon carries its name, the way Google's do (an unlabeled pin reads as
                        // clutter, user 2026-09-14): the label steps equal the icon steps, and
                        // collision alone decides which labels survive a crowded block.
                        PropertyFactory.textField(
                            Expression.step(
                                Expression.zoom(),
                                name,
                                Expression.stop(13f, topOr("crank", 2, 6.0, name)),
                                Expression.stop(15f, topOr("rank", 1, 5.0, name)),
                                Expression.stop(16f, topOr("rank", rankZ16, promZ16, name)),
                                Expression.stop(17f, topOr("rank", rankZ17, promZ17, name)),
                                // Labels stay THINNED at max zoom (2026-09-16). Icons come in for
                                // everything from 17.5 (the stop below), but labeling every one of
                                // them is what costs: each label is glyph layout plus a collision
                                // pass over four anchors, and a mall or a downtown block puts
                                // dozens in one cell ("shit be laggin in areas with a lot of POIs").
                                // The top `labelCap` per 400 m cell keep their name, the rest read
                                // as icons until you zoom past them - which is what Google does in
                                // a dense block. Remote-tunable so the number can be trimmed on
                                // real devices without a release.
                                // A label only where its ICON draws (the same budget and generic
                                // rule), then the label cap on top: a name floating with no icon
                                // read as broken (Midtown, 2026-09-16).
                                Expression.stop(17.5f, unlessTenant(unlessCrowdedGeneric(blockBudget(iconCapNear, 6.0, topOr("rank", labelCap, 3.0, name))))),
                                Expression.stop(18.5f, unlessCrowdedGeneric(blockBudget(iconCapClose, 5.0, topOr("rank", labelCap, 3.0, name)))),
                                Expression.stop(19.5f, unlessCrowdedGeneric(blockBudget(iconCapMax, 4.5, topOr("rank", labelCap, 3.0, name)))),
                                Expression.stop(GENERIC_ICON_ZOOM, blockBudget(iconCapMax, 4.5, name)),
                            ),
                        ),
                        PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                        PropertyFactory.textSize(
                            Expression.interpolate(
                                Expression.linear(), Expression.get("prominence"),
                                Expression.stop(0.0, 11f * poiLabelScale), Expression.stop(8.0, 14f * poiLabelScale),
                            ),
                        ),
                        // Two anchors, not the ambient layer's four: this layer carries hundreds of
                        // features per view where the ambient one carries dozens, and each anchor
                        // is another placement attempt per label per frame.
                        // Four slots like the ambient layer: with only right/left, a strip mall's row of
                        // icons dropped every second label (textOptional keeps the icon), and Google
                        // labels every pin it draws. Below z15 only the coarse-cell winners carry text,
                        // so the extra slots cost nothing where the view holds hundreds of features.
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
                        // The ambient layer's own label colors: per-group tints, pastel in dark.
                        PropertyFactory.textColor(PoiIcons.ambientLabelColor(darkTheme)),
                        PropertyFactory.textHaloColor(if (darkTheme) "#11161C" else "#FFFFFF"),
                        // Wider than the 0.9 it was (user 2026-09-18: a label sitting half on a
                        // road read as mush). MapLibre's collision engine avoids other SYMBOLS, not
                        // LINES, so a label over a road cannot be prevented the way an icon over an
                        // icon can; the halo is what makes it legible when it happens. Same reason
                        // the road-name layers carry a fatter halo than everything else.
                        PropertyFactory.textHaloWidth(1.3f),
                    )
                }
                // Above the Google ambient layer, so in the "both" setting the open layer's icons
                // win the collision slots and Google's extras fill the gaps, not the other way
                // around. Dots under icons: an icon that renders simply covers its own dot.
                if (hiddenFilter != null) { layer.setFilter(hiddenFilter); dots.setFilter(hiddenFilter) }
                if (style.getLayer(AMBIENT_LAYER) != null) style.addLayerAbove(layer, AMBIENT_LAYER) else style.addLayer(layer)
                // Dots go UNDER every label (basemap street names included), so a label's halo
                // covers its dot and no dot ever sits on text. See the ambient dot tier.
                val under = firstSymbolLayerId(style)
                if (under != null) style.addLayerBelow(dots, under) else style.addLayerBelow(dots, layer.id)
            }
        }
        // The OSM basemap business POIs stay up under the open layer; osmFillIn (camera idle)
        // filters out the ones the open features already draw. A source change resets the list
        // so the next idle recomputes it against the new tiles.
        osmPoiExclude = emptyList()
        fillLast[0] = Double.NaN // new sources: the next idle runs the pass regardless of movement
        osmHideBusiness = (placesOverlays.isNotEmpty() || placesPending) && !osmBusinesses
        lastPoiFuelOnly = null // forces applyData to re-apply the tier filters with the new flag
        lastOsmPoiVis = null; lastPreviewTransitHidden = null
        // Rebuilt mid-drive (a new region in view): keep the drive-nav fuel-only rule on the new layers.
        if (placesNavFuelOnly || placesNavDriveSet || placesPreviewHidden) applyOpenPlacesHidden(style)
    }
}

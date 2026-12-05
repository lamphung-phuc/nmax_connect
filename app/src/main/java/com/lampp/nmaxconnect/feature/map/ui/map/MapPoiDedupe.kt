package com.lampp.nmaxconnect.feature.map.ui.map

import android.graphics.RectF
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.geojson.Point

// Open-place ids filtered out of the layer. `openHiddenIds` is the persisted closed-listing set
// (from MapUiState); `openDisplacedIds` is transient, written by the Both-mode dedupe for every
// open feature Google also returned. In BOTH mode Google's copy WINS outright (user 2026-09-16):
// its coordinate is the storefront where Overture stacks a building's tenants on one parcel point
// (the bake then spreads the stack onto an invented 8-20 m ring), and its ranking is drawn from
// review counts rather than a category prior, which is the same reason a store outranks its own
// pharmacy there. So the open twin steps aside and Google's pin is the one drawn; the open layer
// keeps the places Google did not return, which is what Both is for. Offline nothing is hidden,
// because there are no ambient places to hide against.
internal var openHiddenIds: Set<String> = emptySet()
internal var openDisplacedIds: Set<String> = emptySet()
private const val DEDUPE_NAME_M = 80.0 // agreeing names within this range = the same business, twice

// The SAME name (after normalizing) reaches farther: Overture often pins a store at its parcel's
// centroid, out in the parking lot, which put a chain's second copy past 80 m (user 2026-09-17).
private const val DEDUPE_SAME_NAME_M = 150.0
private fun normName(s: String) = com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.normalized(s)
private class Twin(val name: String, val norm: String, val at: LatLng, val kind: String? = null, val hn: String? = null)
private fun twinOf(n: String, kind: String?, hn: String?, ll: LatLng, set: List<Twin>, localGeneric: Set<String>): Boolean {
    val norm = normName(n)
    return set.any { m ->
        val d = m.at.distanceTo(ll)
        (d < DEDUPE_SAME_NAME_M && norm.isNotEmpty() && norm == m.norm) ||
            // One forecourt per lot, named after different things by the two sources (a Chevron in
            // the archive, the operator's name on Google, user 2026-09-22): the same station. Two
            // across the street from each other differ by house number and are left alone.
            com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.sameFuelLot(kind, m.kind, d, hn, m.hn) ||
            (d < DEDUPE_NAME_M && com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.sameBusiness(n, kind, m.name, m.kind, localGeneric))
    }
}

/** Both mode: filter out every open feature ON SCREEN whose name agrees with a Google place that
 *  is itself DRAWN on screen (Google's copy wins, see openDisplacedIds). Drawn, not merely in the
 *  pool: a Google copy that lost its collision or sat past the zoom cap used to hide its open twin
 *  anyway, and the business flashed and vanished (user 2026-09-17). Rendered icons only on the open
 *  side: an open place too low-ranked to have an icon is a dot, and a dot beside Google's icon reads
 *  as the same place anyway. Runs debounced after an ambient upload, never inline.
 *
 *  The same pass purges what Google says is gone: an open place matching a [closed] place from the
 *  same response (and no open Google copy of that name nearby, so a store that moved down the block
 *  keeps its pin) is reported through [onClosed], which hides it for good. */
internal fun hideOpenTwins(map: MapLibreMap, style: Style, pois: List<MapMarker>, closed: List<MapMarker>, onClosed: (String) -> Unit) {
    if (pois.isEmpty() && closed.isEmpty()) {
        if (openDisplacedIds.isNotEmpty()) { openDisplacedIds = emptySet(); applyOpenPlacesHidden(style) }; return
    }
    val iconLayers = style.layers.map { it.id }.filter { it.startsWith("map-places-") && !it.startsWith("map-places-dots-") }
    if (iconLayers.isEmpty()) return
    val screen = RectF(0f, 0f, map.width, map.height)
    val rendered = runCatching { map.queryRenderedFeatures(screen, *iconLayers.toTypedArray()) }.getOrNull() ?: return
    val shown = runCatching { map.queryRenderedFeatures(screen, AMBIENT_LAYER, AMBIENT_DOT_LAYER) }.getOrNull().orEmpty().mapNotNull { f ->
        val n = f.getStringProperty("name") ?: return@mapNotNull null
        val pt = f.geometry() as? Point ?: return@mapNotNull null
        val kind = runCatching { f.getStringProperty("icon") }.getOrNull()?.removePrefix("map-poi-")
        val hn = runCatching { f.getStringProperty("hn") }.getOrNull()
        Twin(n, normName(n), LatLng(pt.latitude(), pt.longitude()), kind, hn)
    }
    val gone = closed.mapNotNull { c ->
        val norm = normName(c.name)
        // An OPEN Google listing of the same name close by: the business moved, not closed.
        if (pois.any { o -> normName(o.name) == norm && o.location.distanceTo(c.location) < DEDUPE_SAME_NAME_M }) null
        else Twin(c.name, norm, c.location)
    }
    // Words shared by three or more names on screen are the neighborhood's, not a business's
    // ("Bryant Park", "Flatiron", "Memorial Heights"): generic for these comparisons.
    val localGeneric = com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.localGeneric(
        shown.map {
            it.name
        } + rendered.mapNotNull { it.getStringProperty("name") }
    )
    val displaced = HashSet<String>()
    rendered.forEach { f ->
        val id = f.getStringProperty("id") ?: return@forEach
        val n = f.getStringProperty("name") ?: return@forEach
        val pt = f.geometry() as? Point ?: return@forEach
        val ll = LatLng(pt.latitude(), pt.longitude())
        val kind = runCatching { f.getStringProperty("group") }.getOrNull()
        val hn = com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.houseNumber(runCatching { f.getStringProperty("addr") }.getOrNull())
        // The baked English name too: Google answers in English under hl=en, so a Japanese tile
        // name never agreed with its own Google twin (2026-09-22).
        val en = runCatching { f.getStringProperty("name_en") }.getOrNull()?.takeIf { it.isNotBlank() }
        if (gone.isNotEmpty() && gone.any { m -> m.at.distanceTo(ll) < DEDUPE_NAME_M && (namesAgree(n, m.name) || (en != null && namesAgree(en, m.name))) }) onClosed(id)
        else if (twinOf(n, kind, hn, ll, shown, localGeneric) || (en != null && twinOf(en, kind, hn, ll, shown, localGeneric))) displaced += id
    }
    // A twin already hidden is no longer RENDERED, so the query above cannot see it, and dropping
    // it from the set would flip it back on until the next pass. So re-check the hidden ones
    // directly: fetch just those ids from the source (the filter runs natively, so only a handful
    // of features cross JNI) and keep each one whose Google partner is still drawn. One whose
    // partner has gone - a new fetch elsewhere, or it lost its spot - is released, so an open
    // place is never left hidden with nothing drawn in its place.
    val prev = openDisplacedIds - displaced
    if (prev.isNotEmpty()) {
        val byId = Expression.`in`(Expression.get("id"), Expression.literal(prev.toTypedArray<Any>()))
        style.sources.filter { it.id.startsWith("map-places-src-") }.forEach { src ->
            runCatching { (src as? VectorSource)?.querySourceFeatures(arrayOf("places"), byId) }.getOrNull()?.forEach { f ->
                val id = f.getStringProperty("id") ?: return@forEach
                val n = f.getStringProperty("name") ?: return@forEach
                val pt = f.geometry() as? Point ?: return@forEach
                val kind = runCatching { f.getStringProperty("group") }.getOrNull()
                val hn = com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.houseNumber(runCatching { f.getStringProperty("addr") }.getOrNull())
                val en = runCatching { f.getStringProperty("name_en") }.getOrNull()?.takeIf { it.isNotBlank() }
                val at = LatLng(pt.latitude(), pt.longitude())
                if (twinOf(n, kind, hn, at, shown, localGeneric) || (en != null && twinOf(en, kind, hn, at, shown, localGeneric))) displaced += id
            }
        }
    }
    val next: Set<String> = displaced
    if (next != openDisplacedIds) { openDisplacedIds = next; applyOpenPlacesHidden(style) }
}

/** DRIVE navigation: the open places layer shows fuel only and no dots, the same rule the OSM
 *  poi tiers follow (user drive 2026-09-16: every business along the route drew, labels sat on
 *  the road, and the frame rate fell apart on an off-ramp). Set by the nav declutter effect. */
internal var placesNavFuelOnly = false

/** Drive nav with "tap places while driving" on: the layer widens from fuel-only to the groups you
 *  would actually divert for, so there is something to tap. Still no dots and still the icon budget. */
internal var placesNavDriveSet = false
private val NAV_DRIVE_GROUPS = arrayOf<Any>("fuel", "food")
private const val NAV_DRIVE_BLOCK_TOP = 2 // best two per ~100 m block while driving

/** ROUTE PREVIEW (the chooser is open, not navigating): no places draw at all, so the route and
 *  the trip's own pins read before Start (user 2026-09-30; it kept landmarks until then, which
 *  after the one-set bake meant every park and school along the way). */
internal var placesPreviewHidden = false

// "Parks, schools and civic places" off: the open layer drops those groups too (2026-09-23). They
// used to reach the map only through Google's pool and the basemap, which the switch covered; the
// places bake carries them now.
internal var placesHideCivic = false

/** The first seconds of a DRIVE: the places layers stay hidden while the follow camera flies in
 *  from the route overview, and appear once it has settled (`NAV_PLACES_HOLD_MS`). Visible, every
 *  zoom the fly-in passes through loads and filters the dense places tiles of every mounted
 *  archive; hidden, the source is not asked for tiles at all. Measured on a 4a, demo drive, fps in
 *  seconds 4 to 6 after Start: 16/7/23 with the layers up, 29/45/50 hidden. */
internal var placesNavHold = false
internal const val NAV_PLACES_HOLD_MS = 7000L

/** Re-apply the id exclusions (and the drive-nav fuel-only rule) to the open places layers
 *  (icons + dots) without rebuilding them. */
internal fun applyOpenPlacesHidden(style: Style) {
    val ids = openHiddenIds + openDisplacedIds
    val byId: Expression? = if (ids.isEmpty()) null
    else Expression.not(Expression.`in`(Expression.get("id"), Expression.literal(ids.toTypedArray<Any>())))
    val civic: Expression? = if (!placesHideCivic) null
    else Expression.not(Expression.`in`(Expression.coalesce(Expression.get("group"), Expression.literal("")), Expression.literal(MapViewModel.CIVIC_GROUPS.toTypedArray<Any>())))
    val idFilter: Expression? = listOfNotNull(byId, civic).let {
        if (it.isEmpty()) null else if (it.size == 1) it[0] else Expression.all(*it.toTypedArray())
    }
    val fuel = Expression.eq(Expression.get("group"), Expression.literal("fuel"))
    val modeFilter = when {
        // In nav the same block budget is too generous: at speed every icon is placement work on a
        // moving camera, so the drive set takes only the best few per block (user 2026-09-17: the 4a
        // dropped frames with the tap-places set on).
        placesNavDriveSet -> Expression.all(
            Expression.`in`(Expression.get("group"), Expression.literal(NAV_DRIVE_GROUPS)),
            Expression.lte(Expression.coalesce(Expression.get("frank"), Expression.literal(1)), Expression.literal(NAV_DRIVE_BLOCK_TOP)),
        )
        placesNavFuelOnly -> fuel
        else -> null
    }
    val iconFilter = listOfNotNull(idFilter, modeFilter)
        .let { if (it.isEmpty()) Expression.literal(true) else if (it.size == 1) it[0] else Expression.all(*it.toTypedArray()) }
    runCatching {
        style.layers.filter { it.id.startsWith("map-places-") }.forEach { l ->
            when (l) {
                is SymbolLayer -> {
                    l.setFilter(iconFilter)
                    l.setProperties(PropertyFactory.visibility(if (placesNavHold || placesPreviewHidden) Property.NONE else Property.VISIBLE))
                }
                is CircleLayer -> {
                    l.setFilter(idFilter ?: Expression.literal(true))
                    l.setProperties(PropertyFactory.visibility(if (placesNavFuelOnly || placesNavDriveSet || placesPreviewHidden) Property.NONE else Property.VISIBLE))
                }
                else -> Unit
            }
        }
    }
}

// OSM basemap POIs the open places layer already draws (by name, within 80 m): filtered out of
// the poi tiers so OSM FILLS IN what Overture lacks instead of doubling what it has. Recomputed
// on camera idle by osmFillIn; applyPoiTierFilters folds it into the tier filters.
internal var osmPoiExclude: List<String> = emptyList()
internal val osmFillHandler = android.os.Handler(android.os.Looper.getMainLooper())
internal val osmFillPending = arrayOfNulls<Runnable>(1)

/** The basemap business-POI tiers' filters. Browse mode = the rank bands with vegetation excluded
 *  (Google keeps forests flat color). During NAV [fuelOnly] narrows all three tiers to gas
 *  stations - the one POI class worth glancing at mid-drive (user 2026-07-17); everything else
 *  is clutter over the route. applyData flips the filter with navMode (identity-gated by
 *  lastPoiFuelOnly); ensureLayers seeds the browse form on every style load. */
internal fun applyPoiTierFilters(style: Style, fuelOnly: Boolean) = applyPoiTierFilters(StyleHost(style), fuelOnly)

/** The basemap's place icon tiers: vegetation left out, and only fuel during a drive. Takes the
 *  style through [StyleLayers] so the car map runs the same filters. */
internal fun applyPoiTierFilters(style: StyleLayers, fuelOnly: Boolean) {
    val isPoint = Expression.match(
        Expression.geometryType(), Expression.literal(false),
        Expression.stop("Point", true), Expression.stop("MultiPoint", true),
    )
    if (fuelOnly) {
        val fuel = Expression.eq(Expression.get("class"), Expression.literal("fuel"))
        listOf("poi_r1", "poi_r7", "poi_r20").forEach { id ->
            (style.getLayer(id) as? SymbolLayer)?.setFilter(Expression.all(isPoint, fuel))
        }
        return
    }
    // VEGETATION, not DESTINATIONS (user 2026-09-18: a named park drew no icon and no label at
    // all). This list exists so a forest does not become icon confetti, and it used to hold `park`
    // and `garden` as well - which deleted parks from the map outright, because the open places
    // bake EXCLUDES the park category on the grounds that OSM has parks, and this filter then threw
    // away OSM's. Two reasonable decisions that between them left a hole. A named park is a place
    // people go and Google labels it; a wood, a tree or a patch of grass is scenery.
    val veg = Expression.match(
        Expression.get("class"), Expression.literal(false),
        Expression.stop("wood", true),
        Expression.stop("forest", true), Expression.stop("tree", true),
        Expression.stop("grass", true), Expression.stop("wetland", true),
    )
    fun tier(id: String, lo: Int, hi: Int?) {
        val parts = mutableListOf(isPoint, Expression.gte(Expression.get("rank"), Expression.literal(lo)), Expression.not(veg))
        if (hi != null) parts += Expression.lt(Expression.get("rank"), Expression.literal(hi))
        if (osmHideBusiness) parts += Expression.not(Expression.`in`(Expression.get("class"), Expression.literal(OSM_BUSINESS_CLASSES)))
        if (osmPoiExclude.isNotEmpty()) parts += Expression.not(Expression.`in`(Expression.get("name"), Expression.literal(osmPoiExclude.toTypedArray<Any>())))
        (style.getLayer(id) as? SymbolLayer)?.setFilter(Expression.all(*parts.toTypedArray()))
    }
    tier("poi_r1", 1, 7)
    tier("poi_r7", 7, 20)
    tier("poi_r20", 20, null)
}

/** OSM fills in what the open places layer lacks (2026-09-15). The poi tiers used to hide
 *  outright while an open source covered the view, which also hid every business Overture does
 *  not have (an OSM-only museum vanished in Map-data mode). Now they stay up and this drops, by
 *  name, the OSM points that an open feature within 80 m already draws: the open features in the
 *  loaded tiles keyed by their first two significant words, then every basemap `poi` point whose
 *  name (or its name:latin / name_en) keys to one of them nearby goes on [osmPoiExclude] and the
 *  tier filters re-apply. Runs on camera idle, debounced; cheap next to a fan-out, and a no-op
 *  when nothing changed. Without open sources the list clears so the tiers draw as before. */
internal fun osmFillIn(map: MapLibreMap, style: Style) {
    // A rendered-feature query costs tens of milliseconds on the main thread in a dense view even
    // when it returns nothing (measured 37-55 ms with the layers hidden), so skip it when there is
    // nothing to test and THROTTLE it otherwise: once per 2.5 s at most, and only after the camera
    // has moved a fifth of the screen or changed zoom by 0.4. Idle fires after every tile load too.
    if ((style.getLayer("poi_r1") as? SymbolLayer)?.visibility?.value == Property.NONE) return
    val cam = map.cameraPosition
    val now = android.os.SystemClock.elapsedRealtime()
    val tgt = cam.target
    if (tgt != null && !fillLast[0].isNaN()) {
        val movedPx = kotlin.math.hypot(
            (tgt.latitude - fillLast[0]) * 111_320.0,
            (tgt.longitude - fillLast[1]) * 111_320.0 * kotlin.math.cos(Math.toRadians(tgt.latitude)),
        ) / map.projection.getMetersPerPixelAtLatitude(tgt.latitude)
        val dz = kotlin.math.abs(cam.zoom - fillLast[2])
        if (now - fillLastAt[0] < 2_500L || (movedPx < map.width / 5f && dz < 0.4)) return
    }
    if (tgt != null) { fillLast[0] = tgt.latitude; fillLast[1] = tgt.longitude; fillLast[2] = cam.zoom; fillLastAt[0] = now }
    val openLayers = style.layers.map { it.id }.filter { it.startsWith("map-places-") && !it.startsWith("map-places-dots-") } // icons
    if (openLayers.isEmpty() || map.cameraPosition.zoom < 12.0) {
        if (osmPoiExclude.isNotEmpty() && style.sources.none { it.id.startsWith("map-places-src-") }) {
            osmPoiExclude = emptyList(); applyPoiTierFilters(style, lastPoiFuelOnly ?: false)
        }
        return
    }
    val poiLayers = OSM_POI_LAYERS.filter { style.getLayer(it) != null }
    if (poiLayers.isEmpty()) return
    val box = RectF(0f, 0f, map.width, map.height)
    // VIEWPORT ONLY, and only what is DRAWN (2026-09-16). The first cut asked querySourceFeatures
    // for every feature in every loaded tile on both sources, which marshals thousands of features
    // across JNI and stalled the main thread up to 169 ms per settle in downtown Davis (measured:
    // 47 map frames over 33 ms in a pan-and-zoom sequence there, 8 over farmland). Rendered queries
    // return what is on screen, and an OSM point already excluded is no longer drawn, so it is
    // never tested again.
    val osm = runCatching { map.queryRenderedFeatures(box, *poiLayers.toTypedArray()) }.getOrNull().orEmpty()
    if (osm.isEmpty()) return
    val open = HashMap<String, ArrayList<LatLng>>()
    // With OSM's businesses shown (osmBusinessesOn), every open icon can twin one, so the open side
    // is the whole icon set; otherwise only the groups an OSM non-business point can match.
    val nonBusiness = Expression.`in`(Expression.get("group"), Expression.literal(OPEN_NONBUSINESS_GROUPS))
    val openRendered = if (osmBusinessesOn && !osmHideBusiness) {
        runCatching { map.queryRenderedFeatures(box, *openLayers.toTypedArray()) }.getOrNull()
    } else {
        runCatching { map.queryRenderedFeatures(box, nonBusiness, *openLayers.toTypedArray()) }.getOrNull()
    }
    openRendered?.forEach { f ->
        val pt = f.geometry() as? Point ?: return@forEach
        val n = f.getStringProperty("name") ?: return@forEach
        open.getOrPut(fillKey(n)) { ArrayList() } += LatLng(pt.latitude(), pt.longitude())
    }
    if (open.isEmpty()) return
    val already = osmPoiExclude.toHashSet()
    val add = LinkedHashSet<String>()
    osm.forEach { f ->
        val pt = f.geometry() as? Point ?: return@forEach
        val n = f.getStringProperty("name") ?: return@forEach
        if (n in already) return@forEach
        val ll = LatLng(pt.latitude(), pt.longitude())
        val keys = sequenceOf(n, f.getStringProperty("name:latin"), f.getStringProperty("name_en")).filterNotNull().map(::fillKey).distinct()
        // A place that covers ground (a golf course, a park, a campus) has its OSM point at the
        // middle of its outline and its open-data point at the clubhouse or the gate, hundreds of
        // meters apart: the same name within OSM_AREA_TWIN_M is still one place.
        val reach = if (f.getStringProperty("class") in OSM_AREA_CLASSES) OSM_AREA_TWIN_M else 80.0
        if (keys.any { k -> open[k]?.any { it.distanceTo(ll) < reach } == true }) add += n
    }
    // GROW-ONLY within a source set (the overlay effect resets it). Every setFilter makes MapLibre
    // re-lay the whole poi source, so the filter changes only when something new turns up, never
    // just because the camera moved and a different set of names is in view.
    if (add.isEmpty()) return
    osmPoiExclude = (osmPoiExclude + add).takeLast(OSM_EXCLUDE_MAX)
    applyPoiTierFilters(style, lastPoiFuelOnly ?: false)
}

internal val OSM_POI_LAYERS = listOf("poi_r1", "poi_r7", "poi_r20")

// Basemap point classes that stand for an AREA, and how far such a point may sit from the open
// place of the same name and still be it.
private val OSM_AREA_CLASSES = setOf("golf", "park", "stadium", "cemetery", "zoo", "college", "school", "hospital", "campsite", "garden")
private const val OSM_AREA_TWIN_M = 1500.0

// OSM classes that are BUSINESSES (the style's food/shop/lodging/fuel groups plus the commercial
// health and money classes). Under the open places layer these stay hidden outright, the way all
// OSM places did before 2026-09-15: Overture, AllThePlaces and (in Both) Google cover businesses
// far better than OSM, and deduping them by name at runtime was the settle-time stall. What OSM
// keeps drawing is everything else - museums, attractions, parks, schools, civic buildings,
// places of worship, transit - which is where OSM is the better, sometimes the only, source.
private val OSM_BUSINESS_CLASSES = arrayOf(
    "restaurant", "fast_food", "cafe", "bar", "pub", "food_court", "ice_cream", "bakery", "food", "beer", "deli", "confectionery",
    "shop", "grocery", "supermarket", "convenience", "clothing_store", "mall", "department_store", "jewelry", "gift", "books",
    "furniture", "hardware", "florist", "mobile_phone", "optician", "hairdresser", "laundry", "butcher", "greengrocer",
    "marketplace", "car", "bicycle", "outdoor", "chemist", "shoes", "toys", "alcohol_shop", "car_repair", "beauty",
    "lodging", "fuel", "pharmacy", "doctors", "dentist", "veterinary", "clinic", "bank", "atm", "fitness_centre",
)

// Icon groups of the open places that CAN twin an OSM non-business point (the open side of the
// small runtime dedupe that remains).
private val OPEN_NONBUSINESS_GROUPS = arrayOf("culture", "civic", "edu", "sport", "health", "park", "default")
internal var osmHideBusiness = false

/** The covering places archive is a ONE-SET bake (its tiles carry OSM's parks, temples, schools and
 *  museums, ranked and budgeted with the shops): the basemap's own copy of those points (Liberty's
 *  poi_r*) hides outright. In Shinjuku those layers were half the frame cost of a pan on a 4a. */
internal var osmOneSet = false
internal var osmBusinessesOn = false // the "OpenStreetMap shops too" setting, read by osmFillIn
internal var ambientClosedNow: List<MapMarker> = emptyList() // latest composition's ambientClosed, read by the twin pass
internal var openPlaceClosedCb: (String) -> Unit = {}
internal val fillLast = doubleArrayOf(Double.NaN, Double.NaN, Double.NaN) // lat, lng, zoom of the last fill-in pass
private val fillLastAt = longArrayOf(0L)
private const val OSM_EXCLUDE_MAX = 1500
private fun fillKey(n: String): String =
    n.lowercase().replace(NAME_PUNCT, " ").split(NAME_SPACES).filter { it.length > 1 }.take(2).joinToString(" ")

/** Two business names for the same place, allowing for the usual drift between sources
 *  ("Panera Bread" vs "Panera", "Joe's Cafe" vs "Joes Cafe"): they share as many words as the
 *  shorter name has, capped at two. Mirrors MapViewModel.nameAgrees. */
// Compiled ONCE. Building a Regex per call put Pattern.compile on the main thread for every
// basemap POI in the loaded tiles (thousands in a dense city), and the OSM fill-in's idle pass
// hung the map for seconds on a San Francisco view (ANR, 2026-09-16).
private val NAME_PUNCT = Regex("[^\\p{L}\\p{N} ]")
private val NAME_SPACES = Regex("\\s+")

/** The shared same-business rule (`core/util/PlaceNames`): the old two-shared-words test read
 *  "Russell Park Apartments" and "Orchard Park Apartments" as one place and hid the open twin. */
private fun namesAgree(a: String, b: String): Boolean = com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.agree(a, b)

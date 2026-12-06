package com.lampp.nmaxconnect.feature.map.core.data.transit

import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * **Transitous** (transitous.org) - the community-run, keyless public-transit API over the world's
 * open GTFS feeds (MOTIS server). Map reads two things from it, both for drawing the map: the
 * transit stops in the view ([stopsInBox]) and the rail lines with their own colors ([linesInBox]).
 * The User-Agent identifies the app per the Transitous fair-use policy.
 */
object Transitous {
    // The community instance. A self-hosted MOTIS is a drop-in swap if Map ever outgrows fair use.
    const val BASE = "https://api.transitous.org"

    // Single-sourced: Transitous is community infrastructure under fair use, so its contact string
    // must not drift from the app's real version the way the Overpass/Nominatim copies had.
    private val UA: String get() = com.lampp.nmaxconnect.feature.map.core.MapConfig.MAP_UA
    private val json = Json { ignoreUnknownKeys = true }

    // --- wire DTOs (only the fields Map reads) --------------------------------------------------

    @Serializable
    data class MapStop(
        val name: String = "",
        val stopId: String = "",
        val parentId: String? = null,
        val lat: Double = 0.0,
        val lon: Double = 0.0,
        // What stops here ("BUS", "SUBWAY", "TRAM", "REGIONAL_RAIL", ...), as the service names them.
        val modes: List<String> = emptyList(),
        // Same-named directional siblings folded into this icon (never on the wire - filled by
        // mergeDirectionalPairs).
        val siblingIds: List<String> = emptyList(),
    )

    // --- API --------------------------------------------------------------------------------------

    /** All transit stops inside the bbox. Null on FAILURE (network/decode) vs empty on a clean
     *  "no stops here" - callers area-cache success only, like the traffic-controls layer. */
    fun stopsInBox(http: OkHttpClient, south: Double, west: Double, north: Double, east: Double): List<MapStop>? {
        val body = get(http, "$BASE/api/v1/map/stops?min=$south,$west&max=$north,$east") ?: return null
        return runCatching { json.decodeFromString<List<MapStop>>(body) }.getOrNull()
    }

    /** Which of the three kinds the map lets a rider pick a stop or a line belongs to. */
    enum class Kind { BUS, METRO, TRAIN }

    /** The kind a service mode name is: metro covers subway, tram, light rail, funicular and
     *  cable car; train every kind of rail; everything on a road is a bus. Null for boats and air. */
    fun kindOf(mode: String): Kind? = when {
        mode == "SUBWAY" || mode == "METRO" || mode == "TRAM" || mode == "FUNICULAR" || mode == "CABLE_CAR" || mode == "AERIAL_LIFT" -> Kind.METRO
        mode.contains("RAIL") || mode == "SUBURBAN" || mode == "LONG_DISTANCE" || mode == "TRANSIT" -> Kind.TRAIN
        mode == "BUS" || mode == "COACH" || mode == "ODM" || mode == "FLEX" -> Kind.BUS
        else -> null
    }

    /** One stretch of track with the colors of the lines that run on it. */
    data class MapLine(
        val points: List<LatLng>,
        val colors: List<String>,
        val kind: Kind,
        /** The metro lines on this stretch as (short name, "#rrggbb"), sorted the way a station
         *  sign lists them (numbers, then letters). Empty for trains. */
        val labels: List<Pair<String, String>> = emptyList(),
    )

    @Serializable private data class RoutesReply(val routes: List<RouteDto> = emptyList(), val polylines: List<PolyDto> = emptyList())

    // pathSource: where the route's drawn path came from. "NONE" is a straight line from stop to stop.
    @Serializable private data class RouteDto(val mode: String = "", val transitRoutes: List<RouteNameDto> = emptyList(), val pathSource: String? = null)

    @Serializable private data class RouteNameDto(val color: String? = null, val shortName: String? = null)

    @Serializable private data class PolyDto(val polyline: EncodedDto = EncodedDto(), val routeIndexes: List<Int> = emptyList())

    @Serializable private data class EncodedDto(val points: String = "", val precision: Int = 6)

    /**
     * The rail lines in a box, each stretch with its lines' own colors (discussion #648): the
     * service's `map/routes`, which answers every route's shape in the box. Buses, coaches and
     * boats are dropped here (most of the answer); what is left is metro and train track,
     * thinned to [LINE_SIMPLIFY_M]. [zoom] is the service's own filter: under about 9 it sends
     * long-distance rail only, which keeps a wide view's answer small. Null on any failure.
     * The endpoint is marked experimental upstream, so a changed shape reads as "no lines" and
     * the map keeps its plain rail highlight.
     */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    fun linesInBox(http: OkHttpClient, south: Double, west: Double, north: Double, east: Double, zoom: Int): List<MapLine>? = runCatching {
        http.newCall(Request.Builder().url("$BASE/api/experimental/map/routes?min=$south,$west&max=$north,$east&zoom=$zoom").header("User-Agent", UA).build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body
            // Read as a stream: a city's answer is tens of megabytes of text once unpacked.
            linesOf(json.decodeFromStream(RoutesReply.serializer(), body.byteStream()))
        }
    }.getOrNull()

    /** Public for the parser test. */
    fun parseLines(text: String): List<MapLine> = runCatching {
        linesOf(json.decodeFromString(RoutesReply.serializer(), text))
    }.getOrDefault(emptyList())

    private fun linesOf(reply: RoutesReply): List<MapLine> {
        val out = ArrayList<MapLine>()
        for (p in reply.polylines) {
            val routes = p.routeIndexes.mapNotNull { reply.routes.getOrNull(it) }
            val rail = routes.filter { kindOf(it.mode).let { k -> k == Kind.METRO || k == Kind.TRAIN } }
            if (rail.isEmpty()) continue
            val kind = if (rail.any { kindOf(it.mode) == Kind.METRO }) Kind.METRO else Kind.TRAIN
            val colors = rail.mapNotNull { r ->
                r.transitRoutes.firstOrNull()?.color?.trim()?.lowercase()?.takeIf { c ->
                    c.length == 6 && c.all {
                        it in '0'..'9' || it in 'a'..'f'
                    }
                }
            }
                .distinct().take(MAX_LINE_COLORS).map { "#$it" }
            // Line letters for the metro stretches (#648: same-color lines like the M and F could
            // not be told apart; shared colors are one strand, so only a name tells them apart).
            val labels = rail.filter { kindOf(it.mode) == Kind.METRO }.mapNotNull { r ->
                val t = r.transitRoutes.firstOrNull() ?: return@mapNotNull null
                val name = t.shortName?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_LABEL_CHARS } ?: return@mapNotNull null
                val c = t.color?.trim()?.lowercase()?.takeIf { c -> c.length == 6 && c.all { it in '0'..'9' || it in 'a'..'f' } }
                name to (if (c != null) "#$c" else "#9AA0A6")
            }.distinctBy { it.first }
                // An express variant ("6X", "FX") is the same line as its base: list the base once.
                .let { all ->
                    val names = all.map {
                        it.first
                    }.toSet(); all.filterNot { it.first.length > 1 && it.first.endsWith("X") && it.first.dropLast(1) in names }
                }
                .sortedWith(compareBy<Pair<String, String>>({ it.first.toIntOrNull() == null }, { it.first.toIntOrNull() ?: 0 }, { it.first }))
                .take(MAX_LABELS)
            val pts = runCatching {
                com.lampp.nmaxconnect.feature.map.core.data.google.PolylineCodec.decode(p.polyline.points, p.polyline.precision)
            }.getOrNull() ?: continue
            if (pts.size < 2) continue
            // A feed with no shapes gives a straight chord from stop to stop. Between two subway
            // stations that is close enough; between two cities it is a ruler line across the
            // map (a first look at Manhattan was a fan of them), so sparse long ones are left out.
            // A shape can also be dense through the city and one ruler jump out to the suburbs,
            // which the average hides (discussion #648: commuter rail drew straight lines out of
            // Manhattan). Cut it at every gap over CHORD_SPLIT_M and judge each run on its own.
            // The spacing test is for trains, and for a metro stretch the service has no path
            // for. The service answers one polyline per pair of stops, so straight metro track
            // between two stations is two points, the same as a chord. Dropping it leaves a hole:
            // the plain highlight is hidden for the whole kind while colored lines are in view.
            val spacingTest = kind == Kind.TRAIN || rail.all { it.pathSource == PATH_NONE }
            var run = ArrayList<LatLng>()
            fun flush() {
                if (run.size >= 2) {
                    var len = 0.0
                    for (i in 1 until run.size) len += distM(run[i - 1].lat, run[i - 1].lng, run[i].lat, run[i].lng)
                    if (!spacingTest || len / (run.size - 1) <= CHORD_MAX_M) out += MapLine(simplify(run, LINE_SIMPLIFY_M), colors, kind, labels)
                }
                run = ArrayList()
            }
            for (i in pts.indices) {
                if (i > 0 && distM(pts[i - 1].lat, pts[i - 1].lng, pts[i].lat, pts[i].lng) > CHORD_SPLIT_M) flush()
                run.add(pts[i])
            }
            flush()
        }
        return out
    }

    const val MAX_LINE_COLORS = 4

    /** Line letters shown per stretch, and the longest short name that counts as a letter. */
    const val MAX_LABELS = 6
    private const val MAX_LABEL_CHARS = 3
    private const val LINE_SIMPLIFY_M = 4.0

    /** Average spacing of a shape's points above which it is a chord, not a drawn track. Applied
     *  to trains, and to a metro stretch whose routes all report [PATH_NONE]. */
    private const val CHORD_MAX_M = 700.0

    /** The service's `pathSource` for a route with no path: straight lines from stop to stop. */
    private const val PATH_NONE = "NONE"

    /** A single gap this long between two points of a shape is a chord: the shape is cut there.
     *  Above a long bridge's one straight hop (2 to 2.5 km over the East River: at 2 km the subway
     *  lines stopped at the water, #648), far below a ruler line between towns (15 km and more). */
    private const val CHORD_SPLIT_M = 4000.0

    /** Douglas-Peucker: drops points that sit within [tolM] of the line through their neighbors. */
    internal fun simplify(pts: List<LatLng>, tolM: Double): List<LatLng> {
        if (pts.size <= 2) return pts
        val keep = BooleanArray(pts.size); keep[0] = true; keep[pts.lastIndex] = true
        val stack = ArrayDeque<Pair<Int, Int>>(); stack.addLast(0 to pts.lastIndex)
        val k = Math.cos(Math.toRadians(pts[0].lat))
        fun off(p: LatLng, a: LatLng, b: LatLng): Double {
            val ax = (a.lng - p.lng) * k * 111_320.0; val ay = (a.lat - p.lat) * 111_320.0
            val bx = (b.lng - p.lng) * k * 111_320.0; val by = (b.lat - p.lat) * 111_320.0
            val dx = bx - ax; val dy = by - ay; val l2 = dx * dx + dy * dy
            val t = if (l2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / l2).coerceIn(0.0, 1.0)
            return Math.hypot(ax + t * dx, ay + t * dy)
        }
        while (stack.isNotEmpty()) {
            val (i, j) = stack.removeLast()
            var worst = -1; var worstD = tolM
            for (m in i + 1 until j) { val d = off(pts[m], pts[i], pts[j]); if (d > worstD) { worstD = d; worst = m } }
            if (worst >= 0) { keep[worst] = true; stack.addLast(i to worst); stack.addLast(worst to j) }
        }
        return pts.filterIndexed { idx, _ -> keep[idx] }
    }

    /** Fold same-named stops within [radiusM] into ONE map icon at the cluster midpoint, carrying
     *  the rest as [MapStop.siblingIds] - the two curbs of a directional pair become one stop like
     *  Google's POI. Distinct names
     *  (a "NB Station"/"SB Station" pair) and far-apart same names both stay separate. */
    fun mergeDirectionalPairs(stops: List<MapStop>, radiusM: Double = PAIR_MERGE_M): List<MapStop> =
        mergeColocated(stops).groupBy { stopKey(it.name) }.flatMap { (_, group) ->
            if (group.size < 2) return@flatMap group
            val clusters = mutableListOf<MutableList<MapStop>>()
            for (st in group) {
                val home = clusters.firstOrNull { cl ->
                    cl.any { distM(it.lat, it.lon, st.lat, st.lon) < radiusM }
                }
                if (home != null) home.add(st) else clusters.add(mutableListOf(st))
            }
            clusters.map { cl ->
                if (cl.size == 1) cl.first()
                else cl.first().copy(
                    name = displayName(cl.map { it.name }),
                    lat = cl.sumOf { it.lat } / cl.size,
                    lon = cl.sumOf { it.lon } / cl.size,
                    siblingIds = (cl.drop(1).map { it.stopId } + cl.flatMap { it.siblingIds }).distinct(),
                )
            }
        }.map { if (it.name == it.name.uppercase() && it.name.any(Char::isLetter)) it.copy(name = displayName(listOf(it.name))) else it }

    /**
     * ONE PHYSICAL STOP, SEVERAL FEEDS (2026-09-22, user: "bus icons right next to each other on the
     * same side of the same block" in Midtown). MTA publishes a GTFS feed per borough plus MTA Bus
     * Company, and a Manhattan corner served by an express route appears in two or three of them at
     * the SAME coordinate; NY Waterway lists it again under "E 42nd St & Madison Ave", and Times
     * Square is four subway stations on one point. Stops within [COLOCATED_M] fold whatever their
     * names (132 stops around Bryant Park, 107 pairs within 30 m). The radius stays tiny on purpose:
     * a BRT's NB and SB platforms ~11 m apart are separate stops with separate names.
     */
    fun mergeColocated(stops: List<MapStop>): List<MapStop> {
        val clusters = mutableListOf<MutableList<MapStop>>()
        for (st in stops) {
            val home = clusters.firstOrNull { cl -> cl.any { distM(it.lat, it.lon, st.lat, st.lon) < COLOCATED_M } }
            if (home != null) home.add(st) else clusters.add(mutableListOf(st))
        }
        return clusters.map { cl ->
            if (cl.size == 1) cl.first()
            else cl.first().copy(
                name = displayName(cl.map { it.name }),
                siblingIds = (cl.drop(1).map { it.stopId } + cl.flatMap { it.siblingIds }).distinct(),
            )
        }
    }

    /** The comparison key for a stop name: case, "42nd" / "42", "&" / "/" / "at", street-type and
     *  compass abbreviations, and the ORDER of the two cross streets all stop mattering, so
     *  "E 42nd St & Madison Ave" and "MADISON AV/E 42 ST" are one corner. Direction suffixes
     *  ("NB", "SB") are kept, so a directional pair with distinct names stays two stops. */
    fun stopKey(name: String): String {
        var s = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFKD).replace(MARKS, "").lowercase()
        s = s.replace(JOINERS, "/")
        s = s.replace(ORDINAL, "$1")
        return s.split('/').map { part ->
            part.replace(NON_WORD, " ").split(SPACES).filter { it.isNotEmpty() }
                .joinToString(" ") { STOP_ABBREV[it] ?: it }
        }.filter { it.isNotEmpty() }.sorted().joinToString("|")
    }

    private val MARKS = Regex("\\p{M}+")
    private val JOINERS = Regex("\\s*(&|@|/|\\+)\\s*|\\s+(and|at)\\s+")
    private val ORDINAL = Regex("\\b(\\d+)(st|nd|rd|th)\\b")
    private val NON_WORD = Regex("[^\\p{L}\\p{N} ]")
    private val SPACES = Regex("\\s+")
    private val AFTER_SLASH = Regex("/(\\p{Ll})")
    private val STOP_ABBREV = mapOf(
        "street" to "st", "avenue" to "av", "ave" to "av", "boulevard" to "blvd", "road" to "rd", "place" to "pl",
        "drive" to "dr", "parkway" to "pkwy", "square" to "sq", "east" to "e", "west" to "w", "north" to "n", "south" to "s",
    )

    /** The name to show for a merged stop: a mixed-case name when any feed has one (the MTA's bus
     *  feeds are ALL CAPS), else the first name in title case ("W 42 ST/5 AV" -> "W 42 St/5 Av"). */
    fun displayName(names: List<String>): String {
        val mixed = names.firstOrNull { n -> n != n.uppercase() && n.any(Char::isLetter) }
        if (mixed != null) return mixed
        val n = names.first()
        return n.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.titlecase() } }
            .replace(AFTER_SLASH) { "/" + it.groupValues[1].uppercase() }
    }

    private const val PAIR_MERGE_M = 160.0
    private const val COLOCATED_M = 3.0

    // --- helpers ----------------------------------------------------------------------------------

    /** Names in the app's language where the feed has them (issue #674): the service takes a bare
     *  language code and falls back to the feed's own names for one it does not have. Without it
     *  a Tokyo rail stop reads "新宿 Shinjuku" in every language. */
    internal fun withLanguage(url: String, locale: Locale = Locale.getDefault()): String {
        val lang = when (val l = locale.language.lowercase(Locale.ROOT)) { "iw" -> "he"; "in" -> "id"; "ji" -> "yi"; else -> l }
        if (lang.length !in 2..3 || "language=" in url) return url
        return url + (if ('?' in url) "&" else "?") + "language=" + lang
    }

    private fun get(http: OkHttpClient, url: String): String? = runCatching {
        http.newCall(Request.Builder().url(withLanguage(url)).header("User-Agent", UA).build()).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body?.string()
        }
    }.getOrNull()

    private fun distM(aLat: Double, aLng: Double, bLat: Double, bLng: Double): Double {
        val mPerLng = 111_320.0 * Math.cos(Math.toRadians(aLat))
        val dx = (aLng - bLng) * mPerLng
        val dy = (aLat - bLat) * 111_320.0
        return Math.sqrt(dx * dx + dy * dy)
    }
}

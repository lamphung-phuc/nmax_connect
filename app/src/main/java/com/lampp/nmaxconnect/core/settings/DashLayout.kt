package com.lampp.nmaxconnect.core.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** Cards drawn on the streamed map, each placeable in the dash editor. */
enum class DashItem { TURN, TRIP, STATS, TRAFFIC, SPEED, LIMIT, ALERTS, LANES } // editor chips in this order

// Layouts saved up to 1.6.15 name the speed limit card (removed: no maintained limit source); an unknown
// enum fails the whole decode, so drop it as a set element or map key before decoding. Braces are escaped:
// Android's ICU regex rejects a bare }.
private val REMOVED_ITEM = Regex("""(?<=[\[\{,])"SPEED_LIMIT"(:(\{[^\}]*\}|[-+0-9.eE]+))?,?""")
private val TRAILING_COMMA = Regex(""",(?=[\]\}])""")

internal fun dropRemovedItems(text: String) = text.replace(REMOVED_ITEM, "").replace(TRAILING_COMMA, "")

/** Which way the traffic card's trip bar runs: left to right, or bottom to top. */
enum class BarDirection { HORIZONTAL, VERTICAL }

/** Which bottom corner of the turn card the "Then" tab hangs from. */
enum class ThenSide { LEFT, RIGHT }

/** Waze's merged speed card: the corner the GPS speed dial sits in, the limit sign overlapping it diagonally across. */
enum class SpeedCorner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

/** What the trip card can show: time left, distance left, arrival time. */
enum class TripPart { TIME, DISTANCE, ARRIVAL }

/** Bike stats the stats card can show. */
enum class DashStat { AIR, COOLANT, BATTERY, FUEL }

/** How the stats card lays out its values: one row, one column, or two columns. */
enum class StatLayout { ROW, COLUMN, GRID }

/** The tachometer's look; mock: docs/plans/tach-designs.html. */
enum class TachStyle { L_BAR, ARC, WINGS, RAMP, STRIP }

/** A map window in frame px of the 480×234 dash, above the road bar. */
data class TachWindow(val x: Float, val y: Float, val w: Float, val h: Float)

/** Where the map shows through the gauge; null: none, the gauge fills the frame above the road bar (no cards). */
val TachStyle.window: TachWindow?
    get() = when (this) {
        TachStyle.L_BAR -> TachWindow(30f, 38f, 378f, 149f)
        TachStyle.ARC -> TachWindow(170f, 0f, 310f, 187f)
        TachStyle.WINGS -> TachWindow(52f, 0f, 376f, 187f)
        TachStyle.RAMP -> null
        TachStyle.STRIP -> TachWindow(0f, 0f, 480f, 160f)
    }

/** A dash card's centre as a fraction of the frame's width and height (0 and 1 hug the edges). */
@Serializable
data class DashSpot(val x: Float, val y: Float)

/**
 * Everything the rider chooses about the dash: which cards, where, how big, and the stats card's contents. A card
 * missing from [spots] or [scales] sits at its default spot and size (DashHud). The defaults are the Standard layout.
 */
@Serializable
data class DashLayout(
    val shown: Set<DashItem> = DashItem.entries.toSet(),
    val spots: Map<DashItem, DashSpot> = emptyMap(),
    val scales: Map<DashItem, Float> = emptyMap(),
    val statItems: Set<DashStat> = DashStat.entries.toSet(),
    val statUnits: Boolean = true,
    val statLayout: StatLayout = StatLayout.GRID,
    val trafficBar: BarDirection = BarDirection.HORIZONTAL,
    val turnThen: Boolean = true,
    val turnThenSide: ThenSide = ThenSide.RIGHT,
    val tripParts: Set<TripPart> = TripPart.entries.toSet(),
    /** Waze cards only: the limit sign is drawn on the speed card, the dial in this corner (Waze's own: bottom left). */
    val speedCorner: SpeedCorner = SpeedCorner.BOTTOM_LEFT,
    /** Map base, map details, card colours and zoom buttons, kept per layout. */
    val look: DashLook = DashLook(),
    /** Where the rider's arrow sits; the map follows it there, so it can sit clear of the cards. */
    val puck: DashSpot = PUCK_CENTRE,
    /** Tachometer mode: RPM gauge on the left and top, 3 bike stats on the right, map and turn card in the window. */
    val tachometer: Boolean = false,
    val tachStyle: TachStyle = TachStyle.L_BAR,
)

val PUCK_CENTRE = DashSpot(0.5f, 0.5f)

private const val FRAME_W = 480f
private const val FRAME_H = 234f

/** How far the rider's arrow may go from the frame's edges, as a fraction of its width and height. */
const val PUCK_EDGE = 0.1f

/**
 * The layout the dash actually wears: in tachometer mode the gauge goes over the rider's own layout, the arrow keeps
 * its place inside the map window and +/- leave the left (under the gauge, but for the strip). Apply once: the arrow
 * moves each time.
 */
fun DashLayout.forDash(): DashLayout = if (!tachometer) {
    this
} else {
    val win = tachStyle.window
    val leftFree = tachStyle == TachStyle.STRIP
    copy(
        puck = win?.let { DashSpot((it.x + puck.x * it.w) / FRAME_W, (it.y + puck.y * it.h) / FRAME_H) } ?: puck,
        look = if (look.zoomButtons == DashZoomButtons.LEFT && !leftFree) look.copy(zoomButtons = DashZoomButtons.MIDDLE) else look,
    )
}

/**
 * Where the rider's arrow goes in the layout for [spot], a spot on the dash as [forDash] wears it (the editor drags the
 * arrow on the dash): back out of the tachometer's map window, kept off its edges.
 */
fun DashLayout.puckFromDash(spot: DashSpot): DashSpot {
    val win = tachStyle.window.takeIf { tachometer } ?: return spot
    return DashSpot(
        ((spot.x * FRAME_W - win.x) / win.w).coerceIn(PUCK_EDGE, 1 - PUCK_EDGE),
        ((spot.y * FRAME_H - win.y) / win.h).coerceIn(PUCK_EDGE, 1 - PUCK_EDGE),
    )
}

/** This layout wearing [other]'s gauge (on or off, and its style): picked on its own, apart from the cards. */
fun DashLayout.withGaugeOf(other: DashLayout) = copy(tachometer = other.tachometer, tachStyle = other.tachStyle)

/** A layout the rider saved under a name; [waze]: saved for the Waze dash, listed only there. */
@Serializable
data class SavedDashLayout(val id: String, val name: String, val layout: DashLayout, val waze: Boolean = false)

/** Templates whose dash bottom bar already shows the arrival time (+/- not at the left edge) leave it off the trip card. */
private val NO_ARRIVAL = setOf(TripPart.TIME, TripPart.DISTANCE)

/** Waze's dash layouts (the owner's own, 2026-11-15): Waze gives no traffic, so no traffic card. */
object DashPresets {
    val CITY_RIDE = DashLayout(
        shown = setOf(DashItem.TURN, DashItem.SPEED, DashItem.LIMIT, DashItem.TRIP, DashItem.ALERTS),
        spots = mapOf(
            DashItem.TURN to DashSpot(0.20416667f, 0.11111111f),
            DashItem.TRIP to DashSpot(0.12916666f, 0.71743405f),
            DashItem.SPEED to DashSpot(0.06208333f, 0.47302526f),
            DashItem.STATS to DashSpot(0.90610415f, 0.6998291f),
            DashItem.ALERTS to DashSpot(0.90592194f, 0.11131896f),
            DashItem.LANES to DashSpot(0.90625f, 0.3087561f),
        ),
        scales = mapOf(
            DashItem.TURN to 1.2f,
            DashItem.TRIP to 1.0f,
            DashItem.SPEED to 1.0f,
            DashItem.STATS to 0.74f,
            DashItem.ALERTS to 0.7349547f,
            DashItem.LANES to 0.82f,
        ),
        statUnits = false,
        turnThenSide = ThenSide.LEFT,
        tripParts = NO_ARRIVAL,
        look = DashLook(zoomButtons = DashZoomButtons.OFF),
        puck = DashSpot(0.68235296f, 0.7153037f),
    )

    val STANDARD = DashLayout(
        shown = setOf(DashItem.TURN, DashItem.SPEED, DashItem.LIMIT, DashItem.TRIP, DashItem.STATS, DashItem.ALERTS, DashItem.LANES),
        spots = mapOf(
            DashItem.TURN to DashSpot(0.20416667f, 0.11111111f),
            DashItem.TRIP to DashSpot(0.117083326f, 0.69743586f),
            DashItem.SPEED to DashSpot(0.94329166f, 0.47824085f),
            DashItem.STATS to DashSpot(0.90610415f, 0.6998291f),
            DashItem.ALERTS to DashSpot(0.90592194f, 0.088189706f),
            DashItem.LANES to DashSpot(0.90625f, 0.3087561f),
        ),
        scales = mapOf(
            DashItem.TURN to 1.0f,
            DashItem.TRIP to 0.9f,
            DashItem.SPEED to 0.9f,
            DashItem.STATS to 0.74f,
            DashItem.ALERTS to 0.7349547f,
            DashItem.LANES to 0.82f,
        ),
        statUnits = false,
        turnThen = false,
        turnThenSide = ThenSide.LEFT,
        look = DashLook(zoomButtons = DashZoomButtons.LEFT),
        puck = DashSpot(0.5201051f, 0.69652134f),
    )

    val CLASSIC = DashLayout(
        shown = setOf(DashItem.TURN, DashItem.SPEED, DashItem.LIMIT, DashItem.TRIP, DashItem.STATS, DashItem.ALERTS, DashItem.LANES),
        spots = mapOf(
            DashItem.TURN to DashSpot(0.20416667f, 0.11111111f),
            DashItem.TRIP to DashSpot(0.12916666f, 0.67035604f),
            DashItem.SPEED to DashSpot(0.16952427f, 0.42594728f),
            DashItem.STATS to DashSpot(0.05227083f, 0.39073357f),
            DashItem.ALERTS to DashSpot(0.90592194f, 0.11131896f),
            DashItem.LANES to DashSpot(0.90625f, 0.3087561f),
        ),
        scales = mapOf(
            DashItem.TURN to 1.0f,
            DashItem.TRIP to 1.0f,
            DashItem.SPEED to 1.0f,
            DashItem.STATS to 0.74f,
            DashItem.ALERTS to 0.7349547f,
            DashItem.LANES to 0.82f,
        ),
        statUnits = false,
        statLayout = StatLayout.COLUMN,
        turnThen = false,
        turnThenSide = ThenSide.LEFT,
        tripParts = NO_ARRIVAL,
        look = DashLook(zoomButtons = DashZoomButtons.MIDDLE),
        puck = DashSpot(0.6313396f, 0.716323f),
    )
}

/** Built-in layouts for the OSM and Google Maps dash (the owner's own, 2026-11-15); Waze keeps [DashPresets]. */
object MapDashPresets {
    private val ALL_CARDS = setOf(DashItem.TURN, DashItem.LIMIT, DashItem.TRIP, DashItem.SPEED, DashItem.TRAFFIC)

    val CITY_RIDE = DashLayout(
        shown = ALL_CARDS,
        spots = mapOf(
            DashItem.TURN to DashSpot(0.20416667f, 0.15384616f),
            DashItem.TRIP to DashSpot(0.117083326f, 0.69743586f),
            DashItem.SPEED to DashSpot(0.05708333f, 0.48806986f),
            DashItem.TRAFFIC to DashSpot(0.9706901f, 0.39957264f),
        ),
        scales = mapOf(DashItem.TURN to 1.27f, DashItem.TRIP to 0.9f, DashItem.SPEED to 0.9f, DashItem.TRAFFIC to 1.1187501f),
        trafficBar = BarDirection.VERTICAL,
        turnThenSide = ThenSide.LEFT,
        tripParts = NO_ARRIVAL,
        look = DashLook(zoomButtons = DashZoomButtons.OFF),
        puck = DashSpot(0.7002737f, 0.59532195f),
    )

    val STANDARD = DashLayout(
        shown = ALL_CARDS + DashItem.STATS,
        spots = mapOf(
            DashItem.TURN to DashSpot(0.20416667f, 0.11111111f),
            DashItem.TRIP to DashSpot(0.8829166f, 0.69743586f),
            DashItem.SPEED to DashSpot(0.94291663f, 0.48806983f),
            DashItem.TRAFFIC to DashSpot(0.5f, 0.74358976f),
            DashItem.STATS to DashSpot(0.100833334f, 0.6931624f),
        ),
        scales = mapOf(
            DashItem.TURN to 1.21f, DashItem.TRIP to 0.9f, DashItem.SPEED to 0.9000002f, DashItem.TRAFFIC to 1f,
            DashItem.STATS to 0.8f,
        ),
        statUnits = false,
        turnThen = false,
        turnThenSide = ThenSide.LEFT,
        look = DashLook(zoomButtons = DashZoomButtons.LEFT),
        puck = DashSpot(0.513826f, 0.57485753f),
    )

    val CLASSIC = DashLayout(
        shown = ALL_CARDS + DashItem.STATS,
        spots = mapOf(
            DashItem.TURN to DashSpot(0.21759327f, 0.11755704f),
            DashItem.TRIP to DashSpot(0.117083326f, 0.7240312f),
            DashItem.SPEED to DashSpot(0.17164929f, 0.48806983f),
            DashItem.TRAFFIC to DashSpot(0.97291666f, 0.35897437f),
            DashItem.STATS to DashSpot(0.055833336f, 0.4154203f),
        ),
        scales = mapOf(
            DashItem.TURN to 1.0685614f, DashItem.TRIP to 0.9f, DashItem.SPEED to 0.9000002f, DashItem.TRAFFIC to 1.17f,
            DashItem.STATS to 0.8f,
        ),
        statUnits = false,
        statLayout = StatLayout.COLUMN,
        trafficBar = BarDirection.VERTICAL,
        turnThen = false,
        turnThenSide = ThenSide.LEFT,
        tripParts = NO_ARRIVAL,
        look = DashLook(zoomButtons = DashZoomButtons.MIDDLE),
        puck = DashSpot(0.6573073f, 0.59725446f),
    )
}

/** The streamed map's base: AUTO follows the sun (light by day, dark at night). */
enum class DashMapType { AUTO, LIGHT, DARK, SATELLITE }

/** How the cards are drawn: the app's own cards, or Waze's colours, font, corners and round speedometer. */
enum class DashCardDesign { STANDARD, WAZE }

/** The cards' colours, both from the app's theme: AUTO matches the map (dark cards on a dark or satellite map). */
enum class DashCardStyle { AUTO, LIGHT, DARK }

/**
 * Where the dash draws its +/- zoom buttons, which is the image type every frame is sent as (docs/bike-protocol.md §3,
 * field tests 2026-11-08): LEFT = 3 full map, +/- at the left edge; MIDDLE = 0 navigation, +/- in from the left;
 * OFF = 1 junction view, no +/- and no handlebar zoom (51/52) at all, so the map zooms by speed only.
 */
enum class DashZoomButtons(val imageType: Int) { LEFT(3), MIDDLE(0), OFF(1) }

/** How a layout's dash looks: map base, map details, card colours and zoom buttons. */
@Serializable
data class DashLook(
    val mapType: DashMapType = DashMapType.AUTO,
    val traffic: Boolean = false,
    val cardStyle: DashCardStyle = DashCardStyle.AUTO,
    /** Not saved: follows Settings → Dash map (the Waze map gets Waze's cards), filled in where the look is shown. */
    @Transient val cardDesign: DashCardDesign = DashCardDesign.STANDARD,
    val zoomButtons: DashZoomButtons = DashZoomButtons.LEFT,
    /** Waze dash only: what a double press of the dash's + drops in Waze. */
    val zoomInReport: DashReport = DashReport.NONE,
    /** Waze dash only: what a double press of the dash's − drops in Waze. */
    val zoomOutReport: DashReport = DashReport.NONE,
)

/**
 * A Waze report the dash's +/- drop on a double press: [type] is Waze's RtAlertItem.Type, [icon] the drawable Waze's
 * report menu shows for it (drawn next to the button on the dash).
 */
enum class DashReport(val type: Int, val icon: String?) {
    NONE(-1, null),
    POLICE(1, "icon_report_police"),
    TRAFFIC_JAM(3, "icon_report_traffic"),
    ACCIDENT(2, "icon_report_accident"),
    HAZARD(5, "icon_report_hazard"),
}

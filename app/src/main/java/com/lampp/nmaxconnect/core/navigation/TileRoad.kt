package com.lampp.nmaxconnect.core.navigation

/**
 * A road drawn under the rider, from the OpenMapTiles road layers: [offsetM] from the
 * rider to its line and the line's [bearing] there (0..360, either way along the road), when the geometry was read.
 */
data class TileRoad(
    val roadClass: String,
    val oneway: Boolean,
    val name: String,
    val offsetM: Double = 0.0,
    val bearing: Double? = null,
)

/** Within this of the route's direction (either way), a road line runs along the route rather than across it. */
const val ALONG_ROUTE_DEG = 35.0

/**
 * The named road the rider is riding on: the nearest one whose line runs along the route here ([routeBearing]).
 * Routes can name only the street at each turn (one instruction covered 3.5 km of Đào Tấn → Xuân La as
 * "Đào Tấn"), so the dash's road name comes from the tiles; null when they show nothing named along the route.
 */
fun roadUnderRider(roads: List<TileRoad>, routeBearing: Double?): TileRoad? =
    roads.filter { it.name.isNotBlank() && runsAlong(it, routeBearing) }.minByOrNull { it.offsetM }

private fun runsAlong(road: TileRoad, routeBearing: Double?) =
    routeBearing == null || road.bearing == null || axisAngle(road.bearing, routeBearing) <= ALONG_ROUTE_DEG

/** Angle between two undirected lines, 0..90. */
private fun axisAngle(a: Double, b: Double): Double {
    val d = kotlin.math.abs(a - b) % 180
    return if (d > 90) 180 - d else d
}

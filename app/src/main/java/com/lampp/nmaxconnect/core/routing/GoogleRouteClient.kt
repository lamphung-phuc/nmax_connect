package com.lampp.nmaxconnect.core.routing

import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.navigation.Route
import com.lampp.nmaxconnect.core.navigation.toBikeRoute
import com.lampp.nmaxconnect.feature.map.core.data.CalibrationNeededException
import com.lampp.nmaxconnect.feature.map.core.data.MapDataSource
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.TravelMode
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The dash's motorbike routes: Google's two-wheeler mode through Map's own client, the same routes Map shows
 * (its car route off the expressways when Google doesn't answer). A reroute passes the heading, so it sets off ahead
 * through Valhalla when Google's own start would turn around (MotorbikeReroute).
 */
@Singleton
class GoogleRouteClient @Inject constructor(
    private val map: MapDataSource,
) : RouteApi {
    override val isConfigured = true

    override suspend fun route(from: GeoPoint, to: GeoPoint, headingDeg: Float?): Route =
        fetch {
            map.directions(from.latLng(), to.latLng(), TravelMode.MOTORBIKE, urgent = true, departBearingDeg = headingDeg?.toDouble())
        }.first()

    override suspend fun routes(from: GeoPoint, to: GeoPoint): List<Route> =
        fetch { map.directions(from.latLng(), to.latLng(), TravelMode.MOTORBIKE) }

    /** Map's failures (a moved reply shape included) as the IOException the callers retry on. */
    private suspend fun fetch(call: suspend () -> List<com.lampp.nmaxconnect.feature.map.core.model.Route>): List<Route> {
        val routes = try {
            call()
        } catch (e: CalibrationNeededException) {
            throw IOException("Google's reply changed", e)
        }
        return routes.filter { it.polyline.size >= 2 }.map { it.toBikeRoute() }.ifEmpty { throw IOException("no route") }
    }
}

private fun GeoPoint.latLng() = LatLng(lat, lng)

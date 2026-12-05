package com.lampp.nmaxconnect.core.routing

import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.navigation.Route

/** Motorcycle routing interface implemented by [GoogleRouteClient]. */
interface RouteApi {
    val isConfigured: Boolean

    /** [headingDeg] = current travel direction, so reroutes don't start with a U-turn. */
    suspend fun route(from: GeoPoint, to: GeoPoint, headingDeg: Float? = null): Route

    /** The recommended route first, then up to two alternatives. */
    suspend fun routes(from: GeoPoint, to: GeoPoint): List<Route>
}

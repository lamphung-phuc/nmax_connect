package com.lampp.nmaxconnect.feature.map.core.data

/**
 * Routing preferences the app sets and the engine reads. Kept as a plain holder rather than
 * threaded through every directions() caller (the chooser, the nav session's reroutes and
 * rechecks, the car app) because a preference is a fact about the user, not about one request.
 */
object RoutingPrefs {
    /** The route chooser's sticky avoid toggles (drive only). The NAV SESSION reads these for its
     *  own fetches (reroutes, rechecks, added stops, route naming): they used to call directions()
     *  with the defaults, so a reroute on a drive planned with Avoid tolls could put the tolls
     *  straight back (found 2026-09-16). MapViewModel keeps them in step with the prefs. */
    @Volatile var avoidTolls: Boolean = false

    @Volatile var avoidHighways: Boolean = false

    @Volatile var avoidFerries: Boolean = false
}

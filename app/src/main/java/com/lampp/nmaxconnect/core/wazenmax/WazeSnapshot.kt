package com.lampp.nmaxconnect.core.wazenmax

import android.graphics.Bitmap
import android.os.Bundle
import androidx.core.os.BundleCompat

/**
 * One of Waze's nearest alerts: [type] code (docs/wazemod-integration.md §2), [value] e.g. the new limit for type 8,
 * [icon] Waze's own picture for it (null = ours).
 */
data class WazeAlert(val type: Int, val distanceM: Int, val value: Int = 0, val icon: Bitmap? = null)

/** A slow stretch of the route, [startM] from its start, [level] 1 slower traffic, 2 jam (Google Maps NMAX). */
data class WazeJam(val startM: Int, val lengthM: Int, val level: Int)

/** One lane, left to right: allowed and recommended directions as Waze's bitmask (1 straight, 2 slight left, …, 128 U-turn). */
data class WazeLane(val directions: Int, val recommended: Int = 0)

/** Waze NMAX's navigation snapshot (WazeNav in tools/waze-patch); keys follow Waze Mod's Data API, absent ones keep defaults. */
data class WazeSnapshot(
    val navigating: Boolean = false,
    val speedKmh: Int? = null,
    val turn: Int = 0,
    val thenTurn: Int = 0,
    val turnDistanceM: Int = 0,
    val currentStreet: String = "",
    val nextStreet: String = "",
    val etaClock: String = "",
    val etaMinutes: Int? = null,
    val remainingM: Int? = null,
    /** 0 = unknown. */
    val speedLimit: Int = 0,
    val overspeed: Boolean = false,
    /** Nearest first, at most 3. */
    val alerts: List<WazeAlert> = emptyList(),
    val lanes: List<WazeLane> = emptyList(),
    val avgZone: Boolean = false,
    val avgRemainingM: Int? = null,
    val avgRecommendedKmh: Int? = null,
    /** The route's length and the metres ridden, with its jams, for the trip bar; null when the source has no traffic. */
    val routeM: Int? = null,
    val riddenM: Int = 0,
    val jams: List<WazeJam> = emptyList(),
    /** Not in the Bundle: false while the rider has Waze's map on the phone instead of the dash. */
    val onDash: Boolean = true,
    /** Not in the Bundle: the app's own picture for [turn] (Waze's nav bar icon, Google Maps' notification); null = ours. */
    val turnArrow: Bitmap? = null,
    /** Not in the Bundle: the same for [thenTurn] (Waze only). */
    val thenArrow: Bitmap? = null,
) {
    companion object {
        fun of(b: Bundle) = WazeSnapshot(
            navigating = b.getBoolean("navigating", false),
            speedKmh = b.intOrNull("speed"),
            turn = b.getInt("turn", 0),
            thenTurn = b.getInt("then_turn", 0),
            turnDistanceM = b.getInt("turn_distance_m", 0),
            currentStreet = b.street("current_street"),
            nextStreet = b.street("next_street"),
            etaClock = b.getString("eta_clock").orEmpty(),
            etaMinutes = b.intOrNull("eta_minutes"),
            remainingM = b.intOrNull("remaining_m"),
            speedLimit = b.getInt("speed_limit", 0),
            overspeed = b.getBoolean("overspeed", false),
            alerts = b.bundles("alerts").map {
                WazeAlert(
                    it.getInt("type"),
                    it.getInt("distance_m"),
                    it.getInt("value"),
                    BundleCompat.getParcelable(it, "icon", Bitmap::class.java),
                )
            },
            lanes = b.bundles("lanes").map { WazeLane(it.getInt("directions"), it.getInt("recommended")) },
            avgZone = b.getBoolean("avg_zone", false),
            avgRemainingM = b.intOrNull("avg_remaining_m"),
            avgRecommendedKmh = b.intOrNull("avg_recommended_speed"),
            routeM = b.intOrNull("route_m"),
            riddenM = b.getInt("ridden_m", 0),
            jams = b.bundles("jams").map { WazeJam(it.getInt("start_m"), it.getInt("length_m"), it.getInt("level")) },
        )

        private fun Bundle.intOrNull(key: String) = takeIf { containsKey(key) }?.getInt(key)

        /** Maps' patch before 1.9.1 could pass a cue's icon URL as the road name: blank beats a URL on the dash. */
        private fun Bundle.street(key: String) = getString(key).orEmpty().takeUnless { "://" in it }.orEmpty()

        private fun Bundle.bundles(key: String): List<Bundle> =
            BundleCompat.getParcelableArray(this, key, Bundle::class.java)?.filterIsInstance<Bundle>().orEmpty()
    }
}

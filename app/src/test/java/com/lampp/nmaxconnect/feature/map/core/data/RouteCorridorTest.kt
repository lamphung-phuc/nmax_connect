package com.lampp.nmaxconnect.feature.map.core.data

import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteCorridorTest {
    private fun place(id: String, lat: Double, lng: Double) = Place(id, id, LatLng(lat, lng))

    /** Due north along a meridian, 111 m per 0.001 degrees. */
    private fun north(km: Int) = listOf(LatLng(21.0, 105.8), LatLng(21.0 + km / 111.32, 105.8))

    @Test fun keepsOnlyPlacesNearTheLine() {
        val route = north(3)
        val near = place("near", 21.01, 105.8028) // ~290 m east of the line
        val far = place("far", 21.01, 105.815) // ~1.5 km east of the line
        assertEquals(listOf("near"), RouteCorridor.alongRoute(listOf(far, near), route).map { it.id })
    }

    @Test fun aShortRouteIsOneWindowOnItsMiddle() {
        val windows = RouteCorridor.searchWindows(north(3))
        assertEquals(1, windows.size)
        assertEquals(21.0 + 1.5 / 111.32, windows[0].first.lat, 0.001)
    }

    @Test fun aLongRouteSpreadsWindowsThatCoverIt() {
        val windows = RouteCorridor.searchWindows(north(100))
        assertEquals(4, windows.size)
        assertEquals(windows.sortedBy { it.first.lat }, windows)
        assertTrue(windows.all { it.second > 24_000.0 })
    }
}

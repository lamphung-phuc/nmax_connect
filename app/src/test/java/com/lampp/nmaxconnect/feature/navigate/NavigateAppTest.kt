package com.lampp.nmaxconnect.feature.navigate

import com.lampp.nmaxconnect.core.map.OsmDashCast
import com.lampp.nmaxconnect.core.settings.DashMapSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigateAppTest {
    @Test
    fun `osm shows our map`() {
        assertNull(navigateApp(DashMapSource.OSM))
    }

    @Test
    fun `auto shows our map with app launch buttons`() {
        assertNull(navigateApp(DashMapSource.AUTO))
    }

    @Test
    fun `explicit waze hands over to waze banner`() {
        assertEquals(DashMapSource.WAZE, navigateApp(DashMapSource.WAZE))
    }

    @Test
    fun `explicit google maps hands over to google maps banner`() {
        assertEquals(DashMapSource.GMAPS, navigateApp(DashMapSource.GMAPS))
    }

    @Test
    fun `other patched app pairs waze and google maps`() {
        assertEquals(DashMapSource.GMAPS, otherDashApp(DashMapSource.WAZE))
        assertEquals(DashMapSource.WAZE, otherDashApp(DashMapSource.GMAPS))
    }

    @Test
    fun `osm dash cast starts on dash and toggles`() {
        val cast = OsmDashCast()
        assertFalse(cast.onPhone.value)
        cast.set(true)
        assertTrue(cast.onPhone.value)
        cast.set(false)
        assertFalse(cast.onPhone.value)
    }
}

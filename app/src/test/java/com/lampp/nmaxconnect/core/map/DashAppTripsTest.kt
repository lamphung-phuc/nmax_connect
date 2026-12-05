package com.lampp.nmaxconnect.core.map

import com.lampp.nmaxconnect.core.settings.DashMapSource
import com.lampp.nmaxconnect.feature.map.core.data.MapLink
import com.lampp.nmaxconnect.feature.map.core.data.MapLinkParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DashAppTripsTest {
    @Test
    fun `geo point builds coordinate navigation uri for each dash app`() {
        val link = MapLinkParser.parse("geo:10.77,106.70")!!
        assertEquals("google.navigation:q=10.77,106.7&mode=l", tripUri(DashMapSource.GMAPS, link))
        assertEquals("waze://?ll=10.77,106.7&navigate=yes", tripUri(DashMapSource.WAZE, link))
        assertNull(tripUri(DashMapSource.OSM, link))
        assertNull(tripUri(DashMapSource.AUTO, link))
    }

    @Test
    fun `google place url with coordinates navigates to its point`() {
        val link = MapLinkParser.parse("https://www.google.com/maps/place/Keangnam/@21.01703,105.78391,17z")!!
        assertEquals("google.navigation:q=21.01703,105.78391&mode=l", tripUri(DashMapSource.GMAPS, link))
        assertEquals("waze://?ll=21.01703,105.78391&navigate=yes", tripUri(DashMapSource.WAZE, link))
    }

    @Test
    fun `daddr query builds query navigation uri for each dash app`() {
        val link = MapLinkParser.parse("https://maps.google.com/maps?saddr=10.70,106.60&daddr=Ben+Thanh+Market")!!
        assertEquals("google.navigation:q=Ben%20Thanh%20Market&mode=l", tripUri(DashMapSource.GMAPS, link))
        assertEquals("waze://?q=Ben%20Thanh%20Market&navigate=yes", tripUri(DashMapSource.WAZE, link))
    }

    @Test
    fun `query only link encodes special characters for each dash app`() {
        val link = MapLink(query = "Coffee & Tea")
        assertEquals("google.navigation:q=Coffee%20%26%20Tea&mode=l", tripUri(DashMapSource.GMAPS, link))
        assertEquals("waze://?q=Coffee%20%26%20Tea&navigate=yes", tripUri(DashMapSource.WAZE, link))
    }

    @Test
    fun `street view link returns null`() {
        val pano = MapLinkParser.parse(
            "https://www.google.com/maps/@21.0170,105.7839,3a,75y,90h,90t/data=!3m6!1e1!3m4!1sabcdefghijklmnop!2e0",
        )!!
        assertNull(tripUri(DashMapSource.GMAPS, pano))
        assertNull(tripUri(DashMapSource.WAZE, pano))

        val apiPano = MapLinkParser.parse("https://www.google.com/maps/@?api=1&map_action=pano&viewpoint=21.0170,105.7839")!!
        assertNull(tripUri(DashMapSource.GMAPS, apiPano))
        assertNull(tripUri(DashMapSource.WAZE, apiPano))
    }

    @Test
    fun `empty link returns null`() {
        assertNull(tripUri(DashMapSource.GMAPS, MapLink()))
        assertNull(tripUri(DashMapSource.WAZE, MapLink(query = "   ")))
    }

    @Test
    fun `firstLink extracts url from shared text`() {
        assertEquals(
            "https://maps.app.goo.gl/abc123",
            firstLink("Keangnam Landmark 72\nhttps://maps.app.goo.gl/abc123"),
        )
        assertEquals("geo:10.77,106.70", firstLink("Meet here geo:10.77,106.70"))
        assertNull(firstLink("Just a place name"))
    }
}

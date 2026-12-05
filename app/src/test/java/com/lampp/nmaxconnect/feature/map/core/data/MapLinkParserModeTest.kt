package com.lampp.nmaxconnect.feature.map.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A Google Maps link that names walking, cycling or transit still opens (motorbike) directions. */
class MapLinkParserModeTest {
    @Test
    fun linksNamingOtherModesStillOpenDirections() {
        listOf(
            "google.navigation:q=10.77,106.70&mode=w",
            "https://maps.google.com/maps?saddr=10.70,106.60&daddr=10.77,106.70&dirflg=r",
            "https://www.google.com/maps/dir/?api=1&destination=10.77,106.70&travelmode=bicycling",
            "https://www.google.com/maps/dir/10.70,106.60/10.77,106.70/data=!3m1!4b1!4m2!4m1!3e2",
        ).forEach { url ->
            val link = MapLinkParser.parse(url)!!
            assertTrue(url, link.directions)
            assertEquals(url, 10.77, link.lat!!, 1e-9)
        }
    }
}

package com.lampp.nmaxconnect.core.navigation

import com.lampp.nmaxconnect.feature.map.core.data.ValhallaRouter
import com.lampp.nmaxconnect.feature.map.core.data.google.DirectionsPb
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.TravelMode
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapMotorbikeRequestTest {
    private val a = LatLng(21.0, 105.8)
    private val stop = LatLng(21.01, 105.82)
    private val b = LatLng(21.03, 105.9)

    @Test
    fun `asks for motorcycle with the heading on the start only`() {
        val body = ValhallaRouter.motorbikeRequest(listOf(a, stop, b), alternates = true, bearingDeg = 90.0)
        val locations = body.getValue("locations").jsonArray.map { it.jsonObject }
        val costing = body.getValue("costing_options").jsonObject.getValue("motorcycle").jsonObject

        assertEquals("\"motorcycle\"", body.getValue("costing").toString())
        assertEquals("0.5", costing.getValue("use_highways").toString())
        assertEquals("90", locations[0].getValue("heading").toString())
        assertEquals("\"through\"", locations[1].getValue("type").toString())
        assertFalse("heading" in locations[2])
        assertFalse("a trip with stops is one path", "alternates" in body)
    }

    @Test
    fun `google is asked for its two-wheeler mode and keeps the lines`() {
        val pb = DirectionsPb.build(a, b, TravelMode.MOTORBIKE)

        assertTrue(pb, "!20m5!1e9!2e3!5e2!6b1!8b1!46m1" in pb)
        assertTrue("the !6m block's flag brings the lines", "!13b1!14b1!16b1" in pb)
    }

    @Test
    fun `a car still asks google for driving`() {
        assertTrue("!1e0!2e3!5e2!6b1!14b1" in DirectionsPb.build(a, b, TravelMode.DRIVE))
    }

    @Test
    fun `a direct trip asks for alternates and no heading when planning`() {
        val body = ValhallaRouter.motorbikeRequest(listOf(a, b), alternates = true, bearingDeg = null)

        assertEquals("2", body.getValue("alternates").toString())
        assertFalse("heading" in body.getValue("locations").jsonArray[0].jsonObject)
    }
}

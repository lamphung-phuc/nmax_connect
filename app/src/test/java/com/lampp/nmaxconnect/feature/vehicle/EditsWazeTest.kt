package com.lampp.nmaxconnect.feature.vehicle

import com.lampp.nmaxconnect.core.settings.DashCardDesign
import com.lampp.nmaxconnect.core.settings.DashCardStyle
import com.lampp.nmaxconnect.core.settings.DashLook
import com.lampp.nmaxconnect.core.settings.DashMapSource
import com.lampp.nmaxconnect.core.settings.DashMapType
import com.lampp.nmaxconnect.core.settings.DashReport
import com.lampp.nmaxconnect.core.settings.DashZoomButtons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditsWazeTest {
    @Test
    fun fixedSourcesIgnorePickAndLastApp() {
        val picks = listOf(null, true, false)
        val lasts = listOf(DashMapSource.WAZE, DashMapSource.GMAPS)
        for (pick in picks) {
            for (last in lasts) {
                assertTrue(editsWaze(DashMapSource.WAZE, last, pick))
                assertFalse(editsWaze(DashMapSource.GMAPS, last, pick))
                assertFalse(editsWaze(DashMapSource.OSM, last, pick))
            }
        }
    }

    @Test
    fun autoFollowsPickWhenSetAndLastAppWhenNull() {
        assertTrue(editsWaze(DashMapSource.AUTO, DashMapSource.WAZE, pick = null))
        assertFalse(editsWaze(DashMapSource.AUTO, DashMapSource.GMAPS, pick = null))
        for (last in listOf(DashMapSource.WAZE, DashMapSource.GMAPS)) {
            assertTrue(editsWaze(DashMapSource.AUTO, last, pick = true))
            assertFalse(editsWaze(DashMapSource.AUTO, last, pick = false))
        }
    }

    @Test
    fun autoEditPickNeverSelectsAnUninstalledApp() {
        assertNull(autoEditPick(pick = null, wazeInstalled = true, gmapsInstalled = true))
        assertEquals(true, autoEditPick(pick = true, wazeInstalled = true, gmapsInstalled = true))
        assertEquals(false, autoEditPick(pick = false, wazeInstalled = true, gmapsInstalled = true))

        for (pick in listOf(null, true, false)) {
            assertEquals(true, autoEditPick(pick, wazeInstalled = true, gmapsInstalled = false))
            assertEquals(false, autoEditPick(pick, wazeInstalled = false, gmapsInstalled = true))
            assertEquals(false, autoEditPick(pick, wazeInstalled = false, gmapsInstalled = false))
        }
    }

    @Test
    fun showsOsmMapOnlyForStandardLayoutUnderOsmOrAuto() {
        assertTrue(showsOsmMap(DashMapSource.OSM, wazeDash = false))
        assertTrue(showsOsmMap(DashMapSource.AUTO, wazeDash = false))
        assertFalse(showsOsmMap(DashMapSource.GMAPS, wazeDash = false))
        assertFalse(showsOsmMap(DashMapSource.WAZE, wazeDash = false))

        for (source in DashMapSource.entries) {
            assertFalse(showsOsmMap(source, wazeDash = true))
        }
    }

    @Test
    fun previewLookHidesOsmMapOptionsOnlyWhenNotOsmMap() {
        val full = DashLook(
            mapType = DashMapType.SATELLITE,
            traffic = true,
            cardStyle = DashCardStyle.DARK,
            cardDesign = DashCardDesign.WAZE,
            zoomButtons = DashZoomButtons.MIDDLE,
            zoomInReport = DashReport.POLICE,
            zoomOutReport = DashReport.HAZARD,
        )
        assertEquals(full, full.forPreview(osmMap = true))
        assertEquals(
            full.copy(
                mapType = DashMapType.AUTO,
                traffic = false,
            ),
            full.forPreview(osmMap = false),
        )
    }
}

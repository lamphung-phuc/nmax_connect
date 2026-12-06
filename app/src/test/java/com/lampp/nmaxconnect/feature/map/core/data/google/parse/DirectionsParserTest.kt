package com.lampp.nmaxconnect.feature.map.core.data.google.parse

import com.lampp.nmaxconnect.feature.map.core.model.TrafficSpan
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class DirectionsParserTest {
    // route[3]: [0] = rows of [cumMeters, cumSeconds, null, code, kmh], [5][0] = Google's listed jams.
    private fun spans(rows: String?, listed: String = "[]") = DirectionsParser.trafficSpans(
        Json.parseToJsonElement("""[null,null,null,[${rows ?: "null"},null,null,null,null,[[$listed]]]]"""),
    )

    @Test fun slowRowsBecomeSpansThatListedSpansMiss() {
        val rows = "[[0,0,null,0],[100,10,null,4,30.0],[200,60,null,4,10.0],[300,160,null,4,5.0],[400,170,null,4,30.0]]"
        assertEquals(listOf(TrafficSpan(1, 100.0, 100.0), TrafficSpan(2, 200.0, 100.0)), spans(rows))
    }

    @Test fun sameLevelRowsMerge() {
        val rows = "[[100,60,null,4,10.0],[200,120,null,4,11.0]]"
        assertEquals(listOf(TrafficSpan(1, 0.0, 200.0)), spans(rows))
    }

    @Test fun aSlowRunShorterThanARedLightStopIsDropped() {
        assertEquals(emptyList<TrafficSpan>(), spans("[[100,5,null,4,30.0],[130,30,null,4,3.0],[230,40,null,4,30.0]]"))
    }

    @Test fun aListedSpanKeepsItsLevelOverAFastRow() {
        val rows = "[[100,5,null,4,30.0],[300,15,null,2,40.0],[400,20,null,4,30.0]]"
        assertEquals(listOf(TrafficSpan(3, 100.0, 200.0)), spans(rows, "[3,100,200]"))
    }

    @Test fun withoutAProfileTheListedSpansStand() {
        assertEquals(listOf(TrafficSpan(2, 50.0, 200.0)), spans(null, "[2,50,200]"))
    }
}

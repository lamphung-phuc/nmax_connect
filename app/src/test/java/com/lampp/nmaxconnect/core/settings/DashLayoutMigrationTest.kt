package com.lampp.nmaxconnect.core.settings

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class DashLayoutMigrationTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun oldLayoutWithSpeedLimitStillDecodes() {
        val old = """{"shown":["TURN","SPEED_LIMIT","SPEED"],"spots":{"SPEED_LIMIT":{"x":1.0,"y":1.0},"TURN":{"x":0.5,"y":0.2}},""" +
            """"scales":{"TURN":1.2,"SPEED_LIMIT":0.8}}"""
        val layout = json.decodeFromString<DashLayout>(dropRemovedItems(old))
        assertEquals(setOf(DashItem.TURN, DashItem.SPEED), layout.shown)
        assertEquals(mapOf(DashItem.TURN to DashSpot(0.5f, 0.2f)), layout.spots)
        assertEquals(mapOf(DashItem.TURN to 1.2f), layout.scales)
    }

    @Test
    fun speedLimitAloneOrLastLeavesValidJson() {
        val layout = json.decodeFromString<DashLayout>(dropRemovedItems("""{"shown":["SPEED_LIMIT"],"scales":{"SPEED_LIMIT":1}}"""))
        assertEquals(emptySet<DashItem>(), layout.shown)
        assertEquals(emptyMap<DashItem, Float>(), layout.scales)
    }
}

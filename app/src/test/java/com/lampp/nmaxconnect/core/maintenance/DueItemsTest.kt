package com.lampp.nmaxconnect.core.maintenance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DueItemsTest {
    @Test
    fun warnsInTheLastTenPercentAndWhenOverdue() {
        val garage = Garage(
            odoKm = 12_800.0,
            history = mapOf(
                ServiceItem.ENGINE_OIL to listOf(ServiceRecord(10_000.0)), // 3,000 km: 200 left, inside the last 300
                ServiceItem.GEAR_OIL to listOf(ServiceRecord(10_000.0)), // 9,000 km: 6,200 left
                ServiceItem.SPARK_PLUG to listOf(ServiceRecord(0.0)), // 12,000 km: 800 over
                ServiceItem.AIR_FILTER to listOf(ServiceRecord(1_999.0)), // 12,000 km: 1,199 left, just inside 1,200
            ),
        )

        val due = garage.dueItems().toMap()

        assertEquals(setOf(ServiceItem.ENGINE_OIL, ServiceItem.SPARK_PLUG, ServiceItem.AIR_FILTER), due.keys)
        assertEquals(200.0, due.getValue(ServiceItem.ENGINE_OIL), 1e-9)
        assertEquals(-800.0, due.getValue(ServiceItem.SPARK_PLUG), 1e-9)
    }

    @Test
    fun skipsNeverLoggedItemsAndUnknownOdo() {
        assertTrue(Garage(odoKm = 50_000.0).dueItems().isEmpty()) // used bike, nothing logged
        assertTrue(Garage(history = mapOf(ServiceItem.ENGINE_OIL to listOf(ServiceRecord(0.0)))).dueItems().isEmpty())
    }
}

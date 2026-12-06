package com.lampp.nmaxconnect.core.maintenance

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.lampp.nmaxconnect.core.di.NetworkModule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceHistoryTest {
    private val store = MemoryStore()
    private val repository = MaintenanceRepository(store, NetworkModule.provideJson())

    private suspend fun oil() = repository.garage.first().history[ServiceItem.ENGINE_OIL].orEmpty()

    @Test
    fun oldSingleRecordSaveBecomesTheFirstEntry() = runTest {
        store.state.value = mutablePreferencesOf(
            stringPreferencesKey("maint_services") to """{"ENGINE_OIL":{"odoKm":3300.0,"epochDay":20744}}""",
        )
        assertEquals(listOf(ServiceRecord(3_300.0, 20_744)), oil())

        repository.addRecord(ServiceItem.ENGINE_OIL, ServiceRecord(6_400.0, 20_800))
        assertEquals(listOf(ServiceRecord(3_300.0, 20_744), ServiceRecord(6_400.0, 20_800)), oil())
    }

    @Test
    fun keptInKmOrderAndTheLatestIsEdited() = runTest {
        repository.addRecord(ServiceItem.ENGINE_OIL, ServiceRecord(6_000.0, 2))
        repository.addRecord(ServiceItem.ENGINE_OIL, ServiceRecord(3_000.0, 1))
        assertEquals(6_000.0, repository.garage.first().services.getValue(ServiceItem.ENGINE_OIL).odoKm, 0.0)

        repository.saveService(ServiceItem.ENGINE_OIL, lastChangeKm = 6_100.0, intervalKm = 3_000)
        assertEquals(listOf(ServiceRecord(3_000.0, 1), ServiceRecord(6_100.0, 2)), oil())
    }

    @Test
    fun removingTheLastEntryForgetsThePart() = runTest {
        val record = ServiceRecord(3_000.0, 1)
        repository.addRecord(ServiceItem.ENGINE_OIL, record)
        repository.removeRecord(ServiceItem.ENGINE_OIL, record)
        assertTrue(ServiceItem.ENGINE_OIL !in repository.garage.first().services)
    }

    private class MemoryStore : DataStore<Preferences> {
        val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
    }
}

package com.lampp.nmaxconnect.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DashLayoutPerMapTest {
    @get:Rule val temp = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    // OkioStorage uses NIO atomicMove (REPLACE_EXISTING); DataStore's default FileStorage calls File.renameTo, which fails on Windows.
    private fun store(scope: CoroutineScope): DataStore<Preferences> = PreferenceDataStoreFactory.create(
        storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
            File(temp.root, "settings.preferences_pb").toOkioPath()
        },
        scope = scope,
    )

    @Test
    fun oldStoreWithWazeSavedLayoutSplitsIdsAndKeepsLayoutOnBothBuckets() = runTest {
        val ds = store(backgroundScope)
        val layout = DashPresets.CITY_RIDE
        val saved = listOf(SavedDashLayout("waze-1", "My Waze", layout, waze = true))
        ds.edit {
            it[stringPreferencesKey("dash_layout")] = json.encodeToString(layout)
            it[stringPreferencesKey("dash_layouts")] = json.encodeToString(saved)
            it[stringPreferencesKey("dash_layout_id")] = "waze-1"
        }

        val repo = AppSettingsRepository(ds)
        val s = repo.settings.first()
        assertEquals(layout, s.dashLayout)
        assertEquals(layout, s.wazeLayout)
        assertEquals("waze-1", s.wazeLayoutId)
        assertNull(s.dashLayoutId)
        assertEquals(layout, s.layout(waze = false))
        assertEquals(layout, s.layout(waze = true))
        assertNull(s.layoutId(waze = false))
        assertEquals("waze-1", s.layoutId(waze = true))
    }

    @Test
    fun editingOneBucketLeavesTheOtherAlone() = runTest {
        val ds = store(backgroundScope)
        val repo = AppSettingsRepository(ds)
        val initial = repo.settings.first().dashLayout

        repo.updateDashLayout(waze = true) { it.copy(statUnits = false, puck = DashSpot(0.2f, 0.3f)) }
        val afterWaze = repo.settings.first()
        assertEquals(false, afterWaze.wazeLayout.statUnits)
        assertEquals(DashSpot(0.2f, 0.3f), afterWaze.wazeLayout.puck)
        assertEquals(initial, afterWaze.dashLayout)

        repo.updateDashLayout(waze = false) { it.copy(turnThen = false, puck = DashSpot(0.8f, 0.7f)) }
        val afterStandard = repo.settings.first()
        assertEquals(false, afterStandard.dashLayout.turnThen)
        assertEquals(DashSpot(0.8f, 0.7f), afterStandard.dashLayout.puck)
        assertEquals(afterWaze.wazeLayout, afterStandard.wazeLayout)
    }

    @Test
    fun editingStandardFirstDoesNotChangeWazeOnLegacyStore() = runTest {
        val ds = store(backgroundScope)
        val legacy = DashPresets.CLASSIC
        ds.edit { it[stringPreferencesKey("dash_layout")] = json.encodeToString(legacy) }
        val repo = AppSettingsRepository(ds)

        repo.updateDashLayout(waze = false) { it.copy(statLayout = StatLayout.ROW) }
        val s = repo.settings.first()
        assertEquals(StatLayout.ROW, s.dashLayout.statLayout)
        assertEquals(legacy, s.wazeLayout)
    }

    @Test
    fun saveInOneBucketSetsOnlyThatBucketsId() = runTest {
        val ds = store(backgroundScope)
        val repo = AppSettingsRepository(ds)
        repo.applyDashLayout(MapDashPresets.STANDARD, id = null, waze = false)
        repo.applyDashLayout(DashPresets.CITY_RIDE, id = null, waze = true)

        repo.saveDashLayout("Maps", waze = false)
        val afterStd = repo.settings.first()
        assertNotNull(afterStd.dashLayoutId)
        assertNull(afterStd.wazeLayoutId)

        repo.saveDashLayout("Waze", waze = true)
        val afterWaze = repo.settings.first()
        assertEquals(afterStd.dashLayoutId, afterWaze.dashLayoutId)
        assertNotNull(afterWaze.wazeLayoutId)
        assertEquals(MapDashPresets.STANDARD, afterWaze.dashLayouts.first { it.id == afterWaze.dashLayoutId }.layout)
        assertEquals(DashPresets.CITY_RIDE, afterWaze.dashLayouts.first { it.id == afterWaze.wazeLayoutId }.layout)
    }

    @Test
    fun deletingBucketsActiveLayoutClearsOnlyThatBucketsId() = runTest {
        val ds = store(backgroundScope)
        val repo = AppSettingsRepository(ds)
        repo.saveDashLayout("Maps", waze = false)
        repo.saveDashLayout("Waze", waze = true)
        val both = repo.settings.first()
        val stdId = checkNotNull(both.dashLayoutId)
        val wazeId = checkNotNull(both.wazeLayoutId)

        repo.deleteDashLayout(wazeId)
        val afterWazeDelete = repo.settings.first()
        assertEquals(stdId, afterWazeDelete.dashLayoutId)
        assertNull(afterWazeDelete.wazeLayoutId)

        repo.saveDashLayout("Waze 2", waze = true)
        val wazeId2 = checkNotNull(repo.settings.first().wazeLayoutId)
        repo.deleteDashLayout(stdId)
        val afterStdDelete = repo.settings.first()
        assertNull(afterStdDelete.dashLayoutId)
        assertEquals(wazeId2, afterStdDelete.wazeLayoutId)
    }

    @Test
    fun overwriteWritesThatBucketsCurrentLayout() = runTest {
        val ds = store(backgroundScope)
        val repo = AppSettingsRepository(ds)
        repo.applyDashLayout(MapDashPresets.STANDARD, id = null, waze = false)
        repo.saveDashLayout("Maps", waze = false)
        repo.applyDashLayout(DashPresets.CITY_RIDE, id = null, waze = true)
        repo.saveDashLayout("Waze", waze = true)
        val both = repo.settings.first()
        val wazeId = checkNotNull(both.wazeLayoutId)

        repo.updateDashLayout(waze = true) { it.copy(statUnits = true, turnThen = false) }
        repo.overwriteDashLayout(wazeId, waze = true)
        val updated = repo.settings.first()
        assertEquals(updated.wazeLayout, updated.dashLayouts.first { it.id == wazeId }.layout)
        assertEquals(MapDashPresets.STANDARD, updated.dashLayouts.first { it.id == both.dashLayoutId }.layout)
    }

    @Test
    fun legacyWazeIdDoesNotResurrectAfterTemplateOrNewSaveAndDelete() = runTest {
        val ds = store(backgroundScope)
        val saved = listOf(SavedDashLayout("waze-old", "Old Waze", DashPresets.CITY_RIDE, waze = true))
        ds.edit {
            it[stringPreferencesKey("dash_layout")] = json.encodeToString(DashPresets.CITY_RIDE)
            it[stringPreferencesKey("dash_layouts")] = json.encodeToString(saved)
            it[stringPreferencesKey("dash_layout_id")] = "waze-old"
        }
        val repo = AppSettingsRepository(ds)

        repo.applyDashLayout(DashPresets.STANDARD, id = null, waze = true)
        assertNull(repo.settings.first().wazeLayoutId)

        repo.saveDashLayout("Maps", waze = false)
        assertNotNull(repo.settings.first().dashLayoutId)
        assertNull(repo.settings.first().wazeLayoutId)
    }
}

package com.lampp.nmaxconnect.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.lampp.nmaxconnect.core.bike.BondedBike
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

data class AppSettings(
    val onboardingDone: Boolean = false,
    val bike: BondedBike? = null,
    val ccuBle: CcuBle? = null,
    /** What the streamed map shows and where (OSM and Google Maps NMAX). */
    val dashLayout: DashLayout = DashLayout(),
    /** What the Waze NMAX dash shows and where. */
    val wazeLayout: DashLayout = DashLayout(),
    /** Layouts the rider saved, oldest first. */
    val dashLayouts: List<SavedDashLayout> = emptyList(),
    /** The saved standard layout the dash wears and Save updates; null for a template or a new layout. */
    val dashLayoutId: String? = null,
    /** The saved Waze layout the dash wears and Save updates; null for a template or a new layout. */
    val wazeLayoutId: String? = null,
    /** Connect on app launch; quit the app after a minute without the bike. */
    val autoConnect: Boolean = false,
    val theme: AppTheme = AppTheme.SYSTEM,
    /** Who draws the map streamed to the dash. */
    val dashMapSource: DashMapSource = DashMapSource.AUTO,
    /** WAZE or GMAPS: the patched app that last navigated on the dash; AUTO's pick while neither navigates. */
    val lastDashApp: DashMapSource = DashMapSource.GMAPS,
) {
    /** The app that draws the dash map now, or AUTO's latest pick. */
    val dashApp: DashMapSource get() = if (dashMapSource == DashMapSource.AUTO) lastDashApp else dashMapSource

    fun layout(waze: Boolean): DashLayout = if (waze) wazeLayout else dashLayout

    fun layoutId(waze: Boolean): String? = if (waze) wazeLayoutId else dashLayoutId
}

/**
 * Who draws the dash map: our OpenStreetMap renderer, Waze NMAX, or our patched Google Maps, each rendering its own;
 * AUTO: whichever of Waze NMAX and Google Maps NMAX navigates ([com.lampp.nmaxconnect.core.map.DashApps]).
 */
enum class DashMapSource { OSM, WAZE, GMAPS, AUTO }

/** Light / dark choice; SYSTEM follows the phone. */
enum class AppTheme { SYSTEM, LIGHT, DARK }

/** The CCU's LE address, learned from a `YCCU_<ccuId>` scan, so later connects skip scanning. */
data class CcuBle(val ccuId: String, val mac: String)

/** User choices that survive restarts. */
@Suppress("TooManyFunctions") // one one-line setter per choice
@Singleton
class AppSettingsRepository @Inject constructor(
    private val store: DataStore<Preferences>,
) {
    val settings: Flow<AppSettings> = store.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it } // corrupt file → defaults
        .map { p ->
            val mac = p[BIKE_MAC]
            val standard = p[DASH_LAYOUT]?.let { decodeLayout(it, p) } ?: legacyLayout(p)
            val saved = p[DASH_LAYOUTS]?.let { decodeSaved(it, p) }.orEmpty()
            val legacySaved = p[DASH_LAYOUT_ID]?.let { id -> saved.find { it.id == id } }
            AppSettings(
                onboardingDone = p[ONBOARDING_DONE] ?: false,
                bike = mac?.let { BondedBike(name = p[BIKE_NAME] ?: it, mac = it, nickname = p[BIKE_NICKNAME]) },
                ccuBle = p[CCU_ID]?.let { id -> p[CCU_BLE_MAC]?.let { CcuBle(id, it) } },
                dashLayout = standard,
                wazeLayout = p[DASH_LAYOUT_WAZE]?.let { decodeLayout(it, p) } ?: standard,
                dashLayouts = saved,
                dashLayoutId = legacySaved?.takeIf { !it.waze }?.id,
                wazeLayoutId = p[DASH_LAYOUT_ID_WAZE] ?: legacySaved?.takeIf { it.waze }?.id,
                autoConnect = p[AUTO_CONNECT] ?: false,
                theme = AppTheme.entries.find { it.name == p[THEME] } ?: AppTheme.SYSTEM,
                dashMapSource = DashMapSource.entries.find { it.name == p[DASH_MAP_SOURCE] } ?: DashMapSource.AUTO,
                lastDashApp = if (p[LAST_DASH_APP] == DashMapSource.WAZE.name) DashMapSource.WAZE else DashMapSource.GMAPS,
            )
        }

    suspend fun setBike(bike: BondedBike) {
        store.edit {
            if (it[BIKE_MAC] != bike.mac) it.remove(BIKE_NICKNAME) // the name was for the other bike
            it[BIKE_MAC] = bike.mac
            it[BIKE_NAME] = bike.name
        }
    }

    /** Blank clears it, so the bike shows its ID again. */
    suspend fun setBikeNickname(name: String) {
        store.edit { if (name.isBlank()) it.remove(BIKE_NICKNAME) else it[BIKE_NICKNAME] = name.trim() }
    }

    suspend fun setCcuBle(ccu: CcuBle) {
        store.edit {
            it[CCU_ID] = ccu.ccuId
            it[CCU_BLE_MAC] = ccu.mac
        }
    }

    /** Changes the dash layout in place (the editor) or swaps it whole (picking a layout). */
    suspend fun updateDashLayout(waze: Boolean, change: (DashLayout) -> DashLayout) {
        store.edit { p ->
            if (!waze) preserveWazeLayout(p)
            val current = currentLayout(p, waze)
            p[layoutKey(waze)] = json.encodeToString(change(current))
        }
    }

    /** Puts [layout] on the dash; [id] is the saved layout it came from, null for a template or a new one. */
    suspend fun applyDashLayout(layout: DashLayout, id: String?, waze: Boolean) {
        store.edit { p ->
            val saved = p[DASH_LAYOUTS]?.let { decodeSaved(it, p) }.orEmpty()
            if (waze) {
                clearLegacyWazeId(p, saved)
            } else {
                preserveWazeLayout(p)
                preserveWazeId(p, saved)
            }
            p[layoutKey(waze)] = json.encodeToString(layout)
            val idKey = layoutIdKey(waze)
            if (id == null) p.remove(idKey) else p[idKey] = id
        }
    }

    /** Saves the current layout as a new one named [name] for the Waze dash or the other one, and makes it active. */
    suspend fun saveDashLayout(name: String, waze: Boolean) {
        val id = UUID.randomUUID().toString()
        editSaved(waze) { saved, current -> saved + SavedDashLayout(id, name, current, waze) }
    }

    /** Writes the current layout over the saved layout [id]. */
    suspend fun overwriteDashLayout(id: String, waze: Boolean) {
        editSaved(waze) { saved, current -> saved.map { if (it.id == id) it.copy(layout = current) else it } }
    }

    suspend fun renameDashLayout(id: String, name: String) {
        editSaved { saved, _ -> saved.map { if (it.id == id) it.copy(name = name) else it } }
    }

    suspend fun deleteDashLayout(id: String) {
        editSaved { saved, _ -> saved.filterNot { it.id == id } }
    }

    private suspend fun editSaved(
        waze: Boolean = false,
        change: (List<SavedDashLayout>, DashLayout) -> List<SavedDashLayout>,
    ) {
        store.edit { p ->
            val saved = p[DASH_LAYOUTS]?.let { decodeSaved(it, p) }.orEmpty()
            val current = currentLayout(p, waze)
            val changed = change(saved, current)
            p[DASH_LAYOUTS] = json.encodeToString(changed)
            val ids = saved.map { it.id }.toSet()
            val added = changed.lastOrNull()?.takeIf { it.id !in ids }
            if (added != null) {
                if (waze) clearLegacyWazeId(p, saved) else preserveWazeId(p, saved)
                p[layoutIdKey(waze)] = added.id // a new layout becomes that bucket's active one
            } else {
                if (changed.none { it.id == p[DASH_LAYOUT_ID] }) p.remove(DASH_LAYOUT_ID)
                if (changed.none { it.id == p[DASH_LAYOUT_ID_WAZE] }) p.remove(DASH_LAYOUT_ID_WAZE)
            }
        }
    }

    suspend fun setAutoConnect(on: Boolean) {
        store.edit { it[AUTO_CONNECT] = on }
    }

    suspend fun setDashMapSource(source: DashMapSource) {
        store.edit {
            it[DASH_MAP_SOURCE] = source.name
            if (source == DashMapSource.WAZE || source == DashMapSource.GMAPS) it[LAST_DASH_APP] = source.name
        }
    }

    suspend fun setLastDashApp(app: DashMapSource) {
        store.edit { if (it[LAST_DASH_APP] != app.name) it[LAST_DASH_APP] = app.name }
    }

    suspend fun setTheme(theme: AppTheme) {
        store.edit { it[THEME] = theme.name }
    }

    suspend fun completeOnboarding(bike: BondedBike?) {
        store.edit {
            it[ONBOARDING_DONE] = true
            if (bike != null) {
                it[BIKE_MAC] = bike.mac
                it[BIKE_NAME] = bike.name
                // A new rider with a bike wants it linked on every launch; the link gives up after a minute without it.
                it[AUTO_CONNECT] = true
            }
        }
    }

    private companion object {
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        val BIKE_MAC = stringPreferencesKey("bike_mac")
        val BIKE_NAME = stringPreferencesKey("bike_name")
        val BIKE_NICKNAME = stringPreferencesKey("bike_nickname")
        val CCU_ID = stringPreferencesKey("ccu_id")
        val CCU_BLE_MAC = stringPreferencesKey("ccu_ble_mac")
        val DASH_LAYOUT = stringPreferencesKey("dash_layout")
        val DASH_LAYOUT_WAZE = stringPreferencesKey("dash_layout_waze")
        val DASH_LAYOUTS = stringPreferencesKey("dash_layouts")
        val DASH_LAYOUT_ID = stringPreferencesKey("dash_layout_id")
        val DASH_LAYOUT_ID_WAZE = stringPreferencesKey("dash_layout_id_waze")
        val AUTO_CONNECT = booleanPreferencesKey("auto_connect")
        val THEME = stringPreferencesKey("theme")
        val DASH_MAP_SOURCE = stringPreferencesKey("dash_map_source")
        val LAST_DASH_APP = stringPreferencesKey("last_dash_app")

        // Switches from releases up to 1.6.15, read once into the first saved layout.
        val DASH_TURNS = booleanPreferencesKey("dash_turns")
        val DASH_STATS = booleanPreferencesKey("dash_stats")
        val DASH_STAT_ITEMS = stringSetPreferencesKey("dash_stat_items")

        // The one look all layouts shared before looks were per layout; layouts saved then wear it.
        val DASH_LOOK = stringPreferencesKey("dash_look")

        // Defaults written too, so changing a default later doesn't move the cards of a layout someone saved.
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        /** Null for text an older or newer build wrote in a shape this one can't read: the defaults stand in. */
        inline fun <reified T> decode(text: String): T? = runCatching { json.decodeFromString<T>(text) }.getOrNull()

        // Text from before looks were per layout has no "look" key (encodeDefaults writes it since), so it gets the old shared look.
        fun decodeLayout(text: String, p: Preferences): DashLayout? =
            decode<DashLayout>(dropRemovedItems(text))?.let { if (LOOK_KEY in text) it else it.copy(look = legacyLook(p)) }

        fun decodeSaved(text: String, p: Preferences): List<SavedDashLayout>? =
            decode<List<SavedDashLayout>>(dropRemovedItems(text))?.let { saved ->
                if (LOOK_KEY in text) saved else saved.map { it.copy(layout = it.layout.copy(look = legacyLook(p))) }
            }

        const val LOOK_KEY = "\"look\""

        fun layoutKey(waze: Boolean) = if (waze) DASH_LAYOUT_WAZE else DASH_LAYOUT

        fun layoutIdKey(waze: Boolean) = if (waze) DASH_LAYOUT_ID_WAZE else DASH_LAYOUT_ID

        fun currentLayout(p: Preferences, waze: Boolean): DashLayout {
            val standard = p[DASH_LAYOUT]?.let { decodeLayout(it, p) } ?: legacyLayout(p)
            return if (waze) p[DASH_LAYOUT_WAZE]?.let { decodeLayout(it, p) } ?: standard else standard
        }

        /** Keeps Waze on what it was wearing before the first standard-bucket write changes the shared legacy key. */
        fun preserveWazeLayout(p: MutablePreferences) {
            if (p[DASH_LAYOUT_WAZE] == null) p[DASH_LAYOUT_WAZE] = json.encodeToString(currentLayout(p, waze = false))
        }

        /** Moves a legacy Waze active id out of [DASH_LAYOUT_ID] before the standard bucket writes to it. */
        fun preserveWazeId(p: MutablePreferences, saved: List<SavedDashLayout>) {
            if (p[DASH_LAYOUT_ID_WAZE] != null) return
            val legacy = p[DASH_LAYOUT_ID] ?: return
            if (saved.any { it.id == legacy && it.waze }) p[DASH_LAYOUT_ID_WAZE] = legacy
        }

        /** Drops a legacy Waze id from [DASH_LAYOUT_ID] once Waze owns its own key, so clearing it later doesn't fall back. */
        fun clearLegacyWazeId(p: MutablePreferences, saved: List<SavedDashLayout>) {
            if (saved.any { it.id == p[DASH_LAYOUT_ID] && it.waze }) p.remove(DASH_LAYOUT_ID)
        }

        fun legacyLook(p: Preferences) = p[DASH_LOOK]?.let { decode<DashLook>(it) } ?: DashLook()

        /** The old switches as a layout: turns and stats as they were, the new cards on. */
        fun legacyLayout(p: Preferences) = DashLayout(
            shown = buildSet {
                addAll(listOf(DashItem.TRIP, DashItem.SPEED))
                if (p[DASH_TURNS] != false) add(DashItem.TURN)
                if (p[DASH_STATS] != false) add(DashItem.STATS)
            },
            statItems = p[DASH_STAT_ITEMS]?.mapNotNull { name -> DashStat.entries.find { it.name == name } }?.toSet()
                ?: DashStat.entries.toSet(),
            look = legacyLook(p),
        )
    }
}

package com.lampp.nmaxconnect.core.places

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.lampp.nmaxconnect.core.location.GeoPoint
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A resolved destination. Stores coordinates directly rather than provider IDs (those aren't permanent). */
@Serializable
data class SavedPlace(val name: String, val address: String, val point: GeoPoint)

data class SavedPlaces(
    val home: SavedPlace? = null,
    val work: SavedPlace? = null,
    /** Bookmarked by the rider, oldest first (chip order stays put). */
    val favorites: List<SavedPlace> = emptyList(),
)

@Singleton
class PlacesRepository @Inject constructor(
    private val store: DataStore<Preferences>,
    private val json: Json,
) {
    val places: Flow<SavedPlaces> = store.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { p ->
            SavedPlaces(
                home = p[HOME]?.let(::decodePlace),
                work = p[WORK]?.let(::decodePlace),
                favorites = p[FAVORITES]?.let(::decodeList).orEmpty(),
            )
        }

    /** null clears Home. */
    suspend fun setHome(place: SavedPlace?) = store.edit { if (place == null) it.remove(HOME) else it[HOME] = json.encodeToString(place) }

    /** null clears Work. */
    suspend fun setWork(place: SavedPlace?) = store.edit { if (place == null) it.remove(WORK) else it[WORK] = json.encodeToString(place) }

    /** Map owns saved places; this keeps the copy the dash menu reads. */
    suspend fun setFavorites(places: List<SavedPlace>) = store.edit { it[FAVORITES] = json.encodeToString(places) }

    /** True the one time places saved before Map should be copied into it. */
    suspend fun claimMapHandover(): Boolean {
        var first = false
        store.edit {
            first = it[HANDED_TO_MAP] != true
            it[HANDED_TO_MAP] = true
        }
        return first
    }

    private fun decodePlace(s: String): SavedPlace? = runCatching { json.decodeFromString<SavedPlace>(s) }.getOrNull()

    private fun decodeList(s: String): List<SavedPlace>? = runCatching { json.decodeFromString<List<SavedPlace>>(s) }.getOrNull()

    companion object {
        private val HOME = stringPreferencesKey("place_home")
        private val WORK = stringPreferencesKey("place_work")
        private val FAVORITES = stringPreferencesKey("place_favorites")
        private val HANDED_TO_MAP = booleanPreferencesKey("places_handed_to_map")
    }
}

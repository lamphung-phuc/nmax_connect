package com.lampp.nmaxconnect.core.maintenance

import androidx.annotation.Keep
import androidx.annotation.StringRes
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.lampp.nmaxconnect.R
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Wear parts tracked by distance, defaults close to the NMAX 155 service schedule.
 * Y-Connect gets its oil reminder from Yamaha's cloud (`maintereco`); this one is local.
 */
@Keep // Navigation route arg (ServiceDestination) looks the enum up by its full name; R8 would rename it
enum class ServiceItem(val defaultKm: Int) {
    ENGINE_OIL(3_000),
    GEAR_OIL(9_000),
    AIR_FILTER(12_000),
    CVT_BELT(24_000),
    SPARK_PLUG(12_000),
}

/** One change of a part, at [odoKm] on [epochDay] (null when the rider typed the km in without a date). */
@Serializable
data class ServiceRecord(val odoKm: Double, val epochDay: Long? = null)

data class Garage(
    /** Last ODO the control unit reported; survives restarts. */
    val odoKm: Double? = null,
    /** Every logged change per part, sorted by km, so the last one is the latest. */
    val history: Map<ServiceItem, List<ServiceRecord>> = emptyMap(),
    /** Only the intervals the rider changed; the rest use [ServiceItem.defaultKm]. */
    val intervalsKm: Map<ServiceItem, Int> = emptyMap(),
) {
    /** The latest change per part. */
    val services: Map<ServiceItem, ServiceRecord> get() = history.mapValues { it.value.last() }

    fun intervalKm(item: ServiceItem) = intervalsKm[item] ?: item.defaultKm
}

/** Km at the last change; a part never recorded counts from 0 km (as delivered). */
fun Garage.lastChangeKm(item: ServiceItem): Double = services[item]?.odoKm ?: 0.0

/** Km left until [item] is due (negative = overdue), or null while the ODO is unknown. */
fun Garage.kmLeft(item: ServiceItem, odo: Double? = odoKm): Double? = odo?.let { lastChangeKm(item) + intervalKm(item) - it }

/**
 * Items the rider has logged a change for that are within the last 10% of their interval or overdue, with km left.
 * Never-logged items are skipped: on a used bike they'd all count as overdue from 0 km.
 */
fun Garage.dueItems(odo: Double? = odoKm): List<Pair<ServiceItem, Double>> = ServiceItem.entries.mapNotNull { item ->
    if (item !in services) return@mapNotNull null
    kmLeft(item, odo)?.takeIf { it <= intervalKm(item) * DUE_WARN_FRACTION }?.let { item to it }
}

private const val DUE_WARN_FRACTION = 0.1

val ServiceItem.label: Int
    @StringRes get() = when (this) {
        ServiceItem.ENGINE_OIL -> R.string.service_engine_oil
        ServiceItem.GEAR_OIL -> R.string.service_gear_oil
        ServiceItem.AIR_FILTER -> R.string.service_air_filter
        ServiceItem.CVT_BELT -> R.string.service_cvt_belt
        ServiceItem.SPARK_PLUG -> R.string.service_spark_plug
    }

@Singleton
class MaintenanceRepository @Inject constructor(
    private val store: DataStore<Preferences>,
    private val json: Json,
) {
    val garage: Flow<Garage> = store.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { p ->
            Garage(
                odoKm = p[ODO],
                history = p.history(),
                intervalsKm = p.intervals(),
            )
        }

    suspend fun saveOdometer(km: Double) = store.edit { it[ODO] = km }

    /** Moves the latest change to [lastChangeKm] (keeping its date), or logs a first one there. */
    suspend fun saveService(item: ServiceItem, lastChangeKm: Double, intervalKm: Int) = store.edit { p ->
        val intervals = p.intervals()
        p.editHistory(item) { it.dropLast(1) + (it.lastOrNull()?.copy(odoKm = lastChangeKm) ?: ServiceRecord(lastChangeKm)) }
        p[INTERVALS] = json.encodeToString(if (intervalKm == item.defaultKm) intervals - item else intervals + (item to intervalKm))
    }

    suspend fun addRecord(item: ServiceItem, record: ServiceRecord) = store.edit { p -> p.editHistory(item) { it + record } }

    suspend fun removeRecord(item: ServiceItem, record: ServiceRecord) = store.edit { p -> p.editHistory(item) { it - record } }

    private fun MutablePreferences.editHistory(item: ServiceItem, change: (List<ServiceRecord>) -> List<ServiceRecord>) {
        val history = history()
        val records = change(history[item].orEmpty()).sortedBy(ServiceRecord::odoKm)
        this[HISTORY] = json.encodeToString(if (records.isEmpty()) history - item else history + (item to records))
    }

    /** Saves before the history kept only the last change per part, under [SERVICES]. */
    private fun Preferences.history(): Map<ServiceItem, List<ServiceRecord>> = decode(this[HISTORY])
        ?: decode<Map<ServiceItem, ServiceRecord>>(this[SERVICES]).orEmpty().mapValues { listOf(it.value) }

    private fun Preferences.intervals() = decode<Map<ServiceItem, Int>>(this[INTERVALS]).orEmpty()

    private inline fun <reified T> decode(s: String?): T? = s?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }

    private companion object {
        val ODO = doublePreferencesKey("maint_odo_km")
        val SERVICES = stringPreferencesKey("maint_services")
        val HISTORY = stringPreferencesKey("maint_history")
        val INTERVALS = stringPreferencesKey("maint_intervals")
    }
}

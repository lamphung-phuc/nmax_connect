package com.lampp.nmaxconnect.core.map

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.lampp.nmaxconnect.core.di.IoDispatcher
import com.lampp.nmaxconnect.core.gmaps.GmapsModClient
import com.lampp.nmaxconnect.core.settings.AppSettingsRepository
import com.lampp.nmaxconnect.core.settings.DashMapSource
import com.lampp.nmaxconnect.core.wazenmax.WazeNmaxClient
import com.lampp.nmaxconnect.feature.map.core.config.CalibrationStore
import com.lampp.nmaxconnect.feature.map.core.data.MapLink
import com.lampp.nmaxconnect.feature.map.core.data.MapLinkParser
import com.lampp.nmaxconnect.feature.map.core.data.ShortLinks
import com.lampp.nmaxconnect.feature.map.ui.TripShortcut
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * Hands trips, map links, shares and trip shortcuts to the patched dash app (Google Maps NMAX or Waze NMAX) when it
 * draws the dash map, so they do not land unseen on our hidden OSM map.
 */
@Singleton
class DashAppTrips @Inject constructor(
    private val settings: AppSettingsRepository,
    private val wazeNmax: WazeNmaxClient,
    private val gmapsMod: GmapsModClient,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @ApplicationContext private val context: Context,
) {
    private val http by lazy { OkHttpClient() }

    /**
     * The dash app and its package when a patched app owns trips now: AUTO tries the last app on the dash, then
     * whichever patched app is installed; WAZE and GMAPS try that app only; OSM returns null.
     */
    suspend fun host(): Pair<DashMapSource, String>? {
        val s = settings.settings.first()
        val apps = when (s.dashMapSource) {
            DashMapSource.AUTO -> listOf(s.lastDashApp, DashMapSource.WAZE, DashMapSource.GMAPS) // last, then whichever is installed
            else -> listOf(s.dashMapSource)
        }
        return apps.distinct().firstNotNullOfOrNull { app ->
            when (app) {
                DashMapSource.GMAPS -> gmapsMod.host()?.let { app to it }
                DashMapSource.WAZE -> wazeNmax.host()?.let { app to it }
                else -> null
            }
        }
    }

    /** Starts turn-by-turn navigation to ([lat], [lng]) in the active dash app; false when none takes it. */
    suspend fun navigate(lat: Double, lng: Double): Boolean {
        val target = host()
        val uri = target?.let { tripUri(it.first, MapLink(lat = lat, lng = lng)) }
        return target != null && uri != null && launch(target.second, uri)
    }

    /**
     * Hands a map link, share, or trip shortcut to the active dash app; false leaves it to our own map.
     */
    suspend fun forward(intent: Intent?): Boolean {
        val action = intent?.action
        val handled = action == TripShortcut.ACTION || action == Intent.ACTION_VIEW || action == Intent.ACTION_SEND
        val target = if (handled) host() else null
        val uri = if (target != null && intent != null) resolveUri(target.first, intent) else null
        return target != null && uri != null && launch(target.second, uri)
    }

    private suspend fun resolveUri(app: DashMapSource, intent: Intent): String? = when (intent.action) {
        TripShortcut.ACTION -> {
            // Waze and Google Maps take one destination: a shortcut's stops are dropped (owner OK, 2026-11-22).
            TripShortcut.read(intent)?.lastOrNull { it != null }
                ?.let { tripUri(app, MapLink(lat = it.location.lat, lng = it.location.lng)) }
        }
        Intent.ACTION_VIEW, Intent.ACTION_SEND -> {
            val raw = extractLink(intent)
            val resolved = raw?.let { if (ShortLinks.isShortener(it)) resolveShortLink(it) else it }
            resolved?.let(MapLinkParser::parse)?.let { tripUri(app, it) }
        }
        else -> null
    }

    private fun extractLink(intent: Intent): String? = when (intent.action) {
        Intent.ACTION_VIEW -> intent.dataString?.trim()?.takeIf { it.isNotEmpty() }
        Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let(::firstLink)
        else -> null
    }

    private suspend fun resolveShortLink(url: String): String? = withContext(ioDispatcher) {
        try {
            ShortLinks.resolve(http, url, CalibrationStore.latest.userAgent)
        } catch (e: IOException) {
            Log.w(TAG, "short link resolve failed", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "malformed short link", e)
            null
        }
    }

    private fun launch(pkg: String, uri: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(pkg)
        return runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Log.w(TAG, "dash app would not take the trip", it) }
            .isSuccess
    }

    private companion object {
        const val TAG = "DashAppTrips"
    }
}

private val WHITESPACE = Regex("\\s+")

/** First link token in shared text (`http(s)://...`, `geo:...`, or a bare Google share link). */
internal fun firstLink(text: String): String? = text.trim().split(WHITESPACE).firstOrNull {
    it.startsWith("http://", ignoreCase = true) ||
        it.startsWith("https://", ignoreCase = true) ||
        it.startsWith("geo:", ignoreCase = true) ||
        MapLinkParser.isShareLink(it)
}

/** Navigation intent URI for [app] from a parsed [link]; null for OSM/AUTO, Street View, or an empty target. */
internal fun tripUri(app: DashMapSource, link: MapLink): String? {
    val lat = link.lat
    val lng = link.lng
    val query = link.query?.trim()?.takeIf { it.isNotEmpty() }
    return when {
        link.streetView -> null
        app != DashMapSource.GMAPS && app != DashMapSource.WAZE -> null
        lat != null && lng != null -> {
            val ll = "$lat,$lng"
            if (app == DashMapSource.GMAPS) "google.navigation:q=$ll&mode=l" else "waze://?ll=$ll&navigate=yes"
        }
        query != null -> {
            val encoded = URLEncoder.encode(query, Charsets.UTF_8.name()).replace("+", "%20")
            if (app == DashMapSource.GMAPS) "google.navigation:q=$encoded&mode=l" else "waze://?q=$encoded&navigate=yes"
        }
        else -> null
    }
}

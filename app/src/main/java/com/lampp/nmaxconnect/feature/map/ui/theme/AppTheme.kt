package com.lampp.nmaxconnect.feature.map.ui.theme

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import com.lampp.nmaxconnect.feature.map.core.util.SunTimes

/** How Map picks light vs dark - independent of the OS theme, so you can run the
 * app dark without flipping the whole phone (and vice-versa).
 *
 * [AUTO] is day/night by the actual sun at your location (issue #262), which is NOT the same as
 * [SYSTEM]: the OS theme is whatever the phone is set to, and only some ROMs schedule it at all.
 * A map is the case where it matters most - a white map at night is genuinely blinding. */
enum class ThemeMode { SYSTEM, LIGHT, DARK, AMOLED, AUTO }

/** The MAP's own light/dark, apart from the app's (user 2026-09-28: a light map under dark
 *  settings, or the other way round). FOLLOW = whatever the app resolves to. */
enum class MapThemeMode { FOLLOW, LIGHT, DARK }

/**
 * App-wide appearance preference. A process-wide reactive holder (like [com.lampp.nmaxconnect.feature.map.ui.Units]):
 * reading [mode] in a composable makes it recompose when the user flips the switch. [mode]
 * mirrors the app's own theme setting (MainActivity sets it). Resolved to an actual
 * light/dark boolean by [isAppInDarkTheme].
 */
object AppTheme {
    val mode = mutableStateOf(ThemeMode.SYSTEM)

    /** [MapThemeMode] for the map surface; the sheets and settings keep following [mode]. */
    val mapMode = mutableStateOf(MapThemeMode.FOLLOW)

    /**
     * Day/night while NAVIGATING, whatever [mode] says the rest of the time (issue #262).
     *
     * Orthogonal to the mode on purpose, because that is the ask: keep the app dark by choice, but
     * do not hand me a dark map in daylight when I am actually driving by it. With [ThemeMode.AUTO]
     * selected this changes nothing - it is already day/night.
     */
    val navDayNight = mutableStateOf(false)

    /** Whether it is dark outside right now, recomputed by [refreshNight]. Read, never written, by
     *  the theme - so the sun math runs once a minute in one place instead of per composable. */
    val night = mutableStateOf(false)

    /** Mirrored from the nav state by MapViewModel, so [navDayNight] can act on it. */
    val navigating = mutableStateOf(false)

    private var lat: Double? = null
    private var lng: Double? = null
    private var at: Long = 0L // when the point was recorded (epoch ms); 0 = a pre-timestamp store
    private var appContext: Context? = null

    /** A stored point older than this is not trusted for the sun: with permission granted a fresh
     *  fix replaces it within a minute of launch anyway, and without permission (revoked since)
     *  the old point can be a continent away (review 2026-09-12: a revoked grant plus a flight
     *  east gave a dark map at 3 pm for the whole trip). */
    private const val POINT_MAX_AGE_MS = 24L * 60 * 60 * 1000

    fun init(context: Context) {
        appContext = context.applicationContext
        navDayNight.value = prefs(context).getBoolean(KEY_NAV_DAY_NIGHT, true)
        mapMode.value = runCatching { MapThemeMode.valueOf(prefs(context).getString(KEY_MAP, null) ?: "FOLLOW") }
            .getOrDefault(MapThemeMode.FOLLOW)
        val p = prefs(context)
        if (p.contains(KEY_LAT)) {
            lat = p.getFloat(KEY_LAT, 0f).toDouble()
            lng = p.getFloat(KEY_LNG, 0f).toDouble()
            at = p.getLong(KEY_AT, 0L)
        }
        refreshNight()
    }

    fun setMap(context: Context, value: MapThemeMode) {
        mapMode.value = value
        prefs(context).edit().putString(KEY_MAP, value.name).apply()
    }

    /**
     * Feed the sun calculation a position. **Stored ROUNDED to about a kilometer** - sunrise moves
     * by ~4 seconds per kilometer of longitude, so the extra precision buys nothing and there is no
     * reason for a theme setting to keep a precise record of where its owner was.
     */
    fun rememberLocation(context: Context, latitude: Double, longitude: Double) {
        val rLat = Math.round(latitude * 100.0) / 100.0
        val rLng = Math.round(longitude * 100.0) / 100.0
        if (rLat == lat && rLng == lng) return
        lat = rLat
        lng = rLng
        at = System.currentTimeMillis()
        prefs(context).edit().putFloat(KEY_LAT, rLat.toFloat()).putFloat(KEY_LNG, rLng.toFloat()).putLong(KEY_AT, at).apply()
        refreshNight()
    }

    /** Recompute [night]. Cheap (closed-form, no allocation to speak of) - called on a one-minute
     *  tick from MapRoot and whenever the inputs change. */
    fun refreshNight() {
        val la = lat
        val ln = lng
        val now = System.currentTimeMillis()
        val usable = la != null && ln != null && now - at < POINT_MAX_AGE_MS && locationAllowed()
        night.value = if (usable) {
            SunTimes.isNight(la!!, ln!!, now)
        } else {
            // No fix yet (cold launch), location denied or revoked, or the stored point is a day
            // old: fall back to the clock rather than the sun somewhere the phone no longer is.
            SunTimes.isNightByClock(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
        }
    }

    private fun locationAllowed(): Boolean {
        val c = appContext ?: return true
        return androidx.core.content.ContextCompat.checkSelfPermission(c, android.Manifest.permission.ACCESS_COARSE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    private fun prefs(c: Context) = c.getSharedPreferences("map_settings", Context.MODE_PRIVATE)
    private const val KEY_NAV_DAY_NIGHT = "theme_nav_day_night"
    private const val KEY_MAP = "theme_map_mode"
    private const val KEY_LAT = "theme_sun_lat"
    private const val KEY_LNG = "theme_sun_lng"
    private const val KEY_AT = "theme_sun_at"
}

/** The single source of truth for "is the app dark right now" - honors the user's
 * [AppTheme] choice, falling back to the OS theme only in [ThemeMode.SYSTEM].
 * Every place that used to call `isSystemInDarkTheme()` should call this instead. */
@Composable
fun isAppInDarkTheme(): Boolean {
    // Navigating with the nav day/night toggle on overrides the chosen mode - that IS the setting
    // (issue #262: "my default is dark, but driving in daylight I want the light map"). Driving
    // mode with no route counts as driving (issue #727).
    if ((AppTheme.navigating.value || com.lampp.nmaxconnect.feature.map.ui.DrivingMode.on.value) && AppTheme.navDayNight.value) return AppTheme.night.value
    return when (AppTheme.mode.value) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.AUTO -> AppTheme.night.value
    }
}

/** Is the MAP dark right now: the nav day/night override first (it is about the map), then the
 *  map's own mode, then whatever the app is. */
@Composable
fun isMapDark(): Boolean {
    // A look Map does not paint is as dark as it comes: Map's layers over it follow the look.
    val look = com.lampp.nmaxconnect.feature.map.ui.MapLook.style.value
    if (!look.painted) return look.darkLook
    if ((AppTheme.navigating.value || com.lampp.nmaxconnect.feature.map.ui.DrivingMode.on.value) && AppTheme.navDayNight.value) return AppTheme.night.value
    return when (AppTheme.mapMode.value) {
        MapThemeMode.LIGHT -> false
        MapThemeMode.DARK -> true
        MapThemeMode.FOLLOW -> isAppInDarkTheme()
    }
}

/** The map's true-black palette: only while the map follows an AMOLED app theme. */
@Composable
fun isMapAmoled(): Boolean = com.lampp.nmaxconnect.feature.map.ui.MapLook.style.value.painted && AppTheme.mapMode.value == MapThemeMode.FOLLOW && isAppInAmoled()

/** True when the app is resolved to true-black AMOLED theme right now. */
@Composable
fun isAppInAmoled(): Boolean =
    AppTheme.mode.value == ThemeMode.AMOLED && isAppInDarkTheme()

package com.lampp.nmaxconnect.feature.map.ui

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.Place

/**
 * A trip as a home-screen shortcut (issue #675): one tap opens the route picker for a start, any
 * stops and a destination. A pinned shortcut, not a widget:
 * every launcher since Android 8 takes one, it needs no widget provider or setup screen, and
 * several can sit side by side (home to work, home to school).
 *
 * The trip rides in the shortcut's own intent, so nothing is stored in Map and removing the
 * shortcut removes it. A point with no place is "your location", resolved when the shortcut is
 * tapped; that is what makes "from wherever I am to work" a shortcut worth having.
 */
object TripShortcut {
    const val ACTION = "com.lampp.nmaxconnect.map.action.OPEN_TRIP"
    private const val NAMES = "trip_names"
    private const val LATS = "trip_lats"
    private const val LNGS = "trip_lngs"
    private const val HERE = Double.NaN

    /** Asks the launcher to pin the trip. False when the launcher cannot pin shortcuts. */
    fun pin(
        context: Context, points: List<Place?>, hereLabel: String,
        label: String? = null, iconKey: String? = null, themed: Boolean = false,
    ): Boolean {
        if (points.size < 2 || points.all { it == null }) return false
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val intent = Intent(context, com.lampp.nmaxconnect.feature.map.MapHost.activity)
            .setAction(ACTION)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(NAMES, points.map { it?.name.orEmpty() }.toTypedArray())
            .putExtra(LATS, points.map { it?.location?.lat ?: HERE }.toDoubleArray())
            .putExtra(LNGS, points.map { it?.location?.lng ?: HERE }.toDoubleArray())
        val from = points.first()?.name ?: hereLabel
        val to = points.last()?.name ?: hereLabel
        // The launcher shows the short label under the icon; the destination is what tells two
        // shortcuts apart there. The long one is for the launcher's own dialogs.
        val name = label?.trim().orEmpty().ifBlank { to }
        val icon = runCatching {
            IconCompat.createWithAdaptiveBitmap(com.lampp.nmaxconnect.feature.map.ui.map.PoiIcons.shortcutIcon(context, iconKey ?: DEFAULT_ICON, themed))
        }.getOrElse { IconCompat.createWithResource(context, R.mipmap.ic_launcher) }
        val info = ShortcutInfoCompat.Builder(context, "trip-" + (from + to + points.size + name).hashCode())
            .setShortLabel(name.take(24))
            .setLongLabel("$from \u2192 $to".take(60))
            .setIcon(icon)
            .setIntent(intent)
            .build()
        return runCatching { ShortcutManagerCompat.requestPinShortcut(context, info, null) }.getOrDefault(false)
    }

    /** The glyph a shortcut starts with. */
    const val DEFAULT_ICON = "drive"

    /** The trip a shortcut's intent carries: its points (null = your location). */
    fun read(intent: Intent): List<Place?>? {
        if (intent.action != ACTION) return null
        val names = intent.getStringArrayExtra(NAMES) ?: return null
        val lats = intent.getDoubleArrayExtra(LATS) ?: return null
        val lngs = intent.getDoubleArrayExtra(LNGS) ?: return null
        if (names.size < 2 || lats.size != names.size || lngs.size != names.size) return null
        val points = names.indices.map { i ->
            val la = lats[i]; val ln = lngs[i]
            if (la.isNaN() || ln.isNaN() || la !in -90.0..90.0 || ln !in -180.0..180.0) null
            else Place(id = "trip:$i:$la,$ln", name = names[i].ifBlank { "$la, $ln" }, location = LatLng(la, ln))
        }
        if (points.all { it == null }) return null
        return points
    }
}

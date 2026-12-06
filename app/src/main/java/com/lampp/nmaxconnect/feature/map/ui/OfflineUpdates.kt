package com.lampp.nmaxconnect.feature.map.ui

import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.runtime.mutableStateOf

/**
 * When a downloaded region may update itself (user 2026-09-18).
 *
 * A rebaked region used to mean a fresh few-hundred-MB download, so updating was always a
 * deliberate act. Deltas change the economics (measured on Kentucky, a week of edits moved 1.3% of
 * the tiles and 3.2% of the bytes), but bytes are still bytes on a phone plan, so the choice stays
 * on unmetered networks only: MapViewModel.scheduleAutoRegionPatches applies published patches
 * on its own once a day there. A full re-download is never automatic, because that is the
 * surprise this exists to prevent.
 */
object RegionUpdates {
    /** True when an automatic delta may run right now. Metered is the system's own answer, which
     *  covers a metered Wi-Fi network as well as cellular: what matters is whether the bytes cost
     *  the user, not which radio carried them. */
    fun allowedNow(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        cm != null && !cm.isActiveNetworkMetered
    }.getOrDefault(false)

    /** What the last attempt did, for the Settings row and the diagnostics export. Kept in memory
     *  on purpose: it describes this session, and a stale line from last week explains nothing. */
    val lastResult = mutableStateOf<String?>(null)
}

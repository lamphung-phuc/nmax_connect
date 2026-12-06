package com.lampp.nmaxconnect.feature.map

import android.app.Activity
import android.content.Intent
import com.lampp.nmaxconnect.feature.map.core.data.MapLinkParser
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel

/** NmaxConnect: what the hosting app gives Map now that Map has no Activity of its own. */
object MapHost {
    /** Opened by the navigation notification and pinned trips. */
    lateinit var activity: Class<out Activity>

    /** Map registers for `geo:` URIs and Google-Maps web links; turn whichever we got into a search or a dropped pin. */
    fun handleIntent(intent: Intent?, vm: MapViewModel) {
        when (intent?.action) {
            com.lampp.nmaxconnect.feature.map.ui.TripShortcut.ACTION -> com.lampp.nmaxconnect.feature.map.ui.TripShortcut.read(intent)?.let {
                vm.openTripShortcut(it)
            }
            Intent.ACTION_VIEW -> {
                val data = intent.data?.toString() ?: return
                if (com.lampp.nmaxconnect.feature.map.core.data.ShortLinks.isShortener(data)) {
                    vm.openSharedText(data)
                } else {
                    MapLinkParser.parse(data)?.let { vm.openDeepLink(it) }
                }
            }
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let { vm.openSharedText(it) }
        }
    }
}

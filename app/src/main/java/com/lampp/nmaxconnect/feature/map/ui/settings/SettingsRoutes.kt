package com.lampp.nmaxconnect.feature.map.ui.settings

import java.util.Locale

/** HUB is the category list; each other destination is one Settings page. */
internal enum class SettingsSection {
    HUB, NAVIGATION, VOICE, OFFLINE, SAVED_PLACES;

    val route: String get() = "settings/${name.lowercase(Locale.ROOT)}"
}

package com.lampp.nmaxconnect.feature.map.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.ui.dpadAutoFocus // D-pad-only operation (docs/dpad.md)
import com.lampp.nmaxconnect.feature.map.ui.icons.Sym
import com.lampp.nmaxconnect.ui.components.GroupedItems
import com.lampp.nmaxconnect.ui.components.GroupedRow

/**
 * The Settings hub: the handful of pages Google Maps has too, as one Pixel-style tonal group.
 * Opened from the gear in the map's search bar.
 *
 * D-pad: on first open the scaffold auto-focuses Back; returning from a sub-screen restores focus
 * to the row you came from ([returnTo]).
 */
@Composable
internal fun SettingsHub(
    returnTo: SettingsSection?,
    onOpen: (SettingsSection, String?) -> Unit, // the matched row label for a search result, else null
    onBack: () -> Unit,
) {
    val returnFocus = remember { FocusRequester() }
    val pageActive = LocalSettingsPageActive.current
    SettingsScaffold(
        title = stringResource(R.string.settings_maps),
        onBack = onBack,
        autoFocusBack = returnTo == null,
    ) { topRow ->
        val rows = buildList {
            add(HubEntry(SettingsSection.NAVIGATION, Sym.Navigation, R.string.settings_navigation, R.string.settings_hub_navigation_sub))
            add(HubEntry(SettingsSection.VOICE, Sym.VolumeUp, R.string.settings_voice, R.string.settings_hub_voice_sub))
            add(HubEntry(SettingsSection.OFFLINE, Sym.CloudDownload, R.string.settings_offline, R.string.settings_hub_offline_sub))
            add(HubEntry(SettingsSection.SAVED_PLACES, Sym.Star, R.string.settings_saved_places, R.string.settings_hub_saved_sub))
        }
        Spacer(Modifier.height(8.dp))
        GroupedItems(count = rows.size) { index ->
            val row = rows[index]
            var m: Modifier = if (index == 0) topRow else Modifier
            if (row.section == returnTo && pageActive) m = m.dpadAutoFocus(returnFocus)
            GroupedRow(
                headline = stringResource(row.title),
                supporting = stringResource(row.subtitle),
                leading = { Icon(row.icon, contentDescription = null) },
                onClick = { onOpen(row.section, null) },
                modifier = m,
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

private class HubEntry(val section: SettingsSection, val icon: ImageVector, val title: Int, val subtitle: Int)

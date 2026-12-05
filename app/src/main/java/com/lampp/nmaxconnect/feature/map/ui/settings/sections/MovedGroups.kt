package com.lampp.nmaxconnect.feature.map.ui.settings.sections

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.ui.dpadHighlight
import com.lampp.nmaxconnect.feature.map.ui.dpadRowSibling
import com.lampp.nmaxconnect.feature.map.ui.icons.Sym
import com.lampp.nmaxconnect.feature.map.ui.settings.GroupDivider
import com.lampp.nmaxconnect.feature.map.ui.settings.Hint
import com.lampp.nmaxconnect.feature.map.ui.settings.SettingsGroup

// Settings groups shared across screens after the 2026-09-17 reshuffle.

/** Recent "parked here" saves, so an accidental overwrite is recoverable (moved from Navigation
 *  to Saved places, 2026-09-17). */
@Composable
internal fun ParkingHistoryGroup(vm: com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel) {
    // Parking history - recent "parked here" saves, so an accidental overwrite is
    // recoverable (also reachable by long-pressing the P button on the map).
    // Always present (issue #426): the settings search lists "Parking history", and a group
    // that only existed once you had parked led the match to nothing on a fresh install.
    val state by vm.state.collectAsStateWithLifecycle()
    run {
        Spacer(Modifier.height(8.dp))
        SettingsGroup(title = stringResource(R.string.settings_parking_history)) {
            if (state.parkingHistory.isEmpty()) {
                Hint(stringResource(R.string.settings_parking_history_empty))
            } else {
                Box(Modifier.padding(horizontal = 8.dp)) {
                    TextButton(onClick = { vm.clearParkingHistory() }) { Text(stringResource(R.string.parking_history_clear_all)) }
                }
            }
            state.parkingHistory.forEachIndexed { pi, entry ->
                if (pi > 0) GroupDivider()
                val isCurrent = entry.savedAtMillis == state.parkedAtMillis
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Sym.LocalParking,
                        contentDescription = null,
                        tint = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(16.dp))
                    Text(
                        com.lampp.nmaxconnect.feature.map.ui.formatDateTime(androidx.compose.ui.platform.LocalContext.current, entry.savedAtMillis),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    if (isCurrent) {
                        Text(stringResource(R.string.parking_history_current), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    } else {
                        // D-pad: Restore/Delete sit side by side inside the L/R-swallowing Column,
                        // so the pair drives its own LEFT/RIGHT (issue #24 pattern).
                        val rowFocus = remember(entry.savedAtMillis) { List(2) { FocusRequester() } }
                        TextButton(modifier = Modifier.dpadRowSibling(rowFocus, 0), onClick = {
                            vm.restoreParkingFromHistory(entry)
                        }) { Text(stringResource(R.string.parking_history_restore)) }
                        IconButton(modifier = Modifier.dpadHighlight(androidx.compose.foundation.shape.CircleShape).dpadRowSibling(rowFocus, 1), onClick = {
                            vm.deleteParkingHistoryEntry(entry)
                        }) {
                            Icon(Sym.Delete, contentDescription = stringResource(R.string.parking_history_delete), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

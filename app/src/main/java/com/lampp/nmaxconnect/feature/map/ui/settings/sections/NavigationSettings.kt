package com.lampp.nmaxconnect.feature.map.ui.settings.sections

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.ui.NavNorthUp
import com.lampp.nmaxconnect.feature.map.ui.SpeedDisplay
import com.lampp.nmaxconnect.feature.map.ui.Units
import com.lampp.nmaxconnect.feature.map.ui.settings.SettingsScaffold
import com.lampp.nmaxconnect.feature.map.ui.settings.settingsAnchor
import com.lampp.nmaxconnect.ui.components.GroupedItems
import com.lampp.nmaxconnect.ui.components.GroupedRow
import com.lampp.nmaxconnect.ui.components.SectionHeader

/** Navigation sub-screen: only what Google Maps' navigation settings offer. */
@Composable
internal fun NavigationSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    SettingsScaffold(stringResource(R.string.settings_navigation), onBack) { topRow ->
        Spacer(Modifier.height(8.dp))
        GroupedItems(count = 2) { index ->
            val (label, on) = if (index == 0) {
                R.string.settings_speed_display to SpeedDisplay.on.value
            } else {
                R.string.settings_nav_north_up to NavNorthUp.on.value
            }
            val headline = stringResource(label)
            GroupedRow(
                headline = headline,
                trailing = { Switch(checked = on, onCheckedChange = null) },
                onClick = { if (index == 0) SpeedDisplay.set(context, !on) else NavNorthUp.set(context, !on) },
                // The top row: Back routes its DOWN here, UP from here goes back to Back.
                modifier = (if (index == 0) topRow else Modifier).settingsAnchor(headline),
            )
        }
        SectionHeader(stringResource(R.string.settings_units))
        GroupedItems(count = 2) { index ->
            val imperial = index == 1
            val selected = Units.imperial.value == imperial
            val headline = stringResource(if (imperial) R.string.settings_units_imperial else R.string.settings_units_metric)
            GroupedRow(
                headline = headline,
                leading = { RadioButton(selected = selected, onClick = null) },
                modifier = Modifier.settingsAnchor(headline).selectable(selected, role = Role.RadioButton) { Units.set(context, imperial) },
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

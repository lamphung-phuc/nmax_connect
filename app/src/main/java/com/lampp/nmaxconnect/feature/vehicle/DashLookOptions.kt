package com.lampp.nmaxconnect.feature.vehicle

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Traffic
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.settings.DashCardDesign
import com.lampp.nmaxconnect.core.settings.DashCardStyle
import com.lampp.nmaxconnect.core.settings.DashLook
import com.lampp.nmaxconnect.core.settings.DashMapType
import com.lampp.nmaxconnect.core.settings.DashReport
import com.lampp.nmaxconnect.core.settings.DashZoomButtons
import com.lampp.nmaxconnect.ui.components.GroupedItems
import com.lampp.nmaxconnect.ui.components.GroupedRow

/**
 * The dash's look as a group: on the OSM renderer, map type (one of four) and a traffic switch; then zoom buttons
 * (each placement as the dash would show it with this layout, or none), on the Waze dash the report each button's
 * double press drops (with Waze's own icons), and card colours. The card design follows Settings → Dash map.
 */
@Composable
internal fun DashLookOptions(uiState: VehicleUiState, modifier: Modifier = Modifier, onChange: (DashLook) -> Unit) {
    val look = uiState.look
    val wazeIcons = uiState.wazeAlertIcons
    val reports = look.cardDesign == DashCardDesign.WAZE && look.zoomButtons != DashZoomButtons.OFF
    val rows = buildList<@Composable () -> Unit> {
        if (uiState.osmMap) {
            add {
                Choice(stringResource(R.string.dash_map_type), DashMapType.entries, look.mapType, { it.label }) {
                    onChange(look.copy(mapType = it))
                }
            }
            add { TrafficSwitch(look, onChange) }
        }
        add { ZoomVariants(uiState, onChange) }
        if (reports) add { ZoomReports(look, wazeIcons, onChange) }
        add { CardColours(look, onChange) }
    }
    GroupedItems(count = rows.size, modifier = modifier) { rows[it]() }
}

@Composable
private fun CardColours(look: DashLook, onChange: (DashLook) -> Unit) = Choice(
    stringResource(R.string.dash_card_colours),
    DashCardStyle.entries,
    look.cardStyle,
    { it.label },
    supporting = stringResource(R.string.dash_card_colours_body),
) { onChange(look.copy(cardStyle = it)) }

/** Waze dash: the report a double press of + and of − drops, as chips with Waze's own report icons. */
@Composable
private fun ZoomReports(look: DashLook, icons: Map<String, Bitmap>, onChange: (DashLook) -> Unit) {
    Column(Modifier.padding(16.dp)) {
        Text(stringResource(R.string.dash_zoom_reports), style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(R.string.dash_zoom_reports_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ReportChips(stringResource(R.string.dash_report_zoom_in), look.zoomInReport, icons) { onChange(look.copy(zoomInReport = it)) }
        ReportChips(stringResource(R.string.dash_report_zoom_out), look.zoomOutReport, icons) {
            onChange(look.copy(zoomOutReport = it))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReportChips(title: String, selected: DashReport, icons: Map<String, Bitmap>, onPick: (DashReport) -> Unit) {
    Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DashReport.entries.forEach { r ->
            val icon = r.icon?.let(icons::get)
            FilterChip(
                selected = r == selected,
                onClick = { onPick(r) },
                label = { Text(stringResource(r.label)) },
                leadingIcon = icon?.let { b ->
                    { Image(b.asImageBitmap(), contentDescription = null, Modifier.size(FilterChipDefaults.IconSize)) }
                },
            )
        }
    }
}

@Composable
private fun <T> Choice(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> Int,
    supporting: String? = null,
    onPick: (T) -> Unit,
) {
    Column(Modifier.padding(16.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        supporting?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            options.forEachIndexed { i, option ->
                SegmentedButton(
                    selected = option == selected,
                    onClick = { onPick(option) },
                    shape = SegmentedButtonDefaults.itemShape(i, options.size),
                    label = { Text(stringResource(label(option)), maxLines = 1) },
                )
            }
        }
    }
}

@Composable
private fun TrafficSwitch(look: DashLook, onChange: (DashLook) -> Unit) = GroupedRow(
    headline = stringResource(R.string.dash_layer_traffic),
    supporting = stringResource(R.string.dash_layer_traffic_body),
    leading = { Icon(Icons.Filled.Traffic, contentDescription = null) },
    trailing = { Switch(checked = look.traffic, onCheckedChange = null) },
    onClick = { onChange(look.copy(traffic = !look.traffic)) },
)

/** Each zoom-button placement as a picture of this layout's dash with it, picked like a layout. */
@Composable
private fun ZoomVariants(uiState: VehicleUiState, onChange: (DashLook) -> Unit) {
    Column(Modifier.padding(vertical = 16.dp)) {
        Text(
            stringResource(R.string.dash_zoom_buttons),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Text(
            stringResource(R.string.dash_zoom_buttons_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        LazyRow(
            Modifier.padding(top = 8.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(DashZoomButtons.entries) { z ->
                val look = uiState.previewLook.copy(zoomButtons = z)
                LayoutThumb(
                    stringResource(z.label),
                    uiState.layout.copy(look = look),
                    uiState.display,
                    look,
                    uiState.wazeAlertIcons,
                    selected = uiState.look.zoomButtons == z,
                    onClick = { onChange(uiState.look.copy(zoomButtons = z)) },
                )
            }
        }
    }
}

private val DashMapType.label
    get() = when (this) {
        DashMapType.AUTO -> R.string.dash_auto
        DashMapType.LIGHT -> R.string.dash_light
        DashMapType.DARK -> R.string.dash_dark
        DashMapType.SATELLITE -> R.string.dash_satellite
    }

private val DashZoomButtons.label
    get() = when (this) {
        DashZoomButtons.LEFT -> R.string.dash_zoom_left
        DashZoomButtons.MIDDLE -> R.string.dash_zoom_middle
        DashZoomButtons.OFF -> R.string.dash_zoom_off
    }

private val DashReport.label
    get() = when (this) {
        DashReport.NONE -> R.string.dash_zoom_off
        DashReport.POLICE -> R.string.dash_report_police
        DashReport.TRAFFIC_JAM -> R.string.dash_report_traffic_jam
        DashReport.ACCIDENT -> R.string.dash_report_accident
        DashReport.HAZARD -> R.string.dash_report_hazard
    }

private val DashCardStyle.label
    get() = when (this) {
        DashCardStyle.AUTO -> R.string.dash_auto
        DashCardStyle.LIGHT -> R.string.dash_light
        DashCardStyle.DARK -> R.string.dash_dark
    }

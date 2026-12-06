package com.lampp.nmaxconnect.feature.map.ui.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.ui.Buildings3d
import com.lampp.nmaxconnect.feature.map.ui.MapMenu
import com.lampp.nmaxconnect.feature.map.ui.SatelliteLayer
import com.lampp.nmaxconnect.feature.map.ui.Topography
import com.lampp.nmaxconnect.feature.map.ui.Traffic
import com.lampp.nmaxconnect.feature.map.ui.TransitLayer
import com.lampp.nmaxconnect.feature.map.ui.dpadClickable
import com.lampp.nmaxconnect.feature.map.ui.dpadHighlight
import com.lampp.nmaxconnect.feature.map.ui.icons.Sym
import com.lampp.nmaxconnect.feature.map.ui.icons.SymOutlined
import com.lampp.nmaxconnect.feature.map.ui.rememberDpadAutoFocus
import com.lampp.nmaxconnect.feature.map.ui.theme.AppTheme
import com.lampp.nmaxconnect.feature.map.ui.theme.MapThemeMode
import com.lampp.nmaxconnect.feature.map.ui.theme.isMapDark

/**
 * The browse map's top-right layers button and the panel it opens (issue #782): picture tiles in
 * two groups, Map type (light, dark or satellite, one chosen) and Map details (traffic, transit
 * lines, terrain, 3D buildings, each on or off). The tiles flip the same holders Settings does, so
 * the two stay in sync.
 * One call from MapScreen, which has no room for more (see the size notes there) and keeps only
 * the gate that decides when the button shows.
 */
@Composable
internal fun BoxScope.LayersCorner(vm: MapViewModel, landscapeChrome: Boolean) {
    var open by remember { mutableStateOf(false) }
    // The button takes the accent while something beyond the default map is on. 3D buildings are
    // on by default, so they do not count.
    val anyLayerOn = SatelliteLayer.on.value || Traffic.on.value || TransitLayer.on.value || Topography.on.value
    Box(
        modifier = Modifier
            .align(Alignment.TopEnd)
            .statusBarsPadding()
            // One-line landscape chrome: the chips sit beside the bar, so the button rises a
            // whole row (matches the compass margin in MapCanvas). 23 dp from the end puts
            // this 42 dp button's center on the line the other map buttons share (#778).
            .padding(top = if (landscapeChrome) 74.dp else 128.dp, end = 23.dp),
    ) {
        Surface(
            color = mapButtonColor(),
            shape = CircleShape,
            modifier = Modifier.size(42.dp).dpadHighlight(CircleShape),
        ) {
            IconButton(onClick = { open = true }) {
                Icon(
                    SymOutlined.Layers,
                    contentDescription = stringResource(R.string.map_layers),
                    tint = if (anyLayerOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(2.dp),
                )
            }
        }
        // MapMenu, not a bare DropdownMenu (docs/dpad.md): a Popup cannot be pre-focused, so a
        // key-first device gets the chooser dialog, and the first tile takes focus on open.
        MapMenu(expanded = open, onDismissRequest = { open = false }) {
            LayersPanel(vm, onClose = { open = false })
        }
    }
}

/** Tiles per row. Four keeps the panel inside a 4a-sized portrait screen under the button. */
private const val COLUMNS = 4
private val TILE_W = 68.dp
private val PICTURE_H = 48.dp
private val TILE_GAP = 6.dp

/** One tile: its label, whether it is the chosen or on one (ringed), what a press does, the
 *  requester for the tile that takes focus when the panel opens, and its picture. */
private class Tile(
    val label: String,
    val on: Boolean,
    val onClick: () -> Unit,
    val focus: FocusRequester? = null,
    val picture: @Composable (on: Boolean) -> Unit,
)

@Composable
private fun LayersPanel(vm: MapViewModel, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val firstTile = rememberDpadAutoFocus()
    val satellite = SatelliteLayer.on.value
    val dark = isMapDark()
    Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        // Map type is one choice: light, dark, or satellite over them. Picking light or dark while
        // satellite is on turns satellite off, which is what choosing a map type means; the
        // satellite tile itself toggles, so a second press returns to the map. Until the first pick
        // the map follows the app theme, and the tile for what it shows now is the chosen one.
        GroupTitle(stringResource(R.string.map_layers_type))
        TileRows(
            listOf(MapThemeMode.LIGHT to R.string.settings_theme_light, MapThemeMode.DARK to R.string.settings_theme_dark).mapIndexed { i, (mode, label) ->
                val darkTile = mode == MapThemeMode.DARK
                Tile(
                    label = stringResource(label),
                    on = !satellite && dark == darkTile,
                    focus = firstTile.takeIf { i == 0 },
                    onClick = {
                        AppTheme.setMap(ctx, mode)
                        if (satellite) {
                            SatelliteLayer.set(ctx, false)
                            vm.onSatelliteToggled()
                        }
                    },
                ) { LookSwatch(if (darkTile) MAP_DARK else MAP_LIGHT) }
            } + Tile(
                label = stringResource(R.string.map_layers_satellite),
                on = satellite,
                onClick = {
                    SatelliteLayer.set(ctx, !satellite)
                    vm.onSatelliteToggled()
                },
            ) { SatelliteSwatch() },
        )
        GroupTitle(stringResource(R.string.map_layers_details))
        TileRows(
            listOf(
                Tile(stringResource(R.string.map_layers_traffic), Traffic.on.value, { Traffic.set(ctx, !Traffic.on.value) }) {
                    GlyphDisc(Sym.Traffic, it)
                },
                Tile(stringResource(R.string.map_layers_transit), TransitLayer.on.value, { TransitLayer.set(ctx, !TransitLayer.on.value) }) {
                    GlyphDisc(Sym.Train, it)
                },
                Tile(stringResource(R.string.map_layers_terrain), Topography.on.value, { Topography.set(ctx, !Topography.on.value) }) {
                    GlyphDisc(Sym.Terrain, it)
                },
                Tile(stringResource(R.string.settings_buildings_3d), Buildings3d.on.value, { Buildings3d.set(ctx, !Buildings3d.on.value) }) {
                    GlyphDisc(Sym.Apartment, it)
                },
            ),
        )
        Spacer(Modifier.height(4.dp))
        // Driving mode (issue #727): the map alone in the drive's layout, from the map's own
        // panel. Its bar's X comes back to this button.
        ActionRow(stringResource(R.string.driving_mode), Sym.DirectionsCar) { onClose(); vm.enterDrivingMode() }
    }
}

/** A row that does one thing and closes the panel: the glyph, the label, nothing else. */
@Composable
private fun ActionRow(text: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .dpadHighlight(MaterialTheme.shapes.small)
            .clip(MaterialTheme.shapes.small)
            .dpadClickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun GroupTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 4.dp),
    )
}

/** The tiles in rows of [COLUMNS], left to right then down, which is also the arrow-key order. */
@Composable
private fun TileRows(tiles: List<Tile>) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        tiles.chunked(COLUMNS).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(TILE_GAP), verticalAlignment = Alignment.Top) {
                row.forEach { LayerTile(it) }
            }
        }
    }
}

/** A picture with its label under it. The chosen or on tile wears a primary-color ring on the
 *  picture and a primary label; the focus ring (orange, `dpadHighlight`) goes around the whole
 *  tile, so the two never read as one. OK on a focused tile is the tap. */
@Composable
private fun LayerTile(tile: Tile) {
    val shape = MaterialTheme.shapes.medium
    val pictureShape = MaterialTheme.shapes.medium
    val scheme = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(TILE_W)
            .then(if (tile.focus != null) Modifier.focusRequester(tile.focus) else Modifier)
            .dpadHighlight(shape)
            .clip(shape)
            .dpadClickable(onClick = tile.onClick)
            .padding(4.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(PICTURE_H)
                .clip(pictureShape)
                .border(if (tile.on) 2.5.dp else 1.dp, if (tile.on) scheme.primary else scheme.outlineVariant, pictureShape),
        ) { tile.picture(tile.on) }
        Spacer(Modifier.height(4.dp))
        Text(
            tile.label,
            style = MaterialTheme.typography.labelSmall,
            color = if (tile.on) scheme.primary else scheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A detail tile's picture: the glyph the app uses for that thing on a disc, the disc filled with
 *  the primary color while the detail is on. */
@Composable
private fun GlyphDisc(icon: ImageVector, on: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize().background(if (on) scheme.primaryContainer else scheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(32.dp).background(if (on) scheme.primary else scheme.secondaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = if (on) scheme.onPrimary else scheme.onSecondaryContainer, modifier = Modifier.size(20.dp))
        }
    }
}

/** The colors a look's swatch is drawn from: its land, water, park, buildings, a minor and a major road. */
private class LookPalette(
    val land: Color,
    val water: Color,
    val park: Color,
    val building: Color,
    val minor: Color,
    val major: Color,
)

// The palette `applyLight` and `applyDark` paint over Liberty (MapCanvas).
private val MAP_LIGHT = LookPalette(
    land = Color(0xFFF8F7F7), water = Color(0xFF90DAEE), park = Color(0xFFD3F8E1), building = Color(0xFFE8E9ED),
    minor = Color(0xFFAAB9C9), major = Color(0xFF8AA4C0),
)
private val MAP_DARK = LookPalette(
    land = Color(0xFF162640), water = Color(0xFF000D2A), park = Color(0xFF0D3847), building = Color(0xFF1C3B69),
    minor = Color(0xFF3D5A77), major = Color(0xFF476789),
)

/** A look's swatch: its land with a water patch, a park patch, two buildings and three roads in
 *  that look's own colors, drawn here rather than loaded. */
@Composable
private fun LookSwatch(palette: LookPalette) {
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        drawRect(palette.land)
        drawOval(palette.water, topLeft = Offset(0.62f * w, -0.38f * h), size = Size(0.7f * w, 0.84f * h))
        drawRoundRect(palette.park, topLeft = Offset(0.07f * w, 0.56f * h), size = Size(0.36f * w, 0.36f * h), cornerRadius = CornerRadius(3.dp.toPx()))
        drawRect(palette.building, topLeft = Offset(0.1f * w, 0.12f * h), size = Size(0.13f * w, 0.17f * h))
        drawRect(palette.building, topLeft = Offset(0.28f * w, 0.1f * h), size = Size(0.1f * w, 0.2f * h))
        drawLine(palette.major, Offset(0f, 0.44f * h), Offset(w, 0.44f * h), strokeWidth = 3.dp.toPx())
        drawLine(palette.minor, Offset(0.52f * w, 0f), Offset(0.52f * w, h), strokeWidth = 2.dp.toPx())
        drawLine(palette.minor, Offset(0.52f * w, 0.78f * h), Offset(w, 0.78f * h), strokeWidth = 2.dp.toPx())
    }
}

/** Imagery from above: dark green ground, a darker wood, a gray built-up block and pale roads. */
@Composable
private fun SatelliteSwatch() {
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        drawRect(Color(0xFF3B5230))
        drawOval(Color(0xFF2B3F23), topLeft = Offset(-0.2f * w, -0.3f * h), size = Size(0.75f * w, 0.8f * h))
        drawRoundRect(Color(0xFF7D8078), topLeft = Offset(0.5f * w, 0.5f * h), size = Size(0.6f * w, 0.6f * h), cornerRadius = CornerRadius(2.dp.toPx()))
        drawRect(Color(0xFF5E6159), topLeft = Offset(0.56f * w, 0.58f * h), size = Size(0.14f * w, 0.14f * h))
        drawRect(Color(0xFF5E6159), topLeft = Offset(0.76f * w, 0.6f * h), size = Size(0.16f * w, 0.12f * h))
        drawRect(Color(0xFF5E6159), topLeft = Offset(0.6f * w, 0.8f * h), size = Size(0.2f * w, 0.12f * h))
        drawLine(Color(0xFFB5B3A8), Offset(0f, 0.42f * h), Offset(w, 0.42f * h), strokeWidth = 2.dp.toPx())
        drawLine(Color(0xFFB5B3A8), Offset(0.45f * w, 0f), Offset(0.45f * w, h), strokeWidth = 1.5f.dp.toPx())
    }
}

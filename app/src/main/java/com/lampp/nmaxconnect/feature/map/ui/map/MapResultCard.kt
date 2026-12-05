package com.lampp.nmaxconnect.feature.map.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.model.Place
import com.lampp.nmaxconnect.feature.map.ui.dpadHighlight
import com.lampp.nmaxconnect.feature.map.ui.formatDistance
import com.lampp.nmaxconnect.feature.map.ui.icons.Sym
import com.lampp.nmaxconnect.feature.map.ui.icons.SymOutlined
import com.lampp.nmaxconnect.feature.map.ui.place.atWidth
import java.util.Locale

/** One Google-style result card: photo strip, text block, action pills. Split out of
 *  SearchResults: the list body overflowed the 64KB per-method bytecode limit. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ResultPlaceCard(
    place: Place,
    showAddress: Boolean,
    selected: Boolean? = null, // null outside a selection; else whether this card is picked
    onLongPress: (() -> Unit)? = null,
    onPick: () -> Unit,
    onActionDirections: () -> Unit,
    onActionCall: () -> Unit,
    onActionShare: () -> Unit,
    onActionMenu: () -> Unit,
) {
    // Gallery is display-sized only: the w320-h220 search payloads decode at list
    // size (400px wide cells) instead of full-res, which was the scroll jank.
    val gallery = remember(place.id, place.photoUrls) { place.photoUrls.take(3) }
    // Google-style result card: photo strip FIRST (full-bleed), then the text
    // block, then the action pills. Cards breathe with a plain gap, no bars.
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (selected == true) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)) else Modifier)
            .dpadHighlight(MaterialTheme.shapes.small)
            .combinedClickable(onClick = { onPick() }, onLongClick = onLongPress),
    ) {
        // Photo strip with GROUPED outer corners (16dp outside, square
        // where images touch), full-bleed above the text, Google-style.
        // Any photo at all shows: a single photo fills the strip.
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 14.dp),
        ) {
            // Bigger, more legible rows (the address/category line read too
            // small before): name at titleMedium, the secondary lines bumped
            // from bodySmall→bodyMedium with a touch more breathing room.
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selected != null) Icon(
                    if (selected) Sym.CheckCircle else SymOutlined.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 10.dp).size(22.dp),
                )
                // A custom map's marker leads with its own icon, or a dot in its color.
                if (place.pinIconUrl != null) {
                    coil.compose.AsyncImage(model = place.pinIconUrl, contentDescription = null, modifier = Modifier.padding(end = 10.dp).size(26.dp))
                } else if (place.pinColor != null) {
                    Box(Modifier.padding(end = 10.dp).size(14.dp).background(Color(place.pinColor!!), androidx.compose.foundation.shape.CircleShape))
                } else if (place.id.startsWith(MapViewModel.ROUTE_ROW_ID)) {
                    Icon(Sym.Directions, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 10.dp).size(22.dp))
                }
                Text(place.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            place.rating?.let { r ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 3.dp),
                ) {
                    Text(
                        String.format(Locale.US, "%.1f", r),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    // One line, as on Google's cards: the number, one star, the count, then distance,
                    // price and kind, cut with an ellipsis when the card is narrow.
                    Icon(Sym.Star, contentDescription = null, tint = com.lampp.nmaxconnect.feature.map.ui.StarGold, modifier = Modifier.padding(horizontal = 2.dp).size(15.dp))
                    val rest = listOfNotNull(
                        place.reviewCount?.let { "($it)" },
                        place.distanceMeters?.let { formatDistance(it) },
                        place.priceText,
                        place.category,
                    ).joinToString(" · ")
                    if (rest.isNotEmpty()) {
                        Text(
                            rest, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // An unrated row (an address, a place from the downloaded data) keeps its own line.
            val sub = if (place.rating != null) "" else listOfNotNull(
                place.distanceMeters?.let { formatDistance(it) },
                place.priceText,
                place.category,
            ).joinToString(" · ")
            if (sub.isNotEmpty()) {
                Text(
                    sub,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
            // Full address (city/state/zip) to disambiguate similar names
            // and identical-looking residential addresses. A rated business whose name is the
            // only one of its kind in the list goes without, as on Google's cards, but only when
            // the card has its photos to tell it by (they can be turned off).
            place.address?.takeIf { showAddress || gallery.isEmpty() }?.let { addr ->
                Text(
                    addr,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
            // Gas stations: the live price on its own line under the address, bold with a
            // pump glyph in the title ink so it pops out of the row (user 2026-07-10).
            place.fuelPrice?.let { fp ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    Icon(
                        Sym.LocalGasStation,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        fp,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(start = 5.dp),
                    )
                }
            }
            if (place.permanentlyClosed) {
                Text(
                    stringResource(R.string.mapscreen_permanently_closed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 3.dp),
                )
            } else place.statusText?.let { status ->
                com.lampp.nmaxconnect.feature.map.ui.StatusText(
                    status,
                    openNow = place.openNow,
                    style = MaterialTheme.typography.bodyMedium,
                    dim = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
            // The owner's note on a saved place - the whole point of putting it in a
            // list ("this restaurant's fish is better than its chicken"), so the list
            // view must show it, not just the place sheet.
            place.savedNote?.let { note ->
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.Top) {
                    Icon(
                        Sym.FormatQuote,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        note,
                        style = MaterialTheme.typography.bodyMedium,
                        fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // Google-style service checks ("✓ Dine-in · ✓ Takeout · ✓ Delivery")
            // under the hours, from the About fetch.
            val checks =
                remember(place.id, place.about) { com.lampp.nmaxconnect.feature.map.ui.place.attributeHighlights(place.about).take(3) }
            if (checks.isNotEmpty()) {
                // One line, cut with an ellipsis: three long ones ran off the card.
                Text(
                    checks.distinct().joinToString("  ·  ") { "\u2713 $it" },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
                )
            }
            // The photos come after the facts, as on Google's cards: name, rating and hours lead.
            if (gallery.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    gallery.forEachIndexed { i, url ->
                        val corners = when {
                            gallery.size == 1 -> MaterialTheme.shapes.medium
                            i == 0 -> RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp)
                            i == gallery.lastIndex -> RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp)
                            else -> RoundedCornerShape(0.dp)
                        }
                        coil.compose.AsyncImage(
                            model = url.atWidth(400),
                            contentDescription = null,
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier
                                .weight(1f)
                                .height(96.dp)
                                .clip(corners)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f)),
                        )
                    }
                }
            }
            // Per-row action buttons, all filled: they act on the ROW's place directly, without opening it.
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 14.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ResultActionButton(
                    icon = Sym.Directions,
                    label = stringResource(R.string.place_directions),
                    primary = true,
                    onClick = { onActionDirections() },
                )
                if (!place.phone.isNullOrBlank()) {
                    ResultActionButton(
                        icon = Sym.Call,
                        label = stringResource(R.string.place_call),
                        primary = false,
                        onClick = { onActionCall() },
                    )
                }
                place.website?.let { site ->
                    val ctx = LocalContext.current
                    ResultActionButton(
                        icon = Sym.Language,
                        label = stringResource(R.string.place_website),
                        primary = false,
                        onClick = { runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(site))) } },
                    )
                }
                ResultActionButton(
                    icon = Sym.Share,
                    label = stringResource(R.string.place_share),
                    primary = false,
                    iconOnly = true, // four labeled pills ran off the card
                    onClick = { onActionShare() },
                )
                // Menu opens the sheet straight onto its Menu tab (Google's
                // row-level Menu button). Only when menu photos exist.
                if (com.lampp.nmaxconnect.feature.map.ui.place.hasMenuPhotos(place)) {
                    ResultActionButton(
                        icon = Sym.List,
                        label = stringResource(R.string.place_tab_menu),
                        primary = false,
                        onClick = { onActionMenu() },
                    )
                }
            }
        } // text column (16dp inset)
    } // card column
}

/** Google result-card action: Directions is the filled primary pill (#A8C7FA bg,
 *  #062E6F ink); Call/Share are transparent outlined pills (#5F6368 hairline, #A8C7FA ink). */
@Composable
private fun ResultActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    primary: Boolean,
    iconOnly: Boolean = false,
    onClick: () -> Unit,
) {
    val pill = androidx.compose.foundation.shape.CircleShape
    // Every button is filled, as on Google's cards: the first in the accent, the rest in its tint.
    val scheme = MaterialTheme.colorScheme
    val ink = if (primary) scheme.onPrimary else scheme.onSecondaryContainer
    Row(
        Modifier
            .clip(pill)
            .background(if (primary) scheme.primary else scheme.secondaryContainer)
            .dpadHighlight(pill)
            .clickable(onClick = onClick)
            .padding(horizontal = if (iconOnly) 10.dp else 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = if (iconOnly) label else null, tint = ink, modifier = Modifier.size(18.dp))
        if (!iconOnly) {
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1)
        }
    }
}

package com.lampp.nmaxconnect.feature.trips

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.trips.Trip
import kotlin.math.cos
import kotlin.math.min

/**
 * Where a share card puts the ride's numbers, after the overlays of running and cycling apps (a stats bar, a big
 * number, a stat column, a route sticker, a poster, a floating badge, a split panel). [mapClear] keeps the map's
 * route out from under that text.
 */
internal enum class ShareStyle(val label: Int, val mapClear: MapClear) {
    Stats(R.string.trip_share_style_stats, MapClear(bottom = 0.4f)),
    Bold(R.string.trip_share_style_bold, MapClear(bottom = 0.66f)),
    Minimal(R.string.trip_share_style_minimal, MapClear(left = 0.45f)),
    Route(R.string.trip_share_style_route, MapClear(bottom = 0.5f)),
    Poster(R.string.trip_share_style_poster, MapClear(top = 0.42f, bottom = 0.2f)),
    Badge(R.string.trip_share_style_badge, MapClear(bottom = 0.38f)),
    Split(R.string.trip_share_style_split, MapClear(bottom = 0.45f)),
}

/** What darkens a picture under this style's white text; none where the text sits on its own panel. */
internal fun ShareStyle.scrim(alpha: Float): Brush {
    val dark = Color.Black.copy(alpha = alpha)
    return when (this) {
        ShareStyle.Stats -> Brush.verticalGradient(0.4f to Color.Transparent, 1f to dark)
        ShareStyle.Bold, ShareStyle.Route -> SolidColor(dark.copy(alpha = alpha / 2))
        ShareStyle.Minimal -> Brush.verticalGradient(0f to dark, 0.6f to Color.Transparent)
        ShareStyle.Poster -> Brush.verticalGradient(0f to dark, 0.45f to Color.Transparent, 0.75f to Color.Transparent, 1f to dark)
        ShareStyle.Badge, ShareStyle.Split -> SolidColor(Color.Transparent)
    }
}

/**
 * The style's text over the card, in [LocalContentColor]; the Route style draws [route] as a line (none when empty).
 */
@Composable
internal fun BoxScope.ShareOverlay(style: ShareStyle, trip: Trip, route: List<GeoPoint>) {
    when (style) {
        ShareStyle.Stats -> StatsLayout(trip)
        ShareStyle.Bold -> BoldLayout(trip)
        ShareStyle.Minimal -> MinimalLayout(trip)
        ShareStyle.Route -> RouteLayout(trip, route.takeIf { it.size >= 2 })
        ShareStyle.Poster -> PosterLayout(trip)
        ShareStyle.Badge -> BadgeLayout(trip)
        ShareStyle.Split -> SplitLayout(trip)
    }
}

@Composable
private fun BoxScope.StatsLayout(trip: Trip) {
    Column(Modifier.align(Alignment.BottomStart).padding(24.dp)) {
        Text(tripStart(trip), style = MaterialTheme.typography.titleMedium)
        StatRow(trip, Modifier.padding(top = 12.dp, bottom = 16.dp))
        Brand()
    }
}

@Composable
private fun BoxScope.BoldLayout(trip: Trip) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.align(Alignment.Center)) {
        Text(stringResource(R.string.trip_distance), style = MaterialTheme.typography.titleMedium)
        Text(
            km(trip.distanceKm),
            style = MaterialTheme.typography.displayLarge.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
        )
        Text(listOf(duration(trip.durationMs), avg(trip)).joinToString(" · "), style = MaterialTheme.typography.titleMedium)
    }
    Brand(Modifier.align(Alignment.BottomCenter).padding(24.dp))
}

@Composable
private fun BoxScope.MinimalLayout(trip: Trip) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.align(Alignment.TopStart).padding(24.dp)) {
        CardStat(R.string.trip_distance, km(trip.distanceKm))
        CardStat(R.string.trip_total_time, duration(trip.durationMs))
        CardStat(R.string.trip_avg_speed, avg(trip))
        if (trip.maxSpeedKmh > 0) CardStat(R.string.trip_max_speed, speed(trip.maxSpeedKmh.toDouble(), decimals = 0))
        Brand(Modifier.padding(top = 4.dp))
    }
}

/** Sticker-like: the route as a line, then the stats stacked and centred; on the map, the stats sit under its route. */
@Composable
private fun BoxScope.RouteLayout(trip: Trip, route: List<GeoPoint>?) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.align(if (route != null) Alignment.Center else Alignment.BottomCenter).padding(24.dp),
    ) {
        // Takes what the stats leave: on a 1:1 card the full 150 dp pushed the wordmark out of the card.
        route?.let {
            RouteLine(it, LocalContentColor.current, Modifier.weight(1f, fill = false).size(200.dp, 150.dp).padding(bottom = 8.dp))
        }
        CardStat(R.string.trip_distance, km(trip.distanceKm), centered = true)
        CardStat(R.string.trip_total_time, duration(trip.durationMs), centered = true)
        CardStat(R.string.trip_avg_speed, avg(trip), centered = true)
        Brand(Modifier.padding(top = 4.dp))
    }
}

/** The distance as a poster headline, the rest along the bottom. */
@Composable
private fun BoxScope.PosterLayout(trip: Trip) {
    Column(Modifier.align(Alignment.TopStart).padding(24.dp)) {
        Text(
            "%,.1f".format(trip.distanceKm),
            style = MaterialTheme.typography.displayLarge.copy(fontSize = 96.sp, lineHeight = 96.sp, fontWeight = FontWeight.Black),
        )
        Text(
            stringResource(R.string.trip_km_unit).uppercase(),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
        )
        Text(tripStart(trip), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
    }
    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(24.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.weight(1f)) {
            CardStat(R.string.trip_total_time, duration(trip.durationMs))
            CardStat(R.string.trip_avg_speed, avg(trip))
        }
        Brand()
    }
}

/** A floating translucent card with the stats. */
@Composable
private fun BoxScope.BadgeLayout(trip: Trip) {
    Column(
        Modifier.align(Alignment.BottomCenter)
            .padding(20.dp)
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = BADGE_ALPHA), RoundedCornerShape(24.dp))
            .padding(20.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tripStart(trip), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Brand()
            }
            StatRow(trip, Modifier.padding(top = 12.dp))
        }
    }
}

/** The picture on top, the stats on a solid panel underneath. */
@Composable
private fun BoxScope.SplitLayout(trip: Trip) {
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(24.dp)) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tripStart(trip), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Brand()
            }
            StatRow(trip, Modifier.padding(top = 16.dp))
        }
    }
}

@Composable
private fun StatRow(trip: Trip, modifier: Modifier = Modifier) {
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = modifier) {
        CardStat(R.string.trip_distance, km(trip.distanceKm))
        CardStat(R.string.trip_total_time, duration(trip.durationMs))
        CardStat(R.string.trip_avg_speed, avg(trip))
    }
}

@Composable
private fun avg(trip: Trip) = speed(trip.avgSpeedKmh, decimals = 0)

@Composable
private fun CardStat(label: Int, value: String, centered: Boolean = false) {
    Column(horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
        val align = if (centered) TextAlign.Center else TextAlign.Start
        val valueStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum")
        Text(value, style = valueStyle, textAlign = align)
        val labelColor = LocalContentColor.current.copy(alpha = 0.8f)
        Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = labelColor, textAlign = align)
    }
}

/** The app's wordmark in the content colour (the app is never named in plain text on a card). */
@Composable
internal fun Brand(modifier: Modifier = Modifier) {
    Image(
        painterResource(R.drawable.ic_wordmark),
        contentDescription = stringResource(R.string.app_name),
        colorFilter = ColorFilter.tint(LocalContentColor.current),
        modifier = modifier.size(BRAND_HEIGHT * WORDMARK_RATIO, BRAND_HEIGHT),
    )
}

/** [route] drawn to fit the area, north up, start and end dotted. */
@Composable
private fun RouteLine(route: List<GeoPoint>, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val points = fitRoute(route, size)
        val line = Path().apply {
            moveTo(points.first().x, points.first().y)
            points.drop(1).forEach { lineTo(it.x, it.y) }
        }
        drawPath(line, color, style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(color, radius = 6.dp.toPx(), center = points.first())
        drawCircle(color, radius = 6.dp.toPx(), center = points.last(), style = Stroke(width = 3.dp.toPx()))
    }
}

/**
 * [route] in [area] pixels: equirectangular (longitude shrunk by the latitude's cosine, fine for a ride), scaled to fit
 * keeping its shape, centred, north up.
 */
internal fun fitRoute(route: List<GeoPoint>, area: Size): List<Offset> {
    val lngScale = cos(Math.toRadians(route.sumOf { it.lat } / route.size))
    val xs = route.map { it.lng * lngScale }
    val ys = route.map { -it.lat }
    val w = (xs.max() - xs.min()).takeIf { it > 0 } ?: 1e-9
    val h = (ys.max() - ys.min()).takeIf { it > 0 } ?: 1e-9
    val scale = min(area.width / w, area.height / h)
    val dx = (area.width - w * scale) / 2
    val dy = (area.height - h * scale) / 2
    return xs.indices.map { Offset(((xs[it] - xs.min()) * scale + dx).toFloat(), ((ys[it] - ys.min()) * scale + dy).toFloat()) }
}

private val BRAND_HEIGHT = 16.dp
private const val WORDMARK_RATIO = 396f / 79f // ic_wordmark's viewport
private const val BADGE_ALPHA = 0.45f

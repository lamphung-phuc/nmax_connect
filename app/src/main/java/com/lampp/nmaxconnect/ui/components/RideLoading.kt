package com.lampp.nmaxconnect.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.House
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Park
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lampp.nmaxconnect.ui.theme.NmaxConnectTheme
import kotlin.math.PI
import kotlin.math.sin

private val SceneSize = 168.dp
private val RoadFromBottom = 50.dp
private val BikeSize = 60.dp

// One roadside item in the circle at a time: the next enters only after the last has left.
private val Gap = 240.dp
private const val ITEM_MS = 2_800
private val LaneStep = 24.dp

// Lane dashes move at the scenery's speed, so the road and the roadside agree.
private const val DASH_MS = ITEM_MS * 24 / 240
private const val BOB_MS = 260
private const val DUST_MS = 900
private const val DUST_PUFFS = 4

/** Alpha mask only (DstIn): opaque in the middle, gone at the circle's edge. */
private val EdgeFade = arrayOf(0.7f to Color.Black, 1f to Color.Transparent)

/** Roadside things the bike rides past, with their size. */
private val Scenery: List<Pair<ImageVector, Dp>> = listOf(
    Icons.Filled.House to 48.dp,
    Icons.Filled.Park to 52.dp,
    Icons.Filled.Landscape to 64.dp,
    Icons.Filled.LocalGasStation to 42.dp,
    Icons.Filled.Park to 44.dp,
    Icons.Filled.House to 42.dp,
)

/**
 * Full-screen cover with a motorbike riding past houses, trees and mountains, and [text] under it.
 * It swallows touches so the map under it can't be dragged; [actions] sit below the text.
 */
@Composable
fun RideLoading(text: String, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(24.dp),
        ) {
            RideScene()
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(top = 16.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 16.dp), content = actions)
        }
    }
}

@Composable
private fun RideScene() {
    val loop = rememberInfiniteTransition(label = "ride")
    val travel by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(ITEM_MS * Scenery.size, easing = LinearEasing)), label = "travel")
    val dash by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(DASH_MS, easing = LinearEasing)), label = "dash")
    val dust by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(DUST_MS, easing = LinearEasing)), label = "dust")
    val bob by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(BOB_MS), RepeatMode.Reverse), label = "bob")
    val scenery = MaterialTheme.colorScheme.outlineVariant
    val road = MaterialTheme.colorScheme.onSurfaceVariant
    val bike = MaterialTheme.colorScheme.primary
    val puff = MaterialTheme.colorScheme.outlineVariant
    Box(
        Modifier
            .size(SceneSize)
            // No disc: the scene fades out toward a circle's edge, so it melts into the page.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(Brush.radialGradient(*EdgeFade), blendMode = BlendMode.DstIn)
            },
    ) {
        Scenery.forEachIndexed { i, (icon, size) ->
            Icon(
                icon,
                contentDescription = null,
                tint = scenery,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(bottom = RoadFromBottom - size * 0.08f)
                    .size(size)
                    // Read in the draw phase: the scroll never recomposes. Each item wraps round the loop.
                    .graphicsLayer {
                        val span = Gap.toPx() * Scenery.size
                        translationX = (i * Gap.toPx() - travel * span).mod(span) - size.toPx()
                    },
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            val roadY = this.size.height - RoadFromBottom.toPx()
            drawLine(road, Offset(0f, roadY), Offset(this.size.width, roadY), strokeWidth = 2.dp.toPx())
            val laneY = roadY + 7.dp.toPx()
            val step = LaneStep.toPx()
            var x = -dash * step
            while (x < this.size.width) {
                drawLine(road, Offset(x, laneY), Offset(x + 9.dp.toPx(), laneY), 2.dp.toPx(), StrokeCap.Round)
                x += step
            }
            // Dust kicked up behind the rear wheel: puffs drift back, billow up, swell and fade.
            val rearX = center.x - BikeSize.toPx() * 0.36f
            repeat(DUST_PUFFS) { i ->
                val t = (dust + i.toFloat() / DUST_PUFFS) % 1f
                val wobble = sin((t * 2f + i * 0.37f) * 2f * PI.toFloat()) * 2.dp.toPx()
                drawCircle(
                    color = puff,
                    radius = 3.dp.toPx() + t * 8.dp.toPx(),
                    center = Offset(rearX - t * 44.dp.toPx(), roadY - 4.dp.toPx() - t * 11.dp.toPx() + wobble),
                    alpha = (1f - t) * (1f - t),
                )
            }
        }
        Icon(
            Icons.Filled.TwoWheeler,
            contentDescription = null,
            tint = bike,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = RoadFromBottom - BikeSize * 0.2f)
                .size(BikeSize)
                .graphicsLayer { translationY = -bob * 1.5.dp.toPx() },
        )
    }
}

@PreviewLightDark
@Composable
private fun RideLoadingPreview() {
    NmaxConnectTheme {
        RideLoading(text = "Finding your route…") {
            TextButton(onClick = {}) { Text("Show map") }
        }
    }
}

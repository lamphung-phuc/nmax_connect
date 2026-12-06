package com.lampp.nmaxconnect.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.lampp.nmaxconnect.ui.theme.AppMotion
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * A grouped row with one hidden action at its end. A small [icon] in [containerColor] hints at it; swiping the row to
 * the start, or tapping the hint, opens it as a button ([icon] full size over [label]). A tap on the button runs
 * [onAction] and closes it; a tap on the row or a swipe back closes it. [content] gets the row's own click, which closes
 * the button instead of opening while it's open. TalkBack gets [actionDescription] as a custom action.
 */
@Composable
fun SwipeToReveal(
    icon: ImageVector,
    label: String,
    actionDescription: String,
    revealDescription: String,
    containerColor: Color,
    contentColor: Color,
    onAction: () -> Unit,
    onClick: () -> Unit,
    content: @Composable (onClick: () -> Unit) -> Unit,
) {
    val density = LocalDensity.current
    val revealPx = with(density) { REVEAL_WIDTH.toPx() }
    val state = remember(revealPx) {
        AnchoredDraggableState(RowSwipe.Closed, DraggableAnchors { RowSwipe.Closed at 0f; RowSwipe.Open at -revealPx })
    }
    val scope = rememberCoroutineScope()
    val open = state.currentValue == RowSwipe.Open
    val opened = rememberOpenReveal(open) { scope.launch { state.animateTo(RowSwipe.Closed) } }
    val offset = state.offset.takeUnless { it.isNaN() } ?: 0f
    val fraction = (-offset / revealPx).coerceIn(0f, 1f)
    Box(Modifier.semantics { customActions = listOf(CustomAccessibilityAction(actionDescription) { onAction(); true }) }) {
        Box(Modifier.matchParentSize()) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .onGloballyPositioned { opened.button = it }
                    .fillMaxHeight()
                    .width(with(density) { (HINT_WIDTH.toPx() - offset).toDp() })
                    // A grouped row's gap and inner corners; the square end takes the card's own corners.
                    .padding(start = 2.dp)
                    .clip(MaterialTheme.shapes.extraSmall.copy(topEnd = CornerSize(0.dp), bottomEnd = CornerSize(0.dp)))
                    .background(containerColor)
                    .clickable(onClickLabel = if (open) actionDescription else revealDescription) {
                        scope.launch { state.animateTo(if (open) RowSwipe.Closed else RowSwipe.Open) }
                        if (open) onAction()
                    },
            ) { RevealLabel(icon, label, contentColor, fraction) }
        }
        // Rows inside a group are transparent; the action area mustn't show through them.
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .padding(end = HINT_WIDTH)
                .offset { IntOffset(offset.roundToInt(), 0) }
                .anchoredDraggable(state, Orientation.Horizontal),
        ) {
            content { if (open) scope.launch { state.animateTo(RowSwipe.Closed) } else onClick() }
        }
    }
}

/**
 * A tile with the same hint as [SwipeToReveal] at its end. Tapping the hint grows the button over the whole tile; a tap
 * on it runs [onAction] and closes it, a tap anywhere else (see [closesOpenReveal]) closes it.
 */
@Composable
fun TapToReveal(
    icon: ImageVector,
    label: String,
    actionDescription: String,
    revealDescription: String,
    containerColor: Color,
    contentColor: Color,
    onAction: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (onClick: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val fraction by animateFloatAsState(if (open) 1f else 0f, AppMotion.spatial(), label = "reveal")
    val opened = rememberOpenReveal(open) { open = false }
    val hintPx = with(LocalDensity.current) { HINT_WIDTH.toPx() }
    Box(modifier.semantics { customActions = listOf(CustomAccessibilityAction(actionDescription) { onAction(); true }) }) {
        Box(Modifier.padding(end = HINT_WIDTH)) { content { if (open) open = false else onClick() } }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .matchParentSize()
                // From the hint at the end to the whole tile.
                .layout { measurable, constraints ->
                    val width = (hintPx + (constraints.maxWidth - hintPx) * fraction).roundToInt()
                    // Only the width is pinned: intrinsic passes (the grid row's IntrinsicSize.Max) come with no max height.
                    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                    layout(constraints.maxWidth, placeable.height) { placeable.placeRelative(constraints.maxWidth - width, 0) }
                }
                .onGloballyPositioned { opened.button = it }
                .padding(start = 2.dp * (1 - fraction))
                .clip(MaterialTheme.shapes.extraSmall.copy(topEnd = CornerSize(0.dp), bottomEnd = CornerSize(0.dp)))
                .background(containerColor)
                .clickable(onClickLabel = if (open) actionDescription else revealDescription) {
                    if (open) onAction()
                    open = !open
                },
        ) { RevealLabel(icon, label, contentColor, fraction) }
    }
}

/** Tells the screen (AppScaffold) this button is open, so a tap anywhere else runs [close] instead of acting. */
@Composable
private fun rememberOpenReveal(open: Boolean, close: () -> Unit): OpenReveal {
    val group = LocalSwipeRevealGroup.current
    val currentClose by rememberUpdatedState(close)
    val opened = remember { OpenReveal(close = { currentClose() }) }
    LaunchedEffect(open, group) {
        if (open) group?.open = opened else if (group?.open === opened) group.open = null
    }
    DisposableEffect(group) { onDispose { if (group?.open === opened) group.open = null } }
    return opened
}

@Composable
private fun RevealLabel(icon: ImageVector, label: String, contentColor: Color, fraction: Float) {
    // Grows from the hint's small icon to the button's full-size one.
    Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(lerp(HINT_ICON, 24.dp, fraction)))
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = contentColor,
        maxLines = 1,
        // Fades and unfolds in, so the small icon stays centred in the closed hint.
        modifier = Modifier
            .graphicsLayer { alpha = fraction }
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
                layout(placeable.width.coerceAtMost(constraints.maxWidth), (placeable.height * fraction).roundToInt()) {
                    placeable.place((constraints.maxWidth.coerceAtMost(placeable.width) - placeable.width) / 2, 0)
                }
            },
    )
}

/** The row whose button is open on a screen, if any; set by [SwipeToReveal], read by [closesOpenReveal]. */
class SwipeRevealGroup {
    internal var open: OpenReveal? = null
    internal var container: LayoutCoordinates? = null
}

internal class OpenReveal(val close: () -> Unit) {
    var button: LayoutCoordinates? = null
}

val LocalSwipeRevealGroup = staticCompositionLocalOf<SwipeRevealGroup?> { null }

/**
 * While a [SwipeToReveal] button in [group] is open, a tap anywhere in this container but on that button closes it and
 * goes no further: the whole gesture is consumed before the content sees it (no row opens, no scroll starts).
 */
fun Modifier.closesOpenReveal(group: SwipeRevealGroup): Modifier = onGloballyPositioned { group.container = it }
    .pointerInput(group) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val open = group.open ?: return@awaitEachGesture
            val container = group.container
            val button = open.button
            val onButton = container != null && button != null && button.isAttached &&
                container.localBoundingBoxOf(button).contains(down.position)
            if (onButton) return@awaitEachGesture
            down.consume()
            open.close()
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }

private enum class RowSwipe { Closed, Open }

private val HINT_WIDTH = 28.dp
private val REVEAL_WIDTH = 80.dp
private val HINT_ICON = 16.dp

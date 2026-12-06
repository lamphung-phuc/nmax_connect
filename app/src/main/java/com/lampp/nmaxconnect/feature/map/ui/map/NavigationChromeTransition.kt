package com.lampp.nmaxconnect.feature.map.ui.map

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.lampp.nmaxconnect.ui.theme.AppMotion

/** Animate chrome only; MapView and the guidance session remain live across mode changes. */
@Composable
internal fun NavigationChromeTransition(state: MapUiState, content: @Composable BoxScope.(MapUiState) -> Unit) {
    AnimatedContent(
        targetState = state,
        contentKey = { it.navigating },
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            (AppMotion.fadeThroughEnter togetherWith AppMotion.fadeThroughExit).using(sizeTransform = null)
        },
        label = "navigation chrome",
    ) { snapshot ->
        val interaction = if (snapshot.navigating == state.navigating) Modifier else Modifier
            .clearAndSetSemantics { }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            }
        Box(Modifier.fillMaxSize().then(interaction)) { content(snapshot) }
    }
}

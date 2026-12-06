package com.lampp.nmaxconnect.feature.map.ui.theme

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.lampp.nmaxconnect.ui.theme.AppShapes
import com.lampp.nmaxconnect.ui.theme.appColorScheme

/** AMOLED: the app's scheme on true black, its accents kept. The containers step up in near-blacks so layers still read. */
private fun ColorScheme.onTrueBlack() = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF060809),
    surfaceContainer = Color(0xFF0B0E0F),
    surfaceContainerHigh = Color(0xFF121617),
    surfaceContainerHighest = Color(0xFF191E1F),
)

/**
 * The app's colors and shapes on Map's dark switch: [darkTheme] is Map's own (the sun while
 * navigating), so the chrome can be dark over a dark map while the other tabs are light. AMOLED is
 * a flavor of dark and yields when that resolves to light: a daylight drive got a black UI otherwise.
 */
@Composable
fun MapTheme(
    darkTheme: Boolean = isAppInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val scheme = appColorScheme(darkTheme)
    val family = com.lampp.nmaxconnect.feature.map.ui.AppFont.family.value
    val typography = remember(family) { mapTypography(family) }
    MaterialTheme(
        colorScheme = if (darkTheme && AppTheme.mode.value == ThemeMode.AMOLED) scheme.onTrueBlack() else scheme,
        typography = typography,
        shapes = AppShapes,
        content = content,
    )
}

/** A bottom sheet or bar: `extraLarge` on the top corners only. */
val mapSheetShape: Shape
    @Composable @ReadOnlyComposable
    get() = MaterialTheme.shapes.extraLarge.copy(bottomStart = CornerSize(0.dp), bottomEnd = CornerSize(0.dp))

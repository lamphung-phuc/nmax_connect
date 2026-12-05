package com.lampp.nmaxconnect.feature.map.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.isSpecified

/**
 * The app's type scale, bumped ~12% across the board — every Map UI element
 * (place sheet, search rows, directions panel, nav banners, settings) reads a
 * notch bigger / more legible than the other tabs, which felt cramped on the map.
 * Map labels are unaffected (those come from the basemap style, not here).
 */
private const val SCALE = 1.12f

private fun TextStyle.scaled(): TextStyle = copy(
    fontSize = if (fontSize.isSpecified) fontSize * SCALE else fontSize,
    lineHeight = if (lineHeight.isSpecified) lineHeight * SCALE else lineHeight,
)

/**
 * The type scale in [family], or the platform font when null (issue #252: a user can point Map at
 * a font file of their own - see [com.lampp.nmaxconnect.feature.map.ui.AppFont]). Applying the family here means one place
 * decides it, rather than every composable that sets a style having to remember.
 */
fun mapTypography(family: androidx.compose.ui.text.font.FontFamily? = null): Typography {
    fun TextStyle.f(): TextStyle = if (family == null) this else copy(fontFamily = family)
    return MapTypography.run {
        copy(
            displayLarge = displayLarge.f(), displayMedium = displayMedium.f(), displaySmall = displaySmall.f(),
            headlineLarge = headlineLarge.f(), headlineMedium = headlineMedium.f(), headlineSmall = headlineSmall.f(),
            titleLarge = titleLarge.f(), titleMedium = titleMedium.f(), titleSmall = titleSmall.f(),
            bodyLarge = bodyLarge.f(), bodyMedium = bodyMedium.f(), bodySmall = bodySmall.f(),
            labelLarge = labelLarge.f(), labelMedium = labelMedium.f(), labelSmall = labelSmall.f(),
        )
    }
}

val MapTypography: Typography = com.lampp.nmaxconnect.ui.theme.AppTypography.run {
    copy(
        displayLarge = displayLarge.scaled(),
        displayMedium = displayMedium.scaled(),
        displaySmall = displaySmall.scaled(),
        headlineLarge = headlineLarge.scaled(),
        headlineMedium = headlineMedium.scaled(),
        headlineSmall = headlineSmall.scaled(),
        titleLarge = titleLarge.scaled(),
        titleMedium = titleMedium.scaled(),
        titleSmall = titleSmall.scaled(),
        bodyLarge = bodyLarge.scaled(),
        bodyMedium = bodyMedium.scaled(),
        bodySmall = bodySmall.scaled(),
        labelLarge = labelLarge.scaled(),
        labelMedium = labelMedium.scaled(),
        labelSmall = labelSmall.scaled(),
    )
}

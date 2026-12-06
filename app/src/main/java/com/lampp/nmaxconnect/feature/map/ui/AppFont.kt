package com.lampp.nmaxconnect.feature.map.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.font.FontFamily

/**
 * The typeface Map's own UI is drawn in (issue #252): the bundled Google Sans Flex (SIL Open Font
 * License, the variable TTF in `res/font`, the license in `assets/licenses`). It covers Latin and
 * Vietnamese; other scripts fall through to the system font glyph by glyph. Map labels are drawn
 * by MapLibre from its own glyph atlases and are not affected.
 */
object AppFont {

    /** The family to draw UI text in. Read in the theme. */
    val family = mutableStateOf<FontFamily?>(null)

    /** One Font per weight the type scale uses, each pinning the variable font's weight axis. */
    @OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
    private fun flexFamily(): FontFamily = FontFamily(
        listOf(400, 500, 600, 700).map { w ->
            androidx.compose.ui.text.font.Font(
                com.lampp.nmaxconnect.R.font.google_sans_flex,
                weight = androidx.compose.ui.text.font.FontWeight(w),
                variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(
                    androidx.compose.ui.text.font.FontVariation.weight(w),
                ),
            )
        },
    )

    fun init() {
        family.value = flexFamily()
    }
}

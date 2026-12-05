package com.lampp.nmaxconnect.feature.map.ui

import androidx.compose.runtime.mutableStateOf

/**
 * Process-wide map color-set pick (same reactive-holder shape as AppTheme).
 * Three sets ship compiled: "modern" (the palette pixel-sampled from the Google app,
 * the default), "classic" (the pre-sample look the project archived in
 * SPEC section 6.2 - white roads, soft-yellow motorways, true greens) and "contrast"
 * (a night palette with warm streets on slate land; by day it draws as modern). The signed
 * calibration bundle's `defaultMapPalette` decides (pushed by MapViewModel at init), so the
 * fleet default can change remotely without an app release.
 */
object MapColors {
    const val MODERN = "modern"
    const val CLASSIC = "classic"
    const val CONTRAST = "contrast"

    /** The calibration bundle's fleet default (pushed by the VM once the store loads). */
    val remoteDefault = mutableStateOf(MODERN)

    /** The palette to draw with right now. */
    fun current(): String = remoteDefault.value

    fun classic(): Boolean = current() == CLASSIC
    fun contrast(): Boolean = current() == CONTRAST
}

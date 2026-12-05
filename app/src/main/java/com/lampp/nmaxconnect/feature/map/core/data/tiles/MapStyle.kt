package com.lampp.nmaxconnect.feature.map.core.data.tiles

/**
 * The basemap look: OpenFreeMap's Liberty style on keyless OpenMapTiles tiles. [LIBERTY] is the Map
 * look: the app paints its own palette, road widths, icons and extra fills over Liberty at runtime
 * (`MapCanvas.applyMapTheme`, `ensureLayers`), light or dark. A key saved for a look that was
 * removed reads as null, so it falls back to [DEFAULT].
 *
 * Styles are plain URLs, so a look can change over the air without an app release.
 */
enum class MapStyle(
    val key: String,
    val label: String,
    val uri: String,
    /** Map paints this look (palettes, road widths, icons, twin fills); the others keep their own. */
    val painted: Boolean,
    /** A dark look as served: Map's layers over it take the dark colors whatever the app theme. */
    val darkLook: Boolean,
) {
    LIBERTY("liberty", "OpenFreeMap Liberty", "https://tiles.openfreemap.org/styles/liberty", painted = true, darkLook = false),
    ;

    companion object {
        val DEFAULT = LIBERTY

        fun fromKey(key: String?): MapStyle? = entries.firstOrNull { it.key == key }

        /** The look whose live style URL this is, or null for any other URI. */
        fun byUri(uri: String): MapStyle? = entries.firstOrNull { it.uri == uri }
    }
}

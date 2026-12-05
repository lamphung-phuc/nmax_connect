package com.lampp.nmaxconnect.feature.map.core

/**
 * Compile-time switches for the engine.
 *
 * Map follows the NewPipe model: the device scrapes Google's public web
 * endpoints directly, per-user, with no Map backend in the middle. The exact
 * request (`pb`) and response (positional-array) shapes are NOT hard knowledge
 * — they must be calibrated against a live capture of maps.google.com (see the
 * `CALIBRATE:` markers in `data/google/`). Search and directions were calibrated
 * on 2026-06-15 and now return real data.
 */
object MapConfig {
    /**
     * COMPILED FALLBACK ONLY — the live value is `Calibration.userAgent`, pushed through the
     * signed bundle (Chrome ships every ~4 weeks, so a constant is stale again next month by
     * construction; this one sat at Chrome 124 ≈ April 2024 well into 2026). Read it through
     * `CalibrationStore.current().userAgent`, never directly, on any Google-facing request.
     * Kept in sync with [SEC_CH_UA] — the hint's major version must match the UA's.
     */
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/156.0.0.0 Safari/537.36"

    /** The exact client-hint brand list Chrome [USER_AGENT]'s major sends, which Chrome derives from
     *  the major (BrowserHeaders.secChUaFor; BrowserHeadersTest pins the two equal). */
    const val SEC_CH_UA =
        "\"Not:A-Brand\";v=\"8\", \"Chromium\";v=\"156\", \"Google Chrome\";v=\"156\""

    /** The full Chrome build of [USER_AGENT]'s major (chromiumdash, Windows stable), for the
     *  high-entropy client hints the WebView sends when a page asks for them. Real Chrome sends the
     *  real build there; "155.0.0.0" is a version no Chrome ever reports. Calibration
     *  `chromeFullVersion` replaces it; a value whose major does not match the UA is ignored. */
    const val CHROME_FULL_VERSION = "156.0.8078.36"

    /**
     * HONEST identifier for COMMUNITY services (FOSSGIS OSRM, Nominatim, Photon, Overpass) — never
     * the Chrome string. Their usage policies ask for a contactable UA so they can reach an abusive
     * client instead of blanket-blocking, and they are free infrastructure Map depends on. Sending
     * them a spoofed browser UA is both impolite and self-defeating: FOSSGIS already "transiently
     * 5xx/429/resets on mobile" (see RouteGeometry), and being an anonymous Chrome in their logs is
     * the opposite of what earns headroom there. Google-facing requests are the ONLY place the
     * browser UA belongs.
     */
    val MAP_UA: String get() = "NmaxConnect/0.4 (+${com.lampp.nmaxconnect.feature.map.core.config.MapLinks.repo()})"
}

package com.lampp.nmaxconnect.feature.map.ui.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory

/** The state [MapCanvas] remembers across compositions, in one holder so its effect blocks can live in other files. */
internal class MapCanvasState(startFramed: Boolean, cameraTarget: LatLng?, recenterTick: Int, private val cutScope: CoroutineScope) {
    val compassStock = arrayOfNulls<android.graphics.drawable.Drawable>(1)
    val compassIsNav = booleanArrayOf(false)
    val lastPuckScreen = floatArrayOf(Float.NaN, Float.NaN)
    val ovlGateKey = arrayOf("") // coarse pos+zoom key of the last verdict; "" = stale
    val ovlDirty = booleanArrayOf(true) // a render finished since the last verdict
    val ovlLastEval = longArrayOf(0L) // SystemClock of the last probe run
    val ovlRenderSettled = booleanArrayOf(false) // a full render finished since the camera last moved
    val ovlGateHook = arrayOfNulls<() -> Unit>(1) // the gate, callable from effects
    val ovlProbeRun = arrayOfNulls<Runnable>(1) // a probe sequence in flight (one point per frame)
    val tilted3d = mutableStateOf(false) // camera tilted enough for 3D buildings (hysteresis)
    val b3dStyle = arrayOfNulls<Style>(1) // the style whose building-3d layer is visible (raised or at opacity 0)
    val b3dRaised = booleanArrayOf(false) // ... and drawn, at opacity 1
    val houseNumberBox = arrayOfNulls<Any>(2) // [style it was applied to, the box], see restrictHouseNumbers
    val navTiltEase = doubleArrayOf(55.0) // eased so the compass toggle glides, not snaps
    val navTiltCeiling = doubleArrayOf(Double.NaN) // the pitch MapLibre holds the drive camera under, once seen (SPEC 4.7, Tilt)
    val navStartCutMs = longArrayOf(0L)
    val navStartTilting = booleanArrayOf(false)
    val preEngageAnimUntil = longArrayOf(0L) // a pre-engage re-point flight is running until this uptime
    val cutFade = androidx.compose.animation.core.Animatable(0f)

    fun cutReveal() {
        cutScope.launch {
            cutFade.snapTo(CUT_VEIL_ALPHA)
            cutFade.animateTo(0f, androidx.compose.animation.core.tween(CUT_FADE_MS))
        }
    }
    val navPadEase = doubleArrayOf(0.0) // puck-low top padding as a height fraction, eased on (re)attach
    val wasNavRef = booleanArrayOf(false) // a drive actually ran - gates the one-shot camera teardown
    val twoFingerMove = floatArrayOf(0f, 0f)
    val shoving = booleanArrayOf(false) // two-finger tilt gesture in flight - ticker steps aside
    val twoDown = booleanArrayOf(false)
    val navUserTilt = doubleArrayOf(Double.NaN) // shove-set tilt override (like navUserZoom)
    val browseUserTilt = doubleArrayOf(Double.NaN) // kept until the compass is tapped or a drive starts
    val browseZoomGoal = doubleArrayOf(Double.NaN) // locate-tap standard zoom, eased by the browse ticker
    val browseFlying = booleanArrayOf(false) // cold-engage flight in progress - ticker parks until it lands
    val browseEngaged = booleanArrayOf(false)
    val browseEst = FollowEstimator() // the continuously integrated follow position
    val browseCam = doubleArrayOf(Double.NaN, Double.NaN) // eased free-drive camera [lat,lng]; NaN = re-seed

    // True while the follow camera, seeded where the map was left (a tapped pin), still glides to the fix.
    val browseCatchUp = booleanArrayOf(false)
    val browseBeam = floatArrayOf(Float.NaN) // smoothed browse heading (NaN = idle, use raw)
    val browseAtt = doubleArrayOf(0.0, 0.0) // next-frame [bearing (signed), tilt], recomputed from the LIVE camera each frame
    val browseFix = doubleArrayOf(0.0, 0.0, 0.0, 0.0, Double.NaN) // [lat, lng, atMs, speed m/s, course deg]
    val browseFixRef = arrayOfNulls<Any>(1) // identity of the fix browseFix was taken from
    val browseDrive = doubleArrayOf(0.0, 0.0, Double.NaN, 0.0)
    val lastBrowse = doubleArrayOf(Double.NaN, Double.NaN, Double.NaN) // last applied [lat,lng,bearing] (skip no-op frames)
    val gestureMove = booleanArrayOf(false)
    val navZoomSpeed = floatArrayOf(0f) // low-passed speed driving the nav zoom
    val scaling = booleanArrayOf(false) // a pinch-zoom is in progress
    val navUserZoom = doubleArrayOf(Double.NaN) // manual nav zoom override (NaN = auto)
    val camState = doubleArrayOf(Double.NaN, 0.0, 0.0, 0.0) // eased follow-camera [lat,lng,bearing,zoom]; lat NaN = needs re-seed
    val lastGradM = doubleArrayOf(-1e9) // progressM the route split was last set at
    val splitReset = booleanArrayOf(false) // style reload: re-anchor the window + coarse cut (layers came back hidden)
    val paintReset = booleanArrayOf(false)
    val mPerPxHolder = doubleArrayOf(10.0) // meters/pixel at the camera (scale-bar feed) —
    val lastScaleReport = doubleArrayOf(-1.0) // last mpp PUSHED to compose (gate, see reportScale)
    val overviewLive = booleanArrayOf(false) // live overview refit loop running (issue #352)
    val overviewTickSeen = intArrayOf(0)
    var mapRef by mutableStateOf<MapLibreMap?>(null)
    var mapInitRequested by mutableStateOf(false)
    var styleRef by mutableStateOf<Style?>(null)
    val navPuck = NavPuck()
    val turnDeclutter = TurnDeclutter()
    val detachedBubblesHidden = ArrayList<String>()
    val puckOverlayOn = mutableStateOf(false)
    val puckOverlayX = androidx.compose.runtime.mutableFloatStateOf(Float.NaN)
    val puckOverlayY = androidx.compose.runtime.mutableFloatStateOf(Float.NaN)
    val puckOverlayRot = androidx.compose.runtime.mutableFloatStateOf(0f)
    val puckOverlaySquash = androidx.compose.runtime.mutableFloatStateOf(1f)
    val puckOverlayHidLayer = booleanArrayOf(false) // ME_ARROW_LAYER hidden for the overlay

    fun showPuckOverlay(style: Style, x: Float, y: Float, relBearing: Double, tiltDeg: Double) {
        puckOverlayX.floatValue = x
        puckOverlayY.floatValue = y
        puckOverlayRot.floatValue = ((relBearing.toFloat() % 360f) + 360f) % 360f
        puckOverlaySquash.floatValue = kotlin.math.cos(Math.toRadians(tiltDeg)).toFloat().coerceIn(0.2f, 1f)
        if (!puckOverlayOn.value) puckOverlayOn.value = true
        if (!puckOverlayHidLayer[0]) {
            puckOverlayHidLayer[0] = true
            puckOverlayOwnsArrow = true
            style.getLayer(ME_ARROW_LAYER)?.setProperties(PropertyFactory.visibility(Property.NONE))
        }
    }

    fun dropPuckOverlay() {
        if (puckOverlayOn.value) puckOverlayOn.value = false
        lastPuckScreen[0] = Float.NaN
        lastPuckScreen[1] = Float.NaN
        if (puckOverlayHidLayer[0]) {
            puckOverlayHidLayer[0] = false
            puckOverlayOwnsArrow = false
            lastMeLayerKey = null // applyData re-derives the symbol puck's visibility on its next pass
            styleRef?.let { st ->
                // The source was not fed while the overlay drew (see the ticker), so put the symbol
                // where the arrow last was before showing it.
                navPuck.drawn?.let { setMeSource(st, it, navPuck.displayBearing) }
                st.getLayer(ME_ARROW_LAYER)?.setProperties(PropertyFactory.visibility(Property.VISIBLE))
            }
        }
    }
    var appliedStyleKey by mutableStateOf<String?>(null)
    var lastCameraTarget by mutableStateOf<LatLng?>(if (startFramed) cameraTarget else null)
    var lastInsetPx by mutableStateOf(if (startFramed) 0 else -1)
    var lastFittedRouteKey by mutableStateOf<Int?>(null)
    var lastRecenterTick by mutableStateOf(if (startFramed) recenterTick else -1)
    var lastFittedMarkersKey by mutableStateOf<Int?>(null)
    var lastPreviewTarget by mutableStateOf<LatLng?>(null)
    var lastNavTarget by mutableStateOf<LatLng?>(null)
    var lastNavBearing by mutableStateOf<Float?>(null)
    val worldAccel = floatArrayOf(0f, 0f)
    val warmHandler = android.os.Handler(android.os.Looper.getMainLooper())
    val warmPending = arrayOf<Runnable?>(null)
    val warmSnapshotter = arrayOf<org.maplibre.android.snapshotter.MapSnapshotter?>(null)
    val warmDoneBuckets = HashSet<Long>()
    val didLaunchCenter = booleanArrayOf(startFramed)
}

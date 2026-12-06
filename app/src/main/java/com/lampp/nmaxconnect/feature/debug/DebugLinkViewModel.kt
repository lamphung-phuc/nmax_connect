package com.lampp.nmaxconnect.feature.debug

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lampp.nmaxconnect.core.bike.BikeLinkRepository
import com.lampp.nmaxconnect.core.bike.BikeLinkState
import com.lampp.nmaxconnect.core.bike.BondedBike
import com.lampp.nmaxconnect.core.bike.tft.TftLinkState
import com.lampp.nmaxconnect.core.bike.tft.TftSession
import com.lampp.nmaxconnect.core.di.DefaultDispatcher
import com.lampp.nmaxconnect.core.map.DashCamera
import com.lampp.nmaxconnect.core.map.DashMapRenderer
import com.lampp.nmaxconnect.core.map.DashStreamer
import com.lampp.nmaxconnect.core.protocol.tft.DisplayModel
import com.lampp.nmaxconnect.core.protocol.tft.ImageType
import com.lampp.nmaxconnect.core.protocol.tft.TftEvent
import com.lampp.nmaxconnect.core.protocol.tft.TftMessages
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class StreamSource { OFF, TEST_PATTERN, MAP }

@Immutable
data class StreamStats(
    val framesSent: Int = 0,
    val fps: Float = 0f,
    /** Averages over the last second: JPEG encode, socket write (BT transfer), then waiting for the dash's ACK. */
    val encodeMs: Long = 0,
    val writeMs: Long = 0,
    val ackMs: Long = 0,
    val frameBytes: Int = 0,
)

/** Frame-rate experiments: each one targets a part of the per-frame time. */
@Immutable
data class FpsTuning(
    /** Smaller frames, shorter BT write; the dash renderers send 30 (70 before 2026-12-05). */
    val quality: Int = 70,
    /** Encode the next frame while this one waits for its ACK, so the encode drops out of the frame time. */
    val preEncode: Boolean = false,
    /** Frames sent before waiting for an ACK; Garmin keeps 1. 2 overlaps the BT write with the dash's decode. */
    val inFlight: Int = 1,
    /** Send 16 (throughput timeout) after each ACK as Garmin does; we never send it, a guess for the dash blink. */
    val sendTimeout: Boolean = false,
)

@Immutable
data class DebugLinkUiState(
    val permissionsGranted: Boolean = false,
    val bondedBikes: List<BondedBike> = emptyList(),
    val selectedMac: String? = null,
    val link: BikeLinkState = BikeLinkState.Idle,
    val source: StreamSource = StreamSource.OFF,
    val imageType: Int = ImageType.NAVIGATION_EXPANDED,

    /** Last NAVIGATION_STATUS (2) sent from this screen; the session itself starts the dash at 0. */
    val navStatus: Boolean = false,

    /** Last handlebar zoom press, shown over the preview for a moment: 1 in, -1 out, 0 none. */
    val zoomPress: Int = 0,
    val preview: ImageBitmap? = null,
    val stats: StreamStats = StreamStats(),
    val tuning: FpsTuning = FpsTuning(),
    val log: List<String> = emptyList(),
)

sealed interface DebugLinkUiAction {
    /** Handled by the Route (needs an Activity result launcher). */
    data object RequestPermissions : DebugLinkUiAction
    data class PermissionsResult(val granted: Boolean) : DebugLinkUiAction
    data class SelectBike(val mac: String) : DebugLinkUiAction
    data object StartLink : DebugLinkUiAction
    data object StopLink : DebugLinkUiAction
    data class SelectSource(val source: StreamSource) : DebugLinkUiAction

    /** Frame type sent with each frame, to see which dash chrome (zoom buttons, bars) each type draws. */
    data class SelectImageType(val type: Int) : DebugLinkUiAction

    /** Sends NAVIGATION_STATUS (2) now, to see how each frame type and nav status pair treats the zoom keys. */
    data class SelectNavStatus(val navigating: Boolean) : DebugLinkUiAction

    data class Tune(val tuning: FpsTuning) : DebugLinkUiAction
}

/** Debug screen for the first real-bike test: connect, watch the handshake, stream a test pattern or live map. */
@HiltViewModel
class DebugLinkViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val repository: BikeLinkRepository,
    private val streamer: DashStreamer,
    @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val local = MutableStateFlow(DebugLinkUiState())
    private var sourceJob: Job? = null
    private var zoomSteps = 0

    val uiState: StateFlow<DebugLinkUiState> = combine(local, repository.state) { l, link -> l.copy(link = link) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), local.value)

    init {
        viewModelScope.launch {
            repository.state.collect { link ->
                log("link: ${link.javaClass.simpleName}")
                if (link !is BikeLinkState.Ready) local.update { it.copy(navStatus = false) } // a new session starts at 0
            }
        }
        viewModelScope.launch {
            // ACKs show up in stats; the bike's speed (several a second) would push the 55/56 stream starts and stops out of the list
            repository.events.collect { if (it !is TftEvent.ImageAck && it !is TftEvent.VehicleSpeed) log("← ${it.describe()}") }
        }
        viewModelScope.launch {
            repository.events.collectLatest { e ->
                val press = when (e) {
                    TftEvent.ZoomIn -> 1
                    TftEvent.ZoomOut -> -1
                    else -> return@collectLatest
                }
                local.update { it.copy(zoomPress = press) }
                // The dash sends no further 51/52 until a scale label (14) answers this one; the map stream that
                // normally answers is paused while this screen streams.
                if (local.value.source != StreamSource.OFF) {
                    zoomSteps += press
                    try {
                        repository.session.value?.send(TftMessages.mapScaleLabel("zoom $zoomSteps"))
                    } catch (e: IOException) {
                        log("✗ ${e.message}")
                    }
                }
                delay(ZOOM_SHOWN_MS)
                local.update { it.copy(zoomPress = 0) }
            }
        }
    }

    fun onAction(action: DebugLinkUiAction) {
        when (action) {
            DebugLinkUiAction.RequestPermissions -> Unit
            is DebugLinkUiAction.PermissionsResult -> local.update {
                val bikes = if (action.granted) repository.bondedBikes() else emptyList()
                it.copy(permissionsGranted = action.granted, bondedBikes = bikes, selectedMac = it.selectedMac ?: bikes.singleOrNull()?.mac)
            }
            is DebugLinkUiAction.SelectBike -> local.update { it.copy(selectedMac = action.mac) }
            DebugLinkUiAction.StartLink -> local.value.selectedMac?.let(repository::start)
            DebugLinkUiAction.StopLink -> repository.stop()
            is DebugLinkUiAction.SelectSource -> selectSource(action.source)
            is DebugLinkUiAction.SelectImageType -> local.update { it.copy(imageType = action.type) }
            is DebugLinkUiAction.SelectNavStatus -> viewModelScope.launch { sendNavStatus(action.navigating) }
            is DebugLinkUiAction.Tune -> {
                local.update { it.copy(tuning = action.tuning, stats = StreamStats()) }
                val encode = if (action.tuning.preEncode) "encode during ACK" else "encode after ACK"
                val timeout = if (action.tuning.sendTimeout) "16 on" else "16 off"
                log("tuning: q${action.tuning.quality}, $encode, ${action.tuning.inFlight} in flight, $timeout")
            }
        }
    }

    private suspend fun sendNavStatus(navigating: Boolean) {
        val session = repository.session.value ?: return log("nav status: no link")
        try {
            session.send(TftMessages.navigationStatus(navigating))
            local.update { it.copy(navStatus = navigating) }
            log("→ 2 nav status = ${if (navigating) 1 else 0}")
        } catch (e: IOException) {
            log("✗ ${e.message}")
        }
    }

    private fun selectSource(source: StreamSource) {
        local.update { it.copy(source = source, stats = StreamStats(), preview = null) }
        sourceJob?.cancel()
        streamer.pause(source != StreamSource.OFF) // one frame sender at a time
        if (source == StreamSource.OFF) return
        sourceJob = viewModelScope.launch {
            // Before the bike reports its part number, render at the common 480×240.
            repository.state
                .map { (it as? BikeLinkState.Ready)?.display ?: DisplayModel.IMWW23 }
                .distinctUntilChanged()
                .collectLatest { display ->
                    when (source) {
                        StreamSource.TEST_PATTERN -> {
                            val pattern = TestPattern(display)
                            var n = 0
                            pump { withContext(defaultDispatcher) { pattern.render(n++, local.value.tuning.quality) } }
                        }
                        StreamSource.MAP -> {
                            val renderer = DashMapRenderer(appContext, display, sunDark = false) // main thread
                            try {
                                coroutineScope {
                                    launch { orbitDemo(renderer) }
                                    launch { local.collect { renderer.jpegQuality = it.tuning.quality } }
                                    pump { withContext(defaultDispatcher) { renderer.captureJpeg() } }
                                }
                            } finally {
                                renderer.close()
                            }
                        }
                        StreamSource.OFF -> Unit
                    }
                }
        }
    }

    /**
     * Produces frames forever: sends them while the dash requests video (ACK-paced, [FpsTuning.inFlight] at a time),
     * otherwise idles; refreshes the on-screen preview twice a second either way.
     */
    private suspend fun pump(nextFrame: suspend () -> ByteArray?) = coroutineScope {
        val window = ArrayDeque<Sample>()
        var sent = 0
        var lastPreview = 0L
        val encode = suspend {
            val start = System.nanoTime()
            nextFrame() to (System.nanoTime() - start) / 1_000_000
        }
        var next: Deferred<Pair<ByteArray?, Long>>? = null
        while (true) {
            val (jpeg, encodeMs) = next?.await() ?: encode()
            next = null
            if (jpeg == null) {
                delay(50)
                continue
            }
            val tuning = local.value.tuning
            // the next frame is encoded while this one goes out and waits for its ACK
            if (tuning.preEncode) next = async { encode() }
            val session = repository.session.value
            if ((session?.state?.value as? TftLinkState.Ready)?.streaming == true) {
                val sentAt = System.nanoTime()
                val accepted = try {
                    session.sendFrame(jpeg, local.value.imageType, tuning.inFlight)
                } catch (e: IOException) {
                    log("✗ ${e.message}")
                    false
                }
                if (accepted) {
                    val now = System.currentTimeMillis()
                    window.addLast(afterFrame(session, now, encodeMs, sentAt, jpeg.size))
                    while (window.first().at < now - 1_000) window.removeFirst()
                    sent++
                    local.update {
                        it.copy(
                            stats = StreamStats(
                                framesSent = sent,
                                fps = window.size.toFloat(),
                                encodeMs = window.sumOf { s -> s.encodeMs } / window.size,
                                writeMs = window.sumOf { s -> s.writeMs } / window.size,
                                ackMs = window.sumOf { s -> s.ackMs } / window.size,
                                frameBytes = window.sumOf { s -> s.bytes } / window.size,
                            ),
                        )
                    }
                } else {
                    delay(IDLE_FRAME_MS)
                }
            } else {
                delay(IDLE_FRAME_MS)
            }
            val now = System.currentTimeMillis()
            if (now - lastPreview >= PREVIEW_EVERY_MS) {
                lastPreview = now
                val bitmap = withContext(defaultDispatcher) { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.asImageBitmap() }
                local.update { it.copy(preview = bitmap) }
            }
        }
    }

    private class Sample(val at: Long, val encodeMs: Long, val writeMs: Long, val ackMs: Long, val bytes: Int)

    /**
     * After an ACKed frame sent at [sentAt] (nanoTime): logs a slow one, so a dash blink can be matched to it (or to a
     * 56/55 pair in the list), and sends 16 with the round trip when that experiment is on.
     */
    private suspend fun afterFrame(session: TftSession, at: Long, encodeMs: Long, sentAt: Long, bytes: Int): Sample {
        val writeMs = session.lastWriteMs
        val roundTrip = (System.nanoTime() - sentAt) / 1_000_000
        if (roundTrip > SLOW_FRAME_MS) log("slow frame: write $writeMs · ACK ${roundTrip - writeMs} ms, ${bytes / 1024} KB")
        if (local.value.tuning.sendTimeout) {
            try {
                // rounded up: a round trip under 100 ms would otherwise send 0
                session.send(TftMessages.throughputTimeout(((roundTrip + 99) / 100).toInt()))
            } catch (e: IOException) {
                log("✗ ${e.message}")
            }
        }
        return Sample(at, encodeMs, writeMs, roundTrip - writeMs, bytes)
    }

    /** Keeps the map moving (and re-rendering) without GPS: slow orbit around Ben Thanh market. */
    private suspend fun orbitDemo(renderer: DashMapRenderer) {
        var bearing = 0.0
        while (true) {
            renderer.moveCamera(DashCamera(lat = 10.7725, lng = 106.6980, bearing = bearing, zoom = 16.5, tilt = 45.0))
            bearing = (bearing + 0.6) % 360
            delay(33) // ~30 fps of map changes, so the source isn't what caps the dash rate
        }
    }

    override fun onCleared() {
        streamer.pause(false)
    }

    private fun log(line: String) = local.update {
        it.copy(log = (listOf("${LocalTime.now().format(TIME)} $line") + it.log).take(LOG_LINES))
    }

    private fun TftEvent.describe(): String = when (this) {
        is TftEvent.SecData -> "SecData part=$partNumber key=${key.size}B display=${display.width}x${display.height}"
        is TftEvent.Unknown -> "Unknown service=$service ${payload.size}B"
        else -> toString()
    }

    private companion object {
        const val LOG_LINES = 50
        const val IDLE_FRAME_MS = 200L
        const val SLOW_FRAME_MS = 500L
        const val PREVIEW_EVERY_MS = 500L
        const val ZOOM_SHOWN_MS = 1_500L
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    }
}

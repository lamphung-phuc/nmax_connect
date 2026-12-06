package com.lampp.nmaxconnect.core.gmaps

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lampp.nmaxconnect.core.wazenmax.toCards
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On a phone with the patched Google Maps installed and open: binds it, hands it a dash-sized surface and checks it
 * draws a real map into it (not one flat colour), saved to cache/gmaps-dash.png. Skipped when the patch is not installed.
 */
@RunWith(AndroidJUnit4::class)
class GmapsDashOnDeviceTest {
    private fun client(context: Context) = GmapsModClient(context, Dispatchers.IO)

    /**
     * API 3: the map stays on the phone until Maps navigates, then goes to the dash. Starts navigation itself
     * (a parked route is enough), then holds the session [HOLD_MS] so the button, rotation lock and PiP can be tried
     * by hand or adb meanwhile. Logged as GmapsControlsTest.
     */
    @Test
    fun mapGoesToTheDashOnlyWhileNavigating() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val client = client(context)
        assumeNotNull(client.host())
        val reader = ImageReader.newInstance(W, H, PixelFormat.RGBX_8888, 2)
        val states = kotlinx.coroutines.channels.Channel<Boolean>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val session = launch(Dispatchers.IO) {
            client.session(reader.surface, W, H, DPI).collect {
                android.util.Log.i("GmapsControlsTest", "on dash: $it")
                states.send(it)
            }
        }
        kotlinx.coroutines.delay(5_000)
        var early = false
        while (true) early = early || (states.tryReceive().getOrNull() ?: break)
        val nav = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=10.7725,106.6980"))
            .setPackage(client.host()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(nav)
        val onDash = kotlinx.coroutines.withTimeoutOrNull(60_000) { while (!states.receive()) Unit; true }
        android.util.Log.i("GmapsControlsTest", "navigating, holding the session")
        kotlinx.coroutines.delay(HOLD_MS)
        session.cancel()
        session.join()
        reader.close()
        assertTrue("map went to the dash before Maps navigated", !early)
        assertTrue("map not on the dash 60 s after navigation started", onDash == true)
    }

    @Test
    fun patchedMapsDrawsIntoTheDashSurface() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val client = client(context)
        assumeNotNull(client.host())

        val thread = HandlerThread("dash-test").apply { start() }
        val reader = ImageReader.newInstance(W, H, PixelFormat.RGBX_8888, 2)
        val frames = CountDownLatch(FRAMES)
        var last: Bitmap? = null
        reader.setOnImageAvailableListener({ r ->
            r.acquireLatestImage()?.use { image ->
                val plane = image.planes[0]
                val bmp = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, H, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(plane.buffer)
                bmp.setHasAlpha(false)
                last = bmp
                frames.countDown()
            }
        }, Handler(thread.looper))

        val session = launch(Dispatchers.IO) { client.session(reader.surface, W, H, DPI).collect {} }
        val drew = frames.await(20, TimeUnit.SECONDS)
        session.cancel()
        session.join()
        // Let an in-flight frame copy finish before closing the reader, as GmapsDashRenderer.close does.
        thread.quitSafely()
        thread.join()
        reader.close()

        assertTrue("no frames from Maps", drew)
        val bmp = last!!
        java.io.File(context.cacheDir, "gmaps-dash.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val colours = HashSet<Int>()
        for (y in 0 until H step 8) for (x in 0 until W step 8) colours += bmp.getPixel(x, y)
        assertTrue("dash frame is flat (${colours.size} colours)", colours.size > 20)
    }

    /**
     * Data API (patch API 2): while Maps navigates on moving fixes (mock GPS fed from the PC), the session's [nav]
     * gets Maps' own state: guiding, a turn, a positive distance to it and a street. Snapshots logged as GmapsNavTest.
     * Does not start navigation: set it up as for [navigatingMapsFollowsGpsWithTheScreenOff] (test providers, then
     * `google.navigation:` while fixes move). Skipped when Maps is not navigating within 20 s.
     */
    @Test
    fun navigatingMapsPushesItsNavState() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val client = client(context)
        assumeNotNull(client.host())
        val reader = ImageReader.newInstance(W, H, PixelFormat.RGBX_8888, 2)
        val session = launch(Dispatchers.IO) { client.session(reader.surface, W, H, DPI).collect {} }
        val navigating = kotlinx.coroutines.withTimeoutOrNull(20_000) { client.nav.filterNotNull().first { it.navigating } }
        if (navigating == null) {
            session.cancel()
            session.join()
            reader.close()
        }
        assumeTrue("Maps is not navigating: start it on moving mock fixes first", navigating != null)
        var guiding = 0
        val enough = kotlinx.coroutines.withTimeoutOrNull(120_000) {
            client.nav.filterNotNull().first { s ->
                android.util.Log.i("GmapsNavTest", s.toString())
                if (s.navigating && s.turn != 0 && s.turnDistanceM > 0 && s.nextStreet.isNotBlank()) guiding++
                guiding >= 5
            }
        }
        session.cancel()
        session.join()
        reader.close()
        assertTrue("only $guiding guiding snapshots from Maps in 2 min", enough != null)
    }

    /**
     * Maps' navigation notification carries its own turn arrow (needs NmaxConnect's notification access): the dash turn
     * card draws it. Starts navigation; the cards drawn with it are saved to cache/gmaps-arrow.png.
     */
    @Test
    fun turnCardDrawsMapsOwnArrow() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val host = client(context).host()
        assumeNotNull(host)
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=21.0285,105.8542"))
                .setPackage(host).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        val listener = com.lampp.nmaxconnect.core.bike.ccu.DashNotificationListener
        listener.rebind(context) // the test run force-stopped the app, which unbinds it
        val note = kotlinx.coroutines.withTimeoutOrNull(60_000) { listener.gmapsNav.filterNotNull().first { it.arrow != null } }
        assertTrue("no arrow in 60 s: listener ${listener.connected.value}, last ${listener.gmapsNav.value}", note != null)
        val cards = note!!.toSnapshot(java.time.LocalTime.now(), 30).copy(turnArrow = note.arrow)
            .toCards(com.lampp.nmaxconnect.core.map.DashCards(), "Then") { "$it min" }
        assertTrue("no turn card", cards.turn?.arrow != null)
        val frame = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        com.lampp.nmaxconnect.core.map.DashHud().drawCards(android.graphics.Canvas(frame), cards)
        java.io.File(context.cacheDir, "gmaps-arrow.png").outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
        android.util.Log.i("GmapsArrowTest", "${note.title}: arrow ${note.arrow!!.width}x${note.arrow!!.height}")
    }

    /** Screen off: the GL pause is skipped while the dash has the map, so moving the camera still draws a frame. */
    @Test
    fun patchedMapsKeepsDrawingWithTheScreenOff() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val client = client(instrumentation.targetContext)
        val host = client.host()
        assumeNotNull(host)
        fun shell(cmd: String) = instrumentation.uiAutomation.executeShellCommand(cmd).close()

        val thread = HandlerThread("dash-test").apply { start() }
        val reader = ImageReader.newInstance(W, H, PixelFormat.RGBX_8888, 2)
        val firstFrame = CountDownLatch(1)
        var afterScreenOff: CountDownLatch? = null
        reader.setOnImageAvailableListener({ r ->
            r.acquireLatestImage()?.close()
            firstFrame.countDown()
            afterScreenOff?.countDown()
        }, Handler(thread.looper))

        val session = launch(Dispatchers.IO) { client.session(reader.surface, W, H, DPI).collect {} }
        try {
            assertTrue("no frames from Maps", firstFrame.await(20, TimeUnit.SECONDS))
            shell("input keyevent KEYCODE_SLEEP")
            Thread.sleep(SCREEN_OFF_MS)
            val latch = CountDownLatch(1).also { afterScreenOff = it }
            shell("am start -a android.intent.action.VIEW -d geo:21.0285,105.8542?z=16 -p $host")
            assertTrue("no frame after the screen went off", latch.await(20, TimeUnit.SECONDS))
        } finally {
            shell("input keyevent KEYCODE_WAKEUP")
            session.cancel()
            session.join()
            thread.quitSafely()
            thread.join()
            reader.close()
        }
    }

    /**
     * Screen off while navigating: Maps' Activity stops, yet the dash map must keep following the GPS (the patch holds
     * the stop back and drives frames without vsync). Compares two dash frames 10 s apart, saved to cache/off-*.png.
     *
     * Needs Maps already navigating on moving fixes, e.g. shell test providers fed from the PC:
     * `adb shell cmd location providers add-test-provider gps` (and network, fused) before Maps starts, then
     * `set-test-provider-location gps --location <lat>,<lng> --accuracy 5 --speed 11 --bearing <deg>` every second
     * along the route. Default: Settings opened over Maps (stops it like the screen going off, keeps the phone
     * unlocked); `-e sleep 1` turns the screen off for real.
     */
    @Test
    fun navigatingMapsFollowsGpsWithTheScreenOff() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val client = client(instrumentation.targetContext)
        assumeNotNull(client.host())
        // Read to the end: closing the pipe at once can cut the command short.
        fun shell(cmd: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(cmd),
        ).use { it.readBytes() }

        val thread = HandlerThread("dash-test").apply { start() }
        val reader = ImageReader.newInstance(W, H, PixelFormat.RGBX_8888, 2)
        val count = java.util.concurrent.atomic.AtomicInteger()
        val latest = java.util.concurrent.atomic.AtomicReference<Bitmap>()
        reader.setOnImageAvailableListener({ r ->
            r.acquireLatestImage()?.use { image ->
                val plane = image.planes[0]
                val bmp = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, H, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(plane.buffer)
                latest.set(bmp)
                count.incrementAndGet()
            }
        }, Handler(thread.looper))
        fun save(name: String, bmp: Bitmap) = java.io.File(instrumentation.targetContext.cacheDir, "$name.png")
            .outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }

        val session = launch(Dispatchers.IO) { client.session(reader.surface, W, H, DPI).collect {} }
        try {
            Thread.sleep(5_000)
            shell(
                if (InstrumentationRegistry.getArguments().getString("sleep") == "1") "input keyevent KEYCODE_SLEEP"
                else "am start -f 0x40000 -a android.settings.SETTINGS",
            )
            Thread.sleep(OFF_SETTLE_MS) // Maps greyed its puck within ~2 s of the stop before the fix
            val start = count.get()
            val first = latest.get()!!.also { save("off-first", it) }
            Thread.sleep(10_000)
            val second = latest.get()!!.also { save("off-last", it) }
            val frames = count.get() - start
            var changed = 0
            for (y in 0 until H step 4) for (x in 0 until W step 4) if (first.getPixel(x, y) != second.getPixel(x, y)) changed++
            val share = changed * 16f / (W * H)
            android.util.Log.i("GmapsDashTest", "screen off: $frames frames in 10 s, ${"%.0f".format(share * 100)}% of the map changed")
            assertTrue("screen off: only $frames frames in 10 s", frames >= 10)
            assertTrue("screen off: the map froze (${"%.1f".format(share * 100)}% changed)", share > 0.05f)
        } finally {
            shell("input keyevent KEYCODE_WAKEUP")
            session.cancel()
            session.join()
            thread.quitSafely()
            thread.join()
            reader.close()
        }
    }

    private companion object {
        const val W = 480
        const val H = 272
        const val DPI = 160
        const val HOLD_MS = 90_000L
        const val SCREEN_OFF_MS = 10_000L
        const val OFF_SETTLE_MS = 5_000L
        const val FRAMES = 1 // Maps draws on change only: a still map sends one frame per attach
    }
}

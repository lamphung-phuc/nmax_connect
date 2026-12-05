package com.lampp.nmaxconnect.core.wazenmax

import android.content.Intent
import android.graphics.PixelFormat
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On a phone with Waze NMAX ([WazeNmaxClient.DASH_HOST]) installed and NmaxConnect granted its Data API: starts Waze
 * navigating, then (as NmaxConnect does once Waze navigates) opens a dash session and holds it [HOLD_MS] so the cast
 * button, the "Map is on the dash" note, touch blocking and the portrait lock can be tried by hand or adb meanwhile.
 * MIUI freezes this test process once Waze is in the foreground (the app itself streams under a foreground service,
 * so it is not frozen); wake it while the test runs with `adb shell run-as com.lampp.nmaxconnect kill -3 <pid>`.
 * Parked, Waze's snapshot says navigating=false even while it guides, so only the dash side (and its frames) is asserted.
 * Logged as WazeControlsTest. Skipped without Waze NMAX.
 */
@RunWith(AndroidJUnit4::class)
class WazeDashOnDeviceTest {
    /** The turn card draws Waze NMAX's own nav bar pictures: a left turn then a U-turn, saved to cache/waze-arrow.png. */
    @Test
    fun turnCardDrawsWazesOwnArrows() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(WazeNmaxClient(context, Dispatchers.IO).host() == WazeNmaxClient.DASH_HOST)
        val arrows = WazeArrows(context, WazeNmaxClient.DASH_HOST)
        val left = arrows.of(1)
        val uTurn = arrows.of(20)
        assertTrue("no Waze picture for a left turn or a U-turn", left != null && uTurn != null)
        val snapshot = WazeSnapshot(navigating = true, turn = 1, thenTurn = 20, turnDistanceM = 120, nextStreet = "Kim Mã")
        val cards = snapshot.copy(turnArrow = left, thenArrow = uTurn)
            .toCards(com.lampp.nmaxconnect.core.map.DashCards(), "Then") { "$it min" }
        val frame = android.graphics.Bitmap.createBitmap(W, H, android.graphics.Bitmap.Config.ARGB_8888)
        com.lampp.nmaxconnect.core.map.DashHud().drawCards(android.graphics.Canvas(frame), cards)
        java.io.File(context.cacheDir, "waze-arrow.png").outputStream()
            .use { frame.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun wazeMapGoesToTheDash() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val client = WazeNmaxClient(context, Dispatchers.IO)
        assumeTrue(client.host() == WazeNmaxClient.DASH_HOST)
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://waze.com/ul?ll=21.0285,105.8542&navigate=yes"))
                .setPackage(WazeNmaxClient.DASH_HOST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        delay(WAZE_START_MS)
        val reader = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 2)
        val frames = AtomicInteger()
        reader.setOnImageAvailableListener({ r ->
            r.acquireLatestImage()?.use {
                // a gap in these lines = the dash map froze (as when a closed route preview kept the dash surface)
                if (frames.incrementAndGet() % FRAME_LOG_EVERY == 0) Log.i("WazeControlsTest", "frames=${frames.get()}")
            }
        }, Handler(Looper.getMainLooper()))
        var onDash = false
        val session = launch(Dispatchers.IO) {
            client.session(reader.surface, W, H, DPI).collect {
                Log.i("WazeControlsTest", "navigating=${it.navigating} onDash=${it.onDash}")
                if (it.onDash) onDash = true
            }
        }
        Log.i("WazeControlsTest", "session open, holding it")
        delay(HOLD_MS)
        session.cancel()
        reader.close()
        Log.i("WazeControlsTest", "frames=${frames.get()}")
        assertTrue("Waze never reported the map on the dash", onDash)
        assertTrue("Waze drew no frame into the dash surface", frames.get() > 0)
    }

    private companion object {
        const val W = 480
        const val H = 272
        const val DPI = 160
        const val WAZE_START_MS = 15_000L
        const val HOLD_MS = 90_000L
        const val FRAME_LOG_EVERY = 30
    }
}

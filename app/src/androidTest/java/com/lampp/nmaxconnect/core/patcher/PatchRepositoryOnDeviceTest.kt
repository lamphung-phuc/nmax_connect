package com.lampp.nmaxconnect.core.patcher

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Downloads and installs a prebuilt APK through the real [PatchRepository] on the phone. Allow "install unknown apps"
 * for NmaxConnect and tap Install when Android asks. Pick the app with `-e app waze|maps`; the test asserts the
 * outcome named by `-e expect` (default DONE).
 */
@RunWith(AndroidJUnit4::class)
class PatchRepositoryOnDeviceTest {
    @Test
    fun installsPrebuilt() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val args = InstrumentationRegistry.getArguments()
        val app = args.getString("app", "waze")
        val target = when (app) {
            "maps" -> PatchTarget.GMAPS
            else -> PatchTarget.WAZE
        }
        val repository = PatchRepository(
            context,
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
            Dispatchers.IO,
            ApkInstaller(context, Dispatchers.IO),
            ApkDownloader(Dispatchers.IO, OkHttpClient()),
        )
        repository.patch(target)
        val end = withTimeout(15 * 60_000L) {
            repository.state.first { state ->
                Log.i("PatchRepositoryTest", "state $state")
                state is PatchState.Done || state is PatchState.Failed
            }
        }
        val expected = args.getString("expect", "DONE")
        val outcome = (end as? PatchState.Failed)?.failure?.name ?: "DONE"
        check(outcome == expected) { "expected $expected, got $end" }
    }
}

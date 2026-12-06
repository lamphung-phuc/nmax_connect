package com.lampp.nmaxconnect.core.patcher

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.content.edit
import com.lampp.nmaxconnect.BuildConfig
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.di.ApplicationScope
import com.lampp.nmaxconnect.core.di.IoDispatcher
import com.lampp.nmaxconnect.core.gmaps.GmapsModClient
import com.lampp.nmaxconnect.core.wazenmax.WazeNmaxClient
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** An app NmaxConnect installs: the package of the patched build and its display title. */
enum class PatchTarget(
    val patchedPackage: String,
    @StringRes val title: Int,
) {
    WAZE(WazeNmaxClient.DASH_HOST, R.string.nav_dash_app_waze),
    GMAPS(GmapsModClient.GMAPS_HOST, R.string.nav_dash_app_gmaps),
}

/** A target's app on this phone. */
enum class InstallStatus { NOT_INSTALLED, INSTALLED, UPDATE_AVAILABLE }

/** Why an install run stopped. */
enum class PatchFailure {
    DOWNLOAD_FAILED, INSTALL_NOT_ALLOWED, UNAVAILABLE, INSTALL_CANCELLED, SIGNATURE_CONFLICT, INSTALL_FAILED,
}

sealed interface PatchState {
    data object Idle : PatchState

    /** [progress] from 0 to 1. */
    data class Downloading(val target: PatchTarget, val progress: Float) : PatchState

    data class Installing(val target: PatchTarget) : PatchState

    data class Done(val target: PatchTarget) : PatchState

    data class Failed(val target: PatchTarget, val failure: PatchFailure, val detail: String? = null) : PatchState
}

/**
 * Downloads the matching prebuilt APK from `latest.json` and installs it. Google Maps NMAX has MicroG-RE built in, so
 * it needs no other app.
 */
@Singleton
class PatchRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    @ApplicationScope private val scope: CoroutineScope,
    @IoDispatcher private val io: CoroutineDispatcher,
    private val installer: ApkInstaller,
    private val downloader: ApkDownloader,
) {
    private val _state = MutableStateFlow<PatchState>(PatchState.Idle)
    val state: StateFlow<PatchState> = _state.asStateFlow()
    private val prefs = context.getSharedPreferences("patcher", Context.MODE_PRIVATE)

    // Kept on disk: PatchStartProvider answers the patched apps while NmaxConnect's process may have just started.
    private val _manifest = MutableStateFlow(prefs.getString(KEY_MANIFEST, null)?.let(PrebuiltManifest::parse))
    val manifest: StateFlow<PrebuiltManifest?> = _manifest.asStateFlow()
    private var job: Job? = null

    /** Fetches the manifest and updates [manifest]; an [IOException] keeps the last value. */
    suspend fun refreshManifest() {
        val baseUrl = BuildConfig.PREBUILT_BASE_URL
        if (baseUrl.isEmpty()) return
        try {
            downloader.manifest(baseUrl)?.let {
                _manifest.value = it
                prefs.edit { putString(KEY_MANIFEST, it.encode()).putLong(KEY_MANIFEST_MS, System.currentTimeMillis()) }
            }
        } catch (e: IOException) {
            Log.w(TAG, "manifest refresh failed", e)
        }
    }

    /** [refreshManifest] unless the last good fetch is younger than [maxAgeMs]. */
    suspend fun refreshManifestIfOlder(maxAgeMs: Long) {
        val age = System.currentTimeMillis() - prefs.getLong(KEY_MANIFEST_MS, 0L)
        if (age !in 0 until maxAgeMs) refreshManifest()
    }

    /** The manifest entry [target] can update to, or null when it is up to date or not installed. */
    fun pendingUpdate(target: PatchTarget): PrebuiltApk? =
        _manifest.value?.entryFor(target, Build.VERSION.SDK_INT)?.takeIf { status(target) == InstallStatus.UPDATE_AVAILABLE }

    /** Starts a run for [target] unless one is already going. */
    // Any failure must end as a Failed state the rider sees, not crash the app scope.
    @Suppress("TooGenericExceptionCaught")
    fun patch(target: PatchTarget) {
        if (job?.isActive == true) return
        val previous = job // a cancelled run still unwinding: its cleanup must not delete this run's files
        job = scope.launch(io) {
            previous?.join()
            if (!installer.canInstall()) {
                _state.value = PatchState.Failed(target, PatchFailure.INSTALL_NOT_ALLOWED)
                return@launch
            }
            try {
                val result = try {
                    installPrebuilt(target, File(context.cacheDir, "patcher"))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "install failed", e)
                    PatchState.Failed(target, PatchFailure.INSTALL_FAILED, e.toString())
                }
                ensureActive() // cancel() already reset the state
                _state.value = result
            } finally {
                // Done, failed or cancelled: the downloaded APK goes.
                File(context.cacheDir, "patcher").deleteRecursively()
            }
        }
    }

    /**
     * [InstallStatus.UPDATE_AVAILABLE] when the app was not installed by this NmaxConnect (a Morphe Manager build,
     * or data cleared) or [manifest] lists a different version for this phone.
     */
    fun status(target: PatchTarget): InstallStatus {
        val installed = runCatching { context.packageManager.getPackageInfo(target.patchedPackage, 0) }.isSuccess
        val recorded = prefs.getString(target.name, null)
        val latest = _manifest.value?.entryFor(target, Build.VERSION.SDK_INT)?.version
        return statusOf(installed, recorded, latest)
    }

    /** Stops a run, or clears a finished one. */
    fun cancel() {
        job?.cancel()
        _state.value = PatchState.Idle
    }

    /** Downloads and installs the matching prebuilt APK, or fails with a reason when none is available. */
    private suspend fun installPrebuilt(target: PatchTarget, dir: File): PatchState {
        val unavailable = prebuiltUnavailableReason(BuildConfig.PREBUILT_BASE_URL, Build.SUPPORTED_ABIS)
        return if (unavailable != null) {
            PatchState.Failed(target, PatchFailure.UNAVAILABLE, unavailable)
        } else {
            downloadAndInstall(target, dir)
        }
    }

    private suspend fun downloadAndInstall(target: PatchTarget, dir: File): PatchState {
        report(PatchState.Downloading(target, 0f))
        val download = try {
            downloader.downloadPrebuilt(target, BuildConfig.PREBUILT_BASE_URL, File(dir, "prebuilt")) {
                _state.value = PatchState.Downloading(target, it)
            }
        } catch (e: IOException) {
            Log.w(TAG, "download failed", e)
            return PatchState.Failed(target, PatchFailure.DOWNLOAD_FAILED, e.message)
        }
        return when (download) {
            is PrebuiltDownload.Unavailable -> PatchState.Failed(target, PatchFailure.UNAVAILABLE, download.reason)
            is PrebuiltDownload.Ready -> try {
                install(target, download.apk, download.version)
            } finally {
                download.apk.delete()
            }
        }
    }

    private suspend fun install(target: PatchTarget, apk: File, version: String): PatchState {
        report(PatchState.Installing(target))
        return when (val result = installer.install(apk)) {
            InstallResult.Success -> {
                prefs.edit { putString(target.name, version) }
                PatchState.Done(target)
            }
            InstallResult.Cancelled -> PatchState.Failed(target, PatchFailure.INSTALL_CANCELLED)
            is InstallResult.Conflict -> PatchState.Failed(target, PatchFailure.SIGNATURE_CONFLICT)
            is InstallResult.Failed -> PatchState.Failed(target, PatchFailure.INSTALL_FAILED, result.message)
        }
    }

    /** Sets [state] unless the run was cancelled: cancel() already reset it. */
    private suspend fun report(state: PatchState) {
        currentCoroutineContext().ensureActive()
        _state.value = state
    }

    companion object {
        private const val TAG = "PatchRepository"
        private const val KEY_MANIFEST = "manifest"
        private const val KEY_MANIFEST_MS = "manifest_ms"

        /** Pure status decision from install state, recorded version, and manifest entry version for this phone. */
        internal fun statusOf(installed: Boolean, recorded: String?, latest: String?): InstallStatus = when {
            !installed -> InstallStatus.NOT_INSTALLED
            recorded.isNullOrEmpty() -> InstallStatus.UPDATE_AVAILABLE
            latest != null && recorded != latest -> InstallStatus.UPDATE_AVAILABLE
            else -> InstallStatus.INSTALLED
        }

        /** Why this phone or build cannot fetch a prebuilt APK, or null when ready. */
        internal fun prebuiltUnavailableReason(baseUrl: String, abis: Array<String>): String? = when {
            baseUrl.isEmpty() -> "No prebuilt download URL configured"
            // The PC build keeps only arm64 libraries.
            "arm64-v8a" !in abis -> "Only arm64-v8a devices are supported"
            else -> null
        }
    }
}

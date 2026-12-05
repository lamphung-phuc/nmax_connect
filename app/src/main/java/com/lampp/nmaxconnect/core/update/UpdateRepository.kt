package com.lampp.nmaxconnect.core.update

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.edit
import androidx.core.net.toUri
import com.lampp.nmaxconnect.BuildConfig
import com.lampp.nmaxconnect.core.di.ApplicationScope
import com.lampp.nmaxconnect.core.di.IoDispatcher
import com.lampp.nmaxconnect.core.patcher.ApkDownloader
import com.lampp.nmaxconnect.core.patcher.ApkInstaller
import com.lampp.nmaxconnect.core.patcher.InstallResult
import com.lampp.nmaxconnect.core.patcher.InstallStatus
import com.lampp.nmaxconnect.core.patcher.PatchRepository
import com.lampp.nmaxconnect.core.patcher.PatchTarget
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why an update check or in-app install did not finish. */
enum class AppUpdateFailure {
    CHECK_FAILED,
    DOWNLOAD_FAILED,
    INSTALL_CANCELLED,
    SIGNATURE_CONFLICT,
    INSTALL_FAILED,
}

/** App update lifecycle; [Available] with [Available.open] shows the what's-new dialog. */
sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data object UpToDate : AppUpdateState
    data class Available(val update: AppUpdate, val open: Boolean = true) : AppUpdateState

    /** [progress] from 0 to 1. */
    data class Downloading(val progress: Float) : AppUpdateState

    data object Installing : AppUpdateState
    data class Failed(val reason: AppUpdateFailure = AppUpdateFailure.CHECK_FAILED) : AppUpdateState
}

/**
 * Checks GitHub for NmaxConnect releases and refreshes the patched-app manifest each time the app comes on screen
 * (at most every 15 min, or on demand), and installs NmaxConnect release updates in-app.
 */
@Singleton
@Suppress("LongParameterList") // Hilt-injected collaborators
class UpdateRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    @ApplicationScope private val scope: CoroutineScope,
    @IoDispatcher private val io: CoroutineDispatcher,
    private val updateChecker: UpdateChecker,
    private val patchRepository: PatchRepository,
    private val downloader: ApkDownloader,
    private val installer: ApkInstaller,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()
    private val appUpdate = MutableStateFlow<AppUpdate?>(null)
    private var checkJob: Job? = null
    private var installJob: Job? = null

    @Volatile
    private var interactiveCheck = false

    private val _openRequest = MutableStateFlow(false)

    /** A patched app's update prompt opened NmaxConnect: the app shows Settings, where the rows are. */
    val openRequest: StateFlow<Boolean> = _openRequest.asStateFlow()

    fun requestOpen() {
        _openRequest.value = true
    }

    fun takeOpen() {
        _openRequest.value = false
    }

    /** Pending updates: the app itself plus each installed patched app with a newer prebuilt. */
    val pending: StateFlow<Int> = combine(appUpdate, patchRepository.manifest, patchRepository.state) { found, _, _ ->
        val app = if (found != null) 1 else 0
        val patched = PatchTarget.entries.count { patchRepository.status(it) == InstallStatus.UPDATE_AVAILABLE }
        app + patched
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), 0)

    /** Checks GitHub and the patched-app manifest, at most once every [CHECK_INTERVAL_MS]. */
    fun checkIfDue() {
        if (checkJob?.isActive == true || installJob?.isActive == true) return
        if (!isCheckDue(System.currentTimeMillis(), prefs.getLong(KEY_LAST_CHECK_MS, 0L))) return
        startCheck(interactive = false)
    }

    /** Forced check from the Version row; reopens the dialog when an update was already found. */
    fun check() {
        val existing = appUpdate.value
        when {
            installJob?.isActive == true -> Unit
            existing != null -> _state.value = AppUpdateState.Available(existing, open = true)
            checkJob?.isActive == true -> {
                interactiveCheck = true
                _state.value = AppUpdateState.Checking
            }
            else -> startCheck(interactive = true)
        }
    }

    /** Closes the what's-new dialog; the Version row keeps showing that an update exists. */
    fun dismiss() {
        _state.update { (it as? AppUpdateState.Available)?.copy(open = false) ?: it }
    }

    /**
     * Installs [update]: release builds download and install via [ApkInstaller]; debug builds (whose signing key
     * differs from release) and releases without an APK asset open [AppUpdate.url] in the browser.
     */
    fun install(update: AppUpdate) {
        appUpdate.value = update
        when {
            BuildConfig.DEBUG || !update.url.endsWith(".apk") -> {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, update.url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                _state.value = AppUpdateState.Available(update, open = false)
            }
            installJob?.isActive == true -> Unit
            !installer.canInstall() -> {
                runCatching { context.startActivity(installer.allowInstallIntent()) }
                _state.value = AppUpdateState.Available(update, open = false)
            }
            else -> launchInstall(update)
        }
    }

    // Any failure must end as a Failed state on the Version row, not crash the app scope.
    @Suppress("TooGenericExceptionCaught")
    private fun launchInstall(update: AppUpdate) {
        installJob = scope.launch(io) {
            val dir = File(context.cacheDir, CACHE_DIR)
            try {
                _state.value = AppUpdateState.Downloading(0f)
                val apk = try {
                    downloader.download(
                        url = update.url,
                        file = File(dir, "update.apk"),
                        sha256 = update.sha256,
                        size = update.size.takeIf { it > 0L },
                        onProgress = { _state.value = AppUpdateState.Downloading(it) },
                    )
                } catch (e: IOException) {
                    Log.w(TAG, "Update download failed", e)
                    _state.value = AppUpdateState.Failed(AppUpdateFailure.DOWNLOAD_FAILED)
                    return@launch
                }
                ensureActive()
                _state.value = AppUpdateState.Installing
                // Installing NmaxConnect over itself kills this process once Android replaces the APK;
                // only Cancelled, Conflict or Failed return here.
                _state.value = when (val result = installer.install(apk)) {
                    InstallResult.Success -> {
                        appUpdate.value = null
                        AppUpdateState.UpToDate
                    }
                    InstallResult.Cancelled -> AppUpdateState.Failed(AppUpdateFailure.INSTALL_CANCELLED)
                    is InstallResult.Conflict -> AppUpdateState.Failed(AppUpdateFailure.SIGNATURE_CONFLICT)
                    is InstallResult.Failed -> {
                        Log.w(TAG, "Update install failed: ${result.message}")
                        AppUpdateState.Failed(AppUpdateFailure.INSTALL_FAILED)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update install failed", e)
                _state.value = AppUpdateState.Failed(AppUpdateFailure.INSTALL_FAILED)
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    private fun startCheck(interactive: Boolean) {
        interactiveCheck = interactive
        if (interactive) _state.value = AppUpdateState.Checking
        checkJob = scope.launch(io) {
            if (installJob?.isActive != true) File(context.cacheDir, CACHE_DIR).deleteRecursively()
            val manifestJob = launch { patchRepository.refreshManifest() }
            val result = try {
                Result.success(updateChecker.check(BuildConfig.VERSION_NAME))
            } catch (e: IOException) {
                Log.w(TAG, "Update check failed", e)
                Result.failure(e)
            }
            manifestJob.join()
            result.onSuccess { found ->
                prefs.edit { putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()) }
                appUpdate.value = found
                _state.value = when {
                    found != null -> AppUpdateState.Available(found, open = interactiveCheck)
                    interactiveCheck -> AppUpdateState.UpToDate
                    else -> _state.value
                }
            }.onFailure {
                if (interactiveCheck) _state.value = AppUpdateState.Failed(AppUpdateFailure.CHECK_FAILED)
            }
        }
    }

    companion object {
        private const val TAG = "UpdateRepository"
        private const val PREFS_NAME = "updates"
        private const val KEY_LAST_CHECK_MS = "last_check_ms"
        private const val CACHE_DIR = "app_update"
        internal const val CHECK_INTERVAL_MS = 15L * 60 * 1000 // a ride switches apps often; GitHub allows 60 calls/h

        /** True when no check has run yet, the clock moved back, or [CHECK_INTERVAL_MS] passed since [lastCheckMs]. */
        internal fun isCheckDue(nowMs: Long, lastCheckMs: Long): Boolean =
            lastCheckMs <= 0L || nowMs < lastCheckMs || nowMs - lastCheckMs >= CHECK_INTERVAL_MS
    }
}

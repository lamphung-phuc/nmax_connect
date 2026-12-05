package com.lampp.nmaxconnect.feature.settings

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lampp.nmaxconnect.core.patcher.ApkInstaller
import com.lampp.nmaxconnect.core.patcher.InstallStatus
import com.lampp.nmaxconnect.core.patcher.PatchRepository
import com.lampp.nmaxconnect.core.patcher.PatchState
import com.lampp.nmaxconnect.core.patcher.PatchTarget
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** [run]: the repository's current or last run. */
@Immutable
data class PatchedAppsUiState(
    val apps: Map<PatchTarget, InstallStatus> = PatchTarget.entries.associateWith { InstallStatus.NOT_INSTALLED },
    val run: PatchState = PatchState.Idle,
    val timing: RunTiming = RunTiming(),
)

/** When the run's current phase began ([SystemClock.elapsedRealtime]), and how long each phase took last time here. */
@Immutable
data class RunTiming(val phaseSince: Long = 0L, val lastMs: Map<RunPhase, Long> = emptyMap()) {
    fun expectedMs(phase: RunPhase) = lastMs[phase] ?: phase.typicalMs
}

sealed interface PatchedAppsUiAction {
    data class Install(val target: PatchTarget) : PatchedAppsUiAction

    /** Stops a run, or closes its failure dialog. */
    data object Dismiss : PatchedAppsUiAction

    data object AllowInstall : PatchedAppsUiAction
    data class Uninstall(val target: PatchTarget) : PatchedAppsUiAction

    /** On resume: the rider may have installed or removed an app meanwhile. */
    data object Refresh : PatchedAppsUiAction
}

/** The sections of a run's bar. */
enum class RunStep {
    DOWNLOAD, INSTALL;

    companion object {

        /** The step [state] is on; null when no run is going. */
        fun current(state: PatchState): RunStep? = RunPhase.current(state)?.step
    }
}

@HiltViewModel
class PatchedAppsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: PatchRepository,
    private val installer: ApkInstaller,
) : ViewModel() {
    private val apps = MutableStateFlow(readApps())
    private val timing = MutableStateFlow(RunTiming())
    private val timingPrefs = context.getSharedPreferences("patch_timing", Context.MODE_PRIVATE)
    private var refreshJob: Job? = null

    val uiState: StateFlow<PatchedAppsUiState> = combine(apps, repository.state, timing, ::PatchedAppsUiState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PatchedAppsUiState(apps.value, repository.state.value))

    init {
        viewModelScope.launch { timePhases() }
        refresh()
    }

    /** Times each phase this screen saw begin; a finished run's times become the next run's estimate. */
    private suspend fun timePhases() {
        var phase: RunPhase? = null
        var since = SystemClock.elapsedRealtime()
        var first = true
        var seenStart = false // a phase already going when this screen opened has no known start
        val took = mutableMapOf<RunPhase, Long>()
        repository.state.collect { state ->
            val now = SystemClock.elapsedRealtime()
            val next = RunPhase.current(state)
            if (next != phase) {
                phase?.let { if (seenStart) took[it] = now - since }
                if (phase == null) took.clear()
                seenStart = !first
                phase = next
                since = now
                timing.value = RunTiming(now, state.runTarget()?.let(::readTiming).orEmpty())
            }
            first = false
            if (state is PatchState.Done) {
                saveTiming(state.target, took)
                apps.value = readApps()
            }
        }
    }

    private fun readTiming(target: PatchTarget) = RunPhase.of(target)
        .mapNotNull { phase -> timingPrefs.getLong("${target.name}.${phase.name}", 0L).takeIf { it > 0 }?.let { phase to it } }
        .toMap()

    private fun saveTiming(target: PatchTarget, took: Map<RunPhase, Long>) = timingPrefs.edit {
        took.forEach { (phase, ms) -> putLong("${target.name}.${phase.name}", ms) }
    }

    fun onAction(action: PatchedAppsUiAction) {
        when (action) {
            is PatchedAppsUiAction.Install -> repository.patch(action.target)
            PatchedAppsUiAction.Dismiss -> repository.cancel()
            PatchedAppsUiAction.AllowInstall -> {
                repository.cancel()
                context.startActivity(installer.allowInstallIntent())
            }
            is PatchedAppsUiAction.Uninstall -> {
                repository.cancel()
                context.startActivity(installer.uninstallIntent(action.target.patchedPackage))
            }
            PatchedAppsUiAction.Refresh -> refresh()
        }
    }

    private fun refresh() {
        apps.value = readApps()
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            repository.refreshManifest()
            apps.value = readApps()
        }
    }

    private fun readApps() = PatchTarget.entries.associateWith(repository::status)
}

internal fun PatchState.runTarget(): PatchTarget? = when (this) {
    PatchState.Idle -> null
    is PatchState.Downloading -> target
    is PatchState.Installing -> target
    is PatchState.Done -> target
    is PatchState.Failed -> target
}

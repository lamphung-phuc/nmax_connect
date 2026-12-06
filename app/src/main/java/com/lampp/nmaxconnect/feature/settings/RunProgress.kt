package com.lampp.nmaxconnect.feature.settings

import androidx.annotation.StringRes
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.patcher.PatchState
import com.lampp.nmaxconnect.core.patcher.PatchTarget

/**
 * What a run is doing, finer than the bar's [RunStep] sections: the status line names it and the estimate adds up
 * [typicalMs], the time it takes until this phone has timed a run of its own.
 */
enum class RunPhase(val step: RunStep, @StringRes val label: Int, val typicalMs: Long) {
    DOWNLOAD(RunStep.DOWNLOAD, R.string.patched_apps_phase_download, 45_000),
    INSTALL(RunStep.INSTALL, R.string.patched_apps_phase_install, 10_000),
    ;

    companion object {
        /** Every run installs a prebuilt APK: download, then install. */
        @Suppress("UnusedParameter") // PatchedAppsViewModel.readTiming passes the target
        fun of(target: PatchTarget): List<RunPhase> = listOf(DOWNLOAD, INSTALL)

        /** The phase [state] is in; null when no run is going. */
        fun current(state: PatchState): RunPhase? = when (state) {
            is PatchState.Downloading -> DOWNLOAD
            is PatchState.Installing -> INSTALL
            PatchState.Idle, is PatchState.Done, is PatchState.Failed -> null
        }

        /** The share of its own work [state] reports done: downloaded bytes. */
        fun fraction(state: PatchState): Float? = when (state) {
            is PatchState.Downloading -> state.progress
            else -> null
        }?.takeIf { it > 0f }
    }
}

/** [overall] and each section's [fill] from 0 to 1; [leftMs] until the app is installed. */
data class RunEstimate(val overall: Float, val leftMs: Long, val fill: Map<RunStep, Float>)

object RunProgress {
    /** A phase that reports no share is shown this far along at most, however long it overruns. */
    private const val TIMED_CAP = 0.95f

    /** Below this reported share the phase's own rate is too noisy to predict from. */
    private const val RATE_FROM = 0.05f

    /**
     * [fraction]: the share [current] reports done, null when it reports none (then elapsed time against [expectedMs]
     * stands in for it). [elapsedMs]: time spent in [current] so far.
     */
    fun estimate(
        phases: List<RunPhase>,
        current: RunPhase,
        fraction: Float?,
        elapsedMs: Long,
        expectedMs: (RunPhase) -> Long,
    ): RunEstimate {
        val at = phases.indexOf(current)
        val expected = expectedMs(current).coerceAtLeast(1)
        val share = fraction?.coerceIn(0f, 1f) ?: (elapsedMs.toFloat() / expected).coerceAtMost(TIMED_CAP)
        val currentLeft = when {
            fraction != null && share >= RATE_FROM -> (elapsedMs * (1 - share) / share).toLong()
            else -> (expected - elapsedMs).coerceAtLeast((expected * (1 - TIMED_CAP)).toLong())
        }
        val done = { index: Int -> if (index < at) 1f else if (index == at) share else 0f }
        val total = phases.sumOf(expectedMs).coerceAtLeast(1).toFloat()
        val overall = phases.withIndex().sumOf { (i, p) -> (expectedMs(p) * done(i)).toDouble() }.toFloat() / total
        val left = currentLeft + phases.drop(at + 1).sumOf(expectedMs)
        val fill = phases.withIndex().groupBy { it.value.step }.mapValues { (_, inStep) ->
            val weight = inStep.sumOf { expectedMs(it.value) }.coerceAtLeast(1).toFloat()
            inStep.sumOf { (i, p) -> (expectedMs(p) * done(i)).toDouble() }.toFloat() / weight
        }
        return RunEstimate(overall.coerceIn(0f, 1f), left, fill)
    }
}

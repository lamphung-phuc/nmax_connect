package com.lampp.nmaxconnect.core.patcher

/** What [PatcherMain] is doing: [LOAD] reads the app until the first patch lands, [EMBED] adds MicroG to Maps. */
enum class PatchStep { MERGE, LOAD, PATCH, WRITE, EMBED, SIGN }

/** The stdout progress lines [PatcherMain] writes. */
object PatchProgress {
    private const val PREFIX = "@@nmax "
    private const val STEP = "${PREFIX}step "
    private const val PATCH = "${PREFIX}patch "
    private const val APPLIED = "${PREFIX}applied "
    const val DONE = "${PREFIX}done"
    const val ERROR = "${PREFIX}error "

    fun step(step: PatchStep) = "$STEP${step.name}"

    fun patch(name: String, ok: Boolean) = "$PATCH${if (ok) "ok" else "failed"} $name"

    fun applied(done: Int, total: Int) = "$APPLIED$done $total"
}

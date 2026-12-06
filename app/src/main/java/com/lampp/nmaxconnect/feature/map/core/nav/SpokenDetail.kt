package com.lampp.nmaxconnect.feature.map.core.nav

import com.lampp.nmaxconnect.feature.map.core.model.ManeuverType

/** Maneuvers that are expensive to miss: ramps, forks, keep left or right and U-turns. A chained
 *  line keeps such a turn's sign ("take exit 12" without it says too little). */
object SpokenDetail {
    private val EXIT_LIKE = setOf(
        ManeuverType.RAMP_LEFT, ManeuverType.RAMP_RIGHT, ManeuverType.FORK_LEFT, ManeuverType.FORK_RIGHT,
        ManeuverType.KEEP_LEFT, ManeuverType.KEEP_RIGHT, ManeuverType.UTURN,
    )

    /** A maneuver said from far out: missing it costs a detour, and it is taken at speed. */
    fun exitLike(type: ManeuverType): Boolean = type in EXIT_LIKE
}

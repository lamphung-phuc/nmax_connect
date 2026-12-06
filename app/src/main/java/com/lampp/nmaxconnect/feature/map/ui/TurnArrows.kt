package com.lampp.nmaxconnect.feature.map.ui

import androidx.compose.runtime.mutableStateOf
import com.lampp.nmaxconnect.feature.map.core.model.Route
import com.lampp.nmaxconnect.feature.map.core.nav.TurnArrowGeometry

/**
 * The arrows drawn on the route at its turns while navigating (issue #804): the arrows for the drive in hand, from the
 * step in hand onward. `NavController` writes [update] per nav tick, change-gated on the route
 * and the step; `MapCanvas` reads [arrows] directly, so `MapScreen` carries no new parameter.
 */
object TurnArrows {
    val arrows = mutableStateOf<List<TurnArrowGeometry.Arrow>>(emptyList())

    private var route: Route? = null
    private var step = -1

    fun update(route: Route?, stepIndex: Int) {
        if (route === this.route && stepIndex == step) return
        this.route = route
        step = stepIndex
        arrows.value = if (route == null) emptyList() else TurnArrowGeometry.arrows(route, stepIndex)
    }
}

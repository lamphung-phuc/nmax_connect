package com.lampp.nmaxconnect.feature.map.ui.map

/** Stable keys: asynchronous place details and route updates do not replay the entrance. */
internal enum class BottomOverlay(val slide: Boolean = true) {
    NONE(false), ARRIVAL, NAV_STOPS, STEPS(false), NAV_STOP_OFFER, NAV_CONTROLS,
    TRIP_EDITOR, DIRECTIONS, CLASSIC_DIRECTIONS, PLACE, RESULTS;

    companion object {
        // The ETA bar and steps list share their own continuous height animation.
        fun animateChange(from: BottomOverlay, to: BottomOverlay): Boolean =
            !((from == STEPS && to == NAV_CONTROLS) || (from == NAV_CONTROLS && to == STEPS))

        fun of(state: MapUiState, searchOpen: Boolean, pickingResults: Boolean, googleStyle: Boolean): BottomOverlay = when {
            state.arrived -> ARRIVAL
            state.navigating && state.editingStops && !searchOpen -> NAV_STOPS
            state.showSteps -> STEPS
            state.navigating && state.navTapCandidate != null -> NAV_STOP_OFFER
            state.navigating && state.results.isEmpty() -> NAV_CONTROLS
            state.editingStops && state.directionsOpen && !searchOpen && state.pickOnMap == null -> TRIP_EDITOR
            state.directionsOpen && !searchOpen && state.pickOnMap == null && googleStyle -> DIRECTIONS
            state.directionsOpen && !searchOpen && state.pickOnMap == null -> CLASSIC_DIRECTIONS
            state.selected != null && !searchOpen && state.pickOnMap == null -> PLACE
            state.results.isNotEmpty() && (!searchOpen || pickingResults) && state.pickOnMap == null -> RESULTS
            else -> NONE
        }
    }
}

internal data class BottomOverlayFrame(val state: MapUiState, val overlay: BottomOverlay)

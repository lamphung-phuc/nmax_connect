package com.lampp.nmaxconnect.feature.map.ui

import android.content.Context
import androidx.compose.runtime.mutableStateOf

/** The place sheet's "Delete this drawing" action, set by the map's view model: the sheet is
 *  reached from MapScreen, which has no room for another callback (the verifier limit). */
/** The sheet's "Rename" for a saved place, set by the view model: a holder instead of one more
 *  PlaceSheet callback, since MapScreen cannot take another argument (the method size limit). */
object SavedActions {
    @Volatile var rename: ((place: com.lampp.nmaxconnect.feature.map.core.model.Place, name: String) -> Unit)? = null
}

object RouteActions {
    /** "Add to home screen" in the route card's menu: pins the trip on screen as a shortcut. */
    @Volatile var pinTrip: ((label: String, iconKey: String, themed: Boolean) -> Unit)? = null
}

/** The parking spot, for surfaces away from the map's own parking button: the arrival card
 *  offers to save where a drive ended. Set by the view model. */
object ParkingActions {
    /** Saves the current position as the parking spot. False with no fix. */
    @Volatile var saveHere: (() -> Boolean)? = null

    /** When the current spot was saved, in epoch milliseconds. 0 with none. */
    @Volatile var parkedAt: (() -> Long)? = null
}

object ShapeActions {
    @Volatile var delete: (() -> Unit)? = null
}

/** The results list's "Open now" chip tells the view model through here, so the search can be
 *  asked again for open places: a holder, since MapScreen cannot take another callback. */
object SearchActions {
    @Volatile var openNow: ((on: Boolean) -> Unit)? = null
}

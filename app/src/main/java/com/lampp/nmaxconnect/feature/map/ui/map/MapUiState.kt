package com.lampp.nmaxconnect.feature.map.ui.map

import com.lampp.nmaxconnect.feature.map.core.data.RecentPlace
import com.lampp.nmaxconnect.feature.map.core.data.RecentQuery
import com.lampp.nmaxconnect.feature.map.core.data.tiles.MapStyle
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.Place
import com.lampp.nmaxconnect.feature.map.core.model.Review
import com.lampp.nmaxconnect.feature.map.core.model.Route
import com.lampp.nmaxconnect.feature.map.core.model.SavedPlace
import com.lampp.nmaxconnect.feature.map.core.model.ShortcutKind
import com.lampp.nmaxconnect.feature.map.core.nav.NavState
import com.lampp.nmaxconnect.feature.map.core.voice.VoiceEngine

/** Which directions endpoint the "Choose on map" crosshair is currently setting. */
enum class MapPick { ORIGIN, STOP, DEST }

/** A match found in the user's OWN data (issue #180) as they type, surfaced above the network
 *  suggestions, instantly and offline. A recent QUERY re-runs the search; anything place-backed
 *  ([place] non-null: a saved-list place, a saved shortcut, or a recently-viewed place) opens
 *  that place directly. [removable] rows carry the X to drop them from history. */
data class LocalSuggestion(
    val kind: Kind,
    val label: String,
    val sublabel: String?,
    val place: Place? = null,
    val query: String? = null,
    val removable: Boolean = false,
) {
    enum class Kind { RECENT_QUERY, RECENT_PLACE, SAVED_PLACE }
}

data class MapUiState(
    val center: LatLng? = null,
    // Camera zoom requested by a deep link (geo:...?z=17); one-shot - any ordinary selection
    // (place tap, long-press, search) clears it back to the default framing zooms.
    val centerZoom: Double? = null,
    // The map opened on a view that is not the phone's position (com.lampp.nmaxconnect.feature.map.ui.StartView), so it
    // does not follow the fix. Cleared by the locate button, a drive, or the fix it waited for.
    val startHold: Boolean = false,
    // That view's zoom, for the map's creation only: cleared once the map has settled on it.
    val startZoom: Double? = null,
    // The satellite imagery's capture year for the viewport (Esri metadata), shown in the attribution.
    val imageryYear: String? = null,
    // Deep satellite imagery for this area (issue #244): 0 = none known, 20..22 = Esri serves
    // native tiles to that level here, -1 = Esri tops out at 19 so the Google imagery fallback
    // fills the deep zooms instead. Probed per area from Esri's own tilemap availability index.
    val satDeep: Int = 0,
    val recenterTick: Int = 0, // bumped per recenter tap so the map force-moves even if "centered"
    val myLocation: LatLng? = null,
    val myBearing: Float? = null,
    val mySpeed: Float? = null, // meters/second, from GPS (spike-filtered, held briefly on speedless fixes)
    val myFixRaw: LatLng? = null, // the last ACCEPTED fix before the parked-hold low-pass; the free-drive follow integrates from this while moving
    val mySpeedRaw: Float? = null, // THIS fix's own measured speed (doppler or derived) — null when the
    // fix carried none. The puck's Kalman measures ONLY from this: feeding
    // it the held mySpeed re-injected a stale braking speed at high gain
    // every fix, which is what kept the puck "moving" at a red light.
    val placesOverlays: List<String> = emptyList(), // open-data places layer (Overture PMTiles), file:// or streamed
    val hiddenOpenPlaceIds: Set<String> = emptySet(), // open places whose Google listing is permanently closed (persisted)
    val ambientClosed: List<Place> = emptyList(), // permanently closed places in the last nearby answer; Both mode hides their open twins
    val placesPending: Boolean = false, // the open places source is on and its first lookup has not answered
    // The covering places archive was baked with the one-set bake (parks, temples, schools and
    // museums inside it, ranked with the shops): the basemap's own point layers then hide.
    val placesOneSet: Boolean = false,
    val navStarved: Boolean = false, // navigating but guidance hasn't received a usable (GPS, ≤50 m
    // accuracy) fix in a while — drives the "Searching for GPS" chip
    // when coarse fixes keep the ordinary stale timer from firing
    val compassHeading: Float? = null, // device facing (rotation-vector sensor) — browse cone when stopped
    val myLocationStale: Boolean = true, // gray the dot until/unless a live fix is recent
    val myAccuracyM: Float? = null, // the last live fix's reported accuracy radius (m); null = unknown/simulated
    val parkingSpot: LatLng? = null, // one-tap "parked here" pin — survives restarts (prefs)
    val parkedAtMillis: Long = 0L, // when it was saved (for the sheet/history labels)
    val parkingHistory: List<com.lampp.nmaxconnect.feature.map.core.model.ParkedSpot> = emptyList(), // recent saves, newest first — accidental-overwrite insurance
    val lists: List<com.lampp.nmaxconnect.feature.map.core.model.PlaceList> = emptyList(), // user place-lists (issue #1), newest first
    val openListId: String? = null, // the list currently shown as results (its name is in the bar)
    val pendingHiddenLayers: Set<String> = emptySet(), // layers of the unsaved custom map switched off
    val pendingImport: com.lampp.nmaxconnect.feature.map.core.model.ImportedList? = null, // an imported Google list shown but NOT yet saved
    val offline: Boolean = false, // no usable internet — drives the subtle offline indicator
    // Active network is satellite / bandwidth-constrained (issue #235): Map declares itself
    // satellite-optimized in the manifest, so it also has to behave like it - photos and the
    // fat ambient fan-out step aside while this is true.
    val lowData: Boolean = false,
    val query: String = "",
    val results: List<Place> = emptyList(),
    // The query whose results can page further ("More results" row at the end of the list);
    // null when the list came from somewhere else or is exhausted. Compared against [query].
    val resultsMoreQuery: String? = null,
    val resultsLoadingMore: Boolean = false,
    /** The row under the results is "Show other locations" (a name search that landed on one
     *  place), not "More results". */
    val resultsBranches: Boolean = false,
    /** "Show other locations" was tapped for this search: the map frames all of them. */
    val resultsBranchesLoaded: Boolean = false,
    val ambientPois: List<Place> = emptyList(), // Google places for the visible area, shown on the bare browse map
    // True while the CURRENT viewport sits inside the area the ambient Google fetch covered —
    // the basemap OSM POIs hide only then, so panning/zooming past the fetched area blends the
    // OSM icons back in instead of leaving the outskirts iconless (user 2026-07-10).
    val ambientCoversView: Boolean = false,
    val suggestions: List<Place> = emptyList(),
    /** Bare query rows from the provider's autocomplete ("Starbucks" + "See locations"): run as a search. */
    val querySuggestions: List<String> = emptyList(),
    /** Counts the times [query] was set from outside the keyboard (fill-in arrow, voice); the search field moves its cursor to the end on each. */
    val queryEdits: Int = 0,
    // Matches from the user's OWN recents + lists (issue #180), shown above the network suggestions
    // as they type, instant and offline.
    val localSuggestions: List<LocalSuggestion> = emptyList(),
    val selected: Place? = null,
    /** Id of the tapped placeholder whose Google lookup is still in flight: the sheet shows its
     *  loading skeleton while [selected] still has this id. */
    val tapResolvingFor: String? = null,
    /** (resolved listing id, tapped placeholder id): the sheet keeps the placeholder's identity
     *  when the tap resolves to a listing, so the open sheet updates in place. */
    val sheetAlias: Pair<String, String>? = null,
    /** Id of a tapped placeholder whose Google lookup finished without a match: the sheet says so
     *  under the name, with where the map's row came from. */
    val tapUnlinkedFor: String? = null,
    val placesHere: List<Place> = emptyList(), // other Google listings at the selected spot
    val reviews: List<Review> = emptyList(),
    val reviewsLoading: Boolean = false,
    /** Google answered the review feed with its limited view (a short list, no more pages). */
    val reviewsLimited: Boolean = false,
    /** Feature id whose gallery was already walked for categories from the Photos tab. */
    val photoWalkedFor: String? = null,
    /** Next page of the native review feed, when Google said there is one: "More reviews". */
    val reviewsNextToken: String? = null,
    val reviewsMoreLoading: Boolean = false,
    val reviewsFound: Int = 0, // live count streamed by the scrape while reviewsLoading (progress, not final)
    val photosLoading: Boolean = false, // the lazy WebView gallery scrape is in flight (more photos coming)
    /** Feature id whose photo strip holds only the FIRST BATCH: the sheet offers "More photos". */
    val morePhotosFor: String? = null,
    /** Cursor for the next native gallery page ("More photos" = one request of 50; a limited session gets 10). */
    val photosNextToken: String? = null,
    val loadingDetails: Boolean = false, // the lazy WebView detail fetch (popular times etc.) is in flight
    val routes: List<Route> = emptyList(),
    val activeRoute: Route? = null,
    // Drive nav, "tap places while driving": the place a tap offered as a stop, waiting for the
    // confirm. Never acts on the first tap - a stray touch must not change the drive.
    val navTapCandidate: Place? = null,
    // What that stop would cost, in whole minutes, once the check comes back (null while it is in
    // flight, and whenever the two figures are too close or too far apart to mean anything).
    val navTapDetourMin: Int? = null,
    // Bumped by every offer, including a second tap on the same place: the card's countdown keys
    // on it, and an unchanged candidate would otherwise leave the old clock running.
    val navTapOfferTick: Int = 0,
    val buildingOverlays: List<String> = emptyList(), // full pmtiles:// URIs (file:// downloaded / https:// streamed for the view)
    val addressOverlays: List<String> = emptyList(), // pmtiles:// URIs streamed for house-number labels (OpenAddresses)
    // .pmtiles — rendered beneath OSM to fill gaps
    val trafficControls: List<com.lampp.nmaxconnect.feature.map.core.data.TrafficControl> = emptyList(), // OSM lights+stop signs drawn at high zoom
    // The route bar's model (issue #228): what is on the road AHEAD - congestion bands plus the
    // static road furniture already fetched along the corridor. Recomputed on progress, not per
    // frame; empty whenever the bar has nothing honest to show.
    val transitStops: List<com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapStop> = emptyList(), // canonical GTFS stops (Transitous), high zoom
    // Rail track around the view with each line's own color (Transitous map/routes), while
    // "Highlight transit lines" is on; empty where the service has none or the view is too wide.
    val transitLines: List<com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapLine> = emptyList(),
    val directionsOpen: Boolean = false,
    val directionsReversed: Boolean = false, // route from the place back to you
    val directionsOrigin: Place? = null, // custom "From" (null = your live location)
    val pickingOrigin: Boolean = false, // the next search pick sets the origin, not a destination
    val pickingDest: Boolean = false, // the next search pick REPLACES the destination (issue #170)
    val directionsWaypoints: List<Place> = emptyList(), // intermediate stops, in order (multi-stop)
    val pickingStop: Boolean = false, // the next search pick is added as a stop
    val editingStops: Boolean = false, // the dedicated stops editor sheet is open
    // Set while browsing search-along-route results: the trip's DESTINATION, stashed so the trip
    // survives the browse. A result pick adds a STOP to the trip (Google-style) instead of opening
    // the place's own sheet, and closing the results returns to the directions panel.
    val alongRouteDest: Place? = null,
    val pickOnMap: MapPick? = null, // "Choose on map" crosshair mode is active for this endpoint, as shown (swapped trips flip it)
    // Depart/arrive time for directions: 0 = leave now, 1 = depart at, 2 = arrive by;
    // [directionsTimeEpochSec] is the chosen wall-clock (null when "now"). The chooser's arrival window
    // reads it.
    val directionsTimeMode: Int = 0,
    val directionsTimeEpochSec: Long? = null,
    val navigating: Boolean = false,
    /** The drive is held: route and figures frozen, puck free, nothing spoken or rerouted. */
    val navPaused: Boolean = false,
    val resumeNavLabel: String? = null, // a nav session was interrupted (process killed mid-drive) and can
    // be resumed — drives the "Resume navigation to <label>?" prompt
    val navCameraDetached: Boolean = false,
    /** The camera is on the whole-route overview (a second Overview press returns to the follow, issue #631). */
    val inNavOverview: Boolean = false,
    // Nav camera orientation toggle (user 2026-07-15): false = heading-up (default, Google's),
    // true = north-up while still following the puck. Flipped by the in-nav compass button.
    val navNorthUp: Boolean = false,
    val voiceMuted: Boolean = false,
    val arrived: Boolean = false,
    val nav: NavState = NavState(),
    // Foreign road name -> its basemap Latin name (issue #184), grown from map tiles as the drive
    // proceeds; the banner/steps show the real romanized name where we have one. Empty otherwise.
    val roadNameLatin: Map<String, String> = emptyMap(),
    val maneuverText: String = "",
    val fasterRoute: Route? = null,
    val fasterSavingSeconds: Double = 0.0,
    /** The drive's other routes (NavSession.State.alternates), drawn beside it; tap one to take it. */
    val navAlternates: List<com.lampp.nmaxconnect.feature.map.core.nav.NavSession.Alternate> = emptyList(),
    val arrivedLabel: String = "",
    /** The way the finished drive actually went, when it left the planned route ("save the way you
     *  drove", issue #622); null when there is nothing to offer. */
    val drivenRouteOffer: List<LatLng>? = null,
    // Destination address line for the ARRIVE step (banner + step list); blank when the
    // address adds nothing over arrivedLabel or is simply unknown (offline/partial data).
    val navDestAddress: String = "",
    val arrivedDistanceMeters: Double = 0.0,
    val arrivedSeconds: Double = 0.0,
    val status: String? = null,
    val statusVoiceAction: Boolean = false, // status is a voice problem -> show the Get-a-voice pill
    val statusOpensTtsSettings: Boolean = false, // the pill opens the SYSTEM voice settings, not Map's library
    val statusAutoMs: Long? = null, // the card drains a bar over this and dismisses itself; null = stays until dismissed
    val voiceSpeed: Float = 1.0f, // spoken-directions speed multiplier (1.0 = normal, >1 = faster)
    val showPsdsTip: Boolean = false,
    /** The no-fix tip should point at network location: the phone has none switched on. */
    val tipNetworkLocation: Boolean = false,
    val showSearchThisArea: Boolean = false,
    val showSteps: Boolean = false,
    val previewStepIndex: Int? = null,
    val styleUri: String = MapStyle.DEFAULT.uri,
    // Route preference toggles (drive): honored on-device where the region graph carries the
    // avoid profiles; online falls back to a normal route (the public OSRM can't exclude).
    val avoidTolls: Boolean = false,
    val avoidHighways: Boolean = false,
    val avoidFerries: Boolean = false,
    val styleName: String = MapStyle.DEFAULT.label,
    val selectedEngine: VoiceEngine? = null,
    val searching: Boolean = false,
    val resultsCollapsed: Boolean = false,
    val recents: List<RecentQuery> = emptyList(),
    val recentPlaces: List<RecentPlace> = emptyList(),
    val saved: List<SavedPlace> = emptyList(),
    /** The user's saved routes (issue #622), newest first. */
    val savedRoutes: List<com.lampp.nmaxconnect.feature.map.core.model.SavedRoute> = emptyList(),
    /** The saved route the chooser was opened from (to edit it: "Save changes"), null otherwise. */
    val openSavedRouteId: String? = null,
    val home: SavedPlace? = null,
    val work: SavedPlace? = null,
    val assigningShortcut: ShortcutKind? = null, // picking a place to pin as Home/Work
    // Offline routing (downloadable per-region CH graphs — Settings → Offline routing)
    val routingRegions: List<com.lampp.nmaxconnect.feature.map.offline.RoutingRegion> = emptyList(),
    val routingInstalledIds: Set<String> = emptySet(), // region ids whose graphs are on disk
    val regionExtrasMb: Map<String, Int> = emptyMap(), // places + offline map MB a region download adds, by routing region id
    val routingDownloadingId: String? = null, // region id currently downloading, else null
    val routingDownloadPct: Int = 0,
    val regionDownloadName: String? = null, // display name for the heads-up download card
    // "Download all of <country>": the pieces still waiting behind the one downloading, and the
    // total the batch started with, so the group row can say "3 of 16".
    // The installed offline basemap archive covering the view (pmtiles://file://...), or null: the
    // map swaps its tile source to it, so a downloaded region draws with no signal.
    val basemapArchive: String? = null,
    // Installed region data with a newer bake published: region id -> which pieces ("routing",
    // "places", "map"). The place pack's own rev check stays as it was (poiPackRegions).
    val regionUpdates: Map<String, List<String>> = emptyMap(),
    val regionQueueLeft: Int = 0,
    val regionQueueTotal: Int = 0,
    // Offline PLACE pack (whole-region POI/address db, pulled after the region's routing graph)
    val poiPackDownloadingId: String? = null,
    val poiPackDownloadPct: Int = 0,
    /** What a region download's card is doing: 0 downloading (percent), 1 an update is being
     *  checked and written into the installed file (no percent), 2 the whole file again after an
     *  update that could not be applied (percent). Place pack, places file and map alike. */
    val updateStage: Int = 0,
    // The last legs of a region download (2026-09-23): 1 = the places file, 2 = the map itself,
    // with its percent. Non-null keeps the region card up; the card used to vanish after the place
    // pack while the map (the biggest piece) kept downloading unseen.
    val regionFileStep: Int? = null,
    /** The region whose Update is running, whatever it contains (its row shows a spinner, Cancel
     *  and progress). Before this only a routing file or place pack download marked the row, so a
     *  places-only or map-only update left the Update button sitting there (user's head unit,
     *  2026-09-25). */
    val regionUpdatingId: String? = null,
    val storageMovePct: Int? = null, // offline data moving between internal storage and the SD card

    val regionFilePct: Int = 0,
    val poiPackInstalledIds: Set<String> = emptySet(),
    val cellsInstalled: List<com.lampp.nmaxconnect.feature.map.offline.CellStore.Installed> = emptyList(), // grid cells on the phone (SPEC 7.6)
    val poiPackRegions: List<com.lampp.nmaxconnect.feature.map.offline.RoutingRegion> = emptyList(), // the pack catalog (revs/deltas)
    val poiPackInstalledRevs: Map<String, Int> = emptyMap(), // installed pack revision per region
)

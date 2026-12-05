package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.config.CalibrationStore
import com.lampp.nmaxconnect.feature.map.core.data.CalibrationNeededException
import com.lampp.nmaxconnect.feature.map.core.data.MapDataSource
import com.lampp.nmaxconnect.feature.map.core.data.MapLink
import com.lampp.nmaxconnect.feature.map.core.data.MapLinkParser
import com.lampp.nmaxconnect.feature.map.core.data.OfflinePoiStore
import com.lampp.nmaxconnect.feature.map.core.data.OverpassPois
import com.lampp.nmaxconnect.feature.map.core.data.PlaceShortcutStore
import com.lampp.nmaxconnect.feature.map.core.data.RecentPlace
import com.lampp.nmaxconnect.feature.map.core.data.RecentPlaceStore
import com.lampp.nmaxconnect.feature.map.core.data.RecentQuery
import com.lampp.nmaxconnect.feature.map.core.data.RecentSearchStore
import com.lampp.nmaxconnect.feature.map.core.data.RouteCorridor
import com.lampp.nmaxconnect.feature.map.core.data.SavedPlaceStore
import com.lampp.nmaxconnect.feature.map.core.data.tiles.MapStyle
import com.lampp.nmaxconnect.feature.map.core.location.LocationProvider
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.Place
import com.lampp.nmaxconnect.feature.map.core.model.Review
import com.lampp.nmaxconnect.feature.map.core.model.Route
import com.lampp.nmaxconnect.feature.map.core.model.SavedPlace
import com.lampp.nmaxconnect.feature.map.core.model.ShortcutKind
import com.lampp.nmaxconnect.feature.map.core.model.TravelMode
import com.lampp.nmaxconnect.feature.map.core.model.areaZoom
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import com.lampp.nmaxconnect.feature.map.core.nav.NavSession
import com.lampp.nmaxconnect.feature.map.core.nav.NavState
import com.lampp.nmaxconnect.feature.map.core.voice.VoiceEngine
import com.lampp.nmaxconnect.feature.map.core.voice.VoiceGuide
import com.lampp.nmaxconnect.feature.map.service.NavigationService
import com.lampp.nmaxconnect.feature.map.ui.formatDuration
import com.lampp.nmaxconnect.feature.map.ui.place.LinkTrip
import com.lampp.nmaxconnect.feature.map.ui.place.isListing
import com.lampp.nmaxconnect.feature.map.web.WebPhotoFetcher
import com.lampp.nmaxconnect.feature.map.web.WebReviewsFetcher
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.pow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * State holder for the map experience. Nav itself lives in the shared
 * [NavSession] (driven by the foreground service so it survives backgrounding);
 * this VM just starts/stops it and mirrors its state for the UI.
 */
@HiltViewModel
class MapViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val dataSource: MapDataSource,
    private val locationProvider: LocationProvider,
    private val headingProvider: com.lampp.nmaxconnect.feature.map.core.location.HeadingProvider,
    private val voice: VoiceGuide,
    private val navSession: NavSession,
    private val recentStore: RecentSearchStore,
    private val recentPlaceStore: RecentPlaceStore,
    private val savedStore: SavedPlaceStore,
    private val parkingStore: com.lampp.nmaxconnect.feature.map.core.data.ParkingStore,
    private val listStore: com.lampp.nmaxconnect.feature.map.core.data.PlaceListStore,
    private val savedRouteStore: com.lampp.nmaxconnect.feature.map.core.data.SavedRouteStore,
    private val shortcutStore: PlaceShortcutStore,
    private val calibration: CalibrationStore,
    private val offlinePoiStore: OfflinePoiStore,
    private val addressStore: com.lampp.nmaxconnect.feature.map.core.data.OfflineAddressStore,
    private val webPhotos: WebPhotoFetcher,
    private val webReviews: WebReviewsFetcher,
    private val diag: com.lampp.nmaxconnect.feature.map.core.diag.DiagLog,
    private val webPopularTimes: com.lampp.nmaxconnect.feature.map.web.WebPopularTimesFetcher,
    private val regionCatalog: com.lampp.nmaxconnect.feature.map.offline.RegionCatalog,
    private val poiPackStore: com.lampp.nmaxconnect.feature.map.offline.PoiPackStore,
    private val obfStore: com.lampp.nmaxconnect.feature.map.offline.ObfStore,
    private val overlayStore: com.lampp.nmaxconnect.feature.map.offline.OverlayTileStore,
    private val placesStore: com.lampp.nmaxconnect.feature.map.offline.PlacesTileStore,
    private val basemapStore: com.lampp.nmaxconnect.feature.map.offline.BasemapTileStore,
    private val cellStore: com.lampp.nmaxconnect.feature.map.offline.CellStore,
    private val routeEngine: com.lampp.nmaxconnect.feature.map.core.data.RouteEngine,
    private val http: okhttp3.OkHttpClient,
) : ViewModel() {

    private val _state = MutableStateFlow(MapUiState())
    val state: StateFlow<MapUiState> = _state.asStateFlow()

    private var destination: LatLng? = null
    private var mapCenter: LatLng? = null

    @Volatile private var lastVoiceLangHinted: String? = null // last language we told the user they lack a

    // voice for — so the hint shows once, not per prompt
    private val noticePrefs = appContext.getSharedPreferences("map_notices", Context.MODE_PRIVATE)

    private val locationHost: MapLocationController.Host = object : MapLocationController.Host {
        override val userPannedSinceLaunch: Boolean get() = this@MapViewModel.userPannedSinceLaunch
        override val startHadPermission: Boolean get() = this@MapViewModel.startHadPermission
        override var startAwaitsFix: Boolean
            get() = this@MapViewModel.startAwaitsFix
            set(v) { this@MapViewModel.startAwaitsFix = v }
        override var lastNavFedMs: Long
            get() = nav.lastNavFedMs
            set(v) { nav.lastNavFedMs = v }
        override val routeJobActive: Boolean get() = routing.routeJob?.isActive == true
        override fun recordDriveFix(here: LatLng) = nav.recordDriveFix(here)
        override fun route() = routing.route()
        override fun passAlert(here: LatLng, speedMps: Double?, nowMs: Long) = saved.passAlert(here, speedMps, nowMs)
        override fun refreshBasemapArchive() = layers.refreshBasemapArchive()
        override fun maybeAutoPatch(reason: String) = offlineRegions.maybeAutoPatch(reason)
        override fun showStatus(msg: String, voiceAction: Boolean) = this@MapViewModel.showStatus(msg, voiceAction)
        override fun flashStatus(msg: String, millis: Long) = this@MapViewModel.flashStatus(msg, millis)
    }
    private val location: MapLocationController = MapLocationController(
        appContext, viewModelScope, _state, locationProvider, headingProvider, navSession, diag, http, locationHost,
    )

    private val layersHost: MapLayersController.Host = object : MapLayersController.Host {
        override val mapCenter: LatLng? get() = this@MapViewModel.mapCenter
        override val viewport: DoubleArray? get() = this@MapViewModel.viewport
        override val corridorControlsActive: Boolean get() = nav.corridorControlsActive
        override fun isValidated(): Boolean = location.isValidated()
    }
    private val layers: MapLayersController = MapLayersController(
        appContext, viewModelScope, _state, overlayStore, placesStore, basemapStore, diag, http, layersHost,
    )

    private val ambientHost: MapAmbientController.Host = object : MapAmbientController.Host {
        override val viewport: DoubleArray? get() = this@MapViewModel.viewport
        override val mapCenter: LatLng? get() = this@MapViewModel.mapCenter
        override fun offlineNow(): Boolean = location.offlineNow()
        override fun refreshPlacesOverlays() = layers.refreshPlacesOverlays()
    }
    private val ambient: MapAmbientController = MapAmbientController(
        appContext, viewModelScope, _state, dataSource, ambientHost,
    )

    private val placeMediaHost: MapPlaceMediaController.Host = object : MapPlaceMediaController.Host {
        override fun offlineNow(): Boolean = location.offlineNow()
        override fun isTransitCategory(cat: String): Boolean = tapResolver.isTransitCategory(cat)
    }
    private val placeMedia: MapPlaceMediaController = MapPlaceMediaController(
        appContext, viewModelScope, _state, dataSource, webPhotos, webReviews, placeMediaHost,
    )

    private val tapResolverHost: MapTapResolver.Host = object : MapTapResolver.Host {
        override val directionsMinimized: Boolean get() = routing.directionsMinimized
        override fun offerNavTapStop(p: Place) = routing.offerNavTapStop(p)
        override fun consumeAssign(sp: SavedPlace): Boolean = saved.consumeAssign(sp)
        override fun addStop(p: Place) = routing.addStop(p)
        override fun setDirectionsOrigin(p: Place) = routing.setDirectionsOrigin(p)
        override fun cancelReviews() = placeMedia.cancelReviews()
        override fun offlineNow(): Boolean = location.offlineNow()
        override fun rememberRecentPlace(sp: SavedPlace) = saved.rememberRecentPlace(sp)
        override fun withListNote(p: Place): Place = saved.withListNote(p)
        override fun fromHere(p: Place): Place = this@MapViewModel.fromHere(p)
        override fun linkKept(heldId: String, at: LatLng, listing: Place) = placeDetails.linkKept(heldId, at, listing)
        override fun requestReviews(p: Place) = placeMedia.requestReviews(p)
        override fun fetchPhotos(p: Place) = placeMedia.fetchPhotos(p)
        override fun fetchPlaceDetails(p: Place) = placeDetails.fetchPlaceDetails(p)
        override fun applyMapPick(shown: MapPick, place: Place) = routing.applyMapPick(shown, place)
    }
    private val tapResolver: MapTapResolver = MapTapResolver(
        appContext, viewModelScope, _state, dataSource, offlinePoiStore, tapResolverHost,
    )

    private val savedHost: MapSavedController.Host = object : MapSavedController.Host {
        override val destination: LatLng? get() = this@MapViewModel.destination
        override fun cancelRouteJob() { routing.routeJob?.cancel() }
        override fun addStop(p: Place) = routing.addStop(p)
        override fun setDirectionsDestination(p: Place) = routing.setDirectionsDestination(p)
        override fun setDirectionsOrigin(p: Place) = routing.setDirectionsOrigin(p)
        override fun addStopDuringNav(p: Place) = nav.addStopDuringNav(p)
        override fun localMatches(term: String): List<LocalSuggestion> = searchController.localMatches(term)
        override fun relinkKept(p: Place, detailsOnMiss: Boolean): Boolean = placeDetails.relinkKept(p, detailsOnMiss)
        override fun listingsAtPoint(p: Place) = placeDetails.listingsAtPoint(p)
        override fun showViewedCopy(p: Place) = placeDetails.showViewedCopy(p)
        override fun fromHere(p: Place): Place = this@MapViewModel.fromHere(p)
        override fun requestReviews(p: Place) = placeMedia.requestReviews(p)
        override fun fetchPhotos(p: Place) = placeMedia.fetchPhotos(p)
        override fun fetchPlaceDetails(p: Place) = placeDetails.fetchPlaceDetails(p)
        override fun cancelReviews() = placeMedia.cancelReviews()
        override fun flashStatus(msg: String, millis: Long) = this@MapViewModel.flashStatus(msg, millis)
        override fun routeToSelected() = routing.routeToSelected()
        override fun applyTrip(points: List<com.lampp.nmaxconnect.feature.map.ui.place.TripPoint>) = routing.applyTrip(points)
    }
    private val saved: MapSavedController = MapSavedController(
        appContext, viewModelScope, _state, dataSource, navSession, voice,
        recentStore, recentPlaceStore, savedStore, parkingStore, listStore, shortcutStore, savedHost,
    )

    private val searchHost: MapSearchController.Host = object : MapSearchController.Host {
        override val mapCenter: LatLng? get() = this@MapViewModel.mapCenter
        override val viewport: DoubleArray? get() = this@MapViewModel.viewport
        override fun plausibleBias(l: LatLng?): LatLng? = this@MapViewModel.plausibleBias(l)
        override fun selectSaved(sp: SavedPlace) = saved.selectSaved(sp)
        override fun selectPlace(p: Place) = placeDetails.selectPlace(p)
        override fun routeToSelected() = routing.routeToSelected()
        override fun setDirectionsOrigin(p: Place) = routing.setDirectionsOrigin(p)
        override fun showStatus(msg: String, voiceAction: Boolean) = this@MapViewModel.showStatus(msg, voiceAction)
        override fun offlineNow(): Boolean = location.offlineNow()
        override fun isOnline(): Boolean = location.isOnline()
        override fun cancelOfflineLatch() = location.cancelOfflineLatch()
        override fun isConnectivityError(e: Throwable?): Boolean = location.isConnectivityError(e)
        override fun openDeepLink(link: MapLink) = deepLink.openDeepLink(link)
        override fun onMapLongPress(location: LatLng) = tapResolver.onMapLongPress(location)
    }
    private val searchController: MapSearchController = MapSearchController(
        appContext, viewModelScope, _state, dataSource, voice,
        recentStore, recentPlaceStore, savedStore, listStore,
        offlinePoiStore, addressStore, placesStore, diag, http, searchHost,
    )

    private val routingHost: MapRoutingController.Host = object : MapRoutingController.Host {
        override var destination: LatLng?
            get() = this@MapViewModel.destination
            set(v) { this@MapViewModel.destination = v }
        override var launchLink: Boolean
            get() = this@MapViewModel.launchLink
            set(v) { this@MapViewModel.launchLink = v }
        override val mapCenter: LatLng? get() = this@MapViewModel.mapCenter
        override var linkFindSlot: Int
            get() = deepLink.linkFindSlot
            set(v) { deepLink.linkFindSlot = v }
        override var linkStopSlots: List<Int>
            get() = deepLink.linkStopSlots
            set(v) { deepLink.linkStopSlots = v }
        override var linkTripFor: Pair<LatLng, List<LatLng>>?
            get() = deepLink.linkTripFor
            set(v) { deepLink.linkTripFor = v }
        override fun cancelLinkTripJob() = deepLink.cancelLinkTripJob()
        override fun clearLinkTrip() = deepLink.clearLinkTrip()
        override fun clearLinkPlan() = deepLink.clearLinkPlan()
        override fun takePlanFor(dest: LatLng, origin: LatLng, stops: List<LatLng>): List<LatLng>? = deepLink.takePlanFor(dest, origin, stops)
        override fun stopNav() = nav.stopNav()
        override fun startNavImmediate() = nav.startNav()
        override fun startLocation() = location.startLocation()
        override fun selectPlace(p: Place) = placeDetails.selectPlace(p)
        override val openedShape: com.lampp.nmaxconnect.feature.map.core.model.MapShape? get() = saved.openedShape
        override fun openShapeTrip(shape: com.lampp.nmaxconnect.feature.map.core.model.MapShape) = saved.openShapeTrip(shape)
        override fun withListNote(p: Place): Place = saved.withListNote(p)
        override fun navStopsForEditor(): List<Place> = nav.navStopsForEditor()
        override fun navRemainingStops(): List<NavSession.NavStop> = nav.navRemainingStops()
        override fun addStopDuringNav(p: Place) = nav.addStopDuringNav(p)
        override fun flashStatus(msg: String, millis: Long) = this@MapViewModel.flashStatus(msg, millis)
        override fun showStatus(msg: String, voiceAction: Boolean) = this@MapViewModel.showStatus(msg, voiceAction)
        override suspend fun roadFeaturesCoverRoute(poly: List<LatLng>): RoadCover = layers.roadFeaturesCoverRoute(poly)
    }
    private val routing: MapRoutingController = MapRoutingController(
        appContext, viewModelScope, _state, dataSource, navSession, savedRouteStore, routingHost,
    )

    // The nav side (start/stop/demo/replay, the nav-state observer, dead reckoning, the corridor
    // fetches, the route bar, resume) lives in NavController; the view model keeps the shared
    // state and forwards. Declared ABOVE the init block: the controller's observer runs its first
    // pass inline inside init (issue #474 rule).
    private val navHost: NavController.Host = object : NavController.Host {
        override var destination: LatLng?
            get() = this@MapViewModel.destination
            set(v) { this@MapViewModel.destination = v }
        override var controlsBox: DoubleArray?
            get() = layers.controlsBox
            set(v) { layers.controlsBox = v }
        override fun cancelViewportControls() = layers.cancelViewportControls()
        override var autoStartOnRoute: Boolean
            get() = routing.autoStartOnRoute
            set(v) { routing.autoStartOnRoute = v }
        override fun startLocation() = location.startLocation()
        override fun restartStaleTimer() = location.restartStaleTimer()
        override fun flashStatus(msg: String, millis: Long) = this@MapViewModel.flashStatus(msg, millis)
        override fun showStatus(msg: String, voiceAction: Boolean) = this@MapViewModel.showStatus(msg, voiceAction)
        override fun clearSelection() = this@MapViewModel.clearSelection()
        override suspend fun nameIfNeeded(route: Route): Route = routing.nameIfNeeded(route)
        override suspend fun roadFeaturesCoverRoute(poly: List<LatLng>): RoadCover = layers.roadFeaturesCoverRoute(poly)
        override fun onNavRoadLatin(map: Map<String, String>) = this@MapViewModel.onNavRoadLatin(map)
    }
    private val nav: NavController =
        NavController(appContext, viewModelScope, _state, navSession, dataSource, voice, diag, http, navHost)
    private val telemetryHost: MapTelemetry.Host = object : MapTelemetry.Host {
        override val corridorControlsActive: Boolean get() = nav.corridorControlsActive
    }
    private val telemetry: MapTelemetry = MapTelemetry(
        appContext, viewModelScope, _state, routeEngine, telemetryHost,
    )
    // UK gas stations get their price from the Fuel Finder file (SPEC 5.8). Above init like nav.

    // The voice mode written from outside this model (the car's on/off switch, CarVoice):
    // followed here so the phone's state and the drive button agree with it. A strong reference,
    // held above init: the prefs keep listeners weakly.
    private val voicePrefListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
        if (key == "spoken_directions") {
            val muted = !p.getBoolean("spoken_directions", true)
            if (muted != _state.value.voiceMuted) setVoiceMode(muted)
        }
    }

    init {
        // The drive's opening line is synthesized while its route preview is up (settled for
        // 1.5 s), so Start plays it instead of synthesizing during the fly-in: two voice threads
        // on the 4a's fast cores held the map to 5-7 fps in seconds 3-4 of every drive start.
        viewModelScope.launch {
            _state.map { s -> if (!s.navigating && s.directionsOpen) s.activeRoute else null }
                .distinctUntilChanged { a, b -> a === b }
                .collectLatest { r ->
                    if (r != null) {
                        kotlinx.coroutines.delay(1500); runCatching { navSession.prepareStart(r, com.lampp.nmaxconnect.feature.map.ui.Units.imperial.value) }
                    }
                }
        }
        ambient.loadAmbientCacheFromDisk() // ambient LRU survives restarts (paint-then-refine)
        warmWebViewsWhenQuiet() // boot the WebView ENGINE at a quiet moment (no Google page), not at the first place tap
        tapResolver.loadOpenPlaceLinks() // Overture -> Google links remembered from earlier sessions
        // Privacy toggle (Settings -> Navigation, live re-checks): periodic in-drive traffic re-checks send
        // the CURRENT position to Google; the opt-out lives on the session so :core enforces it.
        // (Raw prefs read: the settingsPrefs property is declared below this init block.)
        navSession.liveRechecks = appContext
            .getSharedPreferences("map_settings", Context.MODE_PRIVATE)
            .getBoolean("nav_live_rechecks", true)
        navSession.onLeftPlannedWay = { name -> flashStatus(appContext.getString(R.string.nav_left_your_route, name), 8_000L) }
        // The GraphHopper graphs retired 2026-09-15: reclaim any old install and say so once.
        viewModelScope.launch(Dispatchers.IO) {
            val gone = com.lampp.nmaxconnect.feature.map.offline.LegacyGraphs.purge(appContext.filesDir)
            if (gone.isNotEmpty()) withContext(Dispatchers.Main) { showStatus(appContext.getString(R.string.mapvm_graphs_retired)) }
        }
        telemetry.start()
        // "Place icons" picked in the Layers menu applies at once, not at the next pan: the
        // other place switches reach onPoiPrefsChanged from the screen, this one had no caller.
        viewModelScope.launch {
            androidx.compose.runtime.snapshotFlow {
                com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.placesSource.value
            }.drop(1).collect { onPoiPrefsChanged() }
        }
        // Region bias for the scrape (gl=): the cell network's country is the honest "where is
        // the phone" signal (roaming-aware, no GPS wait, no permission), falling back to the
        // locale's region. Refreshed each launch. Fixes the US-shaped results a non-US user got
        // regardless of language (the gl half of issue #71); a US phone is byte-identical.
        (dataSource as? com.lampp.nmaxconnect.feature.map.core.data.google.GoogleMapsDataSource)?.glRegion = runCatching {
            val tm = appContext.getSystemService(Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager
            tm?.networkCountryIso?.takeIf { it.isNotBlank() } ?: tm?.simCountryIso?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: java.util.Locale.getDefault().country.takeIf { it.isNotBlank() }
        val seed = locationProvider.lastKnown()
        _state.update { it.copy(center = seed, myLocation = it.myLocation ?: seed) }
        // Decide the offline basemap BEFORE the first style load: a process that starts with no
        // signal and loads the remote style first leaves the engine's glyph and sprite managers
        // with requests that never answer, and a local style loaded afterwards never completes a
        // labeled tile (device, 2026-09-14). Starting on the local style avoids that entirely.
        layers.refreshBasemapArchive(seed)
        com.lampp.nmaxconnect.feature.map.offline.GlyphPackStore.ensureSprite(appContext)
        nav.maybeOfferResume() // a drive that was cut off by a process-kill → offer to pick it back up
        saved.restoreParkingSpot() // a saved "parked here" pin survives restarts
        _state.update { it.copy(lists = listStore.lists()) } // user place-lists (issue #1)
        layers.refreshBuildingOverlays() // surface any installed open building overlays for the map to render
        location.observeConnectivity() // drive the subtle offline indicator (globe-slash + "Offline" in the bar)
        // Open any downloaded offline place packs so the POI/address stores can query them right away.
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                poiPackStore.registerPacks()
                _state.update { it.copy(poiPackInstalledIds = poiPackStore.installedIds(), cellsInstalled = cellStore.installed()) }
            }
        }
        // Reclaim disk from the removed on-device voices and speech models. Off the main thread; a
        // no-op once the dirs are gone.
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                java.io.File(appContext.filesDir, "kokoro").deleteRecursively()
                java.io.File(appContext.filesDir, "piper").deleteRecursively()
                java.io.File(appContext.filesDir, "asr").deleteRecursively()
                java.io.File(appContext.filesDir, "matcha").deleteRecursively()
            }
        }
        // Restore the saved system voice; a Map voice from an older build falls back to the default.
        val savedEngine = appContext.getSharedPreferences("map_settings", Context.MODE_PRIVATE)
            .getString("voice_engine", null)?.takeUnless { it.startsWith("map.") }
        // When guidance can't speak the app/system language (the neural voice is a different
        // language AND no system TTS voice exists for it) — e.g. the user set the app language to
        // Russian but only has the English voice — VoiceGuide stays silent (never mangles it) and
        // tells us the language so we can nudge, once per language.
        voice.langUnavailable = { lang ->
            if (lang != lastVoiceLangHinted) {
                lastVoiceLangHinted = lang
                val endonym = com.lampp.nmaxconnect.feature.map.ui.AppLocale.endonym(lang)
                val msg = appContext.getString(R.string.mapvm_voice_lang_system, endonym)
                viewModelScope.launch(Dispatchers.Main) {
                    flashStatus(msg, 15_000L, voiceAction = true, ttsSettings = true)
                }
            }
        }
        voice.init(savedEngine) // null → default system TTS; also warms the engine list for Settings
        if (savedEngine != null) {
            val label = voice.availableEngines().firstOrNull { it.packageName == savedEngine }?.label ?: savedEngine
            _state.update { it.copy(selectedEngine = VoiceEngine(savedEngine, label)) }
        }
        val voicePrefs = appContext.getSharedPreferences("map_settings", Context.MODE_PRIVATE)
        val savedSpeed = voicePrefs.getFloat("voice_speed", 1f)
        voice.setRate(savedSpeed) // relay the saved rate to the AOSP TTS engine at startup
        voice.setVolume(voicePrefs.getFloat("voice_volume", 1.0f)) // + the guidance volume (issue #245)
        // Spoken directions on/off is PERSISTENT: the Settings toggle and the in-nav mute
        // button share the one pref, so a muted choice survives restarts.
        if (!voicePrefs.getBoolean("spoken_directions", true)) {
            voice.muted = true
            _state.update { it.copy(voiceMuted = true) }
        }
        voicePrefs.registerOnSharedPreferenceChangeListener(voicePrefListener)
        // A Home or Work set before the street was moved into the address shows only the
        // locality on its chip (issue 736): mended once, here, so nobody has to set it again.
        ShortcutKind.values().forEach { kind -> shortcutStore.get(kind)?.labelMended()?.let { shortcutStore.set(kind, it) } }
        _state.update {
            it.copy(
                voiceSpeed = savedSpeed,
                recents = recentStore.recent(), saved = savedStore.saved(), savedRoutes = savedRouteStore.all(),
                recentPlaces = recentPlaceStore.recent(),
                home = shortcutStore.get(ShortcutKind.HOME), work = shortcutStore.get(ShortcutKind.WORK),
            )
        }
        // Fleet default map color set (a user's own Settings pick always wins - see MapColors).
        com.lampp.nmaxconnect.feature.map.ui.MapColors.remoteDefault.value = calibration.current().defaultMapPalette
        com.lampp.nmaxconnect.feature.map.ui.RoutePicker.setRemoteDefault(calibration.current().classicRoutePicker)
        adoptKeywordTables()
        // Returning to the app mid-drive re-attaches the follow camera (Google's behavior). A
        // stray pan while backgrounding often left it detached, so the map sat wherever it was
        // until a manual Re-center tap.
        viewModelScope.launch {
            com.lampp.nmaxconnect.feature.map.ui.AppVisibility.foreground.collect { fg ->
                if (fg && _state.value.navigating && _state.value.previewStepIndex == null &&
                    _state.value.navCameraDetached
                ) {
                    // The overview goes with it: left set, the map kept its overview layers hidden
                    // and refit to the whole route every few seconds under the follow camera.
                    _state.update { it.copy(navCameraDetached = false, inNavOverview = false) }
                }
            }
        }

        nav.bind()
        // Turning the transit lines on (or off) acts at once, not at the next pan.
        viewModelScope.launch {
            androidx.compose.runtime.snapshotFlow { com.lampp.nmaxconnect.feature.map.ui.TransitLayer.on.value }.collect {
                viewport?.let { v -> layers.refreshTransitLines(v[0], v[1], v[2], v[3], v[4]) }
            }
        }
    }

    fun startLocation() = location.startLocation()

    fun onDirectionsCollapsed(minimized: Boolean) = routing.onDirectionsCollapsed(minimized)

    /** The user has grabbed the map at least once this launch. The FIRST fix flies the camera to
     *  the phone only while this is false: a cold GPS start can take 30 s indoors, and a fix that
     *  lands after the user has started looking around used to yank the camera back and zoom in
     *  (issue #362, and the same complaint on the 4a; 2026-09-13). */
    @Volatile private var userPannedSinceLaunch = false
    fun onUserPanned() { userPannedSinceLaunch = true }

    // --- where the map opens (com.lampp.nmaxconnect.feature.map.ui.StartView) -------------------------------------------
    private var startDecided = false

    // An intent opened a place, a search or a route before the start view was decided.
    @Volatile private var launchLink = false

    // The start view stands in for the phone's position: the first fix takes the camera.
    @Volatile private var startAwaitsFix = false
    private var startHadPermission = true

    /**
     * Puts the map on its start view (Settings > Map, "Where the map opens"). The activity calls
     * this once, after it has handled the launch intent and before the map is composed: the map
     * is then created on that view, and a link that opened a place or a route keeps the camera,
     * as does a drive already running (the activity reopened from its notification).
     * It reads the permission and stored values only. It asks for nothing and fetches nothing.
     */
    fun openStartView() {
        if (startDecided) return
        startDecided = true
        startHadPermission = locationProvider.hasPermission()
        val s = _state.value
        val start = com.lampp.nmaxconnect.feature.map.ui.startFor(
            taken = launchLink || s.navigating,
            locationOn = locationProvider.canLocate(),
            fix = s.myLocation,
            last = com.lampp.nmaxconnect.feature.map.ui.StartView.last(appContext),
        ) ?: return
        if (!start.hold) return // the last known fix, or nothing: what init already set up
        startAwaitsFix = start.untilFix
        _state.update {
            it.copy(center = start.center, startZoom = start.zoom ?: com.lampp.nmaxconnect.feature.map.ui.StartView.HOME_ZOOM, startHold = true)
        }
        layers.refreshBasemapArchive(start.center) // the offline map is picked for where the map opens
        // A drive takes the camera, and the map follows the car again when it ends.
        viewModelScope.launch {
            _state.first { it.navigating || !it.startHold }
            _state.update { it.copy(startHold = false) }
        }
    }

    fun onQueryChange(q: String) = searchController.onQueryChange(q)
    fun fillQuery(text: String) = searchController.fillQuery(text)
    fun pickLocalSuggestion(s: LocalSuggestion) = searchController.pickLocalSuggestion(s)
    fun removeLocalSuggestion(s: LocalSuggestion) = searchController.removeLocalSuggestion(s)
    fun clearSearch() = searchController.clearSearch()
    fun collapseResults() = searchController.collapseResults()
    fun expandResults() = searchController.expandResults()
    fun searchRecent(q: String) = searchController.searchRecent(q)

    fun removeRecentQuery(query: String) = saved.removeRecentQuery(query)
    fun removeRecentPlace(placeId: String) = saved.removeRecentPlace(placeId)
    fun clearRecents() = saved.clearRecents()

    /** Settings > Data and privacy > Clear history (issue #425): recent searches, recent places,
     *  parking history and every recorded trip in one go. Saved places and lists are untouched. */
    fun clearAllHistory() {
        clearViewedPlaces()
        clearRecents()
        clearParkingHistory()
    }

    /** The search page's one-time note on where saved places went (SavedPinTip), dismissed. */
    val savedPinTipDone = androidx.compose.runtime.mutableStateOf(noticePrefs.getBoolean(KEY_SAVED_PIN_TIP, false))
    fun dismissSavedPinTip() {
        savedPinTipDone.value = true
        noticePrefs.edit().putBoolean(KEY_SAVED_PIN_TIP, true).apply()
    }

    fun cancelRegionDownload() = offlineStorage.cancelRegionDownload()
    fun downloadRoutingGraphs(regions: List<com.lampp.nmaxconnect.feature.map.offline.RoutingRegion>) = offlineStorage.downloadRoutingGraphs(regions)

    fun beginAssignShortcut(kind: ShortcutKind) = saved.beginAssignShortcut(kind)
    fun cancelAssign() = saved.cancelAssign()
    fun openShortcut(kind: ShortcutKind) = saved.openShortcut(kind)
    fun clearShortcut(kind: ShortcutKind) = saved.clearShortcut(kind)
    fun setSelectedAsShortcut(kind: ShortcutKind) = saved.setSelectedAsShortcut(kind)
    fun pinSavedAs(sp: SavedPlace, kind: ShortcutKind) = saved.pinSavedAs(sp, kind)
    fun removeSaved(sp: SavedPlace) = saved.removeSaved(sp)
    fun renamePlace(p: Place, name: String) = saved.renamePlace(p, name)
    fun renameSaved(sp: SavedPlace, name: String) = saved.renameSaved(sp, name)
    fun toggleSave() = saved.toggleSave()
    fun selectSaved(sp: SavedPlace) = saved.selectSaved(sp)

    fun search() = searchController.search()
    fun searchOpenNow(on: Boolean) = searchController.searchOpenNow(on)
    init { com.lampp.nmaxconnect.feature.map.ui.SearchActions.openNow = ::searchOpenNow }
    fun searchThisArea() = searchController.searchThisArea()
    fun loadMoreResults() = searchController.loadMoreResults()

    // A point within ~50 km of 0,0 is MapLibre's virgin camera (a no-GPS device that never got a
    // fix or a fly-to) or a bogus provider fix, open ocean, never a real position. Passing it as
    // search bias skews ranking toward null island; no bias at all lets gl/hl regional ranking win.
    private fun plausibleBias(l: LatLng?): LatLng? =
        l?.takeUnless { kotlin.math.abs(it.lat) < 0.5 && kotlin.math.abs(it.lng) < 0.5 }

    /** [p] with its distance measured from the user, or none without a fix. For a place found by
     *  a lookup centered on the place itself (a tapped icon, a saved place): that lookup's
     *  distance is to its own center, and read "10 ft" on every such place. */
    private fun fromHere(p: Place): Place =
        p.copy(distanceMeters = plausibleBias(_state.value.myLocation)?.distanceTo(p.location))

    /** Map settled after a user pan: offer "Search this area" while results show. */
    fun onCameraIdle(center: LatLng) {
        mapCenter = center
        if (_state.value.results.isNotEmpty() && _state.value.selected == null) {
            _state.update { it.copy(showSearchThisArea = true) }
        }
        warmWebViewsWhenQuiet()
    }

    private var webWarmScheduled = false

    /** Boot the hidden WebViews once, at a quiet moment a few seconds after the map first settles,
     *  and only when the main thread is idle. Chromium's first start is a good half second of
     *  main-thread work plus a sandbox process, and it used to land at the first place tap of a
     *  fresh app, right under the sheet's open animation (the 4a dropped frames "like crazy",
     *  2026-09-14). Searching warms them anyway; this covers the map-tap-first session. */
    private fun warmWebViewsWhenQuiet() {
        if (webWarmScheduled || com.lampp.nmaxconnect.feature.map.ui.MemoryPressure.lowRam) return
        webWarmScheduled = true
        viewModelScope.launch {
            // Keep looking for a quiet moment on our own: the first idle often comes with a sheet
            // already up (a geo: link opens straight onto a place), and the map may never move
            // again to hand us another idle. A plain delayed run, not an idle handler: the main
            // looper is rarely idle for long with a live map and a fix a second.
            repeat(12) {
                kotlinx.coroutines.delay(4_000)
                val st = _state.value
                if (!st.navigating && st.selected == null && st.results.isEmpty()) {
                    // ENGINE ONLY (2026-09-22): this used to load google.com and Google Maps in two
                    // hidden views at every launch, ~300 MB of renderer for pages nobody asked for
                    // (and a Google contact carrying the app's package name). The expensive part
                    // for the first tap is Chromium's own start, which a throwaway view pays here;
                    // the Google pages load only when a place actually needs one (2026-09-23).
                    android.util.Log.i("MapWarm", "webviews: booting the engine at a quiet moment")
                    runCatching { android.webkit.WebView(appContext).destroy() }
                    return@launch
                }
            }
            android.util.Log.i("MapWarm", "webviews: no quiet moment found, leaving it to the first search")
            webWarmScheduled = false
        }
    }

    private fun offlineNow(): Boolean = location.offlineNow()

    private fun isValidated(): Boolean = location.isValidated()

    private fun isOnline(): Boolean = location.isOnline()

    fun recheckConnectivity() = location.recheckConnectivity()

    private fun isConnectivityError(e: Throwable?): Boolean = location.isConnectivityError(e)

    // (warmPlaceWebViews is gone, 2026-09-23: after every search it loaded google.com and Google
    // Maps in two hidden views on the chance a place got tapped, two whole web apps per search.
    // A tap's photos and reviews are single RPCs now; the pages load only when actually needed.)

    fun searchAlongRoute(query: String) = searchController.searchAlongRoute(query)

    /** Handle an external `geo:` / Google-Maps link (Map as the system maps
     *  handler): a query runs a search biased to any coordinates in the link; a
     *  bare point drops a reverse-geocoded pin there. */
    private val deepLinkHost: MapDeepLinkController.Host = object : MapDeepLinkController.Host {
        override var launchLink: Boolean
            get() = this@MapViewModel.launchLink
            set(v) { this@MapViewModel.launchLink = v }
        override var openDirectionsOnResult: Boolean
            get() = searchController.openDirectionsOnResult
            set(v) { searchController.openDirectionsOnResult = v }
        override val searchJob: Job? get() = searchController.searchJob
        override fun cancelRouteAndSuggestJobs() {
            routing.routeJob?.cancel(); searchController.searchJob?.cancel(); searchController.suggestJob?.cancel()
        }
        override fun runSearch(q: String, near: LatLng?) = searchController.runSearch(q, near)
        override fun onMapLongPress(location: LatLng) = tapResolver.onMapLongPress(location)
        override fun selectPlace(p: Place) = placeDetails.selectPlace(p)
        override fun selectContactPlace(base: Place) = saved.selectContactPlace(base)
        override fun flashStatus(msg: String, millis: Long) = this@MapViewModel.flashStatus(msg, millis)
        override fun showStatus(msg: String, voiceAction: Boolean) = this@MapViewModel.showStatus(msg, voiceAction)
        override fun routeToSelected() = routing.routeToSelected()
        override fun plausibleBias(l: LatLng?): LatLng? = this@MapViewModel.plausibleBias(l)
        override suspend fun offlineSearch(q: String, near: LatLng?): List<Place> = searchController.offlineSearch(q, near)
        override fun beginPickOrigin() = routing.beginPickOrigin()
        override fun beginPickStop() = routing.beginPickStop()
        override fun onQueryChange(q: String) = searchController.onQueryChange(q)
        override fun syncRoutingAvoid() = routing.syncRoutingAvoid()
        override fun route() = routing.route()
    }
    private val deepLink: MapDeepLinkController = MapDeepLinkController(
        appContext, viewModelScope, _state, dataSource, diag, deepLinkHost,
    )

    fun openSharedText(raw: String) = deepLink.openSharedText(raw)

    fun openDeepLink(link: MapLink) = deepLink.openDeepLink(link)

    fun findLinkStop(slot: Int) = deepLink.findLinkStop(slot)

    fun selectPlace(p: Place) = placeDetails.selectPlace(p)

    private fun linkKept(heldId: String, at: LatLng, listing: Place) = placeDetails.linkKept(heldId, at, listing)

    private fun listingsAtPoint(p: Place) = placeDetails.listingsAtPoint(p)

    private fun relinkKept(p: Place, detailsOnMiss: Boolean): Boolean = placeDetails.relinkKept(p, detailsOnMiss)

    /** Push the calibration bundle's keyword-table overrides into their consumers (called at init
     *  and again after the remote refresh). Absent fields leave the compiled tables in place. */
    private fun adoptKeywordTables() {
        val cal = calibration.current()
        com.lampp.nmaxconnect.feature.map.core.data.google.parse.SearchParser.remoteClosedWords = cal.statusClosedWords
        com.lampp.nmaxconnect.feature.map.core.data.google.parse.SearchParser.remoteOpenWords = cal.statusOpenWords
    }

    fun openSimilar(s: com.lampp.nmaxconnect.feature.map.core.model.SimilarPlace) = placeDetails.openSimilar(s)

    private fun fetchPlaceDetails(p: Place) = placeDetails.fetchPlaceDetails(p)

    fun loadAllPhotos() = placeMedia.loadAllPhotos()

    fun loadPhotoCategories() = placeMedia.loadPhotoCategories()

    private fun fetchPhotos(p: Place, full: Boolean = false) = placeMedia.fetchPhotos(p, full)

    fun loadMoreReviews() = placeMedia.loadMoreReviews()

    private fun requestReviews(p: Place) = placeMedia.requestReviews(p)

    fun ensureReviews() = placeMedia.ensureReviews()

    fun retryReviews() = placeMedia.retryReviews()

    fun clearSelection() = placeDetails.clearSelection()

    fun onPoiPrefsChanged() = ambient.onPoiPrefsChanged()

    fun clearRoute() = routing.clearRoute()
    fun openSteps() = routing.openSteps()
    fun closeSteps() = routing.closeSteps()
    fun previewStep(index: Int) = routing.previewStep(index)
    fun clearPreview() = routing.clearPreview()

    fun onOpenPlaceTap(p: Place) = tapResolver.onOpenPlaceTap(p)
    fun onOpenPlaceClosed(id: String) = tapResolver.onOpenPlaceClosed(id)
    fun onPoiTap(name: String, location: LatLng, poiKind: String? = null, seed: Place? = null) =
        tapResolver.onPoiTap(name, location, poiKind, seed)
    internal fun nameAgrees(tapped: String, listing: String?, address: String? = null): Boolean =
        tapResolver.nameAgrees(tapped, listing, address)
    fun onMapLongPress(location: LatLng) = tapResolver.onMapLongPress(location)
    fun onAddressLabelTap(number: String, location: LatLng, tileStreet: String? = null) =
        tapResolver.onAddressLabelTap(number, location, tileStreet)

    fun quickSearch(category: String) = searchController.quickSearch(category)

    val autoStartOnRoute: Boolean get() = routing.autoStartOnRoute
    fun autoStartPending(): Boolean = routing.autoStartPending()
    fun routeBusy(): Boolean = routing.routeBusy()
    fun consumeAutoStart(): Boolean = routing.consumeAutoStart()
    fun startNavToSelected() = routing.startNavToSelected()
    fun startNavTo(p: Place) = routing.startNavTo(p)
    fun directionsTo(p: Place) = routing.directionsTo(p)
    fun routeToSelected() = routing.routeToSelected()

    fun saveParkingSpot(): Boolean = saved.saveParkingSpot()
    fun clearParkingSpot() = saved.clearParkingSpot()
    fun restoreParkingFromHistory(entry: com.lampp.nmaxconnect.feature.map.core.model.ParkedSpot) = saved.restoreParkingFromHistory(entry)
    fun deleteParkingHistoryEntry(entry: com.lampp.nmaxconnect.feature.map.core.model.ParkedSpot) = saved.deleteParkingHistoryEntry(entry)
    fun clearParkingHistory() = saved.clearParkingHistory()
    fun createList(name: String, icon: String = "bookmark", color: Long = 0xFF1A73E8): String = saved.createList(name, icon, color)
    fun updateList(list: com.lampp.nmaxconnect.feature.map.core.model.PlaceList) = saved.updateList(list)
    fun moveList(listId: String, delta: Int) = saved.moveList(listId, delta)
    fun deleteList(listId: String) = saved.deleteList(listId)
    fun addPlaceToList(listId: String, place: Place) = saved.addPlaceToList(listId, place)
    fun removePlaceFromList(listId: String, place: Place) = saved.removePlaceFromList(listId, place)
    fun playListSound(sound: String, name: String) = saved.playListSound(sound, name)
    fun renameListEntry(listId: String, placeId: String, name: String) = saved.renameListEntry(listId, placeId, name)
    fun removePlacesFromList(listId: String, ids: Set<String>) = saved.removePlacesFromList(listId, ids)
    fun movePlacesToList(fromListId: String, ids: Set<String>, toListId: String) = saved.movePlacesToList(fromListId, ids, toListId)
    fun removeSavedPlaces(ids: Set<String>) = saved.removeSavedPlaces(ids)
    fun moveSavedPlacesToList(ids: Set<String>, toListId: String) = saved.moveSavedPlacesToList(ids, toListId)
    fun setPlaceNote(place: Place, note: String?) = saved.setPlaceNote(place, note)
    fun setPlaceIcon(place: Place, icon: String?) = saved.setPlaceIcon(place, icon)
    fun placeIcon(place: Place): String? = saved.placeIcon(place)
    fun listsContaining(place: Place): List<com.lampp.nmaxconnect.feature.map.core.model.PlaceList> = saved.listsContaining(place)
    fun saveImportedList(): String? = saved.saveImportedList()
    fun deleteOpenedShape() = saved.deleteOpenedShape()

    init {
        com.lampp.nmaxconnect.feature.map.ui.ParkingActions.saveHere = ::saveParkingSpot
        com.lampp.nmaxconnect.feature.map.ui.ParkingActions.parkedAt = { _state.value.parkedAtMillis }
    }
    init {
        com.lampp.nmaxconnect.feature.map.ui.SavedActions.rename = ::renamePlace; com.lampp.nmaxconnect.feature.map.ui.ShapeActions.delete = ::deleteOpenedShape; com.lampp.nmaxconnect.feature.map.ui.RouteActions.pinTrip = routing::pinTripShortcut
    }

    private val placeDetailsHost: MapPlaceDetailsController.Host = object : MapPlaceDetailsController.Host {
        override fun shapeForRow(p: Place): com.lampp.nmaxconnect.feature.map.core.model.MapShape? = saved.shapeForRow(p)
        override fun openShape(shape: com.lampp.nmaxconnect.feature.map.core.model.MapShape, at: LatLng) = saved.openShape(shape, at)
        override fun isAddressPick(p: Place): Boolean = saved.isAddressPick(p)
        override fun consumeAssign(sp: SavedPlace): Boolean = saved.consumeAssign(sp)
        override fun addStopDuringNav(p: Place) = nav.addStopDuringNav(p)
        override fun offerNavTapStop(p: Place) = routing.offerNavTapStop(p)
        override fun addStop(p: Place) = routing.addStop(p)
        override fun setDirectionsDestination(p: Place) = routing.setDirectionsDestination(p)
        override fun setDirectionsOrigin(p: Place) = routing.setDirectionsOrigin(p)
        override fun cancelSuggestAndRouteJobs() {
            searchController.suggestJob?.cancel()
            routing.routeJob?.cancel() // a directions fetch in flight must not resurrect the stale panel
        }
        override fun cancelRouteJob() { routing.routeJob?.cancel() }
        override fun withListNote(p: Place): Place = saved.withListNote(p)
        override fun othersAt(place: Place, candidates: List<Place>): List<Place> = tapResolver.othersAt(place, candidates)
        override fun requestReviews(p: Place) = placeMedia.requestReviews(p)
        override fun fetchPhotos(p: Place) = placeMedia.fetchPhotos(p)
        override fun cancelReviews() = placeMedia.cancelReviews()
        override fun rememberRecentPlace(sp: SavedPlace) = saved.rememberRecentPlace(sp)
        override fun refreshedOpenList(st: MapUiState, lists: List<com.lampp.nmaxconnect.feature.map.core.model.PlaceList>): List<Place>? = saved.refreshedOpenList(st, lists)
        override fun offlineNow(): Boolean = location.offlineNow()
        override fun isOnline(): Boolean = location.isOnline()
        override fun isTransitOrJunctionCategory(cat: String): Boolean = tapResolver.isTransitOrJunctionCategory(cat)
        override fun isPlaceholder(cur: Place?, placeholder: Place): Boolean = tapResolver.isPlaceholder(cur, placeholder)
        override fun fromHere(p: Place): Place = this@MapViewModel.fromHere(p)
        override fun markClosedInAmbient(p: Place) = ambient.markClosedInAmbient(p)
        override fun rememberRecentlyViewed(p: Place) {
            ambient.recentlyViewed = p
            ambient.recentlyViewedAtMs = android.os.SystemClock.elapsedRealtime()
        }
        override fun refreshAmbientForCurrentView() = ambient.refreshAmbientForCurrentView()
    }
    private val placeDetails: MapPlaceDetailsController = MapPlaceDetailsController(
        appContext, viewModelScope, _state, dataSource, savedStore, listStore, addressStore, webPopularTimes, placeDetailsHost,
    )

    private fun placeCacheDir(): java.io.File = placeDetails.placeCacheDir()

    fun clearViewedPlaces() = placeDetails.clearViewedPlaces()

    private fun showViewedCopy(p: Place) = placeDetails.showViewedCopy(p)

    fun openShape(shape: com.lampp.nmaxconnect.feature.map.core.model.MapShape, at: LatLng) = saved.openShape(shape, at)
    fun togglePendingLayer(layer: String) = saved.togglePendingLayer(layer)
    fun toggleListLayer(listId: String, layer: String) = saved.toggleListLayer(listId, layer)
    fun openList(listId: String) = saved.openList(listId)
    fun showParkedCar(label: String) = saved.showParkedCar(label)

    fun swapDirections() = routing.swapDirections()
    fun beginPickOrigin() = routing.beginPickOrigin()
    fun cancelPickOrigin() = routing.cancelPickOrigin()
    fun beginPickDestination() = routing.beginPickDestination()
    fun cancelPickDestination() = routing.cancelPickDestination()
    fun setDirectionsDestination(p: Place) = routing.setDirectionsDestination(p)
    fun chooseDestOnMap() = routing.chooseDestOnMap()
    fun setDirectionsOrigin(p: Place) = routing.setDirectionsOrigin(p)
    fun chooseOriginOnMap() = routing.chooseOriginOnMap()
    fun chooseStopOnMap() = routing.chooseStopOnMap()
    fun cancelChooseOnMap() = routing.cancelChooseOnMap()
    fun confirmMapPick() = routing.confirmMapPick()
    fun useMyLocationAsOrigin() = routing.useMyLocationAsOrigin()
    fun beginPickStop() = routing.beginPickStop()
    fun beginPickStopFromEditor() = routing.beginPickStopFromEditor()
    fun openStopsEditor() = routing.openStopsEditor()
    fun closeStopsEditor() = routing.closeStopsEditor()
    fun navStopsForEditor(): List<Place> = nav.navStopsForEditor()
    fun removeNextStop() = routing.removeNextStop()
    fun navTapCandidateIsStop(): Boolean = routing.navTapCandidateIsStop()
    fun removeNavTapStop() = routing.removeNavTapStop()
    fun navRemainingStopLabels(): List<String> = nav.navRemainingStopLabels()
    fun navRemainingStops(): List<com.lampp.nmaxconnect.feature.map.core.nav.NavSession.NavStop> = nav.navRemainingStops()
    fun applyStops(stops: List<Place>) = routing.applyStops(stops)
    fun tripPointsForEditor(): List<com.lampp.nmaxconnect.feature.map.ui.place.TripPoint> = routing.tripPointsForEditor()
    fun applyTrip(points: List<com.lampp.nmaxconnect.feature.map.ui.place.TripPoint>) = routing.applyTrip(points)
    fun openTripShortcut(points: List<Place?>) = routing.openTripShortcut(points)
    fun cancelPickStop() = routing.cancelPickStop()
    fun addStopDuringNav(p: Place) = nav.addStopDuringNav(p)
    fun confirmNavTapStop() = routing.confirmNavTapStop()
    fun dismissNavTapStop() = routing.dismissNavTapStop()
    fun addStop(p: Place) = routing.addStop(p)
    fun takeNavAlternate(index: Int) = navSession.takeAlternate(index)
    fun selectRoute(index: Int) = routing.selectRoute(index)
    fun setDirectionsTime(mode: Int, epochSec: Long?) = routing.setDirectionsTime(mode, epochSec)
    fun saveActiveRoute(name: String, keepStops: Boolean = false) = routing.saveActiveRoute(name, keepStops)
    fun defaultSavedRouteName(): String = routing.defaultSavedRouteName()
    fun openSavedRoute(r: com.lampp.nmaxconnect.feature.map.core.model.SavedRoute) = routing.openSavedRoute(r)
    fun updateOpenSavedRoute(keepStops: Boolean) = routing.updateOpenSavedRoute(keepStops)
    fun saveDrivenRoute(name: String) = routing.saveDrivenRoute(name)
    fun defaultDrivenRouteName(): String = routing.defaultDrivenRouteName()
    fun setSavedRoutePinned(id: String, pinned: Boolean) = routing.setSavedRoutePinned(id, pinned)
    fun setSavedPlacePinned(id: String, pinned: Boolean) = saved.setSavedPlacePinned(id, pinned)
    fun renameSavedRoute(id: String, name: String) = routing.renameSavedRoute(id, name)
    fun deleteSavedRoute(id: String) = routing.deleteSavedRoute(id)
    suspend fun awaitRouteWork(capMs: Long = 3000L) = routing.awaitRouteWork(capMs)
    fun startNav() = routing.startNav()
    fun stopNav() = nav.stopNav()
    fun onNavPanned() = nav.onNavPanned()
    fun recenterNav() = nav.recenterNav()
    fun navOverview() = nav.navOverview()
    fun toggleNavNorthUp() = nav.toggleNavNorthUp()

    /** MapCanvas reports romanized road names (local -> basemap Latin) as nav tiles load (issue
     *  #184). Merge them into state (banner/steps consult it) and hand the full map to VoiceGuide so
     *  guidance SAYS "Rehov Herzl" instead of the ICU skeleton. Only grows during a drive;
     *  reset on nav end. */
    fun onNavRoadLatin(map: Map<String, String>) {
        if (map.isEmpty()) return
        val merged = if (_state.value.roadNameLatin.isEmpty()) map
        else _state.value.roadNameLatin + map
        if (merged.size == _state.value.roadNameLatin.size) return
        voice.roadNameLatin = merged
        _state.update { it.copy(roadNameLatin = merged) }
    }

    /** Mute / unmute spoken guidance (the in-nav speaker button). Persisted. */

    /** Hold the drive where it is, or let it go again (the nav Pause button). The route, the
     *  stops and the figures stay put; the puck keeps following you. Resuming reroutes from here
     *  if the stop took us off the route, and driving on resumes it by itself. */
    fun toggleNavPause() {
        val s = _state.value
        if (!s.navigating) return
        navSession.setPaused(!s.navPaused)
    }

    /** The voice on or off, persisted. Settings > Voice and the drive's speaker button share it. */
    fun setVoiceMode(muted: Boolean) {
        voice.muted = muted
        // State before the prefs: the prefs listener runs inline on the main thread and compares
        // the two, so the other order called this once more for nothing.
        _state.update { it.copy(voiceMuted = muted) }
        settingsPrefs.edit().putBoolean("spoken_directions", !muted).apply()
    }

    private val settingsPrefs = appContext.getSharedPreferences("map_settings", Context.MODE_PRIVATE)

    private val offlineStorageHost: MapOfflineStorageController.Host = object : MapOfflineStorageController.Host {
        override fun flashStatus(msg: String, millis: Long) = this@MapViewModel.flashStatus(msg, millis)
        override fun showStatus(msg: String, voiceAction: Boolean) = this@MapViewModel.showStatus(msg, voiceAction)
        override fun placeCacheDir(): java.io.File = this@MapViewModel.placeCacheDir()
        override fun refreshPlacesOverlays() = layers.refreshPlacesOverlays()
        override fun refreshBasemapArchive() = layers.refreshBasemapArchive()
        override fun downloadRoutingGraph(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion) = this@MapViewModel.downloadRoutingGraph(region)
    }
    private val offlineStorage: MapOfflineStorageController = MapOfflineStorageController(
        appContext, viewModelScope, _state, poiPackStore, obfStore,
        overlayStore, placesStore, basemapStore, cellStore, routeEngine,
        offlineStorageHost,
    )

    // Constructed HERE, after `settingsPrefs` and the earlier init blocks, so the controller's
    // `init { scheduleAutoRegionPatches() }` runs in the same order as before.
    private val offlineRegionsHost: MapOfflineRegionsController.Host = object : MapOfflineRegionsController.Host {
        override val regionCancel: java.util.concurrent.atomic.AtomicBoolean get() = offlineStorage.regionCancel
        override fun isValidated(): Boolean = this@MapViewModel.isValidated()
        override fun downloadLaunch(label: String, block: suspend () -> Unit) = offlineStorage.downloadLaunch(label, block)
        override fun downloadCells(cells: List<com.lampp.nmaxconnect.feature.map.offline.CellStore.Cell>) = offlineStorage.downloadCells(cells)
        override fun forgetOpenPlaceLinks(why: String) = tapResolver.forgetOpenPlaceLinks(why)
        override fun refreshPlacesOverlays() = layers.refreshPlacesOverlays()
        override fun refreshBasemapArchive() = layers.refreshBasemapArchive()
        override fun showStatus(msg: String, voiceAction: Boolean) = this@MapViewModel.showStatus(msg, voiceAction)
        override suspend fun ensureWorldBasemap() = offlineStorage.ensureWorldBasemap()
        override fun startNextQueuedRegion() = offlineStorage.startNextQueuedRegion()
        override fun routingRegionBox(id: String): DoubleArray? = layers.routingRegionBox(id)
    }
    private val offlineRegions: MapOfflineRegionsController = MapOfflineRegionsController(
        appContext, viewModelScope, _state, regionCatalog, poiPackStore, obfStore,
        placesStore, basemapStore, cellStore, offlinePoiStore, addressStore, routeEngine, diag, http,
        offlineRegionsHost,
    )

    fun exportSavedIntent(): android.content.Intent? = saved.exportSavedIntent()
    fun exportListsIntent(): android.content.Intent? = saved.exportListsIntent()
    fun exportListIntent(id: String): android.content.Intent? = saved.exportListIntent(id)
    suspend fun importListsFromUri(uri: android.net.Uri): com.lampp.nmaxconnect.feature.map.core.data.ImportResult = saved.importListsFromUri(uri)
    suspend fun importSavedFromUri(uri: android.net.Uri): com.lampp.nmaxconnect.feature.map.core.data.ImportResult = saved.importSavedFromUri(uri)
    fun takeoutOutcome(r: com.lampp.nmaxconnect.feature.map.core.data.ImportResult.ListAdded): String = saved.takeoutOutcome(r)

    /** Dismiss the arrival summary and return to a clean map (drops the finished
     *  route + selection). */
    fun finishNav() = nav.finishNav()
    fun resumeNav() = nav.resumeNav()
    fun dismissResume() = nav.dismissResume()
    fun acceptFasterRoute() = nav.acceptFasterRoute()
    fun dismissFasterRoute() = nav.dismissFasterRoute()

    fun setStyle(style: MapStyle) =
        _state.update { it.copy(styleUri = style.uri, styleName = style.label) }

    fun voiceEngines(): List<VoiceEngine> = voice.availableEngines()

    fun setVoiceEngine(e: VoiceEngine) {
        voice.init(e.packageName) // re-init now so the pick applies + a test plays through it
        settingsPrefs.edit().putString("voice_engine", e.packageName).apply() // survive restart
        _state.update { it.copy(selectedEngine = e) }
    }

    fun testVoice() = voice.test()

    /** Adjust the spoken-directions speed by [delta] (clamped 0.5–2.0×), persist, apply, and preview. */

    /** Guidance volume tier (issue #245): persisted multiplier the neural voice applies to its
     *  own PCM (boost possible) and the system TTS takes capped at 1.0 (Android can only
     *  attenuate). Auditions the nav sample so the change is heard immediately. */
    fun setVoiceVolume(v: Float) {
        val vol = v.coerceIn(0.2f, 3.0f)
        settingsPrefs.edit().putFloat("voice_volume", vol).apply()
        voice.setVolume(vol)
        voice.speak(appContext.getString(R.string.mapvm_voice_sample), interrupt = true)
    }

    private var statusJob: Job? = null

    /** A status banner that **auto-clears** after a few seconds (unlike [showStatus],
     *  which stays until dismissed) — for transient feedback like a finished download. */
    fun flashStatus(msg: String, millis: Long = 4500L, voiceAction: Boolean = false, ttsSettings: Boolean = false) {
        statusJob?.cancel()
        _state.update {
            it.copy(status = msg, statusVoiceAction = voiceAction, statusOpensTtsSettings = ttsSettings, statusAutoMs = millis)
        }
        statusJob = viewModelScope.launch {
            delay(millis)
            _state.update {
                if (it.status == msg) it.copy(status = null, statusVoiceAction = false, statusOpensTtsSettings = false, statusAutoMs = null) else it
            }
        }
    }

    fun dismissPsdsTip() = _state.update { it.copy(showPsdsTip = false) }

    fun recenter() = _state.update { it.copy(center = it.myLocation, recenterTick = it.recenterTick + 1, startHold = false) }

    /** Driving mode from the map's layers menu (issue #727): the mode on, the map following the
     *  fix again, as a locate tap leaves it. The free-drive follow turns heading-up once you move. */
    fun enterDrivingMode() {
        if (_state.value.selected != null) clearSelection() // a minimized sheet would hide the mode's chrome
        com.lampp.nmaxconnect.feature.map.ui.DrivingMode.on.value = true
        com.lampp.nmaxconnect.feature.map.ui.FollowMe.on.value = true
        if (_state.value.myLocation != null) recenter()
    }

    /** The mode's X: back to the plain map. */
    fun leaveDrivingMode() {
        com.lampp.nmaxconnect.feature.map.ui.DrivingMode.on.value = false
    }

    fun clearStatus() = _state.update {
        it.copy(status = null, statusVoiceAction = false, statusOpensTtsSettings = false, statusAutoMs = null)
    }

    /** A heads-up card that DISMISSES ITSELF after [STATUS_AUTO_MS] with a draining bar (user
     *  2026-09-28: the "downloaded" cards stayed up until tapped); a card with a fix to tap
     *  ([voiceAction]) stays. */
    fun showStatus(msg: String, voiceAction: Boolean = false) = _state.update {
        it.copy(
            status = msg, statusVoiceAction = voiceAction, statusOpensTtsSettings = false,
            statusAutoMs = if (voiceAction) null else STATUS_AUTO_MS,
        )
    }

    // --- offline download (triggered from Settings, not a map FAB) -------------

    // [south, west, north, east, zoom] of the last settled map view; the offline
    // download uses this so the control can live in Settings, off the map.
    @Volatile
    private var viewport: DoubleArray? = null

    fun onViewport(south: Double, west: Double, north: Double, east: Double, zoom: Double) {
        viewport = doubleArrayOf(south, west, north, east, zoom)
        if (_state.value.startZoom != null) _state.update { it.copy(startZoom = null) } // the map is on its start view
        val center = LatLng((south + north) / 2, (west + east) / 2)
        // onViewport fires on EVERY camera idle (unlike onCameraIdle, which is gesture-gated and can
        // miss a pan due to a camera-reason race). Keep the "Search this area" center = the live
        // viewport center here so the search can never bias to a stale, pre-pan location.
        mapCenter = center
        // COLD-LOAD STAGGER (user 2026-07-17, 4a): the house-shape footprints + house-number labels
        // are the heaviest render layers, and on a fresh launch they came online at the same instant
        // as the ambient POI symbol-collision - three heavy things at once on a weak GPU. When ambient
        // hasn't painted yet (cold), hold these two a beat so the POIs place first; warm pans refresh
        // immediately. Gated on the viewport still being live so a fast pan during the wait doesn't
        // stream a stale region.
        if (_state.value.ambientPois.isEmpty()) {
            val vp = viewport
            viewModelScope.launch {
                kotlinx.coroutines.delay(600)
                if (viewport === vp) { layers.refreshBuildingOverlays(center); layers.refreshAddressOverlays(center) }
            }
        } else {
            layers.refreshBuildingOverlays(center) // stream the building overlay for whatever region is now in view
            layers.refreshAddressOverlays(center) // + house-number labels for that region
        }
        layers.refreshPlacesOverlays(center)
        layers.refreshTrafficControls(south, west, north, east, zoom) // + traffic lights / stop signs at high zoom
        layers.refreshTransitStops(south, west, north, east, zoom) // + canonical GTFS stop icons at street zoom
        layers.refreshTransitLines(south, west, north, east, zoom) // + rail lines in their own colors, when that layer is on
        layers.refreshImageryYear(south, west, north, east) // + the capture year for the satellite attribution
        layers.refreshSatDeep(south, west, north, east, zoom) // + deep-zoom imagery availability (issue #244)
        // Half-diagonal of the visible box — used to hand the map only the POIs near the view (the
        // rest can't render anyway), so an old budget phone isn't dragging 800 symbols through the
        // collider every frame.
        val viewRadius = center.distanceTo(LatLng(north, east))
        ambient.maybeLoadAmbientPois(center, zoom, viewRadius)
    }

    /** On-disk sizes for the Offline maps storage breakdown (issue #214: 8 GB arrived unannounced). */
    data class OfflineStorage(val mapsMb: Int, val routingMb: Int, val placesMb: Int)

    suspend fun offlineStorageBreakdown(): OfflineStorage = offlineStorage.offlineStorageBreakdown()
    fun moveOfflineStorage(target: String) = offlineStorage.moveOfflineStorage(target)
    fun cancelStorageMove() = offlineStorage.cancelStorageMove()
    fun deleteAllOfflineData() = offlineStorage.deleteAllOfflineData()
    suspend fun clearMapCache(flash: Boolean = true): Unit = offlineStorage.clearMapCache(flash)
    fun deleteCellRegion(regionId: String) = offlineStorage.deleteCellRegion(regionId)

    /** Whether the baked road-features data covers a spot (issue #304): LOADED = read memory;
     *  NONE = the manifest has no region there, the live Overpass path may answer; FAILED = a
     *  region exists but its file could not be fetched right now (show nothing, retry later). */
    internal enum class RoadCover { LOADED, NONE, FAILED }

    fun onSatelliteToggled() = layers.onSatelliteToggled()

    fun onTransitStopTap(stop: com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapStop) =
        tapResolver.onTransitStopTap(stop)

    // --- Offline ROUTING graphs (Settings → Offline routing) ---------------------------------

    fun refreshRoutingRegions() = offlineRegions.refreshRoutingRegions()
    fun downloadRoutingGraph(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion) = offlineRegions.downloadRoutingGraph(region)

    fun updateRegion(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion) = offlineRegions.updateRegion(region)
    fun regionsWithUpdates(s: MapUiState = _state.value): List<com.lampp.nmaxconnect.feature.map.offline.RoutingRegion> = offlineRegions.regionsWithUpdates(s)
    fun updateAllRegions() = offlineRegions.updateAllRegions()
    fun regionInstalledRev(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion): Int = offlineRegions.regionInstalledRev(region)
    fun packFor(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion): com.lampp.nmaxconnect.feature.map.offline.RoutingRegion? = offlineRegions.packFor(region)
    fun autoPackFor(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion): com.lampp.nmaxconnect.feature.map.offline.RoutingRegion? = offlineRegions.autoPackFor(region)
    fun downloadPoiPackFor(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion, update: Boolean = false) = offlineRegions.downloadPoiPackFor(region, update)

    fun deleteRoutingGraph(id: String) = offlineRegions.deleteRoutingGraph(id)
    fun offlineAddressCount(cb: (Int) -> Unit) = offlineRegions.offlineAddressCount(cb)
    fun refreshOfflineDataForSavedAreas() = offlineRegions.refreshOfflineDataForSavedAreas()

    companion object {
        /** Id prefix of a results row that stands for a custom map's planned route. */
        const val ROUTE_ROW_ID = "shape-route:"

        /** [MapUiState.routingDownloadingId] while grid cells download (no catalog row carries it). */
        const val CELLS_DOWNLOAD_ID = "cells"

        /** How long an informational heads-up card stays before dismissing itself. */
        const val CLOSED_OPEN_PLACES_CAP = 2000
        const val STATUS_AUTO_MS = 10_000L

        /** Gap between two Google lookups of a Takeout import: a list of hundreds searched back to
         *  back reads as a bot. */
        const val TAKEOUT_LOOKUP_GAP_MS = 400L

        /** A running Takeout import saves its list after this many lookups (issue #761). */
        const val TAKEOUT_SAVE_EVERY = 25

        /** What a place tap loads before "More photos" / All reviews (2026-09-23). */
        const val FIRST_PHOTOS = 6
        const val FIRST_REVIEWS = 10
        const val PHOTOS_CACHE_MS = 6 * 3_600_000L
        const val REVIEWS_CACHE_MS = 6 * 3_600_000L
        const val DETAILS_CACHE_MS = 15 * 60_000L

        /** A directions link's start this close to the fix is "from here" (Telegram sends the fix). */
        const val LINK_ORIGIN_HERE_M = 150.0

        /** A link's named point: a search hit farther than this from the point is not it. */
        const val LINK_ANCHOR_MAX_M = 50_000.0

        /** The most points dragged onto a link's route that are kept. */
        const val LINK_VIAS_MAX = 12

        /** How long one place of a link's trip may take to look up before it counts as not found. */
        const val LINK_PLACE_TIMEOUT_MS = 8_000L
        const val KEY_SAVED_PIN_TIP = "saved_pin_tip_done"
        const val CONTROLS_MIN_ZOOM = 16.0 // draw traffic lights/stop signs only when zoomed in this close

        /** The least time between two offline-basemap source swaps. A swap re-points every basemap
         *  layer and re-lays out the map, so at a downloaded region's edge this is what keeps a pan
         *  along the border from stuttering on every camera idle (issue #552). */
        const val BASEMAP_SWAP_COOLDOWN_MS = 2_000L
        const val SAT_DEEP_PROBE_ZOOM = 17.0 // probe deep-imagery availability once this close (tiles ready before the blur)

        // One glyph per intersection: per-approach OSM nodes within this radius merge before draw.
        // 30 m was the spoken pass-the-light radius and it is too tight for a real four-way, where
        // the stop line on each approach sits well back from the middle: a wide junction drew two
        // lights where one in the center says the same thing (user 2026-09-18, from a drive). 45 m
        // still keeps the next junction down a dense grid block separate.
        const val CONTROLS_CLUSTER_M = 45.0
        const val CONTROLS_ROUTE_CAP = 800 // max controls from a route-corridor fetch (nearest-to-start wins) —

        // the corridor is thin so a whole drive stays modest; this is a dense-metro backstop, and the layer's
        // symbols are allowOverlap (no per-frame collision), so the cap can sit above the viewport one.
        val CIVIC_GROUPS = setOf("park", "edu", "civic") // the "not really a business" ambient tier
        const val SUGGEST_NEAR_M = 80_000.0 // ~a metro radius: suggestions inside it rank first

        /** The automatic region patch pass: a minute after start, at most once in 20 hours. */
        const val AUTO_PATCH_DELAY_MS = 60_000L
        const val AUTO_PATCH_EVERY_MS = 20 * 60 * 60 * 1000L
        const val AUTO_PATCH_POLL_MS = 3 * 60 * 60 * 1000L
        const val AUTO_PATCH_NET_DELAY_MS = 15_000L
        const val KEY_AUTO_PATCH_AT = "region_autopatch_at"
        const val TRANSIT_LINES_MIN_ZOOM = 8.0 // colored rail lines: trains from here
        const val TRANSIT_LINES_METRO_ZOOM = 10.5 // and subway, tram and light rail from here

        /** Transit line grid cells, degrees: ~5 km at subway level, ~50 km for rail only. */
        const val TRANSIT_LINE_CELL_METRO_DEG = 0.05
        const val TRANSIT_LINE_CELL_RAIL_DEG = 0.5
        const val TRANSIT_LINE_CELLS_PER_VIEW = 24
        const val TRANSIT_LINE_CELLS_KEPT = 96
        const val TRANSIT_STOPS_MIN_ZOOM = 15.0 // GTFS stop icons from street-ish zoom (denser than cameras)

        /** A saved or recent place takes a listing's details only from one this close to it. */
        const val SAVED_ENRICH_MAX_M = 250.0
        const val SAVED_ENRICH_SAME_SPOT_M = 30.0
        const val CONTROLS_ONSCREEN_CAP = 400 // max controls handed to the map (nearest-to-center wins) — a

        // dense metro's padded box can carry 1000+, and every handed
        // symbol is re-collided per drag frame (budget-GPU jank)
        const val STALE_LOCATION_MS = 12_000L // gray the dot after this long with no fix
        const val SPEED_HOLD_MS = 3_000L // hold a speedless-fix speed at most this long, then show 0
        const val SPEED_ZERO_MS = 6_000L // no fixes AT ALL for this long → zero the mph. Two full cycles

        // of the worst normal chipset cadence (~3 s under canopy) — at
        // 3 s the zeroer fired BETWEEN ordinary fixes (56→0→56 flicker)
        const val NETWORK_FIX_QUIET_MS = 12_000L // use a NETWORK fix (dot only) when GPS has been quiet

        // this long (OsmAnd's NOT_SWITCH_TO_NETWORK window)
        const val NAV_STARVED_MS = 10_000L // navigating without a guidance-quality fix this long → chip

        // Tunnel dead reckoning (route-constrained): when the GPS feed stops mid-drive while
        // solidly on-route, keep advancing along the route at the last speed (decaying) so the
        // puck, banner, ETA and voice keep working through the outage - Google's behavior.
        const val DR_START_MS = 3_500L // feed gap before synthesis starts (the view's own 3 s blind reckon covers less)
        const val DR_DECAY_S = 60.0 // the assumed speed decays with this tau (no evidence we're still moving)
        const val DR_MIN_SPEED = 1.5 // stop synthesizing below this (and never start from a standstill)
        const val DR_MAX_M = 3_000.0 // hard cap on blind travel - longer than any common tunnel, short enough to bound a wrong guess
        const val DR_TURN_HOLD_M = 15.0 // blind travel holds this short of the next turn: it never takes a turn the driver may not (issue #745)
        const val NAV_STOP_MATCH_M = 60.0 // a tapped place this close to a stop IS that stop (issue #604)
        const val OFFLINE_ADDR_FILL = 20 // offline search rows whose blank address is filled from the index
        const val OFFLINE_AT_ADDR_M = 40.0 // a POI this close to a typed address is "at" it
        const val RESUME_MAX_AGE_MS = 60 * 60 * 1000L // a persisted nav older than this = that drive is long

        // over; don't offer to resume it on the next launch
        const val NAV_HEARTBEAT_MS = 5 * 60 * 1000L // refresh the resume timestamp this often WHILE driving,

        // the puck's dead-reckoning/easing clocks by it so replays glide
        // like live drives instead of surging per fix
        // Max ambient POIs handed to the map layer. Bounds symbol-collision cost per frame so old
        // phones (Pixel 5a) stay smooth while dragging; the collider only paints ~a few dozen anyway.
        // Ambient on-screen cap is ZOOM-TIERED, Google-style (2026-07-17): Google shows a handful of
        // POIs at a wide browse zoom and reveals more as you zoom in. We used a flat 140, so a dense
        // downtown re-ran symbol-collision placement over ~140 icons+labels EVERY drag frame on the
        // main thread = the "so many dots, laggy" report. The cap now ramps 45 (wide, ambient fetch
        // floor z14) -> 140 (z17.5+), cutting the per-frame collision ~3x exactly where it hurts
        // (zoomed-out) while keeping full detail zoomed in. NB Map's MapLibre zoom reads ~1 below
        // Google's for the same extent (512px tiles), so z14 here ~ Google z15.
        const val AMBIENT_ONSCREEN_CAP = 140
        const val AMBIENT_ONSCREEN_CAP_MIN = 45
        fun ambientCap(zoom: Double): Int {
            // Both ends of the zoom-tiered cap are fleet-tunable through calibration.json
            // ("ambientCapMin" / "ambientCapMax") - the direct dial if a device class ever
            // needs fewer symbols without an app release.
            val lo = com.lampp.nmaxconnect.feature.map.core.config.CalibrationStore.latest.tune("ambientCapMin", AMBIENT_ONSCREEN_CAP_MIN.toDouble())
            val hi = com.lampp.nmaxconnect.feature.map.core.config.CalibrationStore.latest.tune("ambientCapMax", AMBIENT_ONSCREEN_CAP.toDouble())
            return (lo + ((zoom - 14.0).coerceIn(0.0, 3.5) / 3.5) * (hi - lo)).toInt()
        }

        // Half-span (degrees) the offline geocoder's address/street fetch is padded to around the viewport
        // center — ~10 km lat each way (a bit less in lng at mid-latitudes), so a downloaded area can route
        // to an arbitrary address across the surrounding metro, not just the blocks that were on screen.
        const val GEOCODE_PAD_DEG = 0.09
    }
}

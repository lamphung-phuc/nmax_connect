package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.data.MapDataSource
import com.lampp.nmaxconnect.feature.map.core.data.PlaceShortcutStore
import com.lampp.nmaxconnect.feature.map.core.data.RecentPlaceStore
import com.lampp.nmaxconnect.feature.map.core.data.RecentSearchStore
import com.lampp.nmaxconnect.feature.map.core.data.SavedPlaceStore
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.Place
import com.lampp.nmaxconnect.feature.map.core.model.SavedPlace
import com.lampp.nmaxconnect.feature.map.core.model.ShortcutKind
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import com.lampp.nmaxconnect.feature.map.core.nav.NavSession
import com.lampp.nmaxconnect.feature.map.core.voice.VoiceGuide
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.ROUTE_ROW_ID
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.SAVED_ENRICH_MAX_M
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.SAVED_ENRICH_SAME_SPOT_M
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.TAKEOUT_LOOKUP_GAP_MS
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.TAKEOUT_SAVE_EVERY
import com.lampp.nmaxconnect.feature.map.ui.place.isListing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Saved places, recents CRUD, Home/Work shortcuts, place lists, pass alerts, custom-map shapes,
 * parking spot, and JSON/Takeout import & export, split out of [MapViewModel].
 */
internal class MapSavedController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val _state: MutableStateFlow<MapUiState>,
    private val dataSource: MapDataSource,
    private val navSession: NavSession,
    private val voice: VoiceGuide,
    private val recentStore: RecentSearchStore,
    private val recentPlaceStore: RecentPlaceStore,
    private val savedStore: SavedPlaceStore,
    private val parkingStore: com.lampp.nmaxconnect.feature.map.core.data.ParkingStore,
    private val listStore: com.lampp.nmaxconnect.feature.map.core.data.PlaceListStore,
    private val shortcutStore: PlaceShortcutStore,
    private val host: Host,
) {
    interface Host {
        val destination: LatLng?
        fun cancelRouteJob()
        fun addStop(p: Place)
        fun setDirectionsDestination(p: Place)
        fun setDirectionsOrigin(p: Place)
        fun addStopDuringNav(p: Place)
        fun localMatches(term: String): List<LocalSuggestion>
        fun relinkKept(p: Place, detailsOnMiss: Boolean): Boolean
        fun listingsAtPoint(p: Place)
        fun showViewedCopy(p: Place)
        fun fromHere(p: Place): Place
        fun requestReviews(p: Place)
        fun fetchPhotos(p: Place)
        fun fetchPlaceDetails(p: Place)
        fun cancelReviews()
        fun flashStatus(msg: String, millis: Long = 4500L)
        fun routeToSelected()
        fun applyTrip(points: List<com.lampp.nmaxconnect.feature.map.ui.place.TripPoint>)
    }

    /** Open a geocoded contact address as a labeled place. Same branches as [selectSaved]
     *  (assign-as-Home/Work, stop and endpoint pickers, a stop on a live drive), minus the
     *  search-by-name enrichment: searching "John Snow" near a house finds nothing useful. */
    fun selectContactPlace(base: Place) {
        val sp = SavedPlace.of(base).copy(bare = true)
        if (consumeAssign(sp)) return
        if (_state.value.pickingStop) { host.addStop(base); return }
        if (_state.value.pickingDest) { host.setDirectionsDestination(base); return }
        if (_state.value.pickingOrigin) { host.setDirectionsOrigin(base); return }
        if (_state.value.navigating) { host.addStopDuringNav(base); return }
        host.cancelRouteJob()
        _state.update {
            it.copy(
                selected = base, center = base.location, placesHere = emptyList(), reviews = emptyList(),
                reviewsLoading = false, reviewsFound = 0, photosLoading = false, loadingDetails = false,
                directionsOpen = false, routes = emptyList(), activeRoute = null,
                showSteps = false,
            )
        }
        rememberRecentPlace(sp)
    }

    /** The X on a single recent row - remove just that entry. */
    fun removeRecentQuery(query: String) {
        recentStore.remove(query)
        _state.update { it.copy(recents = recentStore.recent()) }
    }

    fun removeRecentPlace(placeId: String) {
        recentPlaceStore.remove(placeId)
        _state.update { it.copy(recentPlaces = recentPlaceStore.recent()) }
    }

    fun clearRecents() {
        recentStore.clear()
        recentPlaceStore.clear()
        _state.update { it.copy(recents = emptyList(), recentPlaces = emptyList()) }
    }

    /** Record an opened place so the search page can offer one-tap return to it. */
    fun rememberRecentPlace(sp: SavedPlace) {
        recentPlaceStore.add(sp)
        _state.update { it.copy(recentPlaces = recentPlaceStore.recent()) }
    }

    // --- Home / Work shortcuts -------------------------------------------------

    /** Arm "pick a place to pin as Home/Work"; the next selected place is consumed
     *  by [consumeAssign] instead of opening its sheet. */
    fun beginAssignShortcut(kind: ShortcutKind) =
        _state.update { it.copy(assigningShortcut = kind, selected = null) }

    fun cancelAssign() = _state.update { it.copy(assigningShortcut = null) }

    /** Whether [p], picked as Home or Work, is an address rather than a listing. A search result
     *  says so itself (no category, rating or reviews). A row from a list never carries those, so
     *  for one of them it goes by the entry: a house number in a name its address lacks. */
    fun isAddressPick(p: Place): Boolean {
        if (p.isListing()) return false
        val entry = listStore.lists().asSequence().flatMap { it.places.asSequence() }.firstOrNull { it.matches(p.id, p.featureId) } ?: return true
        val street = entry.name.trim()
        return street.any { it.isDigit() } && entry.address?.contains(street, ignoreCase = true) != true
    }

    /** If a shortcut is being assigned, store [sp] in it and return true (handled). */
    fun consumeAssign(sp: SavedPlace): Boolean {
        val kind = _state.value.assigningShortcut ?: return false
        dropShortcutBookmarks(kind, sp)
        shortcutStore.set(kind, sp.copy(address = sp.addressKeepingStreet(), streetKept = sp.streetKept || sp.isPoint)) // the chip shows the label, so the street goes in the address (issue 736)
        _state.update {
            it.copy(
                assigningShortcut = null, selected = null, suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList(),
                results = emptyList(), query = "",
                home = shortcutStore.get(ShortcutKind.HOME), work = shortcutStore.get(ShortcutKind.WORK),
                status = appContext.getString(R.string.mapvm_shortcut_set, kind.label, sp.name),
            )
        }
        return true
    }

    /** Open the place pinned to [kind] (like tapping a saved place). */

    /** The Home or Work chip. A BARE place under the shortcut's own name, the way the typed
     *  "home" opens it: selectSaved enriched it by searching its address, which dressed Home as
     *  the business at that address, and a stop picked from the chip was named for that
     *  business. As a stop, an origin or a destination it now reads "Home". */
    fun openShortcut(kind: ShortcutKind) {
        val sp = _state.value.let { if (kind == ShortcutKind.HOME) it.home else it.work } ?: return
        val label = appContext.getString(if (kind == ShortcutKind.HOME) R.string.shortcut_home else R.string.shortcut_work)
        // The contact path: the same pickers and stop branches, and no lookup. The plain path
        // searched "Home <address>" to fill the sheet, which sends the address out and can bring
        // back a business's phone and hours under the name Home.
        selectContactPlace(Place(id = sp.id, name = label, location = sp.location, address = sp.address))
    }

    fun clearShortcut(kind: ShortcutKind) {
        shortcutStore.set(kind, null)
        _state.update {
            it.copy(home = shortcutStore.get(ShortcutKind.HOME), work = shortcutStore.get(ShortcutKind.WORK))
        }
    }

    /** Pin the currently-open place straight to Home/Work from its sheet. */
    fun setSelectedAsShortcut(kind: ShortcutKind) {
        val p = _state.value.selected ?: return
        pinSavedAs(SavedPlace.of(p).copy(bare = !p.isListing()), kind)
    }

    /** Pin an already-saved place straight to Home/Work (no assign hop needed). */
    fun pinSavedAs(sp: SavedPlace, kind: ShortcutKind) {
        dropShortcutBookmarks(kind, sp)
        shortcutStore.set(kind, sp.copy(address = sp.addressKeepingStreet(), streetKept = sp.streetKept || sp.isPoint))
        _state.update {
            it.copy(
                home = shortcutStore.get(ShortcutKind.HOME), work = shortcutStore.get(ShortcutKind.WORK),
                status = appContext.getString(R.string.mapvm_shortcut_set, kind.label, sp.name),
            )
        }
    }

    /** One Home, one Work (the dash menu has one of each): the Save button bookmarked the place on the way to
     *  "Set as home", and the place it replaces kept its bookmark, so both drew as bookmarks beside the Home pin. */
    private fun dropShortcutBookmarks(kind: ShortcutKind, sp: SavedPlace) {
        val ids = setOfNotNull(shortcutStore.get(kind)?.id, sp.id)
        if (_state.value.saved.any { it.id in ids }) _state.update { it.copy(saved = savedStore.removeAll(ids)) }
    }

    /** Remove a place from the saved list (toggle removes an existing entry). */
    fun removeSaved(sp: SavedPlace) {
        savedStore.toggle(sp)
        _state.update { it.copy(saved = savedStore.saved()) }
    }

    /** Rename a place from its sheet (issues #434 and 736): the saved record when it is saved, and
     *  its entry in every list that holds it. The open sheet follows. */
    fun renamePlace(p: Place, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        // An address saved from a search has its street as the name and only the locality as
        // the address (the parser takes the name off the front): the rename moves the street into
        // the address so the row, Copy and Share keep it (issue 736), once. Whether the place is
        // such a point is read off the stored record, never off [p]: a Place built from a list or
        // a recents row carries no listing fields, and reading it as a point put a listing's
        // name in front of its address at every rename.
        val rec = savedStore.saved().firstOrNull { it.id == p.id }
        val entry = if (rec == null) listStore.lists().asSequence().flatMap {
            it.places.asSequence()
        }.firstOrNull { it.matches(p.id, p.featureId) } else null
        val kept: String? = when {
            rec != null -> rec.addressKeepingStreet()
            entry != null -> {
                // A list-only entry has no point mark: a street with a house number as the name,
                // not yet in the address, is the address saved from a search.
                val street = entry.name.trim()
                val rest = entry.address?.trim()?.ifBlank { null }
                if (rest != null && street.any { it.isDigit() } && !rest.contains(street, ignoreCase = true)) "$street, $rest" else entry.address
            }
            else -> p.address
        }
        rec?.let {
            // A pin or an address keeps the new name as its name (bare: opening it never searches
            // the name); a starred listing keeps its lookups.
            if (it.isPoint) savedStore.setBare(p.id, true)
            savedStore.rename(p.id, trimmed, kept)
        }
        val lists = listStore.rename(p.id, trimmed, p.featureId, kept)
        _state.update {
            it.copy(
                saved = savedStore.saved(), lists = lists,
                results = refreshedOpenList(it, lists) ?: it.results,
                selected = it.selected?.let { s -> if (s.id == p.id) s.copy(name = trimmed, address = kept ?: s.address) else s },
            )
        }
        // The search page's own rows (a snapshot per keystroke) show the new name at once too.
        val q = _state.value.query.trim()
        if (q.length >= 2 && _state.value.localSuggestions.isNotEmpty()) _state.update { it.copy(localSuggestions = host.localMatches(q)) }
    }

    /** Rename a saved place (issue #434). The open sheet follows if it is showing that place. */
    fun renameSaved(sp: SavedPlace, name: String) {
        if (!savedStore.rename(sp.id, name)) return
        val trimmed = name.trim()
        _state.update {
            it.copy(
                saved = savedStore.saved(),
                selected = it.selected?.let { p -> if (p.id == sp.id) p.copy(name = trimmed) else p },
            )
        }
    }

    fun toggleSave() {
        val p = _state.value.selected ?: return
        // Home/Work show as saved without a bookmark: unsaving one clears the shortcut, not adds a bookmark.
        val shortcuts = ShortcutKind.entries.filter { shortcutStore.get(it)?.id == p.id }
        shortcuts.forEach(::clearShortcut)
        if (shortcuts.isNotEmpty() && !savedStore.isSaved(p.id)) return
        // A pin or an address is kept as a label on its point; reopening it never looks up a listing.
        // A map label starred before its listing loaded gets the same mark, and is told apart by
        // its id (SavedPlace.awaitsListing): that one is looked up when it is next opened online.
        savedStore.toggle(SavedPlace.of(p).copy(bare = !p.isListing()))
        _state.update { it.copy(saved = savedStore.saved()) }
    }

    fun setSavedPlacePinned(id: String, pinned: Boolean) {
        if (savedStore.setPinned(id, pinned)) _state.update { it.copy(saved = savedStore.saved()) }
    }

    fun selectSaved(sp: SavedPlace) {
        if (consumeAssign(sp)) return
        // A contact's address from history opens as it was saved: the person's name and the address.
        // So does a saved pin or address (discussion #681): searching "505 2nd Street" on its own
        // point found a business in the same building and opened that under the saved row.
        if (sp.isPoint) {
            val point = sp.toPlace()
            val opens = _state.value.let { !it.pickingStop && !it.pickingDest && !it.pickingOrigin && !it.navigating }
            selectContactPlace(point)
            // Starred from a map label before its listing was known: looked up now that it is open.
            if (opens && sp.awaitsListing) host.relinkKept(point, detailsOnMiss = false)
            // A pin or an address stays itself, and the businesses at that spot go under "Also at
            // this location", so a saved address that has become a shop still leads to its page.
            else if (opens) host.listingsAtPoint(point)
            return
        }
        val base = Place(id = sp.id, name = sp.name, location = sp.location)
        if (_state.value.pickingStop) { host.addStop(base); return }
        if (_state.value.pickingDest) { host.setDirectionsDestination(base); return }
        if (_state.value.pickingOrigin) { host.setDirectionsOrigin(base); return }
        host.cancelRouteJob()
        _state.update {
            it.copy(
                selected = base, center = base.location, placesHere = emptyList(), reviews = emptyList(),
                reviewsLoading = false, reviewsFound = 0, photosLoading = false, loadingDetails = false,
                // Same cohesion rule as selectPlace: a new destination closes the old chooser.
                directionsOpen = false, routes = emptyList(), activeRoute = null,
                showSteps = false,
            )
        }
        rememberRecentPlace(sp)
        _state.value.selected?.let { host.showViewedCopy(it) } // offline: the copy kept from its last online visit
        // A saved place has no feature id, so it used to open with no photos/reviews.
        // Enrich it via a search (like a POI tap) to pull them; keep the saved id so
        // the star stays filled.
        scope.launch {
            // The listing has to BE this place: the same name, close by. The nearest hit for the
            // name used to be taken whatever it was called and however far, so a contact's address
            // kept under the contact's name (or a labeled pin) opened a business in the same part
            // of town.
            val full = runCatching {
                dataSource.search(sp.name, sp.location).places
                    .filter {
                        val d = it.location.distanceTo(sp.location)
                        // On the saved point itself the name may differ (a saved place can be renamed).
                        d <= SAVED_ENRICH_SAME_SPOT_M || (d <= SAVED_ENRICH_MAX_M && com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.agree(it.name, sp.name))
                    }
                    .minByOrNull { it.location.distanceTo(sp.location) }
            }.getOrNull()
            if (full == null && sp.address != null && _state.value.selected?.id == sp.id) {
                _state.update { st -> if (st.selected?.id == sp.id && st.selected.address.isNullOrBlank()) st.copy(selected = st.selected.copy(address = sp.address)) else st }
            }
            if (full != null && _state.value.selected?.id == sp.id) {
                // A name of your own stays on the sheet; the listing's fills in when they agree.
                val enriched = host.fromHere(full.copy(id = sp.id, name = if (com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.agree(full.name, sp.name)) full.name else sp.name))
                _state.update { it.copy(selected = enriched) }
                host.requestReviews(enriched)
                host.fetchPhotos(enriched)
                // The enriched place now has an address, so the WebView detail fetch can
                // do its specific name+address query — without this, popular times +
                // editorial/owner never loaded for saved/recent places (only via search).
                // (It searches by name, so not under a name of your own.)
                if (enriched.name == full.name) host.fetchPlaceDetails(enriched)
            }
        }
    }

    // ---- Parking spot ----------------------------------------------------------------
    // Long-press the locate button: remember where the car is. Persisted so it survives
    // app restarts; the map shows a small "Parked" chip while one is set.

    /** Saves the current fix as the parking spot. False when there's no location yet.
     *  Every save also lands in the HISTORY (newest first, capped), so an accidental
     *  overwrite is recoverable from the P button's long-press or Settings. */
    fun saveParkingSpot(): Boolean {
        val here = _state.value.myLocation ?: return false
        val now = System.currentTimeMillis()
        val history = parkingStore.save(com.lampp.nmaxconnect.feature.map.core.model.ParkedSpot(here.lat, here.lng, now))
        _state.update { it.copy(parkingSpot = here, parkedAtMillis = now, parkingHistory = history) }
        return true
    }

    fun clearParkingSpot() {
        // Only the CURRENT spot clears — history stays (it's the safety net).
        parkingStore.clearCurrent()
        _state.update { it.copy(parkingSpot = null, parkedAtMillis = 0L) }
    }

    /** Makes a history entry the current spot again (accidental-overwrite recovery). */
    fun restoreParkingFromHistory(entry: com.lampp.nmaxconnect.feature.map.core.model.ParkedSpot) {
        parkingStore.restore(entry)
        _state.update { it.copy(parkingSpot = entry.location, parkedAtMillis = entry.savedAtMillis) }
    }

    fun deleteParkingHistoryEntry(entry: com.lampp.nmaxconnect.feature.map.core.model.ParkedSpot) {
        val history = parkingStore.deleteFromHistory(entry)
        _state.update { it.copy(parkingHistory = history) }
    }

    fun clearParkingHistory() {
        parkingStore.clearHistory()
        _state.update { it.copy(parkingHistory = emptyList()) }
    }

    // ---- Place lists (issue #1) -------------------------------------------------------

    /** Creates a list and returns its id (so the caller can immediately add a place to it). */
    fun createList(name: String, icon: String = "bookmark", color: Long = 0xFF1A73E8): String {
        val id = "list:" + name.hashCode().toString(16) + ":" + _state.value.lists.size
        _state.update { it.copy(lists = listStore.create(com.lampp.nmaxconnect.feature.map.core.model.PlaceList(id, name.trim(), icon, color))) }
        return id
    }

    fun updateList(list: com.lampp.nmaxconnect.feature.map.core.model.PlaceList) {
        _state.update { it.copy(lists = listStore.update(list)) }
    }

    /** Custom list order (issue #343): nudge a list up or down; the store's order is the display order. */
    fun moveList(listId: String, delta: Int) {
        _state.update { it.copy(lists = listStore.move(listId, delta)) }
    }

    fun deleteList(listId: String) {
        _state.update {
            it.copy(
                lists = listStore.delete(listId),
                // If we were viewing it, drop back to the map.
                results = if (it.openListId == listId) emptyList() else it.results,
                openListId = if (it.openListId == listId) null else it.openListId,
                query = if (it.openListId == listId) "" else it.query,
            )
        }
    }

    fun addPlaceToList(listId: String, place: Place) {
        _state.update { it.copy(lists = listStore.addPlace(listId, com.lampp.nmaxconnect.feature.map.core.model.ListPlace.of(place))) }
    }

    fun removePlaceFromList(listId: String, place: Place) {
        val lists = listStore.removePlace(listId, place.id, place.featureId)
        _state.update { it.copy(lists = lists, results = refreshedOpenList(it, lists) ?: it.results) }
    }

    // ---- A list's sound when a drive passes one of its places (PassAlerts) ----

    private val passTracker = com.lampp.nmaxconnect.feature.map.core.nav.PassAlerts.Tracker()
    private var passTargetsFor: List<com.lampp.nmaxconnect.feature.map.core.model.PlaceList>? = null
    private var passTargets: List<com.lampp.nmaxconnect.feature.map.core.nav.PassAlerts.Target> = emptyList()

    fun passAlert(here: LatLng, speedMps: Double?, nowMs: Long) {
        val lists = _state.value.lists
        if (lists !== passTargetsFor) {
            passTargetsFor = lists
            passTargets = lists.filter { !it.alert.isNullOrBlank() }.flatMap { l ->
                l.places.map { p -> com.lampp.nmaxconnect.feature.map.core.nav.PassAlerts.Target("${l.id}|${p.id}", p.name, LatLng(p.lat, p.lng), l.alert!!, l.name) }
            }
        }
        if (passTargets.isEmpty()) return
        val goingTo = if (navSession.state.value.navigating) listOfNotNull(host.destination) + navSession.remainingStops().map {
            it.location
        } else emptyList()
        val hit = passTracker.onFix(here, speedMps, nowMs, passTargets, goingTo) ?: return
        android.util.Log.i("MapPassAlert", "passing a listed place: ${hit.sound}, ${passTargets.size} place(s) watched") // never the name
        playListSound(hit.sound, hit.name)
        host.flashStatus(if (hit.list.isBlank()) hit.name else "${hit.name} · ${hit.list}", 5_000L)
    }

    /** Plays a list sound: its tone, or [name] spoken for the "say its name" choice. Also the
     *  list editor's preview. */
    fun playListSound(sound: String, name: String) {
        val notes = com.lampp.nmaxconnect.feature.map.core.nav.PassAlerts.notes(sound)
        if (notes != null) voice.placeTone(notes) else if (sound == com.lampp.nmaxconnect.feature.map.core.nav.PassAlerts.NAME && name.isNotBlank()) voice.speak(name)
    }

    // Several places at once.

    /** Rename one entry of a list from its selection bar (issue #736): the same rename as the
     *  sheet's, so a saved record and the entry in every other list follow. */
    fun renameListEntry(listId: String, placeId: String, name: String) {
        val entry = _state.value.lists.firstOrNull { it.id == listId }?.places?.firstOrNull { it.id == placeId } ?: return
        renamePlace(entry.toPlace(), name)
    }

    fun removePlacesFromList(listId: String, ids: Set<String>) {
        val lists = listStore.removePlaces(listId, ids)
        _state.update { it.copy(lists = lists, results = refreshedOpenList(it, lists) ?: it.results) }
    }

    fun movePlacesToList(fromListId: String, ids: Set<String>, toListId: String) {
        val lists = listStore.movePlaces(fromListId, ids, toListId)
        _state.update { it.copy(lists = lists, results = refreshedOpenList(it, lists) ?: it.results) }
        lists.firstOrNull { it.id == toListId }?.let { host.flashStatus(appContext.getString(R.string.bulk_moved, ids.size, it.name)) }
    }

    /** Saved places (the starred ones outside any list). */
    fun removeSavedPlaces(ids: Set<String>) {
        val saved = savedStore.removeAll(ids)
        _state.update { it.copy(saved = saved) }
    }

    fun moveSavedPlacesToList(ids: Set<String>, toListId: String) {
        val moving = _state.value.saved.filter { it.id in ids }
        if (moving.isEmpty() || _state.value.lists.none { it.id == toListId }) return
        // The place's own icon goes with it (the list copy has the same field).
        val lists = listStore.addPlaces(
            toListId,
            moving.map {
                com.lampp.nmaxconnect.feature.map.core.model.ListPlace.of(it.toPlace()).copy(icon = it.icon)
            }
        )
        val saved = savedStore.removeAll(ids)
        _state.update { it.copy(lists = lists, saved = saved, results = refreshedOpenList(it, lists) ?: it.results) }
        lists.firstOrNull { it.id == toListId }?.let { host.flashStatus(appContext.getString(R.string.bulk_moved, moving.size, it.name)) }
    }

    /** When the results sheet is showing an open list, rebuild it from [lists] so a
     *  note edit / removal shows immediately (the rows are a snapshot from openList()). */
    fun refreshedOpenList(st: MapUiState, lists: List<com.lampp.nmaxconnect.feature.map.core.model.PlaceList>): List<Place>? =
        st.openListId?.let { id -> lists.firstOrNull { it.id == id }?.let { listRows(it) } }

    /** The rows an open list shows: its places and planned routes, less the layers switched off. */
    private fun listRows(list: com.lampp.nmaxconnect.feature.map.core.model.PlaceList): List<Place> =
        list.places.filter { it.layer == null || it.layer !in list.hiddenLayers }.map { it.toPlace() } +
            routeRows(list.shapes.filter { it.layer == null || it.layer !in list.hiddenLayers })

    /** Sets/clears the owner's note on a place across every list, and reflects it on the
     *  open sheet so the change shows immediately. Keyed by feature id AND place id — the
     *  volatile id alone lost notes on re-resolved chain listings (the Safeway bug). */
    fun setPlaceNote(place: Place, note: String?) {
        val lists = listStore.setNote(place.id, note, place.featureId)
        _state.update {
            it.copy(
                lists = lists,
                results = refreshedOpenList(it, lists) ?: it.results,
                selected = it.selected?.let { s ->
                    if (s.id == place.id || (place.featureId != null && s.featureId == place.featureId)) {
                        s.copy(savedNote = note?.ifBlank { null })
                    } else s
                },
            )
        }
    }

    /** Sets/clears the place's own map icon (issue #629) wherever it is saved: every list holding
     *  it and the quick-saves. Null goes back to the list's icon (or the default bookmark). */
    fun setPlaceIcon(place: Place, icon: String?) {
        val lists = listStore.setIcon(place.id, icon, place.featureId)
        savedStore.setIcon(place.id, icon)
        _state.update { it.copy(lists = lists, saved = savedStore.saved()) }
    }

    /** The icon the place has now: its own, if it has one (issue #629). */
    fun placeIcon(place: Place): String? =
        _state.value.lists.asSequence().flatMap { it.places.asSequence() }.firstOrNull { it.matches(place.id, place.featureId) }?.icon
            ?: _state.value.saved.firstOrNull { it.id == place.id }?.icon

    /** Which lists a place is in (drives the sheet's "Saved in <list>" + checkmarks). */
    fun listsContaining(place: Place): List<com.lampp.nmaxconnect.feature.map.core.model.PlaceList> =
        _state.value.lists.filter { l -> l.places.any { it.matches(place.id, place.featureId) } }

    /** Carry the user's saved list note onto a freshly opened place: a place opened from the
     *  map or search is rebuilt from Google data (savedNote = null) even when a list holds a
     *  note for it, so without this the note only ever showed when opened FROM the list. */
    fun withListNote(p: Place): Place {
        if (p.savedNote != null) return p
        val note = _state.value.lists.asSequence()
            .flatMap { it.places.asSequence() }
            .firstOrNull { it.matches(p.id, p.featureId) }
            ?.note
        return if (note != null) p.copy(savedNote = note) else p
    }

    /** Saves the currently-previewed imported Google list into Your lists (the Save banner).
     *  Saving the same import again refreshes its list and keeps the name, icon, color and sound
     *  set on it. Returns the new/updated list id. */
    fun saveImportedList(): String? {
        val imp = _state.value.pendingImport ?: return null
        val (existing, listId) = com.lampp.nmaxconnect.feature.map.core.data.importTarget(listStore.lists(), imp.title, imp.sourceId)
        val places = imp.places.map { com.lampp.nmaxconnect.feature.map.core.model.ListPlace.of(it) }
        val hidden = _state.value.pendingHiddenLayers.toList()
        val list = existing?.copy(description = imp.description, places = places, shapes = imp.shapes, hiddenLayers = hidden)
            ?: com.lampp.nmaxconnect.feature.map.core.model.PlaceList(
                id = listId, name = imp.title, icon = "bookmark",
                description = imp.description, places = places, shapes = imp.shapes, hiddenLayers = hidden,
            )
        val lists = if (existing != null) listStore.update(list) else listStore.create(list)
        _state.update { it.copy(lists = lists, pendingImport = null, openListId = listId) }
        return listId
    }

    /** The shape whose sheet is open (see [openShape]), for the sheet's Delete action. */
    var openedShape: com.lampp.nmaxconnect.feature.map.core.model.MapShape? = null
    fun deleteOpenedShape() {
        val shape = openedShape ?: return
        val list = listStore.lists().firstOrNull { shape in it.shapes } ?: return
        val lists = listStore.update(list.copy(shapes = list.shapes - shape))
        openedShape = null
        _state.update { it.copy(lists = lists, selected = null) }
    }

    /** One results row per planned route among [shapes] (a custom map's directions layers). */
    private fun routeRows(shapes: List<com.lampp.nmaxconnect.feature.map.core.model.MapShape>): List<Place> =
        shapes.filter { it.stops.size >= 2 }.map { s ->
            Place(
                id = ROUTE_ROW_ID + (s.name + s.pts.take(4)).hashCode().toString(16),
                name = s.name.ifBlank { s.layer ?: appContext.getString(R.string.shape_line) },
                location = LatLng(s.stops.first().lat, s.stops.first().lng),
                category = appContext.getString(R.string.shape_route_measure, com.lampp.nmaxconnect.feature.map.ui.formatDistance(com.lampp.nmaxconnect.feature.map.core.util.ShapeMeasure.lengthM(s.pts)), s.stops.size),
            )
        }

    fun shapeForRow(p: Place): com.lampp.nmaxconnect.feature.map.core.model.MapShape? {
        val s = _state.value
        val all = s.pendingImport?.shapes.orEmpty() + s.lists.flatMap { it.shapes }
        return all.firstOrNull { ROUTE_ROW_ID + (it.name + it.pts.take(4)).hashCode().toString(16) == p.id }
    }

    /** Opens a planned route in the route chooser: its last stop as the destination, the others as
     *  stops. Near its first stop the trip starts from you; far from it, it is shown as planned. */
    fun openShapeTrip(shape: com.lampp.nmaxconnect.feature.map.core.model.MapShape) {
        val stops = shape.stops.mapIndexed { i, st -> Place(id = "shape-stop:$i:" + st.name.hashCode().toString(16), name = st.name, location = LatLng(st.lat, st.lng)) }
        val dest = stops.last()
        val me = _state.value.myLocation
        val toFirst = me?.distanceTo(stops.first().location)
        val pts = when {
            toFirst == null || toFirst > TRIP_NEAR_M -> stops.map { com.lampp.nmaxconnect.feature.map.ui.place.TripPoint(it) }
            toFirst <= TRIP_AT_START_M -> listOf(com.lampp.nmaxconnect.feature.map.ui.place.TripPoint(null)) + stops.drop(1).map {
                com.lampp.nmaxconnect.feature.map.ui.place.TripPoint(it)
            }
            else -> listOf(com.lampp.nmaxconnect.feature.map.ui.place.TripPoint(null)) + stops.map {
                com.lampp.nmaxconnect.feature.map.ui.place.TripPoint(it)
            }
        }
        _state.update { it.copy(selected = dest, openSavedRouteId = null) }
        // routeToSelected does the chooser's setup (voice, sticky mode); the trip
        // through the stops then replaces its plain route.
        host.routeToSelected()
        host.applyTrip(pts)
    }

    /** A tapped line or area of a custom map (issue #669): a sheet at the tapped point with its
     *  name, what it measures (a line's length; an area's size and perimeter) and its description. */
    fun openShape(shape: com.lampp.nmaxconnect.feature.map.core.model.MapShape, at: LatLng) {
        if (_state.value.navigating) return
        openedShape = shape
        val len = com.lampp.nmaxconnect.feature.map.core.util.ShapeMeasure.lengthM(shape.pts, shape.closed)
        val measure = if (shape.closed) appContext.getString(R.string.shape_area_measure, com.lampp.nmaxconnect.feature.map.ui.formatArea(com.lampp.nmaxconnect.feature.map.core.util.ShapeMeasure.areaM2(shape.pts)), com.lampp.nmaxconnect.feature.map.ui.formatDistance(len))
        else if (shape.stops.size >= 2) appContext.getString(R.string.shape_route_measure, com.lampp.nmaxconnect.feature.map.ui.formatDistance(len), shape.stops.size)
        else appContext.getString(R.string.shape_line_measure, com.lampp.nmaxconnect.feature.map.ui.formatDistance(len))
        // A planned route lists what it runs through, in order, under its own description.
        val stopsNote = shape.stops.takeIf { it.size >= 2 }?.mapIndexed { i, st -> "${i + 1}. ${st.name}" }?.joinToString("\n")
        val place = Place(
            id = "shape:" + (shape.name + shape.pts.take(4)).hashCode().toString(16),
            name = shape.name.ifBlank { shape.layer ?: appContext.getString(if (shape.closed) R.string.shape_area else R.string.shape_line) },
            // The measure rides the address line: a category would make the sheet treat the shape as
            // a business listing ("Hours not listed", a reviews tab).
            location = at, address = measure,
            savedNote = listOfNotNull(shape.description, stopsNote).joinToString("\n\n").ifBlank {
                null
            },
            mapLayer = shape.layer,
        )
        host.cancelReviews()
        _state.update {
            it.copy(
                selected = place, placesHere = emptyList(), reviews = emptyList(), reviewsLoading = false, reviewsFound = 0,
                photosLoading = false, loadingDetails = false,
            )
        }
    }

    /** Show or hide one layer of a saved custom map (issue #669); the open list follows. */

    /** Shows or hides one layer of the custom map being looked at before it is saved. */
    fun togglePendingLayer(layer: String) {
        val imp = _state.value.pendingImport ?: return
        val hidden = _state.value.pendingHiddenLayers.let { if (layer in it) it - layer else it + layer }
        _state.update {
            it.copy(
                pendingHiddenLayers = hidden, selected = null,
                results = imp.places.filter { p -> p.mapLayer == null || p.mapLayer !in hidden } + routeRows(imp.shapes.filter { sh -> sh.layer == null || sh.layer !in hidden }),
            )
        }
    }

    fun toggleListLayer(listId: String, layer: String) {
        val list = listStore.lists().firstOrNull { it.id == listId } ?: return
        val hidden = if (layer in list.hiddenLayers) list.hiddenLayers - layer else list.hiddenLayers + layer
        val lists = listStore.update(list.copy(hiddenLayers = hidden))
        _state.update { it.copy(lists = lists) }
        if (_state.value.openListId == listId) openList(listId)
    }

    /** Opens a list as search results (its places), the list name in the search bar. */
    fun openList(listId: String) {
        val list = _state.value.lists.firstOrNull { it.id == listId } ?: return
        val places = listRows(list)
        _state.update {
            it.copy(
                results = places, query = list.name, openListId = listId,
                selected = null, resultsCollapsed = false, searching = false, status = null,
            )
        }
    }

    /** Opens the parked car as a place sheet (tap the map pin, or the P button while a
     *  spot is set). Sets `selected` directly — a synthetic place must not trigger the
     *  Google detail fetches [selectPlace] runs. [label] is the localized "Parked car". */
    fun showParkedCar(label: String) {
        val spot = _state.value.parkingSpot ?: return
        val p = host.fromHere(Place(id = "parking:${spot.lat},${spot.lng}", name = label, location = spot))
        // A parked car never fetches reviews/photos/details — but the PREVIOUS place's in-flight
        // scrape (and its reviews/shimmer flags) would otherwise bleed onto the parking sheet
        // ("loading reviews on the parked car" bug). Cancel + clear them, like the pin/POI paths.
        host.cancelReviews()
        host.cancelRouteJob()
        // Frame the spot too — opened from the P button while browsing another city, the
        // sheet alone doesn't tell you WHERE the car is.
        _state.update {
            it.copy(
                selected = p, results = emptyList(), query = "", directionsOpen = false,
                placesHere = emptyList(), reviews = emptyList(), reviewsLoading = false,
                reviewsFound = 0, photosLoading = false, loadingDetails = false,
                routes = emptyList(), activeRoute = null, showSteps = false, previewStepIndex = null,
                center = spot, recenterTick = it.recenterTick + 1,
            )
        }
    }

    fun restoreParkingSpot() {
        val history = parkingStore.history()
        val current = parkingStore.current()
        _state.update {
            it.copy(
                parkingHistory = history,
                parkingSpot = current?.let { c -> LatLng(c.lat, c.lng) },
                parkedAtMillis = current?.savedAtMillis ?: 0L,
            )
        }
    }

    /** A share/save intent for the saved-places list as a portable JSON file (via the
     *  same FileProvider as the diag export), or null when nothing is saved. */
    fun exportSavedIntent(): android.content.Intent? {
        val places = savedStore.saved()
        if (places.isEmpty()) return null
        return runCatching {
            val dir = java.io.File(appContext.cacheDir, "export").apply { mkdirs() }
            val file = java.io.File(dir, "saved-places.json")
            file.writeText(savedStore.exportJson())
            val uri = androidx.core.content.FileProvider.getUriForFile(
                appContext, "${appContext.packageName}.fileprovider", file,
            )
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                putExtra(android.content.Intent.EXTRA_SUBJECT, appContext.getString(R.string.mapvm_export_saved_subject, places.size))
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            android.content.Intent.createChooser(send, appContext.getString(R.string.mapvm_export_saved_chooser))
                .apply { addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) }
        }.getOrNull()
    }

    /** A share/save intent for ALL user lists as a portable JSON file, or null when there
     *  are none. Same FileProvider path as the saved-places export. */
    fun exportListsIntent(): android.content.Intent? {
        val lists = listStore.lists()
        if (lists.isEmpty()) return null
        return runCatching {
            val dir = java.io.File(appContext.cacheDir, "export").apply { mkdirs() }
            val file = java.io.File(dir, "lists.json")
            file.writeText(listStore.exportJson())
            val uri = androidx.core.content.FileProvider.getUriForFile(
                appContext, "${appContext.packageName}.fileprovider", file,
            )
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                putExtra(android.content.Intent.EXTRA_SUBJECT, appContext.getString(R.string.mapvm_export_lists_subject, lists.size))
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            android.content.Intent.createChooser(send, appContext.getString(R.string.mapvm_export_lists_chooser))
                .apply { addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) }
        }.getOrNull()
    }

    /** A share/save intent for ONE list, as the same JSON file the export of every list writes,
     *  so it imports back as that list; null when there is no such list. */
    fun exportListIntent(id: String): android.content.Intent? {
        val list = listStore.lists().firstOrNull { it.id == id } ?: return null
        val body = listStore.exportJson(id) ?: return null
        return runCatching {
            val dir = java.io.File(appContext.cacheDir, "export").apply { mkdirs() }
            val safe = list.name.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().replace(' ', '-').take(40).ifEmpty { "list" }
            val file = java.io.File(dir, "list-$safe.json")
            file.writeText(body)
            val uri = androidx.core.content.FileProvider.getUriForFile(
                appContext, "${appContext.packageName}.fileprovider", file,
            )
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                putExtra(android.content.Intent.EXTRA_SUBJECT, appContext.getString(R.string.mapvm_export_list_subject, list.name))
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            android.content.Intent.createChooser(send, appContext.getString(R.string.mapvm_export_list_chooser))
                .apply { addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) }
        }.getOrNull()
    }

    /** Import lists from a picked file [uri]; returns how many lists were newly added. */
    suspend fun importListsFromUri(uri: android.net.Uri): com.lampp.nmaxconnect.feature.map.core.data.ImportResult {
        val json = runCatching {
            appContext.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull() ?: return com.lampp.nmaxconnect.feature.map.core.data.ImportResult.Unreadable
        if (com.lampp.nmaxconnect.feature.map.core.data.TakeoutCsv.isTakeoutCsv(json)) return importTakeoutCsv(json, listNameFor(uri))
        val res = listStore.importMerge(json)
        if (res is com.lampp.nmaxconnect.feature.map.core.data.ImportResult.Added) _state.update { it.copy(lists = listStore.lists()) }
        return res
    }

    /** Import saved places from a picked file [uri]. Reports WHICH outcome happened so the UI can
     *  tell "that is another app's file" from "you already have all of these" (issue #287). */
    suspend fun importSavedFromUri(uri: android.net.Uri): com.lampp.nmaxconnect.feature.map.core.data.ImportResult {
        val json = runCatching {
            appContext.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull() ?: return com.lampp.nmaxconnect.feature.map.core.data.ImportResult.Unreadable
        // A Takeout list CSV picked here goes where it belongs, a list (issue #761).
        if (com.lampp.nmaxconnect.feature.map.core.data.TakeoutCsv.isTakeoutCsv(json)) return importTakeoutCsv(json, listNameFor(uri))
        val res = savedStore.importMerge(json)
        if (res is com.lampp.nmaxconnect.feature.map.core.data.ImportResult.Added) _state.update { it.copy(saved = savedStore.saved()) }
        return res
    }

    /** The picked file's name without its extension: Takeout names each CSV after its list. */
    private fun listNameFor(uri: android.net.Uri): String {
        val display = runCatching {
            appContext.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment
        return display?.substringBeforeLast('.')?.trim()?.takeIf { it.isNotBlank() } ?: appContext.getString(R.string.settings_takeout_list_default)
    }

    /** The Takeout import in flight. It runs in [scope], so leaving Settings does not lose it. */
    private var takeoutImport: kotlinx.coroutines.Deferred<com.lampp.nmaxconnect.feature.map.core.data.ImportResult.ListAdded>? = null
    private val takeoutLock = Any()

    /**
     * One of Google Takeout's per-list CSVs (issue #761) as a list named [name]. A row with a pin
     * link is kept as it is. A listing row carries only a feature id, so its title is searched
     * and the hit whose feature id matches is taken; with no feature id to match, a hit named
     * like the title. Rows that find nothing are counted, never guessed at. The list is made or
     * refreshed the way a shared list's save is (`importTarget`), so importing the same file
     * again replaces its places and keeps its name, icon and color.
     *
     * The lookups take minutes on a long list, so they run in [scope], one import at a
     * time: a caller that leaves the screen neither loses nor cancels them, and the outcome goes to
     * the status card as well as to the caller. Listing rows are looked up [TAKEOUT_LOOKUP_GAP_MS]
     * apart, so a long list does not read as a bot; a pin row waits for nothing.
     */
    private suspend fun importTakeoutCsv(text: String, name: String): com.lampp.nmaxconnect.feature.map.core.data.ImportResult {
        val rows = com.lampp.nmaxconnect.feature.map.core.data.TakeoutCsv.parse(text)
        // A Takeout list with no rows is one, and it makes no list.
        if (rows.isEmpty()) return com.lampp.nmaxconnect.feature.map.core.data.ImportResult.ListAdded(name, 0, 0)
        val job = synchronized(takeoutLock) {
            takeoutImport?.takeIf { it.isActive }?.let { return com.lampp.nmaxconnect.feature.map.core.data.ImportResult.Busy }
            scope.async(Dispatchers.IO) { importTakeoutRows(rows, name) }.also { takeoutImport = it }
        }
        return job.await()
    }

    private suspend fun importTakeoutRows(rows: List<com.lampp.nmaxconnect.feature.map.core.data.TakeoutCsv.Row>, name: String): com.lampp.nmaxconnect.feature.map.core.data.ImportResult.ListAdded {
        // Biased where the user is, as a typed search is; a specific name is found anywhere, and
        // the feature id decides.
        val near = _state.value.myLocation ?: _state.value.center
        val places = ArrayList<com.lampp.nmaxconnect.feature.map.core.model.ListPlace>()
        var missed = 0
        var lookups = 0
        // Saved as it goes, so an import Android stops part way keeps what it found, and the
        // same file imported again skips the rows it already matched (issue #761).
        val (existing, listId) = com.lampp.nmaxconnect.feature.map.core.data.importTarget(listStore.lists(), name, "takeout:$name")
        val previous = existing?.places.orEmpty()
        val known = com.lampp.nmaxconnect.feature.map.core.data.TakeoutCsv.keyed(previous)

        // Read again at every save, so a rename or a new icon made while it runs is kept.
        fun save(all: List<com.lampp.nmaxconnect.feature.map.core.model.ListPlace>) {
            val current = listStore.lists().firstOrNull { it.id == listId }
            val list = current?.copy(places = all) ?: com.lampp.nmaxconnect.feature.map.core.model.PlaceList(id = listId, name = name, icon = "bookmark", places = all)
            val lists = if (current != null) listStore.update(list) else listStore.create(list)
            _state.update { it.copy(lists = lists) }
        }
        var nextSave = TAKEOUT_SAVE_EVERY
        rows.forEachIndexed { i, row ->
            if (i % 5 == 0) withContext(Dispatchers.Main) {
                host.flashStatus(appContext.getString(R.string.settings_takeout_progress, i + 1, rows.size), 60_000L)
            }
            val link = com.lampp.nmaxconnect.feature.map.core.data.TakeoutCsv.readLink(row.url)
            val title = row.title.ifBlank { link?.name ?: "" }
            val note = listOfNotNull(row.note, row.comment).joinToString("\n").ifBlank { null }
            val la = link?.lat
            val ln = link?.lng
            val reuse = link?.featureKey?.let { known[it] }
            when {
                link != null && la != null && ln != null -> places += com.lampp.nmaxconnect.feature.map.core.model.ListPlace(
                    id = "imp:%.5f,%.5f".format(java.util.Locale.US, la, ln),
                    name = title.ifBlank { "%.4f, %.4f".format(java.util.Locale.US, la, ln) }.take(120),
                    lat = la, lng = ln, note = note, featureId = link.featureId,
                )
                reuse != null -> places += reuse.copy(note = note)
                title.isBlank() -> missed++
                else -> {
                    val key = link?.featureKey
                    if (lookups++ > 0) delay(TAKEOUT_LOOKUP_GAP_MS)
                    // A feature id's first half is an S2 cell, so a listing row says roughly
                    // where its place is: the search is biased there, which is what finds one
                    // branch of a chain in a list made on a trip.
                    val hits = runCatching { dataSource.search(title, near = link?.cellCenter() ?: near) }.getOrNull()?.places.orEmpty()
                    // A list made on a trip is far from here: a keyed row the biased search missed
                    // gets one unbiased search, matched on the key alone.
                    val wide = if (key != null && com.lampp.nmaxconnect.feature.map.core.data.TakeoutCsv.byKey(hits, key) == null) {
                        lookups++
                        delay(TAKEOUT_LOOKUP_GAP_MS)
                        runCatching { dataSource.search(title, near = null) }.getOrNull()?.places.orEmpty()
                    } else emptyList()
                    val hit = com.lampp.nmaxconnect.feature.map.core.data.TakeoutCsv.pick(hits, wide, key, title)
                    if (hit != null) places += com.lampp.nmaxconnect.feature.map.core.model.ListPlace.of(hit).copy(note = note) else missed++
                }
            }
            if (lookups >= nextSave && places.isNotEmpty()) {
                save(com.lampp.nmaxconnect.feature.map.core.data.TakeoutCsv.partial(places, previous))
                nextSave = lookups + TAKEOUT_SAVE_EVERY
            }
        }
        if (places.isNotEmpty()) save(places)
        val result = com.lampp.nmaxconnect.feature.map.core.data.ImportResult.ListAdded(name, places.size, missed)
        withContext(Dispatchers.Main) { host.flashStatus(takeoutOutcome(result), 6_000L) }
        return result
    }

    /** What a finished Takeout import says, on the status card and in the toast. */
    fun takeoutOutcome(r: com.lampp.nmaxconnect.feature.map.core.data.ImportResult.ListAdded): String {
        val res = appContext.resources
        return when {
            r.added == 0 -> appContext.getString(R.string.settings_takeout_imported_none, r.name)
            r.missed == 0 -> res.getQuantityString(R.plurals.settings_takeout_imported, r.added, r.added, r.name)
            else -> res.getQuantityString(R.plurals.settings_takeout_imported_missed, r.added, r.added, r.name, r.missed)
        }
    }

    companion object {
        /** Closer than this to a planned route's first stop, the trip starts from where you are. */
        private const val TRIP_AT_START_M = 150.0

        /** Within this of the first stop, the trip runs from you to it and on; farther, it is shown as planned. */
        private const val TRIP_NEAR_M = 50_000.0
    }
}

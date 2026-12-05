package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import com.lampp.nmaxconnect.feature.map.core.data.MapDataSource
import com.lampp.nmaxconnect.feature.map.core.model.Place
import com.lampp.nmaxconnect.feature.map.core.model.Review
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.FIRST_PHOTOS
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.FIRST_REVIEWS
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.PHOTOS_CACHE_MS
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.REVIEWS_CACHE_MS
import com.lampp.nmaxconnect.feature.map.ui.place.isListing
import com.lampp.nmaxconnect.feature.map.web.WebPhotoFetcher
import com.lampp.nmaxconnect.feature.map.web.WebReviewsFetcher
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Place photos, reviews and their per-place caches, split out of [MapViewModel].
 */
internal class MapPlaceMediaController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val _state: MutableStateFlow<MapUiState>,
    private val dataSource: MapDataSource,
    private val webPhotos: WebPhotoFetcher,
    private val webReviews: WebReviewsFetcher,
    private val host: Host,
) {
    interface Host {
        fun offlineNow(): Boolean
        fun isTransitCategory(cat: String): Boolean
    }

    private val photoCache = lru<com.lampp.nmaxconnect.feature.map.core.data.google.parse.PhotoPage>()
    private val feedCache = lru<com.lampp.nmaxconnect.feature.map.core.data.google.parse.ReviewFeed>()

    /** Pull the full photo gallery by scraping the place's own Google Maps page
     *  ([WebPhotoFetcher]) and swap it in for the search response's ~1-photo preview.
     *  Sets [MapState.photosLoading] while in flight so the sheet can show "more coming".
     *  Best-effort: an empty/failed scrape leaves the preview untouched (no regression). */

    /** "More photos": the next gallery page, one request of 50 (a limited session gets 10; 2026-09-23). When the first batch
     *  came from the page walk instead (the RPC gave nothing), it walks the whole gallery. */
    fun loadAllPhotos() {
        val st = _state.value
        val p = st.selected ?: return
        val fid = p.featureId ?: return
        val token = st.photosNextToken
        if (token == null) {
            _state.update { it.copy(morePhotosFor = null) }
            fetchPhotos(p, full = true)
            return
        }
        if (st.photosLoading) return
        _state.update { it.copy(photosLoading = true) }
        scope.launch {
            var page = runCatching { dataSource.placePhotoPage(fid, token) }.getOrNull()
            if (page?.photos.isNullOrEmpty()) { // the same first-answer emptiness as the first page
                delay(placeRetryWait(1))
                if (_state.value.selected?.featureId != fid) { _state.update { it.copy(photosLoading = false) }; return@launch }
                page = runCatching { dataSource.placePhotoPage(fid, token) }.getOrNull()
            }
            android.util.Log.i("MapPlaceLoad", "photos: next page ${page?.photos?.size ?: -1}${if (page?.photos.isNullOrEmpty()) ", walking the page" else ""}")
            if (page?.photos.isNullOrEmpty()) {
                // Asked for more and the RPC will not page: the page walk it is (a tap, not unasked).
                _state.update { it.copy(photosLoading = false, photosNextToken = null, morePhotosFor = null) }
                if (_state.value.selected?.featureId == fid) fetchPhotos(p, full = true)
                return@launch
            }
            _state.update {
                val sel = it.selected
                if (sel?.featureId != fid) it.copy(photosLoading = false)
                else {
                    val have = sel.photoUrls.toSet()
                    val add = page?.photos.orEmpty().filter { ph -> ph.url !in have }
                    it.copy(
                        selected = sel.copy(
                            photoUrls = sel.photoUrls + add.map { ph -> ph.url },
                            photoDates = sel.photoDates + add.map { ph -> ph.postedText },
                            photoCategories = sel.photoCategories + add.map { null },
                        ),
                        photosLoading = false,
                        photosNextToken = page?.nextToken,
                        morePhotosFor = if (page?.nextToken != null) fid else null,
                    )
                }
            }
        }
    }

    /** The Photos tab's Menu chip: walk the gallery for its categories, on tap only. */
    fun loadPhotoCategories() {
        val p = _state.value.selected ?: return
        if (_state.value.photosLoading) return
        _state.update { it.copy(morePhotosFor = null, photoWalkedFor = p.featureId) }
        fetchPhotos(p, full = true)
    }

    fun fetchPhotos(p: Place, full: Boolean = false) {
        // "Load photos" off: never start the gallery scrape (it's the heaviest per-place
        // request); the sheet also hides the photo strip, so no loading flag either.
        if (host.offlineNow()) return
        // Satellite / bandwidth-constrained link (issue #235): the gallery walk is the single
        // heaviest per-place transfer, so it is the first thing to go. Everything else on the
        // sheet still loads - the place is still usable, just without photos.
        if (_state.value.lowData) return
        val fid = p.featureId
        if (fid.isNullOrBlank() || !fid.contains(":")) return
        // Only flash the loading shimmer for places LIKELY to have photos — a rated/reviewed
        // business or one with a preview already. A residential address (no rating, reviews, or
        // preview) shouldn't show a photo placeholder for a gallery it'll never have. We still
        // run the scrape silently in case it surprises us; we just don't promise photos.
        val photoWorthy = p.rating != null || p.reviewCount != null || p.photoUrls.isNotEmpty()
        _state.update { it.copy(photosNextToken = null) } // never page place B with place A's cursor
        if (photoWorthy) _state.update { if (it.selected?.featureId == fid) it.copy(photosLoading = true) else it }
        scope.launch {
            // FIRST BATCH = ONE REQUEST (2026-09-23): the gallery RPC (hspqX) answers a plain request
            // once it carries Calibration.rpcContext, with each photo's date. The page walk (a whole
            // Google web app) runs only for "More photos" (it adds the Menu tab), or when the RPC
            // gives nothing.
            if (!full && tuneOn("nativePlacePhotos")) {
                // A brand-new Google session answers its first seconds stripped (the slim flavor
                // nearbyPlaces heals too): one short, jittered retry of the ONE request beats
                // falling through to a whole page load (seen on the 4a: 0 photos, then 10).
                val cached = placeCacheGet(photoCache, fid, PHOTOS_CACHE_MS)
                var page = cached ?: runCatching { dataSource.placePhotoPage(fid) }.getOrNull()
                if (placeTries() >= 2 && page?.photos.isNullOrEmpty()) {
                    delay(placeRetryWait(1))
                    if (_state.value.selected?.featureId != fid) return@launch
                    page = runCatching { dataSource.placePhotoPage(fid) }.getOrNull()
                }
                if (placeTries() >= 3 && page?.photos.isNullOrEmpty()) { // a third try, later, before any page load
                    delay(placeRetryWait(2))
                    if (_state.value.selected?.featureId != fid) return@launch
                    page = runCatching { dataSource.placePhotoPage(fid) }.getOrNull()
                }
                val native = page?.photos.orEmpty()
                if (cached == null && page != null) com.lampp.nmaxconnect.feature.map.web.GoogleStanding.onPhotoPage(appContext, native.size, page.nextToken != null)
                android.util.Log.i("MapPlaceLoad", "photos: ${if (cached != null) "cache" else "rpc"} ${native.size}${if (native.isEmpty()) ", nothing yet (More photos walks the page)" else ""}")
                if (native.isEmpty()) {
                    // Three empty answers: keep the search's hero photo and leave the page walk (a whole
                    // Google web app) to a tap on "More photos" rather than loading it unasked.
                    _state.update { st -> if (st.selected?.featureId == fid) st.copy(photosLoading = false, morePhotosFor = fid, photosNextToken = null) else st }
                    return@launch
                }
                if (page != null && native.isNotEmpty()) {
                    if (cached == null) placeCachePut(photoCache, fid, page)
                    _state.update { st ->
                        val sel = st.selected
                        if (sel?.featureId == fid) st.copy(
                            selected = sel.copy(photoUrls = native.map { it.url }, photoDates = native.map { it.postedText }, photoCategories = native.map { null }),
                            photosLoading = false,
                            morePhotosFor = if (page.nextToken != null) fid else null,
                            photosNextToken = page.nextToken,
                        ) else st
                    }
                    return@launch
                }
            }
            // The gallery has TWO keyless sources with complementary halves: the WebView page
            // walk carries the CATEGORY tags (the Menu tab) but no per-photo dates, while the
            // hspqX RPC carries each photo's POSTED DATE but no categories. Fire the cheap RPC
            // alongside the walk and join its dates onto the streamed photos by the stable
            // image id (the URL up to the size suffix both pipelines share), so a menu tile
            // can say how old the menu shot is (user 2026-07-11). No author anywhere keyless:
            // the RPC documents it's absent, and mining the page DOM for it isn't worth the
            // extra walking. Best-effort like everything else here.
            var rpcDates: Map<String, String> = emptyMap()
            // The RPC has answered zero photos to every keyless client since 2026-07-11 (bot-gated,
            // not drifted), so it is NOT sent by default: a request per place tap that can only
            // come back empty is Google contact for nothing. The `photoDatesRpc` tuning dial (1 =
            // on) revives it from the signed calibration if Google ever answers again.
            val datesJob = if (com.lampp.nmaxconnect.feature.map.core.config.CalibrationStore.latest.tune("photoDatesRpc", 1.0) < 0.5) null else launch {
                val rpc = runCatching { dataSource.placePhotos(fid) }.getOrDefault(emptyList())
                rpcDates = rpc.mapNotNull { ph -> ph.postedText?.let { ph.url.substringBefore('=') to it } }.toMap()
                // Join diagnostics (menu dates weren't showing, user 2026-07-11): how many photos
                // the RPC returned, how many carried dates, and a sample key from each side so a
                // key-namespace mismatch (gps-cs-s vs /p/) is visible at a glance in logcat.
                android.util.Log.i(
                    "MapPhotoDates",
                    "rpc=${rpc.size} dated=${rpcDates.size} rpcKey=${rpc.firstOrNull()?.url?.substringBefore('=')?.takeLast(40)}",
                )
            }
            fun datesFor(photos: List<com.lampp.nmaxconnect.feature.map.core.model.Photo>): List<String?> {
                val joined = photos.map { it.postedText ?: rpcDates[it.url.substringBefore('=')] }
                android.util.Log.i(
                    "MapPhotoDates",
                    "join walk=${photos.size} matched=${joined.count { it != null }} walkKey=${photos.firstOrNull()?.url?.substringBefore('=')?.takeLast(40)}",
                )
                return joined
            }
            // Photos STREAM in: the scraper reports the accumulated set whenever it grows, so the
            // strip fills progressively (first partial = the page's hero photos, ~1s after load)
            // instead of waiting ~20s for the full category walk. Monotonic (a partial never
            // shrinks the strip below the search preview) + feature-id/loading gated (a stale
            // partial can't touch the next place; the final result clears the flag in the same
            // atomic copy, so a straggler can't overwrite it — same pattern as review streaming).
            val gallery = runCatching {
                webPhotos.fetch(fid, count = if (full) 80 else FIRST_PHOTOS, early = !full, onPhotoDates = { pairs ->
                    // The walk mined per-photo dates from the place page itself (the dead RPC's
                    // replacement). Absolute Y-M-D entries get a localized short date; relative
                    // "N ago" strings pass through. Merged INTO the join map - the final apply
                    // (after the walk) restamps everything with whatever arrived.
                    val mined = pairs.mapNotNull { (u, d) ->
                        val text = if (Regex("^\\d{4}-\\d{1,2}-\\d{1,2}$").matches(d)) {
                            runCatching {
                                val p3 = d.split("-").map { it.toInt() }
                                java.time.LocalDate.of(p3[0], p3[1], p3[2])
                                    .format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM))
                            }.getOrNull()
                        } else d
                        text?.let { u.substringBefore('=') to it }
                    }.toMap()
                    if (mined.isNotEmpty()) rpcDates = mined + rpcDates // RPC (if ever revived) wins ties
                }, onHistogram = { counts ->
                    // The page's [5-star..1-star] review counts, grabbed in passing by the walk -
                    // drives the native histogram on the inline Reviews tab. Feature-id gated.
                    _state.update { st ->
                        val sel = st.selected
                        if (sel?.featureId == fid) st.copy(selected = sel.copy(ratingHistogram = counts)) else st
                    }
                }, onPartial = { part ->
                    if (part.isNotEmpty()) _state.update { st ->
                        val sel = st.selected
                        if (sel?.featureId == fid && st.photosLoading && part.size > sel.photoUrls.size) st.copy(
                            selected = sel.copy(photoUrls = part.map { it.url }, photoDates = datesFor(part), photoCategories = part.map { it.category }),
                        ) else st
                    }
                })
            }.getOrDefault(emptyList())
            // Wait for the date fetch before the final apply so the settled gallery is dated
            // even when the RPC was slower than the walk (partials may have gone out dateless).
            datesJob?.join()
            _state.update { st ->
                val sel = st.selected
                if (sel?.featureId == fid) st.copy(
                    selected = if (gallery.isNotEmpty()) sel.copy(
                        photoUrls = gallery.map {
                            it.url
                        },
                        photoDates = datesFor(gallery), photoCategories = gallery.map { it.category }
                    ) else sel,
                    photosLoading = false,
                    // A first batch that filled up means there is more to walk.
                    morePhotosFor = if (!full && gallery.size >= FIRST_PHOTOS) fid else null,
                ) else st
            }
        }
    }

    /** "More reviews": the next page of the native feed, appended. */
    fun loadMoreReviews() {
        val st = _state.value
        val p = st.selected ?: return
        val fid = p.featureId ?: return
        val token = st.reviewsNextToken ?: return
        if (st.reviewsMoreLoading) return
        _state.update { it.copy(reviewsMoreLoading = true) }
        scope.launch {
            val page = runCatching {
                dataSource.reviewFeed(fid, com.lampp.nmaxconnect.feature.map.web.WebReviewsFetcher.reviewsHl(), token)
            }.getOrNull()
            android.util.Log.i("MapPlaceLoad", "reviews: next page ${page?.reviews?.size ?: -1}")
            _state.update {
                if (it.selected?.featureId != fid) it.copy(reviewsMoreLoading = false)
                else it.copy(
                    reviews = (it.reviews + page?.reviews.orEmpty()).distinctBy { r -> r.author to r.text },
                    reviewsNextToken = page?.nextToken,
                    reviewsMoreLoading = false,
                )
            }
        }
    }

    /** Pull full reviews for a place by its Google feature id (best-effort,
     *  applied only if it's still the selected place when they arrive). */
    private var reviewsJob: Job? = null

    fun cancelReviews() {
        reviewsJob?.cancel()
    }

    /**
     * The reviews for [p], loaded only once the Reviews tab is on screen (2026-09-25). The inline
     * reviews come from a hidden Google page, and the Google request counter measured that page at
     * about 137 requests per place tap, around 90% of Map's Google traffic, while most taps never
     * scroll down to the reviews. So a tap arms it ([reviewsPendingFor], shown as loading) and
     * [ensureReviews], called when the tab's area comes into view, starts it.
     */
    fun requestReviews(p: Place) {
        if (host.offlineNow()) return
        reviewsJob?.cancel()
        reviewsPendingFor = p
        val google = !p.featureId.isNullOrBlank()
        // Loading, not empty: the tab must never flash "no reviews" before it has asked.
        _state.update {
            it.copy(reviews = emptyList(), reviewsLoading = google, reviewsFound = 0, reviewsLimited = false, reviewsNextToken = null, reviewsMoreLoading = false)
        }
    }

    /** The Reviews tab is on screen: start the reviews armed by [requestReviews] for the place still
     *  open. Idempotent; a place that changed in between is dropped. */
    fun ensureReviews() {
        // No hidden Google page while a drive is running: the sheet is behind the nav screen and
        // the page's WebView boot and script were on the drive's first seconds (Perfetto 2026-09-28).
        if (_state.value.navigating) return
        startPendingReviews()
    }

    private fun startPendingReviews() {
        val p = reviewsPendingFor ?: return
        val sel = _state.value.selected
        reviewsPendingFor = null
        if (sel == null || (sel.id != p.id && sel.featureId != p.featureId)) return
        fetchReviews(sel)
    }

    private var reviewsPendingFor: Place? = null

    private fun fetchReviews(p: Place, force: Boolean = false) {
        if (host.offlineNow()) return
        // BARE transit stops: never scrape reviews. A bare bus stop has no reviews worth
        // the WebView grind. But gate on
        // "transit-category AND UNRATED", not category alone - a rated transit CENTER (a real building
        // people review) must KEEP its reviews (user 2026-07-13: broad category gate wrongly killed
        // them). Real buildings carry a Google rating; bare stops don't.
        if (p.rating == null && p.category?.let { host.isTransitCategory(it) } == true) return
        // A bare address or dropped pin has no reviews to scrape.
        if (!p.isListing()) return
        // Supersede any in-flight scrape: the fetcher serializes on a Mutex, so an abandoned
        // 40 s Taco Bell grind would otherwise make the NEXT place's reviews queue behind it
        // (~90 s worst case to first review). Canceling frees the mutex immediately, and this
        // fetch's page navigation kills the old page's scraper script.
        reviewsJob?.cancel()
        // The INLINE reviews are now the native scraped list (smooth, no nested WebView) — always
        // run the scrape. The live Google panel is a separate FULL-SCREEN "read all" view that
        // loads its own reviews on demand, so it no longer suppresses this. ([force] is now moot
        // but kept for the retry path's call sites.)
        val fid = p.featureId
        if (fid.isNullOrBlank()) {
            _state.update { it.copy(reviews = emptyList(), reviewsLoading = false, reviewsFound = 0) }
            return
        }
        _state.update {
            it.copy(reviewsLoading = true, reviewsFound = 0, reviewsLimited = false, reviewsNextToken = null, reviewsMoreLoading = false)
        }
        // Live progress off the scrape (arrives on a WebView thread — StateFlow.update is
        // thread-safe). Feature-id-gated so a slow scrape can't tick a different place's counter.
        val onProgress: (Int) -> Unit = { n ->
            _state.update { if (it.selected?.featureId == fid) it.copy(reviewsFound = n) else it }
        }
        // Stream the accumulated reviews into the list AS THEY'RE SCRAPED, under the progress bar
        // — 30 s of bar-only was a dead wait. Also gated on reviewsLoading inside the atomic
        // update: the final result clears that flag in the same copy, so a straggler partial
        // racing past the finish line can't overwrite the complete list with a prefix.
        var streamed: List<Review> = emptyList()
        val onPartial: (List<Review>) -> Unit = { list ->
            streamed = list
            _state.update {
                if (it.selected?.featureId == fid && it.reviewsLoading) it.copy(reviews = list) else it
            }
        }
        reviewsJob = scope.launch {
            // The reviews RPC intermittently comes back empty (a bot-degraded reply / rate
            // blip), which used to show "no reviews" permanently until you reopened the place.
            // When the place's OWN count says it HAS reviews but the fetch returned none, treat
            // that mismatch as a transient miss and retry a couple times with backoff. A place
            // that genuinely has no reviews (count 0/unknown) stops after the first try, so we
            // never hammer the endpoint for places with nothing to fetch.
            val expected = p.reviewCount ?: 0

            // A Kotlin-side timeout returns EMPTY even after partials streamed — keep the streamed
            // set rather than wiping the list the user is already reading (empty < partial < full).
            fun settle(r: List<Review>) = if (r.isEmpty()) streamed else r

            // Retry when the attempt produced nothing OR only a suspicious sliver of a place that
            // clearly has more (the wedged-scrape signature: a couple of overview cards streamed,
            // then the timeout). Without the sliver test, settle() would present 3-of-612 as the
            // final list AND disable both recovery paths at once (this loop, and the tap-to-retry
            // row, which only shows for an EMPTY list).
            fun tooFew(r: List<Review>) = r.size < minOf(4, expected)
            // First page only unless forced: every page past the first is another feed request,
            // and the All reviews page has the rest.
            val fullLoad = force
            val reviewCap = if (fullLoad) 50 else FIRST_REVIEWS
            // FIRST PAGE = ONE REQUEST (2026-09-23): the feed RPC the place page's Reviews tab makes
            // answers a plain request with Calibration.rpcContext. The hidden page scrape (a whole
            // Google web app plus a feed request per scroll) is the fallback, and the full load.
            // OFF by default (2026-09-23, measured on a healthy Pixel 9): Google serves NEW anonymous
            // sessions its limited view. The feed now rides the WebView's aged session (aged = true)
            // and still answered 0 reviews there on 2026-09-24, while the page scrape (capped at 10)
            // on that same session gets the full list. `nativeReviewFeed` 1 turns this path on once
            // a capture shows the feed answering in full.
            if (!fullLoad && tuneOn("nativeReviewFeed", default = false)) {
                val cached = placeCacheGet(feedCache, fid, REVIEWS_CACHE_MS)
                var feed = cached ?: runCatching {
                    dataSource.reviewFeed(fid, com.lampp.nmaxconnect.feature.map.web.WebReviewsFetcher.reviewsHl())
                }.getOrNull()
                // Same fresh-session retry as the photos. Unless the count is KNOWN to be 0: a stripped
                // search reply (the same fresh-session window) has no count at all.
                if (placeTries() >= 2 && feed?.reviews.isNullOrEmpty() && p.reviewCount != 0) {
                    delay(placeRetryWait(1))
                    if (_state.value.selected?.featureId != fid) return@launch
                    feed = runCatching { dataSource.reviewFeed(fid, com.lampp.nmaxconnect.feature.map.web.WebReviewsFetcher.reviewsHl()) }.getOrNull()
                }
                if (placeTries() >= 3 && feed?.reviews.isNullOrEmpty() && p.reviewCount != 0) { // a third try, later, before the page scrape
                    delay(placeRetryWait(2))
                    if (_state.value.selected?.featureId != fid) return@launch
                    feed = runCatching { dataSource.reviewFeed(fid, com.lampp.nmaxconnect.feature.map.web.WebReviewsFetcher.reviewsHl()) }.getOrNull()
                }
                // Limited view = the feed ends after a short list for a place that has more.
                val limited = feed != null && feed.end && feed.reviews.isNotEmpty() && feed.reviews.size < minOf(FIRST_REVIEWS, expected)
                android.util.Log.i("MapPlaceLoad", "reviews: ${if (cached != null) "cache" else "feed"} ${feed?.reviews?.size ?: -1}${if (limited) " (limited view)" else ""}${if (feed?.reviews.isNullOrEmpty()) ", scraping the page" else ""}")
                if (feed != null && feed.reviews.isNotEmpty()) {
                    if (cached == null) placeCachePut(feedCache, fid, feed)
                    if (_state.value.selected?.featureId == fid) {
                        _state.update {
                            it.copy(reviews = feed.reviews, reviewsLoading = false, reviewsFound = 0, reviewsLimited = limited, reviewsNextToken = feed.nextToken)
                        }
                    }
                    return@launch
                }
            }
            val onHist: (List<Int>) -> Unit = { counts ->
                _state.update { st -> val sel = st.selected; if (sel?.featureId == fid && sel.ratingHistogram == null) st.copy(selected = sel.copy(ratingHistogram = counts)) else st }
            }
            var revs =
                settle(runCatching { webReviews.fetch(fid, onProgress, onPartial, reviewCap, onHistogram = onHist) }.getOrDefault(emptyList()))
            coroutineContext.ensureActive() // superseded by a newer fetch — don't touch state below
            var attempt = 1
            // A fresh fetch clears the flake within a few seconds (confirmed: a manual tap-to-
            // retry succeeds), so auto-retry across a ~3 s window before falling back to the
            // manual retry — most flakes self-heal without the user touching anything.
            while (tooFew(revs) && expected > 0 && attempt <= 2) {
                delay(com.lampp.nmaxconnect.feature.map.core.util.Jitter.around(500L * attempt)) // the WebView fetch is thorough (internal polling); one retry covers a page-load miss
                if (_state.value.selected?.featureId != fid) return@launch // user moved on
                // The dead attempt's last count would otherwise sit frozen on the bar through the
                // retry's page-load window, then visibly snap backward when its first tick lands.
                _state.update { it.copy(reviewsFound = 0) }
                revs = settle(runCatching { webReviews.fetch(fid, onProgress, onPartial, reviewCap, onHistogram = onHist) }.getOrDefault(emptyList()))
                coroutineContext.ensureActive()
                attempt++
            }
            if (_state.value.selected?.featureId == fid) {
                _state.update { it.copy(reviews = revs, reviewsLoading = false, reviewsFound = 0) }
            }
        }
    }

    /** User tapped "retry" on the reviews tab after a transient empty fetch — re-run it for
     *  the open place. (The reviews RPC flakes intermittently; the auto-retry covers a quick
     *  blip, this covers one that's stuck for longer than the place sheet's first try.) */
    fun retryReviews() {
        val p = _state.value.selected ?: return
        fetchReviews(p, force = true)
    }
}

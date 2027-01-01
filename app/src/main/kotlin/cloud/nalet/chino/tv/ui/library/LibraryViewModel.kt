package cloud.nalet.chino.tv.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.CountedMarks
import cloud.nalet.chino.tv.data.ProgressSaves
import cloud.nalet.chino.tv.data.UserFlagsRepository
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.ProgressBody
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import cloud.nalet.chino.tv.data.api.LoadFailure
import cloud.nalet.chino.tv.data.api.loadFailureOf

data class BrowseFilter(
    val genre: String? = null,
    val yearMin: Int? = null,
    val yearMax: Int? = null,
    val ratingMin: Double? = null,
    /** null = both movies + series; "movie" / "series" narrows. */
    val type: String? = null,
) {
    val isActive: Boolean get() = genre != null || yearMin != null || ratingMin != null || type != null
}

sealed interface LibraryUiState {
    data object Loading : LibraryUiState
    data class Ready(
        /** Movies row — populated when filter.type is null or "movie". */
        val movies: List<Item>,
        /** Series row — populated when filter.type is null or "series". */
        val series: List<Item>,
        val continueWatching: List<cloud.nalet.chino.tv.data.api.ContinueWatchingItem>,
        val baseUrl: String,
        val streamToken: String,
        val genres: List<String>,
        val filter: BrowseFilter,
        // Curated rotation pool for the hero banner — top-rated items, picked
        // separately from the main rows so the hero stays consistent even
        // when the user applies a filter that narrows them.
        val heroPool: List<Item>,
        val heroIndex: Int,
        // Top Rated home rail — capped, non-paging (web/mobile parity,
        // HomeSection top-rated shelf). Empty when a Type filter is active
        // (it's a movies-only shelf, like web).
        val topRated: List<Item> = emptyList(),
    ) : LibraryUiState
    /** What failed, for the error screen: what it says, and the reason. */
    data class Error(val failure: LoadFailure) : LibraryUiState
}

class LibraryViewModel(
    api: ChinoApi,
    private val streamTokens: StreamTokenManager,
    private val telemetry: Telemetry,
    private val baseUrl: String,
    private val userFlags: UserFlagsRepository,
    /** The player's progress saves on their way: back from the player,
     *  continue watching is read once they are answered. */
    private val progressSaves: ProgressSaves = ProgressSaves(),
    /** Who is active as the screen opens: the account what a person does on
     *  it goes out under ([RequestAccount]). Blocking, so it is read off the
     *  main thread. */
    openedFor: () -> String?,
    /** The ids of the home rows the active account switched off (change
     *  4.C26): what home leaves out, as soon as it changes. */
    hiddenRows: Flow<Set<String>> = flowOf(emptySet()),
    /** Reads the account's choice of rows again, where the server keeps it:
     *  as home opens and as the app comes back to the front, another device
     *  may have changed it. */
    private val refreshHiddenRows: suspend () -> Unit = {},
    /** Where a mark is sent from: the app's scope, so leaving the screen right
     *  after a press never drops the mark still queued behind another. */
    private val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : ViewModel() {

    /** The account the screen was opened for, read once off the main thread:
     *  a watched mark set here goes out under it, with its bearer, also where
     *  it is sent after another account was chosen (change P.C16 of the
     *  specification); where it could not be read then, the account active
     *  as the mark is made. */
    private val writesUnder = cloud.nalet.chino.tv.data.api.OpenedFor(appScope, openedFor)
    private val _state = MutableStateFlow<LibraryUiState>(LibraryUiState.Loading)
    val state: StateFlow<LibraryUiState> = _state.asStateFlow()

    /** The ids of the home rows switched off (`HomeRow.id`); none while the
     *  account's choice is not known. */
    val hiddenRows: StateFlow<Set<String>> =
        hiddenRows.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** The ids in the Watchlist, the shared cache every screen marks its
     *  cards from: Home is the first screen, so it warms it itself. */
    val watchlist: StateFlow<Set<String>> = userFlags.watchlist

    /** The server, a card's mark counted as a save until answered: the shelf
     *  is read after it ([CountedMarks]). Declared above [init], which reads. */
    private val api: ChinoApi = CountedMarks(api, progressSaves)

    // Monotonic "user just (re)entered Home" signal. LibraryContent's
    // focus/align effect is keyed on this so it re-fires on EVERY home entry —
    // including the rail-Home-while-already-on-Home path, which does NOT
    // recompose LibraryContent and so can't rely on a fresh composition to
    // re-run the effect. The 9 navigation/back paths re-enter composition and
    // run the effect once anyway; this nonce closes the 10th (in-place) path.
    private val _homeEntryNonce = MutableStateFlow(0)
    val homeEntryNonce: StateFlow<Int> = _homeEntryNonce.asStateFlow()

    private var cachedGenres: List<String> = emptyList()
    private var cachedHeroPool: List<Item> = emptyList()
    private var cachedTopRated: List<Item> = emptyList()
    private var currentFilter: BrowseFilter = BrowseFilter()
    // Set while the hero banner (Play / More Info) holds DPAD focus. The
    // rotation ticker honours it so the carousel never swaps the backdrop out
    // from under a focused button — a swap recreates the Crossfade content,
    // which would destroy the focused node and dump focus onto the rail.
    // Resumes the moment the user steps down to a shelf. (Same behaviour as
    // web pausing the hero carousel on hover/focus.)
    @Volatile private var heroRotationPaused = false

    init {
        telemetry.event("screen_view", extra = mapOf("screen" to "library"))
        viewModelScope.launch { userFlags.warm() }
        viewModelScope.launch { runCatching { refreshHiddenRows() } }
        refresh()
        // Independent ticker for hero rotation — doesn't restart on filter
        // changes so the hero feels alive even when the grid is reloading.
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(HERO_ROTATE_MS)
                if (heroRotationPaused) continue
                val ready = _state.value as? LibraryUiState.Ready ?: continue
                if (ready.heroPool.size < 2) continue
                val next = (ready.heroIndex + 1) % ready.heroPool.size
                _state.value = ready.copy(heroIndex = next)
            }
        }
    }

    fun refresh() {
        _state.value = LibraryUiState.Loading
        viewModelScope.launch {
            // Continue watching, read beside the rails once the player's saves
            // are answered ([ProgressSaves.settled]): the player's Home button
            // builds this page anew while the player goes, before its last save
            // has left, and read at once the shelf would show the position
            // before it - the card's bar and its resume where the viewer was
            // before, a movie just finished still on the shelf. Only the shelf
            // waits, the rails are fetched meanwhile; with no player up it reads
            // at once. Best-effort - empty list on failure (chino-api can return
            // an empty body if the table has no rows for this user).
            val cwDef = async {
                progressSaves.settled()
                runCatching { api.continueWatching().items }.getOrDefault(emptyList())
            }
            _state.value = try {
                // Fan out: fetch movies + series pages in parallel when the user
                // hasn't narrowed by type. When they have, the off-axis row goes
                // empty (saves a redundant request). Same `genre/year/rating`
                // filters apply to both because they cross types semantically.
                val wantMovies = currentFilter.type == null || currentFilter.type == "movie"
                val wantSeries = currentFilter.type == null || currentFilter.type == "series"
                val (moviesPage, seriesPage) = coroutineScope {
                    val mDef = async {
                        if (!wantMovies) cloud.nalet.chino.tv.data.model.ItemsPage()
                        else api.listItems(
                            limit = LIBRARY_PAGE_SIZE,
                            genre = currentFilter.genre,
                            yearMin = currentFilter.yearMin,
                            yearMax = currentFilter.yearMax,
                            ratingMin = currentFilter.ratingMin,
                            type = "movie",
                            sort = "newest",
                            // Home "Recently Added Movies" rail hides finished
                            // titles + backfills (Browse/Search leave it off).
                            unwatched = true,
                        )
                    }
                    val sDef = async {
                        if (!wantSeries) cloud.nalet.chino.tv.data.model.ItemsPage()
                        else api.listItems(
                            limit = LIBRARY_PAGE_SIZE,
                            genre = currentFilter.genre,
                            yearMin = currentFilter.yearMin,
                            yearMax = currentFilter.yearMax,
                            ratingMin = currentFilter.ratingMin,
                            type = "series",
                            sort = "newest",
                            // Home "Recently Added Series" rail hides finished
                            // titles + backfills (Browse/Search leave it off).
                            unwatched = true,
                        )
                    }
                    mDef.await() to sDef.await()
                }
                if (cachedGenres.isEmpty()) {
                    cachedGenres = runCatching { api.listGenres().genres }.getOrDefault(emptyList())
                }
                if (cachedHeroPool.isEmpty()) {
                    // Match chino-web's useHeroPool: 40 top-rated movies (rating
                    // >= 7) so the trailer carousel always has something good to
                    // foreground. Best-effort — fall back to first row items.
                    cachedHeroPool = runCatching {
                        api.listItems(
                            limit = HERO_POOL_SIZE,
                            type = "movie",
                            sort = "rating",
                            ratingMin = 7.0,
                            // Hero pool is a Home surface — foreground titles the
                            // user hasn't finished; backfill keeps it full.
                            unwatched = true,
                        ).items
                    }.getOrDefault(emptyList())
                }
                if (cachedTopRated.isEmpty()) {
                    // Top Rated home rail — capped at HOME_RAIL_SIZE, sorted by
                    // rating (web HomeSection top-rated: limit 20, ratingMin 8).
                    cachedTopRated = runCatching {
                        api.listItems(
                            limit = HOME_RAIL_SIZE,
                            type = "movie",
                            sort = "rating",
                            ratingMin = 8.0,
                            // Home "Top Rated" rail hides finished titles +
                            // backfills (Browse/Search leave it off).
                            unwatched = true,
                        ).items
                    }.getOrDefault(emptyList())
                }
                val rawPool = if (cachedHeroPool.isNotEmpty()) cachedHeroPool
                    else (moviesPage.items + seriesPage.items).take(1)
                // The slim list endpoint omits the description, so the hero
                // overview renders blank. Fan out parallel getItem(id) detail
                // fetches and copy the per-item overview onto each hero Item
                // (mirror chino-mobile). Run concurrently so the slowest single
                // call gates, not the sum; keep the original item on failure.
                val poolFallback = coroutineScope {
                    rawPool.map { item ->
                        async {
                            runCatching {
                                val detail = api.getItem(item.id)
                                item.copy(overview = detail.overview ?: item.overview)
                            }.getOrDefault(item)
                        }
                    }.map { it.await() }
                }
                val heroStart = if (poolFallback.size >= 2) {
                    (0 until poolFallback.size).random()
                } else 0
                // Stream-token mint is a blocking helper that does an OkHttp call;
                // run on IO so we don't block the main thread.
                val token = withContext(Dispatchers.IO) { streamTokens.valid() }
                val cw = cwDef.await()
                LibraryUiState.Ready(
                    movies = moviesPage.items,
                    series = seriesPage.items,
                    continueWatching = cw,
                    baseUrl = baseUrl,
                    streamToken = token,
                    genres = cachedGenres,
                    filter = currentFilter,
                    heroPool = poolFallback,
                    heroIndex = heroStart,
                    // Top Rated is a movies-only shelf — hide it when the user
                    // narrowed to series (web shows it only on the unfiltered home).
                    topRated = if (currentFilter.type == "series") emptyList() else cachedTopRated,
                )
            } catch (e: Exception) {
                LibraryUiState.Error(loadFailureOf(e))
            }
        }
    }

    /** Pause/resume the hero carousel. Driven by the hero banner's focus
     *  state so a focused Play/More-Info button is never swapped away. */
    fun setHeroRotationPaused(paused: Boolean) {
        heroRotationPaused = paused
    }

    /** Rail "Home" pressed while already on the library. Bumps the home-entry
     *  nonce so the focus/align effect re-parks focus on the hero Play button
     *  (this path never navigates, so a fresh composition won't do it), and
     *  clears any active filter. Kept separate from applyFilter so that path
     *  stays pure — applyFilter early-returns when next == current, which would
     *  otherwise swallow the re-park when no filter is active. */
    fun onRailHome() {
        _homeEntryNonce.value += 1
        applyFilter(BrowseFilter()) // clears an active filter; no-op otherwise
    }

    // True once the first screen ON_RESUME after VM construction has been
    // consumed. init{} already runs a FULL refresh, so that first (synthetic,
    // delivered on observer registration) resume must not double-fetch. The
    // flag lives HERE — not in the composition — because the Home composable
    // is torn down and recreated on every back-navigation while this VM
    // survives on the nav entry; a composition-local flag would re-arm and
    // swallow the "user came back" resume instead (the stale-shelf bug).
    private var firstResumeConsumed = false

    /** Screen-level ON_RESUME hook (NavBackStackEntry lifecycle). Skips the
     *  very first resume after construction (init's full refresh covers it),
     *  then re-fetches the continue-watching shelf on every later resume —
     *  both in-app BACK from Detail/Player and app background→foreground. */
    fun onScreenResumed() {
        if (!firstResumeConsumed) {
            firstResumeConsumed = true
            return
        }
        viewModelScope.launch { runCatching { refreshHiddenRows() } }
        refreshContinueWatching()
    }

    /** The newest read of continue watching asked for: an older one's late
     *  answer is left out. */
    private var continueWatchingRead = 0

    /** Re-fetch just the continue-watching shelf. Called on ON_RESUME so
     *  finishing a movie / closing the player updates the row without a full
     *  grid reload (which would flicker the hero and reset scroll position).
     *  It reads once the player's saves are answered ([ProgressSaves.settled]),
     *  as the title page does: Home resumes as the player goes, a frame before
     *  the player's last save leaves, and read at once the shelf would show
     *  the position before it - the card's bar where it was before playing,
     *  a movie just finished still on the shelf.
     *  Best-effort: on failure we keep whatever's already on screen. */
    fun refreshContinueWatching() {
        if (_state.value !is LibraryUiState.Ready) return
        val read = ++continueWatchingRead
        viewModelScope.launch {
            progressSaves.settled()
            val cw = runCatching { api.continueWatching().items }.getOrNull() ?: return@launch
            if (read != continueWatchingRead) return@launch
            val current = _state.value as? LibraryUiState.Ready ?: return@launch
            _state.value = current.copy(continueWatching = cw)
        }
    }

    /** "Remove from Continue Watching" (web parity: HomeSection dismiss).
     *  Marks the item watched (POST) so chino-api drops it from the
     *  continue-watching feed, then refreshes the shelf. Optimistically removes
     *  the card immediately so the row updates without waiting on the round-trip
     *  (web does the same — POST then refetch). Best-effort: a failed POST still
     *  leaves the optimistic removal; the next ON_RESUME refetch reconciles. */
    fun removeFromContinueWatching(itemId: String) {
        telemetry.event("continue_watching_remove", itemId = itemId)
        val ready = _state.value as? LibraryUiState.Ready ?: return
        val dur = ready.continueWatching.find { it.id == itemId }?.durationSec ?: 0
        _state.value = ready.copy(
            continueWatching = ready.continueWatching.filterNot { it.id == itemId },
        )
        // Counted as a save until answered ([ProgressSaves.send]): a home built
        // meanwhile reads the shelf after it, not with the card still on it.
        val removal = progressSaves.send(viewModelScope) {
            // Stamp progress at the end, as a dismiss (web's "dismiss" path),
            // so the CW query drops the row - a finished one - WITHOUT marking
            // a part-watched item fully WATCHED: chino-api marks a title saved
            // at its end watched but for a dismiss, and postWatched would add a
            // green badge + drop it from Zap. Fall back to postWatched only when
            // the duration is unknown (can't compute the end position).
            // Not cancelled with the screen: what was pressed is sent, though
            // home is left while it waits. All after it is the screen's, and
            // is dropped with it.
            withContext(kotlinx.coroutines.NonCancellable) {
                runCatching {
                    val account = writesUnder.account() ?: return@runCatching
                    if (dur > 0) api.postProgress(itemId, ProgressBody(positionSec = dur, durationSec = dur, dismiss = true), account)
                    else api.postWatched(itemId, account)
                }
            }
        }
        viewModelScope.launch {
            removal.join()
            // Reconcile from server truth — chino-api may surface a substituted
            // "Next Up" episode once the in-progress row leaves. Read once any
            // other removal or mark still out is answered too.
            refreshContinueWatching()
        }
    }

    /** A card's mark writes not yet answered, and the shelves as the server
     *  last had that card: what a write that fails goes back to. */
    private class CardWrites(var confirmed: LibraryUiState.Ready, var pending: Int = 0)

    private val cardWrites = mutableMapOf<String, CardWrites>()

    /** The cards' mark writes go one at a time, in the order pressed. */
    private val writeOrder = Mutex()

    /** Card-action watched toggle (web parity: useWatchedToggle on the card
     *  overflow menu). `markWatched` is the NEXT desired state — true POSTs to
     *  mark, false DELETEs to un-mark — the SAME endpoints the detail eye uses.
     *  Optimistic: because every Home rail is fetched with `unwatched=true`
     *  (it hides finished titles), marking an item watched drops its card from
     *  whichever rail it sits in — same optimistic-remove feel as the
     *  Continue-Watching dismiss. Un-marking can't re-add a card to a capped
     *  rail (the server decides membership), so it's a no-op on screen until
     *  the next refresh; the network call still clears the watched flag.
     *  Once written, continue watching is read again: a show's mark is its
     *  episodes' too (6.C28). A call that fails puts the cards back as they
     *  were. */
    fun toggleWatched(itemId: String, markWatched: Boolean) {
        telemetry.event(
            "watched_toggle",
            itemId = itemId,
            extra = mapOf("watched" to markWatched.toString(), "surface" to "home_rail"),
        )
        val ready = _state.value as? LibraryUiState.Ready ?: return
        val writes = cardWrites.getOrPut(itemId) { CardWrites(ready) }
        writes.pending++
        if (markWatched) {
            // Optimistically drop the card from every Home rail + CW shelf — the
            // rails request unwatched=true so a finished title no longer belongs.
            _state.value = ready.copy(
                movies = ready.movies.filterNot { it.id == itemId },
                series = ready.series.filterNot { it.id == itemId },
                topRated = ready.topRated.filterNot { it.id == itemId },
                continueWatching = ready.continueWatching.filterNot { it.id == itemId },
            )
        } else {
            // Un-mark: flip the embedded watched flag where the card is still
            // visible (CW rows carry watched_at) so any badge updates instantly.
            _state.value = ready.copy(
                continueWatching = ready.continueWatching.map {
                    if (it.id == itemId) it.copy(watchedAt = null) else it
                },
            )
        }
        val pressed = _state.value as LibraryUiState.Ready
        // On the app's scope, and started at once: a mark pressed and then the
        // screen left still goes out, in the order pressed (the lock keeps the
        // queue; the screen's scope would cancel the marks still waiting in it).
        appScope.launch(start = CoroutineStart.UNDISPATCHED) {
            writeOrder.withLock {
                val written = try {
                    val account = writesUnder.account()
                        ?: throw IllegalStateException("no account to write under")
                    if (markWatched) api.postWatched(itemId, account) else api.deleteWatched(itemId, account)
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
                // Settled on the main thread, and still under the lock, so the
                // next queued mark starts only after this one is on the shelves.
                withContext(Dispatchers.Main.immediate) { settleMark(itemId, writes, pressed, written) }
            }
        }
    }

    /** A mark's answer, on the main thread: a written mark is kept as the card's
     *  confirmed state; once the card's last mark is answered, a failed one puts
     *  the shelves back as the server had them. */
    private fun settleMark(itemId: String, writes: CardWrites, pressed: LibraryUiState.Ready, written: Boolean) {
        if (written) {
            writes.confirmed = pressed
            refreshContinueWatching()
        }
        if (--writes.pending > 0) return
        cardWrites.remove(itemId)
        if (written) return
        val now = _state.value as? LibraryUiState.Ready ?: return
        val had = writes.confirmed
        _state.value = now.copy(
            movies = now.movies.asHad(had.movies) { it.id == itemId },
            series = now.series.asHad(had.series) { it.id == itemId },
            topRated = now.topRated.asHad(had.topRated) { it.id == itemId },
            continueWatching = now.continueWatching.asHad(had.continueWatching) { it.id == itemId },
        )
    }

    /** This shelf with the card [isCard] picks as [had] has it: back in its
     *  place with its mark, or gone where [had] is without it. */
    private fun <T> List<T>.asHad(had: List<T>, isCard: (T) -> Boolean): List<T> {
        val shown = filterNot(isCard)
        val at = had.indexOfFirst(isCard)
        if (at < 0) return shown
        return shown.take(at) + had[at] + shown.drop(at)
    }

    /** Replace the current filter and re-query. Drops pagination state. */
    fun applyFilter(next: BrowseFilter) {
        if (next == currentFilter) return
        telemetry.event(
            "library_filter_change",
            extra = mapOf(
                "genre" to (next.genre ?: ""),
                "year_min" to (next.yearMin?.toString() ?: ""),
                "year_max" to (next.yearMax?.toString() ?: ""),
                "rating_min" to (next.ratingMin?.toString() ?: ""),
                "type" to (next.type ?: ""),
            ),
        )
        currentFilter = next
        refresh()
    }

    companion object {
        // Home rails are capped at HOME_RAIL_SIZE per #150 — 20 items + a
        // "See All" tile that jumps to the full Movies/Series overview. The
        // previous 60-per-page + infinite onLoadMore paging made each shelf
        // grow without end as the user D-padded right, which read as an
        // infinitely-looping rail. Full paging lives on the BrowseScreen; the
        // rails ask for unwatched=true, where chino-api backfills past the
        // finished titles, so an offset could not page them anyway.
        private const val HOME_RAIL_SIZE = 20
        private const val LIBRARY_PAGE_SIZE = HOME_RAIL_SIZE
        // 8-item hero pool (mobile parity) — small enough that the hero
        // pagination dots read cleanly, rotating every 12s like the tablet.
        private const val HERO_POOL_SIZE = 8
        private const val HERO_ROTATE_MS = 12_000L

        fun factory(container: AppContainer) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                LibraryViewModel(
                    container.chinoApi, container.streamTokenManager, container.telemetry, container.baseUrl, container.userFlags,
                    progressSaves = container.progressSaves,
                    openedFor = { container.accountStore.snapshotBlocking().activeAccount?.id },
                    // Left alone where the server keeps no such choice.
                    hiddenRows = kotlinx.coroutines.flow.combine(
                        container.serverFeatures.homeRowsChanges, container.accountSettings.homeRowsHidden,
                    ) { offered, hidden -> if (offered) hidden ?: emptySet() else emptySet() },
                    refreshHiddenRows = {
                        if (container.serverFeatures.homeRows()) container.accountSettings.watchlistByKind(fresh = true)
                    },
                    appScope = container.appScope,
                ) as T
        }
    }
}

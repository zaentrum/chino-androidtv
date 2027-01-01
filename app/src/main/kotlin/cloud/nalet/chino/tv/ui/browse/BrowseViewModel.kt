package cloud.nalet.chino.tv.ui.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.OffsetPager
import cloud.nalet.chino.tv.data.ServerFeatures
import cloud.nalet.chino.tv.data.UserFlagsRepository
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import cloud.nalet.chino.tv.data.api.LoadFailure
import cloud.nalet.chino.tv.data.api.loadFailureOf
import kotlin.math.roundToInt

/** Decade buckets shown as filter chips (mirrors the library's DECADES). */
data class Decade(val label: String, val min: Int, val max: Int)

val BROWSE_DECADES = listOf(
    Decade("2020s", 2020, 2099),
    Decade("2010s", 2010, 2019),
    Decade("2000s", 2000, 2009),
    Decade("1990s", 1990, 1999),
    Decade("1980s", 1980, 1989),
    Decade("older", 1900, 1979),
)

val BROWSE_RATINGS = listOf(8.0, 7.0, 6.0)

/** Sort options; label -> chino-api `sort` query value. The labels are
 *  chrome, on chips in the mono face: lowercase. */
val BROWSE_SORTS = listOf(
    "title" to "title",
    "newest added" to "newest",
    "rating" to "rating",
    "year (newest)" to "year",
)

/** The two sorts by how often a title was watched (5.C23), after
 *  [BROWSE_SORTS] where the server offers them (features.most_watched). */
val MOST_WATCHED_SORTS = listOf(
    "most watched by me" to "watched_by_me",
    "most watched here" to "watched_here",
)

/** [sort] is one of [MOST_WATCHED_SORTS]: each card shows its number then,
 *  and a server without them gets "title". */
internal fun isMostWatched(sort: String): Boolean = MOST_WATCHED_SORTS.any { it.second == sort }

/** The number a card shows while such a sort is chosen: a movie's "1 time",
 *  "3 times", "0 times"; a show's, the average per episode, always to one
 *  decimal: "1.5 times", "1.0 times". */
internal fun timesWatchedLabel(times: Double, show: Boolean): String {
    if (!show) {
        val whole = times.roundToInt()
        return if (whole == 1) "1 time" else "$whole times"
    }
    val tenths = (times * 10).roundToInt()
    return "${tenths / 10}.${tenths % 10} times"
}

data class BrowseFilters(
    val genre: String? = null,
    val decade: Decade? = null,
    val ratingMin: Double? = null,
    val sort: String = "title",
)

sealed interface BrowseUiState {
    data object Loading : BrowseUiState
    data class Ready(
        val items: List<Item>,
        val filters: BrowseFilters,
        val genres: List<String>,
        val baseUrl: String,
        val streamToken: String,
        val loadingMore: Boolean,
        val hasMore: Boolean,
        /** The first page for [filters] on its way after a chip changed
         *  them: the page stays - its title and its chips, already as they
         *  now are, with the focus on the chip just pressed - and its grid
         *  says it is loading. */
        val reloading: Boolean = false,
        /** The server offers the sorts by how often watched. */
        val mostWatched: Boolean = false,
    ) : BrowseUiState
    /** What failed, for the error screen: what it says, and the reason. */
    data class Error(val failure: LoadFailure) : BrowseUiState
}

/**
 * Dedicated Movies / Shows browse page backing model. Paged listItems for a
 * single [type] with genre / decade / rating / sort filters, matching the
 * chino-mobile BrowseScreen. Pages by offset through [OffsetPager]; a filter
 * change starts a new pager and cancels the load still running for the old
 * filters, so a late page never lands in the new grid.
 */
class BrowseViewModel(
    private val api: ChinoApi,
    private val streamTokens: StreamTokenManager,
    private val telemetry: Telemetry,
    private val userFlags: UserFlagsRepository,
    private val baseUrl: String,
    /** "movie" or "series" — fixed for the lifetime of this page. */
    private val type: String,
    /** Who is active as the screen opens: the account what a person does on
     *  it goes out under ([RequestAccount]). Blocking, so it is read off the
     *  main thread. */
    openedFor: () -> String?,
    /** What the server offers: the sorts by how often watched among it. */
    private val features: ServerFeatures = ServerFeatures(kept = null, keep = {}) { api.serverConfig().features },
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
    private val _state = MutableStateFlow<BrowseUiState>(BrowseUiState.Loading)
    val state: StateFlow<BrowseUiState> = _state.asStateFlow()

    /** Item ids in the Watchlist — drives the poster's Watchlist bookmark. */
    val savedItems: StateFlow<Set<String>> = userFlags.watchlist

    private var filters = BrowseFilters()
    /** The server offers the sorts by how often watched, as far as known. */
    private var mostWatched = false
    private var genres: List<String> = emptyList()
    private var pager: OffsetPager<Item>? = null
    /** The first-page or next-page load in flight, if any. */
    private var loadJob: Job? = null
    private var token: String = ""

    init {
        telemetry.event("screen_view", extra = mapOf("screen" to "browse", "type" to type))
        viewModelScope.launch {
            genres = runCatching { api.listGenres().genres }.getOrDefault(emptyList())
            reload(filters)
        }
        // Warm the shared lists/memberships cache so the "saved" badge reflects
        // server truth (a no-op when another screen already warmed it).
        viewModelScope.launch { userFlags.warm() }
    }

    fun setFilters(next: BrowseFilters) {
        if (next == filters) return
        filters = next
        reload(next)
    }

    /** Try again after a load that failed. */
    fun retry() {
        reload(filters)
    }

    private fun reload(f: BrowseFilters) {
        loadJob?.cancel()
        // A chip's change keeps the page on the screen, its grid emptied and
        // loading: swapping the page for the loading screen took the pressed
        // chip, and the focus with it, off the screen, and the platform gave
        // the focus to the rail. The first load and a try again, with no page
        // yet, show the loading screen.
        _state.value = (_state.value as? BrowseUiState.Ready)
            ?.copy(items = emptyList(), filters = f, loadingMore = false, hasMore = false, reloading = true)
            ?: BrowseUiState.Loading
        loadJob = viewModelScope.launch {
            // A sort by how often watched is "title" on a server that doesn't
            // offer it (5.C23). Only such a sort waits for the server's word;
            // any other list is asked for at once.
            if (isMostWatched(f.sort)) mostWatched = features.mostWatched() else lookForMostWatched()
            val asked = if (!mostWatched && isMostWatched(f.sort)) f.copy(sort = "title") else f
            filters = asked
            val p = pagerFor(asked)
            pager = p
            // No stream token yet (it could not be had): every load asks again
            // - the first, a chip's and a try again - until one has it, so the
            // posters don't go on being asked without one.
            if (token.isEmpty()) {
                token = runCatching { withContext(Dispatchers.IO) { streamTokens.valid() } }.getOrDefault("")
            }
            try {
                val items = p.next()
                _state.value = BrowseUiState.Ready(
                    items = items,
                    filters = asked,
                    mostWatched = mostWatched,
                    genres = genres,
                    baseUrl = baseUrl,
                    streamToken = token,
                    loadingMore = false,
                    hasMore = p.hasMore,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = BrowseUiState.Error(loadFailureOf(e))
            }
        }
    }

    /** Asks beside the list whether the two sorts are offered, and adds
     *  their chips to the page once the server says so (5.C23): on every
     *  load and each time the page shows, until it does. */
    fun lookForMostWatched() {
        if (mostWatched) return
        viewModelScope.launch {
            if (!features.mostWatched()) return@launch
            mostWatched = true
            val now = _state.value as? BrowseUiState.Ready ?: return@launch
            _state.value = now.copy(mostWatched = true)
        }
    }

    /** A pager over this page's type with [f]'s filters applied. */
    private fun pagerFor(f: BrowseFilters) = OffsetPager(
        pageSize = PAGE_SIZE,
        keyOf = Item::id,
    ) { offset, limit ->
        api.listItems(
            offset = offset.takeIf { it > 0 },
            limit = limit,
            type = type,
            genre = f.genre,
            yearMin = f.decade?.min,
            yearMax = f.decade?.max,
            ratingMin = f.ratingMin,
            sort = f.sort,
        ).items
    }

    /** A card's mark writes not yet answered, and the mark the server last
     *  had: what a write that fails goes back to. */
    private class CardWrites(var confirmed: String?, var pending: Int = 0)

    private val cardWrites = mutableMapOf<String, CardWrites>()

    /** The cards' mark writes go one at a time, in the order pressed. */
    private val writeOrder = Mutex()

    /** Card-action watched toggle (web parity: useWatchedToggle on the card
     *  overflow menu). `markWatched` is the NEXT desired state — true POSTs to
     *  mark, false DELETEs to un-mark — the SAME endpoints the detail eye uses.
     *  Browse is NOT an unwatched-only surface, so the card stays put and just
     *  flips its green ✓ badge: optimistically stamp/clear watched_at on the
     *  matching grid item. A call that fails puts the card's mark back. */
    fun toggleWatched(itemId: String, markWatched: Boolean) {
        telemetry.event(
            "watched_toggle",
            itemId = itemId,
            extra = mapOf("watched" to markWatched.toString(), "surface" to "browse"),
        )
        val current = _state.value as? BrowseUiState.Ready ?: return
        val writes = cardWrites.getOrPut(itemId) { CardWrites(current.items.firstOrNull { it.id == itemId }?.watchedAt) }
        writes.pending++
        val to = if (markWatched) "now" else null
        _state.value = current.copy(
            items = current.items.map {
                if (it.id == itemId) it.copy(watchedAt = to) else it
            },
        )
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
                // next queued mark starts only after this one is on the grid.
                withContext(Dispatchers.Main.immediate) { settleMark(itemId, writes, to, written) }
            }
        }
    }

    /** A mark's answer, on the main thread: a written mark is kept as the card's
     *  confirmed state; once the card's last mark is answered, a failed one puts
     *  the card's mark back as the server had it. */
    private fun settleMark(itemId: String, writes: CardWrites, to: String?, written: Boolean) {
        if (written) writes.confirmed = to
        if (--writes.pending > 0) return
        cardWrites.remove(itemId)
        if (written) return
        val now = _state.value as? BrowseUiState.Ready ?: return
        _state.value = now.copy(items = now.items.map { if (it.id == itemId) it.copy(watchedAt = writes.confirmed) else it })
    }

    fun loadMore() {
        val p = pager ?: return
        if (loadJob?.isActive == true || !p.hasMore) return
        val current = _state.value as? BrowseUiState.Ready ?: return
        _state.value = current.copy(loadingMore = true)
        loadJob = viewModelScope.launch {
            try {
                val more = p.next()
                val now = _state.value as? BrowseUiState.Ready ?: return@launch
                // Appended to what is on screen, not rebuilt from the pager,
                // so a watched toggle made meanwhile keeps its badge.
                _state.value = now.copy(
                    items = now.items + more,
                    hasMore = p.hasMore,
                    loadingMore = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                val now = _state.value as? BrowseUiState.Ready ?: return@launch
                _state.value = now.copy(loadingMore = false, hasMore = false)
            }
        }
    }

    companion object {
        private const val PAGE_SIZE = 48

        fun factory(container: AppContainer, type: String) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                BrowseViewModel(
                    api = container.chinoApi,
                    streamTokens = container.streamTokenManager,
                    telemetry = container.telemetry,
                    userFlags = container.userFlags,
                    baseUrl = container.baseUrl,
                    type = type,
                    openedFor = { container.accountStore.snapshotBlocking().activeAccount?.id },
                    features = container.serverFeatures,
                    appScope = container.appScope,
                ) as T
        }
    }
}

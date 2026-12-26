package cloud.nalet.chino.tv.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.ServerFeatures
import cloud.nalet.chino.tv.data.askForViewingMonths
import cloud.nalet.chino.tv.data.model.oneRowPerFile
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.LoadFailure
import cloud.nalet.chino.tv.data.api.WatchedOnBody
import cloud.nalet.chino.tv.data.api.loadFailureOf
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.ui.detail.Day
import cloud.nalet.chino.tv.ui.detail.MarkOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.TimeZone

/** What a row says when its action failed (section 16.9). */
internal const val CHANGE_DAY_FAILED = "Couldn't change the day."
internal const val DELETE_FAILED = "Couldn't delete the viewing."

/** Viewings asked for at a time within one month (chino-api's default). */
internal const val MONTH_PAGE = 60

/** Titles of "most watched" asked for at a time. */
internal const val RANKED_PAGE = 60

/** Rows of the list of a server without dated viewings, as the released app
 *  asked for it. */
internal const val LISTED_LIMIT = 60

sealed interface HistoryUiState {
    data object Loading : HistoryUiState

    data class Ready(
        /** The choice above the history: its months and counts follow it. */
        val kind: HistoryKind,
        /** The months of the choice, newest first, each with its count from
         *  chino-api and the viewings read of it. */
        val months: List<MonthState>,
        /** The years expanded ("2026") and the months expanded ("2026-11"). */
        val openYears: Set<String>,
        val openMonths: Set<String>,
        /** The months of the choice are being read. */
        val reading: Boolean,
        /** Why the months of the choice couldn't be read; [months] is empty then. */
        val monthsFailure: LoadFailure?,
        /** parent_id -> series title, so an episode leads with its show. */
        val seriesTitles: Map<String, String>,
        val baseUrl: String,
        val streamToken: String,
        /** The viewings (their `viewing_id`) whose day or deletion is being saved (16.C31). */
        val busy: Set<Long> = emptySet(),
        /** viewing_id -> what couldn't be done to it; the row stays as it was. */
        val rowFailures: Map<Long, String> = emptyMap(),
        /** The history of a server without dated viewings, newest first: a
         *  title once, with no months, no choice and nothing to change on a
         *  row. Null where the history is by month. */
        val listed: List<Item>? = null,
    ) : HistoryUiState {
        val years: List<YearGroup> get() = yearsOf(months)
    }

    /** The first read failed: what it says, and the reason. */
    data class Error(val failure: LoadFailure) : HistoryUiState
}

/**
 * Backs the watch history's page of its own (change 16.C29): the months of the
 * history with their counts (`GET /v1/me/viewings/months`), grouped by year,
 * and one month's viewings (`GET /v1/me/viewings`) in pages once the month is
 * expanded, under the choice of all, movies or shows. Both requests carry the
 * device's time zone [zone], so a month's boundary and the day of a viewing
 * are the viewer's.
 *
 * Where the server ranks a history ([features], change 16.C32) "most watched"
 * lists each title once for a period, in the server's order and pages
 * (`GET /v1/me/viewings/most-watched`).
 */
class HistoryViewModel(
    private val api: ChinoApi,
    private val streamTokens: StreamTokenManager,
    private val telemetry: Telemetry,
    private val baseUrl: String,
    /** The device's zone, an IANA id. */
    private val zone: String = TimeZone.getDefault().id,
    /** The current month in that zone, "2026-11". */
    private val currentMonth: () -> String = { monthNow(zone) },
    private val now: () -> Long = System::currentTimeMillis,
    /** What the server offers: whether it keeps dated viewings, and whether
     *  it ranks a history (16.C32). */
    private val features: ServerFeatures = ServerFeatures(
        kept = null,
        keep = {},
        probeViewings = { api.askForViewingMonths() },
    ) { api.serverConfig().features },
) : ViewModel() {
    private val _state = MutableStateFlow<HistoryUiState>(HistoryUiState.Loading)
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    private val _ranking = MutableStateFlow(Ranking())
    val ranking: StateFlow<Ranking> = _ranking.asStateFlow()
    private var rankingJob: Job? = null

    private var token = ""
    private var readJob: Job? = null
    private val pageJobs = HashMap<String, Job>()

    /** Counts the choices made: an answer of an older one is dropped. */
    private var generation = 0
    /** Shows whose title is known, and those being asked for. */
    private val resolved = HashSet<String>()
    private val resolving = HashSet<String>()

    init {
        telemetry.event("screen_view", extra = mapOf("screen" to "history"))
        load()
        // The history by date doesn't wait for this: the two views appear
        // once the server says it ranks one.
        viewModelScope.launch {
            val offered = withContext(Dispatchers.IO) { features.historyMostWatched() }
            _ranking.value = _ranking.value.copy(offered = offered)
        }
    }

    /** By date or most watched (16.C32). */
    fun setView(view: HistoryView) {
        val kind = (_state.value as? HistoryUiState.Ready)?.kind ?: return
        if (_ranking.value.view == view) return
        _ranking.value = _ranking.value.copy(view = view)
        rankFromTop(kind)
    }

    /** The period of "most watched". */
    fun setPeriod(period: HistoryPeriod) {
        val kind = (_state.value as? HistoryUiState.Ready)?.kind ?: return
        if (_ranking.value.period == period) return
        _ranking.value = _ranking.value.copy(period = period)
        rankFromTop(kind)
    }

    /** The focus is near the end of the titles read: the next page. */
    fun loadMoreRanked() {
        if (_ranking.value.failure == null) rankNextPage()
    }

    /** A page of "most watched" couldn't load: ask again. */
    fun retryRanked() = rankNextPage()

    /** "most watched" for the period and [kind] from the top; nothing under
     *  "by date". What was being read, or was read, is of another list. */
    private fun rankFromTop(kind: HistoryKind) {
        rankingJob?.cancel()
        val cur = _ranking.value
        _ranking.value = Ranking(offered = cur.offered, view = cur.view, period = cur.period)
        if (cur.view == HistoryView.MostWatched) rankNextPage(kind)
    }

    private fun rankNextPage(kind: HistoryKind? = (_state.value as? HistoryUiState.Ready)?.kind) {
        val cur = _ranking.value
        if (kind == null || cur.view != HistoryView.MostWatched || cur.loading || !cur.more) return
        _ranking.value = cur.copy(loading = true)
        rankingJob = viewModelScope.launch {
            val page = withContext(Dispatchers.IO) {
                runCatching { api.mostWatchedHistory(cur.period.query, kind.query, zone, RANKED_PAGE, cur.read).items }
                    .onFailure { if (it is CancellationException) throw it }
            }
            val now = _ranking.value
            _ranking.value = page.fold(
                onSuccess = { rows ->
                    now.copy(
                        // A title the ranking moved onto a later page is listed once.
                        items = (now.items + rows).distinctBy { it.id },
                        read = now.read + rows.size,
                        loaded = true, loading = false, failure = null,
                        more = rows.size >= RANKED_PAGE,
                    )
                },
                onFailure = { now.copy(loading = false, failure = loadFailureOf(it)) },
            )
        }
    }

    fun load() {
        _state.value = HistoryUiState.Loading
        read(HistoryKind.All, first = true)
    }

    /** The choice changed: the months and their counts are asked again. */
    fun setKind(kind: HistoryKind) {
        val cur = _state.value as? HistoryUiState.Ready ?: return
        if (cur.kind == kind && cur.monthsFailure == null) return
        if (cur.kind != kind) rankFromTop(kind)
        read(kind, first = false)
    }

    /** The months of the choice failed to load: ask again. */
    fun retryMonths() {
        val cur = _state.value as? HistoryUiState.Ready ?: return
        read(cur.kind, first = false)
    }

    /** OK on a year's heading: it opens or closes. Nothing is asked. */
    fun toggleYear(year: String) {
        val cur = _state.value as? HistoryUiState.Ready ?: return
        _state.value = cur.copy(openYears = cur.openYears.flip(year))
    }

    /** OK on a month's heading: it opens or closes; opened for the first time
     *  it reads its first page. */
    fun toggleMonth(month: String) {
        val cur = _state.value as? HistoryUiState.Ready ?: return
        val opening = month !in cur.openMonths
        _state.value = cur.copy(openMonths = cur.openMonths.flip(month))
        if (opening && cur.months.firstOrNull { it.month == month }?.loaded == false) loadPage(month)
    }

    /** The focus is near the end of the rows of an open month: its next page. */
    fun loadMore(month: String) {
        val cur = _state.value as? HistoryUiState.Ready ?: return
        val m = cur.months.firstOrNull { it.month == month } ?: return
        if (month !in cur.openMonths || !m.loaded || m.failure != null) return
        loadPage(month)
    }

    /** A month couldn't load: ask again for that month only. */
    fun retryMonth(month: String) = loadPage(month)

    private fun <T> Set<T>.flip(v: T): Set<T> = if (v in this) this - v else this + v

    /** Today where the TV is: the last day a viewing can be moved to. */
    fun today(): Day {
        val c = Calendar.getInstance(TimeZone.getTimeZone(zone)).apply { timeInMillis = now() }
        return Day(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    /**
     * Moves the viewing [viewingId] to [day] (16.C31), waiting for the
     * answer: the row is busy meanwhile, the server can refuse a later day
     * ([MarkOutcome.InFuture], nothing else changes) and the page is read
     * again once it took it. A viewing that is gone already (404) is a page
     * to read again. Any other failure leaves the row as it was, with its line.
     */
    suspend fun changeDay(viewingId: Long, day: Day): MarkOutcome {
        if (!begin(viewingId)) return MarkOutcome.Failed
        return try {
            withContext(Dispatchers.IO) { api.patchViewing(viewingId, zone, WatchedOnBody(day.toString())) }
            finish(viewingId, null)
            MarkOutcome.Done
        } catch (e: CancellationException) {
            throw e
        } catch (e: retrofit2.HttpException) {
            val body = runCatching { e.response()?.errorBody()?.string() }.getOrNull().orEmpty()
            when {
                e.code() == 400 && "watched_on_in_future" in body -> {
                    end(viewingId, null)
                    MarkOutcome.InFuture
                }
                e.code() == 404 -> { finish(viewingId, null); MarkOutcome.Done }
                else -> { end(viewingId, CHANGE_DAY_FAILED); MarkOutcome.Failed }
            }
        } catch (e: Exception) {
            end(viewingId, CHANGE_DAY_FAILED)
            MarkOutcome.Failed
        }
    }

    /** Deletes the viewing [viewingId] (16.C31), after the question. As
     *  [changeDay]: busy meanwhile, 404 is gone (read again), a failure keeps
     *  the row with its line. True when it is gone. */
    suspend fun delete(viewingId: Long): Boolean {
        if (!begin(viewingId)) return false
        return try {
            withContext(Dispatchers.IO) { api.deleteViewing(viewingId) }
            finish(viewingId, null)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: retrofit2.HttpException) {
            if (e.code() == 404) { finish(viewingId, null); true }
            else { end(viewingId, DELETE_FAILED); false }
        } catch (e: Exception) {
            end(viewingId, DELETE_FAILED)
            false
        }
    }

    /** The row's action starts: busy, its old line gone. False if it was busy. */
    private fun begin(viewingId: Long): Boolean {
        val cur = _state.value as? HistoryUiState.Ready ?: return false
        if (viewingId in cur.busy) return false
        _state.value = cur.copy(busy = cur.busy + viewingId, rowFailures = cur.rowFailures - viewingId)
        return true
    }

    /** The action ended without a change: not busy, with [failure] if any. */
    private fun end(viewingId: Long, failure: String?) {
        val cur = _state.value as? HistoryUiState.Ready ?: return
        _state.value = cur.copy(
            busy = cur.busy - viewingId,
            rowFailures = if (failure == null) cur.rowFailures else cur.rowFailures + (viewingId to failure),
        )
    }

    /** The server changed the history: the months and their counts and the
     *  rows of the open months are read again, the page keeping what is open. */
    private fun finish(viewingId: Long, failure: String?) {
        end(viewingId, failure)
        val cur = _state.value as? HistoryUiState.Ready ?: return
        read(cur.kind, first = false, keep = true)
    }

    private fun read(kind: HistoryKind, first: Boolean, keep: Boolean = false) {
        readJob?.cancel()
        pageJobs.values.forEach { it.cancel() }
        pageJobs.clear()
        val gen = ++generation
        readJob = viewModelScope.launch {
            if (first) {
                token = withContext(Dispatchers.IO) {
                    runCatching { streamTokens.valid() }.getOrDefault("")
                }
                // By month only where the server keeps dated viewings; not
                // known is the page's error, and "try again" asks again.
                val dated = withContext(Dispatchers.IO) {
                    runCatching { features.datedViewings() }
                        .onFailure { if (it is CancellationException) throw it }
                }.getOrElse { e ->
                    _state.value = HistoryUiState.Error(loadFailureOf(e))
                    return@launch
                }
                if (!dated) {
                    readList()
                    return@launch
                }
            }
            (_state.value as? HistoryUiState.Ready)?.takeIf { !keep }?.let {
                _state.value = it.copy(
                    kind = kind, months = emptyList(), openYears = emptySet(), openMonths = emptySet(),
                    monthsFailure = null, reading = true,
                )
            }
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    api.viewingMonths(kind.query, zone).months
                        .filter { it.count > 0 }
                        .map { MonthState(it.month, it.count) }
                }.onFailure { if (it is CancellationException) throw it }
            }
            if (gen != generation) return@launch
            val months = loaded.getOrElse { e ->
                val failure = loadFailureOf(e)
                val cur = _state.value as? HistoryUiState.Ready
                _state.value = if (cur == null) HistoryUiState.Error(failure)
                else cur.copy(monthsFailure = failure, reading = false)
                return@launch
            }
            val cur = _state.value as? HistoryUiState.Ready
            // Read again after a change: what was open stays open.
            val opening = if (keep && cur != null) {
                Opening(
                    cur.openYears.filter { y -> months.any { yearOf(it.month) == y } }.toSet(),
                    cur.openMonths.filter { m -> months.any { it.month == m } }.toSet(),
                )
            } else openingOf(months, currentMonth())
            _state.value = HistoryUiState.Ready(
                kind = kind,
                months = months,
                openYears = opening.years,
                openMonths = opening.months,
                reading = false,
                monthsFailure = null,
                seriesTitles = cur?.seriesTitles.orEmpty(),
                baseUrl = baseUrl,
                streamToken = token,
                busy = cur?.busy.orEmpty(),
                rowFailures = cur?.rowFailures.orEmpty(),
            )
            opening.months.forEach { loadPage(it) }
        }
    }

    /** The history of a server without dated viewings (`GET /v1/me/watched`),
     *  one row for a file that holds several episodes. */
    private suspend fun readList() {
        val items = withContext(Dispatchers.IO) {
            runCatching { api.watched(limit = LISTED_LIMIT).items }
                .onFailure { if (it is CancellationException) throw it }
        }.getOrElse { e ->
            _state.value = HistoryUiState.Error(loadFailureOf(e))
            return
        }
        _state.value = HistoryUiState.Ready(
            kind = HistoryKind.All,
            months = emptyList(),
            openYears = emptySet(),
            openMonths = emptySet(),
            reading = false,
            monthsFailure = null,
            seriesTitles = emptyMap(),
            baseUrl = baseUrl,
            streamToken = token,
            listed = oneRowPerFile(items),
        )
        resolveSeriesTitles(items)
    }

    private fun update(month: String, change: (MonthState) -> MonthState) {
        val cur = _state.value as? HistoryUiState.Ready ?: return
        _state.value = cur.copy(months = cur.months.map { if (it.month == month) change(it) else it })
    }

    private fun loadPage(month: String) {
        val cur = _state.value as? HistoryUiState.Ready ?: return
        val m = cur.months.firstOrNull { it.month == month } ?: return
        if (m.loading || !m.more) return
        val gen = generation
        val kind = cur.kind
        val offset = m.items.size
        // A failure stays shown while the retry runs, so its button keeps the focus.
        update(month) { it.copy(loading = true) }
        pageJobs[month] = viewModelScope.launch {
            val page = withContext(Dispatchers.IO) {
                runCatching { api.viewings(month, kind.query, zone, MONTH_PAGE, offset).items }
                    .onFailure { if (it is CancellationException) throw it }
            }
            // The choice changed meanwhile: this answer is of the old one.
            if (gen != generation) return@launch
            page.fold(
                onSuccess = { rows ->
                    update(month) {
                        it.copy(
                            items = it.items + rows, loaded = true, loading = false,
                            more = rows.size >= MONTH_PAGE && it.items.size + rows.size < it.count,
                            failure = null,
                        )
                    }
                    resolveSeriesTitles(rows)
                },
                onFailure = { e -> update(month) { it.copy(loading = false, failure = loadFailureOf(e)) } },
            )
        }
    }

    /** Resolve the show of each episode row - deduped, in parallel, each fetch
     *  individually fallible; the rows are on screen already. */
    private suspend fun resolveSeriesTitles(items: List<Item>) {
        val parentIds = items
            .filter { it.kind == "episode" }
            .mapNotNull { it.parentId }
            .distinct()
            .filter { it !in resolved && resolving.add(it) }
        if (parentIds.isEmpty()) return
        val titles = try {
            withContext(Dispatchers.IO) {
                coroutineScope {
                    parentIds.map { pid ->
                        async { runCatching { api.getItem(pid) }.getOrNull()?.let { pid to it.title } }
                    }.awaitAll().filterNotNull().toMap()
                }
            }
        } finally {
            // Known once answered; one that failed or was cancelled is asked
            // again with the next page that needs it.
            resolving.removeAll(parentIds.toSet())
        }
        resolved += titles.keys
        val cur = _state.value as? HistoryUiState.Ready ?: return
        _state.value = cur.copy(seriesTitles = cur.seriesTitles + titles)
    }

    companion object {
        fun factory(container: AppContainer) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                HistoryViewModel(
                    api = container.chinoApi,
                    streamTokens = container.streamTokenManager,
                    telemetry = container.telemetry,
                    baseUrl = container.baseUrl,
                    features = container.serverFeatures,
                ) as T
        }
    }
}

/** The current month of the zone [zone], "2026-11". */
internal fun monthNow(zone: String): String {
    val c = Calendar.getInstance(TimeZone.getTimeZone(zone))
    return "%04d-%02d".format(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1)
}

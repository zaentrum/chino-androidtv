package cloud.nalet.chino.tv.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cloud.nalet.chino.tv.data.AppContainer
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.LoadFailure
import cloud.nalet.chino.tv.data.api.loadFailureOf
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.telemetry.Telemetry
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

/** Viewings asked for at a time within one month (chino-api's default). */
internal const val MONTH_PAGE = 60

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
) : ViewModel() {
    private val _state = MutableStateFlow<HistoryUiState>(HistoryUiState.Loading)
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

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
    }

    fun load() {
        _state.value = HistoryUiState.Loading
        read(HistoryKind.All, first = true)
    }

    /** The choice changed: the months and their counts are asked again. */
    fun setKind(kind: HistoryKind) {
        val cur = _state.value as? HistoryUiState.Ready ?: return
        if (cur.kind == kind && cur.monthsFailure == null) return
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

    private fun read(kind: HistoryKind, first: Boolean) {
        readJob?.cancel()
        pageJobs.values.forEach { it.cancel() }
        pageJobs.clear()
        val gen = ++generation
        readJob = viewModelScope.launch {
            if (first) {
                token = withContext(Dispatchers.IO) {
                    runCatching { streamTokens.valid() }.getOrDefault("")
                }
            }
            (_state.value as? HistoryUiState.Ready)?.let {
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
            val opening = openingOf(months, currentMonth())
            val cur = _state.value as? HistoryUiState.Ready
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
            )
            opening.months.forEach { loadPage(it) }
        }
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
                ) as T
        }
    }
}

/** The current month of the zone [zone], "2026-11". */
internal fun monthNow(zone: String): String {
    val c = Calendar.getInstance(TimeZone.getTimeZone(zone))
    return "%04d-%02d".format(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1)
}

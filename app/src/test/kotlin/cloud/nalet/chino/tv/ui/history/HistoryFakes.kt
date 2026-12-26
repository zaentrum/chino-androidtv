package cloud.nalet.chino.tv.ui.history

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.ServerConfigResponse
import kotlinx.serialization.json.Json
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.api.WatchedOnBody
import okhttp3.ResponseBody.Companion.toResponseBody
import cloud.nalet.chino.tv.data.api.ViewingMonth
import cloud.nalet.chino.tv.data.api.ViewingMonths
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import kotlinx.coroutines.job
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch

/**
 * chino-api's two answers of change 16.C29, faked in the shape of the
 * contract: `GET /me/viewings/months?kind=&tz=` and
 * `GET /me/viewings?month=&kind=&tz=&limit=&offset=`; and 16.C32's
 * `GET /me/viewings/most-watched` with its /api/config feature, both as the
 * JSON chino-api writes. Made-up titles only.
 */
class FakeHistoryServer {
    /** kind -> the months, newest first. */
    val months = mutableMapOf(
        "all" to listOf(
            ViewingMonth("2026-11", 3), ViewingMonth("2026-10", 2),
            ViewingMonth("2026-03", 1), ViewingMonth("2025-12", 4),
        ),
        "movies" to listOf(ViewingMonth("2026-11", 1), ViewingMonth("2025-12", 1)),
        "shows" to emptyList(),
    )

    /** "kind month" -> the viewings of that month, newest first. */
    val rows = mutableMapOf<String, List<Item>>(
        "all 2026-11" to listOf(
            row("m3", "movie", "2026-11-20T10:00:00+01:00"),
            row("e2", "episode", "2026-11-10T10:00:00+01:00"),
            row("m3", "movie", "2026-11-02T00:30:00+01:00"),
        ),
        "all 2026-10" to listOf(row("m2", "movie", "2026-10-30T10:00:00+01:00"), row("e1", "episode", "2026-10-03T10:00:00+01:00")),
        "all 2026-03" to listOf(row("m1", "movie", "2026-03-09T10:00:00+01:00")),
        "all 2025-12" to listOf(
            row("m4", "movie", "2025-12-24T10:00:00+01:00"), row("m4", "movie", "2025-12-12T10:00:00+01:00"),
            row("m5", "movie", "2025-12-05T10:00:00+01:00"), row("m6", "movie", "2025-12-01T10:00:00+01:00"),
        ),
        "movies 2026-11" to listOf(row("m3", "movie", "2026-11-20T10:00:00+01:00")),
        "movies 2025-12" to listOf(row("m4", "movie", "2025-12-24T10:00:00+01:00")),
    )

    /** Every request as made: "months all Europe/Zurich", "viewings all 2026-11 Europe/Zurich 60 0". */
    val asked = CopyOnWriteArrayList<String>()

    /** features.history_most_watched of /api/config (16.C32). */
    @Volatile var ranks = false

    /** /api/config is answered once this is counted down. */
    @Volatile var configHold: CountDownLatch? = null

    /** The titles of "most watched", as JSON, in the server's order. */
    @Volatile var ranking = emptyList<String>()

    /** A period with nothing in it. */
    @Volatile var emptyPeriod: String? = null

    /** The pages of "most watched" from this offset on fail, while set. */
    @Volatile var failRankedFrom: Int? = null

    fun ranked(id: String, type: String, title: String, times: String, last: String) =
        """{"id":"$id","type":"$type","title":"$title","year":2019,"times_watched":$times,"last_watched_at":"$last"}"""

    private val json = Json { ignoreUnknownKeys = true }

    /** Months whose viewings fail once. */
    @Volatile var failMonth: String? = null

    /** The months of the movies are held until this is counted down. */
    @Volatile var movieHold: CountDownLatch? = null

    /** The next this-many getItem calls fail. */
    @Volatile var itemFailures = 0

    private var nextViewing = 100L

    /** A viewing of the history: its own `viewing_id` beside the title's id (16.C31). */
    fun row(id: String, kind: String, at: String) =
        Item(
            id = id, title = "Title $id", kind = kind, watchedAt = at, year = 2001,
            parentId = if (kind == "episode") "show" else null, viewingId = nextViewing++,
        )

    /** Every change as sent (16.C31): "PATCH 101 tz=Europe/Zurich on=2026-10-12", "DELETE 101". */
    val writes = CopyOnWriteArrayList<String>()

    /** What the next change answers instead of taking it: an exception, once. */
    @Volatile var failWrite: Throwable? = null

    /** The next change is held until this is counted down. */
    @Volatile var writeHold: CountDownLatch? = null

    /** Counted down once a held change has arrived. */
    @Volatile var writeArrived = CountDownLatch(1)

    /** The viewing with this id as it is now, or null if it is gone. */
    fun viewing(viewingId: Long): Item? = rows.values.flatten().firstOrNull { it.viewingId == viewingId }

    private fun applyWrite(viewingId: Long, newDay: String?) {
        writeArrived.countDown()
        writeHold?.await()
        failWrite?.let { failWrite = null; throw it }
        val old = viewing(viewingId) ?: throw retrofit2.HttpException(
            retrofit2.Response.error<Unit>(404, "".toResponseBody(null)),
        )
        for (k in rows.keys.toList()) rows[k] = rows.getValue(k).filter { it.viewingId != viewingId }
        if (newDay != null) {
            // The day at noon of the zone; the offset is the zone's in the fake.
            val moved = old.copy(watchedAt = "${newDay}T12:00:00+01:00")
            val month = newDay.take(7)
            val kinds = listOf("all", if (old.kind == "episode") "shows" else "movies")
            for (k in kinds) {
                rows["$k $month"] = ((rows["$k $month"].orEmpty()) + moved).sortedByDescending { it.watchedAt }
            }
        }
        for (kind in months.keys.toList()) {
            months[kind] = rows.filterKeys { it.startsWith("$kind ") && rows.getValue(it).isNotEmpty() }
                .map { (k, v) -> ViewingMonth(k.substringAfter(' '), v.size) }
                .sortedByDescending { it.month }
        }
    }

    /** A server without dated viewings: no /me/viewings routes. */
    @Volatile var older = false

    /** While set, the server can't be reached ([java.io.IOException]) or
     *  answers with this status, for the months alone. */
    @Volatile var down: Throwable? = null

    /** `GET /me/watched` of a server: each title once with its mark. */
    @Volatile var watched = emptyList<Item>()

    /** The next this-many asks for [watched] fail. */
    @Volatile var watchedFailures = 0

    /** The asks of whether the server has the months' route, in UTC. */
    val probes = java.util.concurrent.atomic.AtomicInteger()

    private fun status(code: Int) = retrofit2.HttpException(retrofit2.Response.error<Unit>(code, "".toResponseBody(null)))

    val api: ChinoApi = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        when (method.name) {
            "watched" -> {
                asked += "watched ${args!![0]}"
                if (watchedFailures-- > 0) throw status(500)
                ItemsPage(watched)
            }
            "viewingMonths" -> {
                val kind = args!![0] as String
                if (args[1] == "UTC") probes.incrementAndGet()
                down?.let { throw it }
                if (older) throw status(404)
                if (args[1] == "UTC") return@newProxyInstance ViewingMonths()
                asked += "months $kind ${args[1]}"
                if (kind == "movies") movieHold?.await()
                ViewingMonths(months.getValue(kind))
            }
            "viewings" -> {
                // viewings(month, kind, tz, limit, offset)
                val month = args!![0] as String
                val kind = args[1] as String
                asked += "viewings $kind $month ${args[2]} ${args[3]} ${args[4]}"
                if (failMonth == month) {
                    failMonth = null
                    throw java.io.IOException("the server can't be reached")
                }
                val all = rows["$kind $month"].orEmpty()
                val offset = args[4] as Int
                val limit = args[3] as Int
                ItemsPage(all.drop(offset).take(limit))
            }
            "patchViewing" -> {
                val body = args!![2] as WatchedOnBody
                writes += "PATCH ${args[0]} tz=${args[1]} on=${body.watchedOn}"
                applyWrite(args[0] as Long, body.watchedOn)
                Unit
            }
            "deleteViewing" -> {
                writes += "DELETE ${args!![0]}"
                applyWrite(args[0] as Long, null)
                Unit
            }
            "getItem" -> if (itemFailures-- > 0) throw java.io.IOException("no show") else row("show", "series", "2026-01-01T00:00:00+01:00").copy(title = "Show")
            "serverConfig" -> {
                configHold?.await()
                json.decodeFromString<ServerConfigResponse>("""{"features":{"history_most_watched":$ranks}}""")
            }
            "mostWatchedHistory" -> {
                // mostWatchedHistory(period, kind, tz, limit, offset)
                val offset = args!![4] as Int
                asked += "ranked ${args[0]} ${args[1]} ${args[2]} ${args[3]} $offset"
                if (failRankedFrom.let { it != null && offset >= it }) throw java.io.IOException("the server can't be reached")
                val all = if (args[0] == emptyPeriod) emptyList() else ranking
                ItemsPage(all.drop(offset).take(args[3] as Int).map { json.decodeFromString<Item>(it) })
            }
            "mintStreamToken" -> StreamTokenResponse(token = "t")
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw java.io.IOException("not asked here")
        }
    } as ChinoApi

    fun viewModel(
        zone: String = "Europe/Zurich",
        now: String = "2026-11",
        /** 2026-12-17 12:00 in Zurich. */
        clock: Long = 1_797_505_200_000L,
    ): HistoryViewModel {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        return HistoryViewModel(
            api = api,
            streamTokens = StreamTokenManager(api) { ActiveChoice("viewer", 0) },
            telemetry = Telemetry(ctx) { null },
            baseUrl = "https://media.test/api",
            zone = zone,
            currentMonth = { now },
            now = { clock },
        )
    }
}

fun await(vm: HistoryViewModel, until: (HistoryUiState.Ready) -> Boolean): HistoryUiState.Ready {
    repeat(2_000_000) {
        shadowOf(Looper.getMainLooper()).idle()
        (vm.state.value as? HistoryUiState.Ready)?.let { if (until(it)) return it }
        // Let the answers on the IO threads arrive; no fixed wait.
        Thread.yield()
    }
    error("never got there; state is ${vm.state.value}")
}

/**
 * The app has no work left: every answer it asked for is handled. A request
 * the fake server has counted may still be on its way through the app.
 */
fun HistoryViewModel.atRest() = viewModelScope.coroutineContext.job.children.none()

fun HistoryUiState.Ready.loaded() = months.filter { it.loaded }.map { it.month }

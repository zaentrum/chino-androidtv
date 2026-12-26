package cloud.nalet.chino.tv.ui.detail

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.UserFlagsRepository
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.ContinueWatchingResponse
import cloud.nalet.chino.tv.data.api.Episode
import cloud.nalet.chino.tv.data.api.NextEpisodeResponse
import cloud.nalet.chino.tv.data.api.ProgressResponse
import cloud.nalet.chino.tv.data.api.Season
import cloud.nalet.chino.tv.data.api.SeriesEpisodes
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import retrofit2.HttpException
import retrofit2.Response
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.startCoroutineUninterceptedOrReturn

/**
 * A mark on an episode row that chino-api refuses is taken back, as the
 * show's own is (change 6.C28): the row shows what the server has. The
 * titles are invented.
 */
@RunWith(RobolectricTestRunner::class)
class RefusedRowMark6C28Test {
    /** The episodes' marks as the server has them, by id. */
    private val marks = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The writes answered 502, counted from 1; nothing of them is written. */
    private var refused = emptySet<Int>()

    private var writes = 0

    /** While set, a write is answered only once it completes. */
    private var holdWrites: CompletableDeferred<Unit>? = null

    /** Writes held one by one, by the order they were asked in, from 1. */
    private val holdWrite = mutableMapOf<Int, CompletableDeferred<Unit>>()
    private var asked = 0

    /** What was written, in the order the server took it. */
    private val written = mutableListOf<String>()

    /** The reads of the episode list asked for, and the one held. */
    private var episodeReads = 0
    private var holdEpisodeRead = 0
    private val heldEpisodes = CompletableDeferred<Unit>()

    /** [answer] once [gate] is open, as a suspending call answers. */
    @Suppress("UNCHECKED_CAST")
    private fun later(gate: CompletableDeferred<Unit>, args: Array<Any?>, answer: () -> Any): Any? {
        val call: suspend () -> Any = {
            gate.await()
            answer()
        }
        return call.startCoroutineUninterceptedOrReturn(args.last() as Continuation<Any>)
    }

    /** A show's write marks its episodes, an episode's that one. */
    private fun write(id: String, on: Boolean) {
        if (++writes in refused) throw HttpException(Response.error<Unit>(502, "".toResponseBody(null)))
        written += if (on) "mark $id" else "unmark $id"
        for (e in if (id == "s1") listOf("e1", "e2") else listOf(id)) {
            if (on) marks[e] = WRITTEN else marks.remove(e)
        }
    }

    private fun episodes() = SeriesEpisodes(
        listOf(
            Season(
                1,
                (1..2).map { n ->
                    Episode(id = "e$n", title = "Part", seasonNumber = 1, episodeNumber = n, parentId = "s1", watchedAt = marks["e$n"])
                },
            ),
        ),
    )

    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        when (method.name) {
            "getItem" -> Item(id = "s1", title = "Paper Station", kind = "series")
            "getProgress" -> ProgressResponse(positionSec = 0)
            "similar" -> ItemsPage()
            "seriesEpisodes" -> {
                val answer = episodes()
                if (++episodeReads == holdEpisodeRead) later(heldEpisodes, args) { answer } else answer
            }
            "continueWatching" -> ContinueWatchingResponse(emptyList())
            "nextEpisode" -> NextEpisodeResponse()
            "mintStreamToken" -> StreamTokenResponse(token = "t")
            // The server keeps dated viewings, and so marks a show whole.
            "viewingMonths" -> cloud.nalet.chino.tv.data.api.ViewingMonths()
            "postWatched", "postWatchedOn", "deleteWatched" -> {
                val id = args[0] as String
                val on = method.name != "deleteWatched"
                val gate = holdWrite[++asked] ?: holdWrites
                if (gate != null) later(gate, args) { write(id, on) } else write(id, on)
            }
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw java.io.IOException("not asked here")
        }
    } as ChinoApi

    private fun eventually(check: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (check()) return
            check(System.currentTimeMillis() < until) { "never got there" }
            Thread.sleep(10)
        }
    }

    private fun titlePage(): DetailViewModel {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = DetailViewModel(
            api = api,
            streamTokens = StreamTokenManager(api) { ActiveChoice("viewer", 0) },
            userFlags = UserFlagsRepository(api, activeChanges = { 0 }) { ActiveChoice("viewer", 0) },
            openedFor = { "viewer" },
            telemetry = Telemetry(ctx) { null },
            baseUrl = "https://media.test/api",
            itemId = "s1",
            playCaps = { throw IllegalStateException("no caps here") },
        )
        eventually { vm.state.value is DetailUiState.Ready }
        return vm
    }

    private fun DetailViewModel.ready() = state.value as DetailUiState.Ready
    private fun DetailViewModel.rows() = ready().seasons.flatMap { it.episodes }.map { it.watchedAt }

    private fun hold() = CompletableDeferred<Unit>().also { holdWrites = it }

    /** Answers the held writes, [count] in all by then. */
    private fun answer(gate: CompletableDeferred<Unit>, count: Int) {
        holdWrites = null
        gate.complete(Unit)
        eventually { writes == count }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `6C28 a row's mark that gets a 502 is taken back`() {
        refused = setOf(1)
        val vm = titlePage()
        val gate = hold()
        vm.toggleEpisodeWatched(listOf("e1"), true)
        assertEquals(listOf("now", null), vm.rows())
        answer(gate, 1)
        assertEquals(listOf(null, null), vm.rows())
    }

    @Test
    fun `6C28 a row's unmark that gets a 502 stays marked as it was`() {
        marks["e1"] = BEFORE
        refused = setOf(1)
        val vm = titlePage()
        val gate = hold()
        vm.toggleEpisodeWatched(listOf("e1"), false)
        assertEquals(listOf(null, null), vm.rows())
        answer(gate, 1)
        assertEquals(listOf(BEFORE, null), vm.rows())
    }

    @Test
    fun `6C28 a file of several episodes is taken back whole`() {
        marks["e2"] = BEFORE
        refused = setOf(1)
        val vm = titlePage()
        vm.toggleEpisodeWatched(listOf("e1", "e2"), true)
        eventually { writes == 1 && vm.rows() == listOf(null, BEFORE) }
    }

    @Test
    fun `6C28 two quick presses on a row, both refused, leave it as it was`() {
        refused = setOf(1, 2)
        val vm = titlePage()
        val gate = hold()
        vm.toggleEpisodeWatched(listOf("e1"), true)
        vm.toggleEpisodeWatched(listOf("e1"), false)
        answer(gate, 2)
        assertEquals(listOf(null, null), vm.rows())
    }

    @Test
    fun `6C28 a refused second press leaves what the first one wrote`() {
        refused = setOf(2)
        val vm = titlePage()
        val gate = hold()
        vm.toggleEpisodeWatched(listOf("e1"), true)
        vm.toggleEpisodeWatched(listOf("e1"), false)
        answer(gate, 2)
        assertEquals(listOf("now", null), vm.rows())
    }

    @Test
    fun `6C28 a refused row does not take another row's mark back`() {
        refused = setOf(1)
        val vm = titlePage()
        val gate = hold()
        vm.toggleEpisodeWatched(listOf("e1"), true)
        vm.toggleEpisodeWatched(listOf("e2"), true)
        answer(gate, 2)
        assertEquals(listOf(null, "now"), vm.rows())
    }

    @Test
    fun `6C28 a row refused while the show's mark is on its way goes back to the show's`() {
        marks["e1"] = BEFORE
        refused = setOf(2)
        val vm = titlePage()
        val show = CompletableDeferred<Unit>().also { holdWrite[1] = it }
        val row = CompletableDeferred<Unit>().also { holdWrite[2] = it }
        // The read the show's mark asks for is not answered: what the rows
        // show is what the writes came to.
        holdEpisodeRead = episodeReads + 1
        vm.toggleWatched()
        vm.toggleEpisodeWatched(listOf("e1"), false)
        show.complete(Unit)
        eventually { vm.rows()[1] != null }
        assertEquals(listOf(null, "now"), vm.rows())
        row.complete(Unit)
        eventually { writes == 2 }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("now", "now"), vm.rows())
        heldEpisodes.complete(Unit)
    }

    @Test
    fun `6C28 a read answered while a row's write is on its way leaves the row pressed`() {
        refused = setOf(1)
        val vm = titlePage()
        val gate = hold()
        vm.toggleEpisodeWatched(listOf("e1"), true)
        // Marked from another device meanwhile; the second row shows the read.
        marks["e1"] = BEFORE
        marks["e2"] = BEFORE
        vm.onScreenResumed()
        vm.onScreenResumed()
        eventually { vm.rows()[1] == BEFORE }
        assertEquals(listOf("now", BEFORE), vm.rows())
        marks.remove("e1")
        answer(gate, 1)
        assertEquals(listOf(BEFORE, BEFORE), vm.rows())
    }

    @Test
    fun `6C28 a row pressed behind a slow write is sent though the page is left`() {
        val vm = titlePage()
        val gate = hold()
        vm.toggleEpisodeWatched(listOf("e1"), true)
        vm.toggleEpisodeWatched(listOf("e2"), true)
        vm.viewModelScope.cancel()
        gate.complete(Unit)
        eventually { written.size == 2 }
        assertEquals(listOf("mark e1", "mark e2"), written)
    }

    @Test
    fun `6C28 the show's mark pressed behind a slow row write is sent though the page is left`() {
        val vm = titlePage()
        val gate = hold()
        vm.toggleEpisodeWatched(listOf("e1"), true)
        vm.toggleWatched()
        vm.viewModelScope.cancel()
        gate.complete(Unit)
        eventually { written.size == 2 }
        assertEquals(listOf("mark e1", "mark s1"), written)
    }

    @Test
    fun `6C28 a row's chosen day behind a slow write is sent though the question is closed`() {
        val vm = titlePage()
        val gate = hold()
        vm.toggleEpisodeWatched(listOf("e1"), true)
        val question = MainScope()
        question.launch(Dispatchers.Main.immediate) { vm.markWatchedOn(listOf("e2"), Day(2026, 10, 1)) }
        question.cancel()
        gate.complete(Unit)
        eventually { written.size == 2 }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("mark e1", "mark e2"), written)
        assertEquals(listOf("now", "now"), vm.rows().map { it?.let { "now" } })
    }

    @Test
    fun `6C28 a row unmarked while the show's mark is on its way stays unmarked`() {
        marks["e1"] = BEFORE
        val vm = titlePage()
        val gate = hold()
        vm.toggleWatched()
        vm.toggleEpisodeWatched(listOf("e1"), false)
        answer(gate, 2)
        eventually { vm.rows() == listOf(null, WRITTEN) }
    }

    @Test
    fun `6C28 a read older than a row's mark does not take it off`() {
        val vm = titlePage()
        holdEpisodeRead = episodeReads + 1
        vm.onScreenResumed()
        vm.onScreenResumed()
        eventually { episodeReads == holdEpisodeRead }
        vm.toggleEpisodeWatched(listOf("e1"), true)
        eventually { writes == 1 }
        heldEpisodes.complete(Unit)
        eventually { vm.rows() == listOf(WRITTEN, null) }
        assertEquals(listOf(WRITTEN, null), vm.rows())
    }

    @Test
    fun `6C28 nothing goes on for a day question closed while its mark waits`() {
        val vm = titlePage()
        val gate = hold()
        vm.toggleEpisodeWatched(listOf("e1"), true)
        var wentOn = 0
        val questions = MainScope()
        // As the page does: what follows the answer closes the question.
        val answers = listOf(listOf("e2"), null).map { ids ->
            questions.launch(Dispatchers.Main.immediate) {
                vm.markWatchedOn(ids, Day(2026, 10, 1))
                wentOn++
            }
        }
        questions.cancel()
        gate.complete(Unit)
        eventually { answers.all { it.isCompleted } }
        assertEquals(listOf("mark e1", "mark e2", "mark s1"), written)
        assertEquals(0, wentOn)
    }

    private companion object {
        const val BEFORE = "2026-10-01T20:00:00Z"
        const val WRITTEN = "2026-10-02T20:00:00Z"
    }
}

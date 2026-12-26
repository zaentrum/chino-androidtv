package cloud.nalet.chino.tv.ui.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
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
import cloud.nalet.chino.tv.data.api.ViewingMonths
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import kotlinx.coroutines.CompletableDeferred
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import retrofit2.HttpException
import retrofit2.Response
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.startCoroutineUninterceptedOrReturn

/**
 * Marking on a server without dated viewings, and on one not heard yet: a
 * press marks at once, as the released app does, "mark again" is not offered,
 * and a show's mark ticks no episode row the server leaves unmarked. Nothing
 * here runs on a TV: the focus is Robolectric's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class OlderServerMarkTest {
    @get:Rule val compose = createComposeRule()

    /** What the months' route answers: null answers it, as a newer server. */
    @Volatile private var months: Throwable? = status(404)

    /** The server's marks: the ids marked now. A write marks its id alone, as
     *  a server without dated viewings does a show. */
    private val marked = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val sent = CopyOnWriteArrayList<String>()

    /** The reads of the episode list after the first are held on this. */
    @Volatile private var holdReads: CompletableDeferred<Unit>? = null

    private fun status(code: Int) = HttpException(Response.error<Unit>(code, "".toResponseBody(null)))

    private fun at(id: String) = if (id in marked) "2026-10-01T20:00:00Z" else null

    private fun episodes() = SeriesEpisodes(
        listOf(
            Season(
                1,
                (1..2).map { n ->
                    Episode(id = "e$n", title = "Part $n", seasonNumber = 1, episodeNumber = n, parentId = "s1", watchedAt = at("e$n"))
                },
            ),
        ),
    )

    @Suppress("UNCHECKED_CAST")
    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        when (method.name) {
            "getItem" -> if (args[0] == "m1") {
                Item(id = "m1", title = "Quiet Orchard", kind = "movie", watchedAt = at("m1"))
            } else {
                Item(id = "s1", title = "Paper Station", kind = "series", watchedAt = at("s1"))
            }
            "getProgress" -> ProgressResponse(positionSec = 0)
            "similar" -> ItemsPage()
            "seriesEpisodes" -> {
                val gate = holdReads
                if (gate == null) {
                    episodes()
                } else {
                    val call: suspend () -> Any = { gate.await(); episodes() }
                    call.startCoroutineUninterceptedOrReturn(args.last() as Continuation<Any>)
                }
            }
            "continueWatching" -> ContinueWatchingResponse(emptyList())
            "nextEpisode" -> NextEpisodeResponse()
            "mintStreamToken" -> StreamTokenResponse(token = "t")
            "viewingMonths" -> months?.let { throw it } ?: ViewingMonths()
            "postWatched" -> { sent += "POST ${args[0]}"; marked += args[0] as String; Unit }
            "postWatchedOn" -> { sent += "POST ON ${args[0]}"; marked += args[0] as String; Unit }
            "deleteWatched" -> { sent += "DELETE ${args[0]}"; marked -= args[0] as String; Unit }
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw java.io.IOException("not asked here")
        }
    } as ChinoApi

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }

    private lateinit var vm: DetailViewModel

    private fun show(id: String) {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        vm = DetailViewModel(
            api = api,
            streamTokens = StreamTokenManager(api) { ActiveChoice("viewer", 0) },
            userFlags = UserFlagsRepository(api, activeChanges = { 0 }) { ActiveChoice("viewer", 0) },
            openedFor = { "viewer" },
            telemetry = Telemetry(ctx) { null },
            baseUrl = "https://media.test/api",
            itemId = id,
            playCaps = { throw IllegalStateException("no caps here") },
        )
        compose.setContent {
            ChinoTvTheme {
                Remote()
                DetailScreen(viewModel = vm, onPlay = { _, _ -> })
            }
        }
        compose.waitUntil(5_000) { vm.state.value is DetailUiState.Ready }
        compose.waitForIdle()
    }

    private fun press(description: String, index: Int = 0) {
        compose.onAllNodes(hasContentDescription(description))[index].performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
    }

    private fun sends(vararg expected: String) {
        compose.waitUntil(5_000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            sent.size >= expected.size
        }
        compose.waitForIdle()
        assertEquals(expected.toList(), sent.toList())
    }

    private fun asksForADay() = compose.onAllNodes(hasText("When did you watch it?")).fetchSemanticsNodes().isNotEmpty()

    private fun offersMarkAgain() =
        compose.onAllNodes(hasContentDescription("mark again")).fetchSemanticsNodes().isNotEmpty()

    private fun rows() = (vm.state.value as DetailUiState.Ready).seasons.flatMap { it.episodes }.map { it.watchedAt != null }

    @Test
    fun `without dated viewings a title is marked at once, with no day and no mark again`() {
        show("m1")
        press("mark as watched")
        assertEquals(false, asksForADay())
        sends("POST m1")
        assertEquals(false, offersMarkAgain())
    }

    @Test
    fun `without dated viewings an episode row is marked at once and has no mark again`() {
        marked += "e2"
        show("s1")
        assertEquals(false, offersMarkAgain())
        press("mark as watched", index = 1)
        assertEquals(false, asksForADay())
        sends("POST e1")
        assertEquals(listOf(true, true), rows())
        assertEquals(false, offersMarkAgain())
    }

    @Test
    fun `without dated viewings a show's mark ticks no episode row`() {
        show("s1")
        val reads = CompletableDeferred<Unit>().also { holdReads = it }
        press("mark as watched")
        assertEquals(false, asksForADay())
        sends("POST s1")
        // Before the rows are read again, and after.
        assertEquals(listOf(false, false), rows())
        reads.complete(Unit)
        compose.waitForIdle()
        assertEquals(listOf(false, false), rows())
    }

    @Test
    fun `without dated viewings taking a show's mark off unticks no episode row`() {
        marked += listOf("s1", "e1", "e2")
        show("s1")
        val reads = CompletableDeferred<Unit>().also { holdReads = it }
        press("watched")
        sends("DELETE s1")
        assertEquals(listOf(true, true), rows())
        reads.complete(Unit)
        compose.waitForIdle()
        assertEquals(listOf(true, true), rows())
    }

    /** The page shown again: the first such call is the showing it was
     *  opened with, which reads nothing. */
    private fun resume() {
        vm.onScreenResumed()
        vm.onScreenResumed()
        compose.waitForIdle()
    }

    @Test
    fun `while the server is not heard nothing is offered that could lose a date, and it is asked again`() {
        months = status(500)
        marked += "m1"
        show("m1")
        assertEquals(false, offersMarkAgain())
        months = java.io.IOException("the server can't be reached")
        resume()
        assertEquals(false, offersMarkAgain())
        press("watched")
        sends("DELETE m1")
        press("mark as watched")
        assertEquals(false, asksForADay())
        sends("DELETE m1", "POST m1")
        assertEquals(false, offersMarkAgain())
        months = null
        resume()
        compose.waitUntil(5_000) { offersMarkAgain() }
    }
}

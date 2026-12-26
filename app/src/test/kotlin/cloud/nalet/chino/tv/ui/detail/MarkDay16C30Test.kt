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
import cloud.nalet.chino.tv.data.api.WatchedOnBody
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.HttpException
import retrofit2.Response
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Marking as watched asks for a day (change 16.C30, sections 6.7, 16.8 and
 * 16.9), at the TV's 960 x 540 dp: the title page's watched action and an
 * episode row's ask "When did you watch it?" - Today sends the call as it
 * always was, a chosen day goes with it and the TV's zone, a day later than
 * today can't be reached with the remote and one the server still refuses is
 * said so - and taking a mark off asks nothing. Today is 2026-12-17 in
 * Europe/Zurich throughout. Nothing here runs on a TV: the focus is Robolectric's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class MarkDay16C30Test {
    @get:Rule val compose = createComposeRule()

    private val movie = Item(id = "m1", title = "Quiet Orchard", kind = "movie", year = 2021, durationMs = 5_400_000L)
    private val series = Item(id = "s1", title = "Paper Station", kind = "series")

    /** The server's marks: the ids watched now. */
    private val watched = mutableSetOf<String>()

    /** Every write as the server saw it. */
    private val sent = CopyOnWriteArrayList<String>()

    /** What the server answers a dated mark with: null takes it. */
    @Volatile private var refuse: Throwable? = null

    private fun future400() = HttpException(
        Response.error<Unit>(400, """{"error":"watched_on_in_future"}""".toResponseBody("application/json".toMediaType())),
    )

    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        when (method.name) {
            "getItem" -> when (args[0]) {
                "m1" -> movie.copy(watchedAt = if ("m1" in watched) "2026-10-01T20:00:00Z" else null)
                else -> series
            }
            "getProgress" -> ProgressResponse(positionSec = 0)
            "similar" -> ItemsPage()
            "seriesEpisodes" -> SeriesEpisodes(
                listOf(
                    Season(
                        1,
                        (1..2).map { n ->
                            Episode(
                                id = "e$n", title = "Part $n", seasonNumber = 1, episodeNumber = n, parentId = "s1",
                                durationMs = 1_500_000L, watchedAt = if ("e$n" in watched) "2026-10-01T20:00:00Z" else null,
                            )
                        },
                    ),
                ),
            )
            "continueWatching" -> ContinueWatchingResponse(emptyList())
            "nextEpisode" -> NextEpisodeResponse()
            "mintStreamToken" -> StreamTokenResponse(token = "t")
            // The server keeps dated viewings.
            "viewingMonths" -> cloud.nalet.chino.tv.data.api.ViewingMonths()
            "postWatched" -> { sent += "POST ${args[0]}"; watched += args[0] as String; Unit }
            "postWatchedOn" -> {
                sent += "POST ${args[0]} tz=${args[1]} on=${(args[2] as WatchedOnBody).watchedOn}"
                refuse?.let { throw it }
                watched += args[0] as String
                Unit
            }
            "deleteWatched" -> { sent += "DELETE ${args[0]}"; watched -= args[0] as String; Unit }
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
            // 2026-12-17 12:00 in Zurich.
            zone = "Europe/Zurich",
            now = { 1_797_505_200_000L },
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

    private fun key(k: Key) {
        compose.onRoot().performKeyInput { pressKey(k) }
        compose.waitForIdle()
    }

    private fun focusAndPress(matcher: androidx.compose.ui.test.SemanticsMatcher, index: Int = 0) {
        compose.onAllNodes(matcher)[index].performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        key(Key.DirectionCenter)
    }

    private fun markTitle() = focusAndPress(hasContentDescription("mark as watched"))

    private fun exists(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun title(): Item = (vm.state.value as DetailUiState.Ready).item

    @Test
    fun `16C30 marking a title asks when, and Today sends the call as it always was`() {
        show("m1")
        markTitle()
        assertEquals(true, exists("When did you watch it?"))
        assertEquals(true, exists("Today"))
        assertEquals(true, exists("choose a day"))
        assertEquals(true, exists("cancel"))
        // Nothing is sent until one is picked.
        assertEquals(emptyList<String>(), sent.toList())
        focusAndPress(hasText("Today"))
        compose.waitUntil(5_000) { sent.isNotEmpty() }
        assertEquals(listOf("POST m1"), sent.toList())
        assertNotNull(title().watchedAt)
        assertEquals(false, exists("When did you watch it?"))
    }

    @Test
    fun `16C30 a chosen day goes with the TV's zone, stepped back with the remote`() {
        show("m1")
        markTitle()
        focusAndPress(hasText("choose a day"))
        // The control starts on today; Down on the day part steps it back,
        // Left and Right move on to month and year.
        assertEquals(true, exists("17"))
        assertEquals(true, exists("Dec"))
        assertEquals(true, exists("2026"))
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        assertEquals(true, exists("15"))
        key(Key.DirectionRight)
        key(Key.DirectionDown)
        assertEquals(true, exists("Nov"))
        key(Key.DirectionRight)
        key(Key.DirectionDown)
        assertEquals(true, exists("2025"))
        focusAndPress(hasText("mark as watched"))
        compose.waitUntil(5_000) { sent.isNotEmpty() }
        assertEquals(listOf("POST m1 tz=Europe/Zurich on=2025-11-15"), sent.toList())
        compose.waitUntil(5_000) { !exists("When did you watch it?") }
        assertNotNull(title().watchedAt)
    }

    @Test
    fun `16C30 the day control never goes past today`() {
        val today = Day(2026, 12, 17)
        assertEquals(today, stepDay(today, DayPart.Day, +1, today))
        assertEquals(today, stepDay(today, DayPart.Month, +1, today))
        assertEquals(today, stepDay(today, DayPart.Year, +1, today))
        assertEquals(Day(2026, 12, 16), stepDay(today, DayPart.Day, -1, today))
        // A month back keeps the day inside the month; a leap day a year back becomes the 28th.
        assertEquals(Day(2026, 2, 28), stepDay(Day(2026, 3, 31), DayPart.Month, -1, today))
        assertEquals(Day(2025, 2, 28), stepDay(Day(2026, 2, 28), DayPart.Year, -1, today))
        assertEquals(Day(2023, 2, 28), stepDay(Day(2024, 2, 29), DayPart.Year, -1, today))
        assertEquals("2026-12-07", Day(2026, 12, 7).toString())
    }

    @Test
    fun `16C30 a day the server still refuses is said so and the question stays`() {
        refuse = future400()
        show("m1")
        markTitle()
        focusAndPress(hasText("choose a day"))
        focusAndPress(hasText("mark as watched"))
        compose.waitUntil(5_000) { exists("A day can't be later than today.") }
        assertEquals(true, exists("When did you watch it?"))
        assertNull(title().watchedAt)
        // A day chosen again, the server takes it.
        refuse = null
        key(Key.DirectionUp)
        focusAndPress(hasText("mark as watched"))
        compose.waitUntil(5_000) { !exists("When did you watch it?") }
        assertEquals(2, sent.size)
        assertNotNull(title().watchedAt)
    }

    @Test
    fun `16C30 a dated mark that fails otherwise closes the question and marks nothing`() {
        refuse = java.io.IOException("the server can't be reached")
        show("m1")
        markTitle()
        focusAndPress(hasText("choose a day"))
        focusAndPress(hasText("mark as watched"))
        compose.waitUntil(5_000) { !exists("When did you watch it?") }
        assertEquals(1, sent.size)
        assertEquals(false, exists("A day can't be later than today."))
        assertNull(title().watchedAt)
    }

    @Test
    fun `16C30 the day sent is ASCII digits whatever the default locale`() {
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-SA-u-nu-arab"))
            assertEquals("2026-12-07", Day(2026, 12, 7).toString())
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test
    fun `16C30 cancel marks nothing`() {
        show("m1")
        markTitle()
        focusAndPress(hasText("cancel"))
        assertEquals(false, exists("When did you watch it?"))
        assertEquals(emptyList<String>(), sent.toList())
        assertNull(title().watchedAt)
    }

    @Test
    fun `16C30 taking a mark off asks nothing`() {
        watched += "m1"
        show("m1")
        focusAndPress(hasContentDescription("watched"))
        compose.waitUntil(5_000) { sent.isNotEmpty() }
        assertEquals(listOf("DELETE m1"), sent.toList())
        assertEquals(false, exists("When did you watch it?"))
        assertNull(title().watchedAt)
    }

    @Test
    fun `16C30 an episode row asks too, and its chosen day goes with the episode`() {
        show("s1")
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("mark as watched")).fetchSemanticsNodes().size >= 2 }
        // The first mark in the list is the title's own; an episode row's follow it.
        val marks = compose.onAllNodes(hasContentDescription("mark as watched")).fetchSemanticsNodes().size
        focusAndPress(hasContentDescription("mark as watched"), index = marks - 1)
        assertEquals(true, exists("When did you watch it?"))
        focusAndPress(hasText("choose a day"))
        key(Key.DirectionDown)
        focusAndPress(hasText("mark as watched"))
        compose.waitUntil(5_000) { sent.isNotEmpty() }
        assertEquals(listOf("POST e2 tz=Europe/Zurich on=2026-12-16"), sent.toList())
    }
    private fun markAgainShown(): Boolean = compose.onAllNodes(hasContentDescription("mark again")).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `16C30 mark again is shown only on a title that is marked`() {
        show("m1")
        assertEquals(false, markAgainShown())
        markTitle()
        focusAndPress(hasText("Today"))
        compose.waitUntil(5_000) { markAgainShown() }
    }

    @Test
    fun `16C30 mark again asks the same question, Today sends the plain call and the mark stays on`() {
        watched += "m1"
        show("m1")
        focusAndPress(hasContentDescription("mark again"))
        assertEquals(true, exists("When did you watch it?"))
        assertEquals(true, exists("choose a day"))
        assertEquals(emptyList<String>(), sent.toList())
        focusAndPress(hasText("Today"))
        compose.waitUntil(5_000) { sent.isNotEmpty() }
        assertEquals(listOf("POST m1"), sent.toList())
        compose.waitUntil(5_000) { !exists("When did you watch it?") }
        assertNotNull(title().watchedAt)
        assertEquals(true, markAgainShown())
    }

    @Test
    fun `16C30 mark again with a chosen day sends the dated call, the mark stays on`() {
        watched += "m1"
        show("m1")
        focusAndPress(hasContentDescription("mark again"))
        focusAndPress(hasText("choose a day"))
        key(Key.DirectionDown)
        focusAndPress(hasText("mark as watched"))
        compose.waitUntil(5_000) { sent.isNotEmpty() }
        assertEquals(listOf("POST m1 tz=Europe/Zurich on=2026-12-16"), sent.toList())
        compose.waitUntil(5_000) { !exists("When did you watch it?") }
        assertNotNull(title().watchedAt)
    }

    @Test
    fun `16C30 mark again refuses a later day as a first mark does, and the mark stays on`() {
        watched += "m1"
        refuse = future400()
        show("m1")
        focusAndPress(hasContentDescription("mark again"))
        focusAndPress(hasText("choose a day"))
        focusAndPress(hasText("mark as watched"))
        compose.waitUntil(5_000) { exists("A day can't be later than today.") }
        assertEquals(true, exists("When did you watch it?"))
        assertNotNull(title().watchedAt)
    }

    @Test
    fun `16C30 mark again cancel changes nothing, and the watched control still only takes the mark off`() {
        watched += "m1"
        show("m1")
        focusAndPress(hasContentDescription("mark again"))
        focusAndPress(hasText("cancel"))
        assertEquals(false, exists("When did you watch it?"))
        assertEquals(emptyList<String>(), sent.toList())
        assertNotNull(title().watchedAt)
        focusAndPress(hasContentDescription("watched"))
        compose.waitUntil(5_000) { sent.isNotEmpty() }
        assertEquals(listOf("DELETE m1"), sent.toList())
        assertEquals(false, exists("When did you watch it?"))
        assertNull(title().watchedAt)
        assertEquals(false, markAgainShown())
    }

    @Test
    fun `16C30 mark again on an episode row asks and sends for that episode`() {
        watched += "e2"
        show("s1")
        compose.waitUntil(5_000) { markAgainShown() }
        assertEquals(1, compose.onAllNodes(hasContentDescription("mark again")).fetchSemanticsNodes().size)
        focusAndPress(hasContentDescription("mark again"))
        assertEquals(true, exists("When did you watch it?"))
        focusAndPress(hasText("Today"))
        compose.waitUntil(5_000) { sent.isNotEmpty() }
        assertEquals(listOf("POST e2"), sent.toList())
        assertEquals(true, markAgainShown())
    }
}

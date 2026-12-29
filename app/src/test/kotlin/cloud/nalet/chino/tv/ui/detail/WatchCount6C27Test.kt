package cloud.nalet.chino.tv.ui.detail

import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import cloud.nalet.chino.tv.data.PlayCaps
import cloud.nalet.chino.tv.data.ProgressSaves
import cloud.nalet.chino.tv.data.SettingsStore
import cloud.nalet.chino.tv.data.UserFlagsRepository
import cloud.nalet.chino.tv.data.api.EpisodeViewings
import cloud.nalet.chino.tv.data.api.TitleViewings
import cloud.nalet.chino.tv.feedback.BugReporter
import cloud.nalet.chino.tv.feedback.FilePendingReportStore
import cloud.nalet.chino.tv.ui.player.PlayMode
import cloud.nalet.chino.tv.ui.player.PlayerViewModel
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.ContinueWatchingResponse
import cloud.nalet.chino.tv.data.api.Episode
import cloud.nalet.chino.tv.data.api.NextEpisodeResponse
import cloud.nalet.chino.tv.data.api.ProgressResponse
import cloud.nalet.chino.tv.data.api.RetrofitFactory
import cloud.nalet.chino.tv.data.api.Season
import cloud.nalet.chino.tv.data.api.SeriesEpisodes
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Duration
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Change 6.C27: a title's page says how many times this account watched it
 * and on which days, a show's its full run-throughs, an episode's row its
 * own; and, change 6.C29, what all accounts did. The numbers and days are the server's (GET
 * /api/v1/me/items/{id}/viewings), shown as they come.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class WatchCount6C27Test {
    @get:Rule val compose = createComposeRule()

    private val movie = Item(id = "m1", title = "Paper Harbour", kind = "movie", overview = "A town waits for its ferry.")
    private val series = Item(id = "s1", title = "Paper Station", kind = "series")
    private var episodes = (1..4).map { n ->
        Episode(id = "e$n", title = "Part $n", seasonNumber = 1, episodeNumber = n, parentId = "s1", durationMs = 1_500_000L)
    }

    /** What the server answers for the viewings, as it writes it; null is a
     *  server without the route. */
    private var viewings: String? = null

    /** Set, the viewings request is not answered until the test does. */
    private var hold = false
    private var held: Continuation<TitleViewings>? = null

    /** The viewings requests: id and zone. */
    private val asked = mutableListOf<String>()

    /** The server over HTTP for the viewings, so their JSON is read as the
     *  app reads it. */
    private val http: ChinoApi by lazy {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            synchronized(asked) { asked += "${url.encodedPath} ${url.queryParameter("tz")}" }
            val body = viewings
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if (body == null) 404 else 200).message("")
                .body((body ?: "404 page not found").toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        retrofit2.Retrofit.Builder().baseUrl("https://media.test/api/").client(client)
            .addConverterFactory(RetrofitFactory.json.asConverterFactory("application/json".toMediaType()))
            .build().create(ChinoApi::class.java)
    }

    private fun api(item: Item): ChinoApi = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        when (method.name) {
            "getItem" -> if (args[0] == item.id) item else episodes.first { it.id == args[0] }
                .let { Item(id = it.id, title = it.title, kind = "episode", parentId = "s1") }
            "getProgress" -> ProgressResponse(positionSec = 0)
            "similar" -> ItemsPage()
            "seriesEpisodes" -> SeriesEpisodes(listOf(Season(1, episodes)))
            "continueWatching" -> ContinueWatchingResponse(emptyList())
            "nextEpisode" -> NextEpisodeResponse()
            "mintStreamToken" -> StreamTokenResponse(token = "t")
            // The server keeps dated viewings: mark again is offered.
            "viewingMonths" -> cloud.nalet.chino.tv.data.api.ViewingMonths()
            "postWatched", "deleteWatched" -> Unit
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> if (method.name == "itemViewings" && hold) {
                @Suppress("UNCHECKED_CAST")
                held = args.last() as Continuation<TitleViewings>
                COROUTINE_SUSPENDED
            } else if (method.name == "itemViewings") {
                method.invoke(http, *args)
            } else {
                throw java.io.IOException("not asked here")
            }
        }
    } as ChinoApi

    private fun viewModel(item: Item, id: String = item.id): DetailViewModel {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val api = api(item)
        val vm = DetailViewModel(
            api = api,
            streamTokens = StreamTokenManager(api) { ActiveChoice("viewer", 0) },
            userFlags = UserFlagsRepository(api, activeChanges = { 0 }) { ActiveChoice("viewer", 0) },
            openedFor = { "viewer" },
            telemetry = Telemetry(ctx) { null },
            baseUrl = "https://media.test/api",
            itemId = id,
            playCaps = { throw IllegalStateException("no caps here") },
            zone = "Europe/Zurich",
        )
        return vm
    }

    /** Lets [ms] of the main thread's time pass. */
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun show(item: Item, id: String = item.id): DetailViewModel {
        val vm = viewModel(item, id)
        compose.setContent {
            ChinoTvTheme {
                Remote()
                ShellScreen { DetailScreen(viewModel = vm, onPlay = { _, _ -> }) }
            }
        }
        compose.waitUntil(10_000) {
            pass(100)
            compose.waitForIdle()
            vm.state.value is DetailUiState.Ready
        }
        settle()
        return vm
    }

    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        settle()
    }

    private fun ok(matcher: androidx.compose.ui.test.SemanticsMatcher) {
        compose.onNode(matcher).performSemanticsAction(SemanticsActions.RequestFocus)
        settle()
        press(Key.DirectionCenter)
    }

    private fun count(text: String): Int =
        compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    private fun top(text: String): Float = compose.onNode(hasText(text)).fetchSemanticsNode().boundsInRoot.top

    private fun until(what: () -> Boolean) {
        compose.waitUntil(10_000) { compose.waitForIdle(); what() }
        settle()
    }

    @Test
    fun `6C27 a movie says how many times and every day, under the title row and above the description`() {
        viewings = """{"count":3,"days":["2026-11-05","2026-03-21","2025-12-01"]}"""
        show(movie)
        assertTrue(top("play") < top("watched 3 times"))
        assertTrue(top("watched 3 times") < top("5 nov 2026"))
        assertTrue(top("1 dec 2025") < top(movie.overview!!))
        // Newest first, as the server lists them: side by side.
        fun left(text: String) = compose.onNode(hasText(text)).fetchSemanticsNode().boundsInRoot.left
        assertTrue(left("5 nov 2026") < left("21 mar 2026"))
        assertTrue(left("21 mar 2026") < left("1 dec 2025"))
        assertEquals(listOf("/api/v1/me/items/m1/viewings Europe/Zurich"), asked)
    }

    @Test
    fun `6C27 never watched says nothing`() {
        viewings = """{"count":0,"days":[]}"""
        show(movie)
        assertEquals(1, asked.size)
        assertEquals(0, count("watched once"))
        assertEquals(0, count("times"))
    }

    @Test
    fun `6C27 a server without the route shows the page, with nothing and no error`() {
        show(movie)
        assertEquals(1, asked.size)
        compose.onNode(hasText(movie.overview!!)).assertExists()
        assertEquals(0, count("watched once"))
        assertEquals(0, count("times"))
        assertEquals(0, count("couldn't"))
        assertEquals(0, count("404"))
    }

    @Test
    fun `6C27 a mark, mark again and taking it off each read the count anew`() {
        viewings = """{"count":0,"days":[]}"""
        show(movie)
        viewings = """{"count":1,"days":["2026-11-05"]}"""
        ok(hasContentDescription("mark as watched"))
        ok(hasText("Today"))
        until { count("watched once") == 1 }
        viewings = """{"count":2,"days":["2026-11-05","2026-11-05"]}"""
        ok(hasContentDescription("mark again"))
        ok(hasText("Today"))
        until { count("watched 2 times") == 1 }
        assertEquals(2, count("5 nov 2026"))
        viewings = """{"count":0,"days":[]}"""
        ok(hasContentDescription("watched"))
        until { count("watched 2 times") == 0 }
        assertEquals(0, count("5 nov 2026"))
        assertEquals(4, asked.size)
    }

    @Test
    fun `6C27 back from the player the count is read anew`() {
        viewings = """{"count":0,"days":[]}"""
        val vm = show(movie)
        viewings = """{"count":1,"days":["2026-11-05"]}"""
        compose.runOnUiThread { vm.onScreenResumed() }
        until { count("watched once") == 1 }
    }

    @Test
    fun `6C27 a show says its run-throughs and each episode its own, from one request`() {
        viewings = """{"count":2,"days":["2026-11-05","2026-02-09"],"episodes":{
            "e1":{"count":3,"days":["2026-11-05","2026-02-09","2025-01-31"]},
            "e2":{"count":1,"days":["2026-10-02"]}}}"""
        show(series)
        compose.onNode(hasText("watched through 2 times")).assertExists()
        // The rows are one focus stop each: their words are the row's.
        fun row(code: String) = compose.onNode(hasText(code)).fetchSemanticsNode()
            .config[SemanticsProperties.Text].map { it.text }
        val first = row("S01E01")
        assertEquals(
            listOf("watched 3 times", "5 nov 2026", "9 feb 2026", "31 jan 2025"),
            first.subList(first.indexOf("25m") + 1, first.size),
        )
        assertTrue(row("S01E02").containsAll(listOf("watched once", "2 oct 2026")))
        assertTrue(row("S01E03").none { "watched" in it })
        assertEquals(listOf("/api/v1/me/items/s1/viewings Europe/Zurich"), asked)
    }

    @Test
    fun `6C27 opened on an episode the focus is on its row, on screen, and the remote moves on`() {
        val days = (1..12).joinToString(",") { "\"2026-%02d-15\"".format(13 - it) }
        val each = """{"count":12,"days":[$days]}"""
        viewings = """{"count":12,"days":[$days],"episodes":{"e1":$each,"e2":$each,"e3":$each,"e4":$each}}"""
        show(series, id = "e3")
        fun focused() = compose.onNode(isFocused()).fetchSemanticsNode()
        fun onRow(code: String) {
            val node = focused()
            assertTrue(node.config[SemanticsProperties.Text].any { it.text == code })
            val b = node.boundsInRoot
            assertTrue("on screen: $b", b.top >= 0f && b.bottom <= 1080f)
            // Not cut by an edge (a focused row is grown a little).
            assertTrue("whole: $b", b.height >= node.size.height - 1f)
        }
        onRow("S01E03")
        // The row with the lines on it, taller for them.
        assertTrue(focused().config[SemanticsProperties.Text].any { it.text == "watched 12 times" })
        press(Key.DirectionDown)
        onRow("S01E04")
        press(Key.DirectionUp)
        onRow("S01E03")
        press(Key.DirectionUp)
        onRow("S01E02")
    }

    @Test
    fun `6C27 the page waits two seconds for the viewings at most, and they arrive late`() {
        hold = true
        val vm = viewModel(movie)
        pass(1_900)
        assertTrue(vm.state.value is DetailUiState.Loading)
        pass(200)
        val end = System.nanoTime() + 10_000_000_000
        while (vm.state.value !is DetailUiState.Ready) {
            check(System.nanoTime() < end) { "the page still waits" }
            pass(0)
            Thread.sleep(5)
        }
        assertEquals(null, vm.viewings.value)
        held!!.resume(TitleViewings(count = 1, days = listOf("2026-11-05")))
        pass(0)
        assertEquals(1, vm.viewings.value?.count)
    }

    @Test
    fun `6C27 lines arriving above the focused episode row leave it on screen`() {
        hold = true
        show(series, id = "e3")
        fun onRow() {
            val node = compose.onNode(isFocused()).fetchSemanticsNode()
            assertTrue(node.config[SemanticsProperties.Text].any { it.text == "S01E03" })
            val b = node.boundsInRoot
            assertTrue("on screen: $b", b.bottom <= 1080f && b.height >= node.size.height - 1f)
        }
        onRow()
        val days = listOf("2026-11-05")
        compose.runOnUiThread {
            held!!.resume(
                TitleViewings(episodes = listOf("e1", "e2", "e3").associateWith { EpisodeViewings(1, days) }),
            )
        }
        settle()
        assertEquals(3, compose.onAllNodes(hasText("watched once")).fetchSemanticsNodes().size)
        onRow()
    }

    @Test
    fun `6C27 a page resuming as the player goes reads after its watched mark`() {
        var mark: Continuation<Unit>? = null
        val server = java.lang.reflect.Proxy.newProxyInstance(
            ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
        ) { _, method, args ->
            when (method.name) {
                "postWatched" -> {
                    @Suppress("UNCHECKED_CAST")
                    mark = args.last() as Continuation<Unit>
                    COROUTINE_SUSPENDED
                }
                "hashCode" -> 0
                "equals" -> false
                "toString" -> "the server"
                else -> throw IllegalStateException("not answered: ${method.name}")
            }
        } as ChinoApi
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val saves = ProgressSaves()
        val player = PlayerViewModel(
            api = server,
            streamTokens = StreamTokenManager(server) { ActiveChoice("viewer", 0) },
            settingsStore = SettingsStore(ctx),
            telemetry = Telemetry(ctx) { null },
            bugReporter = BugReporter(server, emptyMap(), FilePendingReportStore(ctx.cacheDir)),
            mode = PlayMode.Title("m1"),
            appScope = scope,
            progressSaves = saves,
            streamHttpClient = OkHttpClient(),
            baseUrl = "http://127.0.0.1:9",
            playCaps = { PlayCaps(query = "", surround = false) },
            playsFor = { "viewer" },
        )
        player.reportWatched()
        val end = System.nanoTime() + 10_000_000_000
        while (mark == null) {
            check(System.nanoTime() < end) { "no mark sent" }
            pass(0)
            Thread.sleep(5)
        }
        val read = scope.launch { saves.settled() }
        assertTrue("the read waits for the mark", read.isActive)
        mark!!.resume(Unit)
        pass(0)
        assertTrue(read.isCompleted)
    }

    /** The text of the episode row of [code], in the order it stands in. */
    private fun rowText(code: String) = compose.onNode(hasText(code)).fetchSemanticsNode()
        .config[SemanticsProperties.Text].map { it.text }

    /** What a row says under its length: empty where it says nothing. */
    private fun underLength(code: String) = rowText(code).let { it.subList(it.indexOf("25m") + 1, it.size) }

    @Test
    fun `6C29 a movie says all accounts' total under its own line and above the days`() {
        viewings = """{"count":2,"days":["2026-11-05","2026-03-21"],"all_accounts":5}"""
        show(movie)
        assertTrue(top("watched 2 times") < top("all accounts: 5 times"))
        assertTrue(top("all accounts: 5 times") < top("5 nov 2026"))
        assertTrue(top("5 nov 2026") < top(movie.overview!!))
    }

    @Test
    fun `6C29 never watched by this account, the total stands where the own line would`() {
        viewings = """{"count":0,"days":[],"all_accounts":1}"""
        show(movie)
        assertTrue(top("play") < top("all accounts: 1 time"))
        assertTrue(top("all accounts: 1 time") < top(movie.overview!!))
        assertEquals(0, count("watched once"))
    }

    @Test
    fun `6C29 without a total, as from an older server, no line`() {
        viewings = """{"count":1,"days":["2026-11-05"]}"""
        show(movie)
        compose.onNode(hasText("watched once")).assertExists()
        assertEquals(0, count("all accounts"))
    }

    @Test
    fun `6C29 a show says one decimal and each episode row its whole number`() {
        viewings = """{"count":1,"days":["2026-11-05"],"all_accounts":1.5,
            "episodes":{"e1":{"count":1,"days":["2026-02-09"]}},
            "episodes_all_accounts":{"e1":2,"e3":1}}"""
        show(series)
        assertTrue(top("watched through once") < top("all accounts: 1.5 times"))
        assertTrue(top("all accounts: 1.5 times") < top("5 nov 2026"))
        assertEquals(listOf("watched once", "all accounts: 2 times", "9 feb 2026"), underLength("S01E01"))
        assertTrue(rowText("S01E02").none { "all accounts" in it })
        // Never watched by this account.
        assertEquals(listOf("all accounts: 1 time"), underLength("S01E03"))
    }

    @Test
    fun `6C29 a show's number keeps its decimal when whole and when it rounds to nothing`() {
        viewings = """{"count":0,"days":[],"episodes":{},"all_accounts":1}"""
        val vm = show(series)
        compose.onNode(hasText("all accounts: 1.0 times")).assertExists()
        viewings = """{"count":0,"days":[],"episodes":{},"all_accounts":0}"""
        compose.runOnUiThread { vm.onScreenResumed() }
        until { count("all accounts: 0.0 times") == 1 }
    }

    @Test
    fun `6C29 a file of several episodes says the highest total of its episodes`() {
        episodes = listOf(1, 2).map { n ->
            Episode(
                id = "e$n", title = "Part $n", seasonNumber = 1, episodeNumber = n,
                parentId = "s1", durationMs = 1_500_000L,
                coveredBy = "e1".takeIf { n == 2 }, covers = if (n == 1) listOf("e2") else emptyList(),
            )
        }
        viewings = """{"count":0,"days":[],"all_accounts":2.5,
            "episodes":{"e2":{"count":3,"days":["2026-11-05","2026-03-21","2025-12-01"]}},
            "episodes_all_accounts":{"e1":1,"e2":4}}"""
        show(series)
        // Not the holder's 1, which is under this account's own 3.
        assertEquals(
            listOf("watched 3 times", "all accounts: 4 times"),
            rowText("S01E01–02").filter { it.startsWith("watched") || it.startsWith("all accounts") },
        )
    }

    /** [n] days as the server writes them, newest first. */
    private fun days(n: Int) = (0 until n).joinToString(",") { "\"2026-03-%02d\"".format(28 - it) }

    private fun focusedText(): List<String> = compose.onNode(isFocused()).fetchSemanticsNode().let { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }

    /** Where the page's focus starts on a TV. */
    private fun focusPlay() {
        compose.onNode(hasText("play")).performSemanticsAction(SemanticsActions.RequestFocus)
        settle()
    }

    private fun onBox() = assertEquals(
        "viewing days",
        compose.onNode(isFocused()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.TestTag),
    )

    /** Whether the day stands inside the box as it is scrolled now. */
    private fun inBox(day: String): Boolean {
        val box = compose.onNode(hasTestTag("viewing days")).fetchSemanticsNode().boundsInRoot
        val at = compose.onNode(hasText(day)).fetchSemanticsNode()
        val b = at.boundsInRoot
        return b.height >= at.size.height - 1f && b.top >= box.top - 1f && b.bottom <= box.bottom + 1f
    }

    @Test
    fun `6C30 three days are all shown and add no focus stop`() {
        viewings = """{"count":3,"days":[${days(3)}]}"""
        show(movie)
        assertEquals(3, count("mar 2026"))
        assertEquals(0, count("more"))
        focusPlay()
        val play = focusedText()
        press(Key.DirectionDown)
        assertEquals(play, focusedText())
    }

    @Test
    fun `6C30 a long list shows three days and the remote opens, scrolls, leaves and closes it`() {
        viewings = """{"count":15,"days":[${days(15)}]}"""
        show(movie)
        assertEquals(3, count("mar 2026"))
        focusPlay()
        press(Key.DirectionDown)
        assertEquals(listOf("and 12 more"), focusedText())
        press(Key.DirectionUp)
        assertTrue("and 12 more" !in focusedText())
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        onBox()
        assertEquals(15, count("mar 2026"))
        assertEquals(0, count("more"))
        assertTrue(top("28 mar 2026") < top("27 mar 2026"))
        val box = compose.onNode(hasTestTag("viewing days")).fetchSemanticsNode().boundsInRoot
        assertTrue("limited: $box", box.height <= 2 * 130f)
        assertTrue(inBox("28 mar 2026"))
        assertTrue(!inBox("14 mar 2026"))
        // Down scrolls to the oldest day, then leaves for "show less".
        var presses = 0
        while (!inBox("14 mar 2026")) {
            press(Key.DirectionDown)
            onBox()
            check(++presses < 30)
        }
        assertTrue(presses > 1)
        press(Key.DirectionDown)
        assertEquals(listOf("show less"), focusedText())
        press(Key.DirectionUp)
        onBox()
        // Up scrolls back, then leaves for the row above.
        while (!inBox("28 mar 2026")) {
            press(Key.DirectionUp)
            onBox()
            check(++presses < 60)
        }
        press(Key.DirectionUp)
        assertTrue(compose.onAllNodes(isFocused() and hasTestTag("viewing days")).fetchSemanticsNodes().isEmpty())
        assertTrue(focusedText().isNotEmpty())
        press(Key.DirectionDown)
        onBox()
        var downs = 0
        while ("show less" !in focusedText()) {
            press(Key.DirectionDown)
            check(++downs < 30)
        }
        press(Key.DirectionCenter)
        assertEquals(listOf("and 12 more"), focusedText())
        assertEquals(3, count("mar 2026"))
    }

    @Test
    fun `6C30 a show's run-throughs open and an episode row only says how many more`() {
        viewings = """{"count":4,"days":[${days(4)}],
            "episodes":{"e1":{"count":5,"days":[${days(5)}]}}}"""
        show(series)
        compose.onNode(hasText("and 1 more") and hasClickAction()).assertExists()
        // The row is one focus stop, its days and the rest text of it.
        assertEquals(
            listOf("watched 5 times", "28 mar 2026", "27 mar 2026", "26 mar 2026", "and 2 more"),
            underLength("S01E01"),
        )
        ok(hasText("and 1 more"))
        onBox()
    }

    /** The remote's input: a TV is in keyboard mode. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }
}

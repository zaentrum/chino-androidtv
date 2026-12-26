package cloud.nalet.chino.tv.ui.history

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The watch history on a server without dated viewings: the list of
 * `GET /me/watched` in the page's rows, with no months, no choice and nothing
 * to change on a row, the focus on a row and BACK leaving the page. Nothing
 * here runs on a TV: the focus is Robolectric's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class OlderServerHistoryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val server = FakeHistoryServer().apply {
        older = true
        watched = listOf(
            title("m1", "movie", "2026-11-05T20:00:00Z"),
            title("e1", "episode", "2026-10-30T20:00:00Z"),
            title("m2", "movie", "2025-12-24T20:00:00Z"),
        )
    }

    private fun title(id: String, kind: String, at: String) = Item(
        id = id, title = "Title $id", kind = kind, watchedAt = at, year = 2001,
        parentId = if (kind == "episode") "show" else null,
        seasonNumber = if (kind == "episode") 1 else null,
        episodeNumber = if (kind == "episode") 2 else null,
    )

    private lateinit var vm: HistoryViewModel
    private lateinit var nav: NavHostController

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }

    /** The page between where it is opened from and a title's. */
    private fun show() {
        vm = server.viewModel()
        compose.setContent {
            ChinoTvTheme {
                Remote()
                nav = rememberNavController()
                val elsewhere: () -> Unit = { nav.navigate("elsewhere") }
                NavHost(nav, startDestination = "from") {
                    composable("from") {}
                    composable("history") {
                        ShellScreen {
                            HistoryScreen(
                                viewModel = vm, onItemSelected = { nav.navigate("title") },
                                onHomeNav = elsewhere, onMoviesNav = elsewhere, onSeriesNav = elsewhere,
                                onWatchlist = elsewhere, onSettings = elsewhere, onZapNav = elsewhere,
                            )
                        }
                    }
                    composable("title") {}
                    composable("elsewhere") {}
                }
            }
        }
        compose.runOnIdle { nav.navigate("history") }
        waitFor { vm.state.value !is HistoryUiState.Loading }
        compose.waitForIdle()
    }

    private fun waitFor(done: () -> Boolean) = compose.waitUntil(timeoutMillis = 5_000) {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        done()
    }

    private fun exists(text: String, substring: Boolean = false) =
        compose.onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isNotEmpty()

    private fun row(title: String) =
        compose.onNode(hasText(title, substring = true) and SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus))

    private fun texts(title: String) =
        row(title).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun route() = compose.runOnIdle { nav.currentDestination?.route }

    @Test
    fun `an older server's history is its list of watched titles in the page's rows`() {
        show()
        waitFor { exists("Show", substring = true) }
        assertEquals(listOf("Title m1", "2001", "5 nov 2026"), texts("Title m1"))
        assertEquals(listOf("Show", "S01E02", "·", "Title e1", "30 oct 2026"), texts("Title e1"))
        assertEquals(listOf("Title m2", "2001", "24 dec 2025"), texts("Title m2"))
        assertEquals(listOf("watched 60"), server.asked.toList())
    }

    @Test
    fun `an older server's history has no months, no choice and nothing to change`() {
        show()
        waitFor { exists("Title m1") }
        for (absent in listOf("2026", "November 2026", "all", "movies", "shows", "by date", "change day", "delete", HISTORY_FAILED)) {
            assertEquals(absent, false, compose.onAllNodes(hasText(absent, substring = absent.contains(' ')) and hasClickAction()).fetchSemanticsNodes().isNotEmpty())
        }
        assertEquals(false, exists("November 2026", substring = true))
        assertEquals(false, exists(CHANGE_DAY))
        assertEquals(false, exists(DELETE))
    }

    @Test
    fun `the focus lands on the first row and BACK leaves the page`() {
        show()
        waitFor { exists("Title m1") }
        row("Title m1").assertIsFocused()
        press(Key.DirectionDown)
        row("Title e1").assertIsFocused()
        back()
        assertEquals("from", route())
    }

    @Test
    fun `back from a title the focus is on the row that opened it`() {
        show()
        waitFor { exists("Title m1") }
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        row("Title m2").assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals("title", route())
        back()
        assertEquals("history", route())
        row("Title m2").assertIsFocused()
    }

    @Test
    fun `back from the rail deep in the list the focus is on the row it left`() {
        server.watched = (1..60).map { title("m$it", "movie", "2026-11-05T20:00:00Z") }
        show()
        waitFor { exists("Title m1") }
        repeat(40) { press(Key.DirectionDown) }
        row("Title m41").assertIsFocused()
        press(Key.DirectionLeft)
        press(Key.DirectionCenter)
        assertEquals("elsewhere", route())
        back()
        assertEquals("history", route())
        row("Title m41").assertIsFocused()
        press(Key.DirectionDown)
        row("Title m42").assertIsFocused()
    }

    @Test
    fun `no choice of views is over the list, also where the server says it ranks`() {
        // The server updated while the app runs: it ranks, the answer held is still no.
        server.ranks = true
        show()
        waitFor { exists("Title m1") && vm.ranking.value.offered }
        compose.waitForIdle()
        for (view in HistoryView.entries) assertEquals(view.label, false, exists(view.label))
    }

    @Test
    fun `an older server with nothing watched says so`() {
        server.watched = emptyList()
        show()
        waitFor { exists(HISTORY_EMPTY) }
        assertEquals(true, exists(HISTORY_EMPTY_LINE))
        back()
        assertEquals("from", route())
    }

    @Test
    fun `a file of several episodes is one row`() {
        server.watched = listOf(
            title("e1", "episode", "2026-10-30T20:00:00Z").copy(covers = listOf("e2"), episodeEnd = 3),
            title("e2", "episode", "2026-10-30T20:00:00Z").copy(coveredBy = "e1"),
        )
        show()
        waitFor { exists("Title e1", substring = true) }
        assertEquals(false, exists("Title e2", substring = true))
    }

    private fun retry() {
        compose.onNode(hasText(TRY_AGAIN) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun `an older server's list that fails is asked again`() {
        server.watchedFailures = 1
        show()
        waitFor { exists(HISTORY_FAILED) }
        retry()
        waitFor { exists("Title m1") }
    }

    @Test
    fun `a server that can't be reached is not taken for an older one`() {
        server.down = java.io.IOException("the server can't be reached")
        show()
        waitFor { exists(HISTORY_FAILED) }
        assertEquals(emptyList<String>(), server.asked.toList())
        server.down = null
        retry()
        waitFor { exists("Title m1") }
    }

    @Test
    fun `a server that answers 500 is asked again, and a newer one then lists by month`() {
        server.older = false
        server.down = retrofit2.HttpException(retrofit2.Response.error<Unit>(500, okhttp3.ResponseBody.create(null, "")))
        show()
        waitFor { exists(HISTORY_FAILED) }
        assertEquals(emptyList<String>(), server.asked.toList())
        server.down = null
        retry()
        waitFor { exists("November 2026", substring = true) }
        assertEquals(false, server.asked.any { it.startsWith("watched") })
    }
}

package cloud.nalet.chino.tv.ui.history

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch

/**
 * "most watched" on the watch history's page (change 16.C32, section 16.5.1),
 * at the TV's 960 x 540 dp. Made-up titles only. Nothing here runs on a TV:
 * the focus is Robolectric's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class MostWatchedHistoryTest {
    @get:Rule val compose = createComposeRule()

    private val server = FakeHistoryServer().apply {
        ranks = true
        ranking = listOf(
            ranked("m1", "movie", "Paper Lantern", "3", "2026-11-05T21:00:00+01:00"),
            ranked("s1", "series", "Tin Harbour", "1.5", "2026-01-02T00:10:00+01:00"),
            ranked("m2", "movie", "Quiet Ferry", "1", "2025-12-30T20:00:00+01:00"),
        )
    }
    private var opened: String? = null

    @After
    fun release() {
        server.configHold?.countDown()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }

    private fun show() {
        val vm = server.viewModel()
        compose.setContent {
            ChinoTvTheme {
                Remote()
                ShellScreen { HistoryScreen(viewModel = vm, onItemSelected = { opened = it }, onZapNav = {}) }
            }
        }
        waitFor { exists("November 2026") }
    }

    private fun waitFor(done: () -> Boolean) = compose.waitUntil(timeoutMillis = 30_000) {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        done()
    }

    private fun exists(text: String) =
        compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun chip(label: String) = compose.onNode(hasText(label) and hasClickAction())

    /** As the remote presses a chip: the focus goes to it, then OK. A press
     *  that leaves the focus on a row keeps it there when the next list is
     *  answered before a frame is drawn: focusing that row again would then
     *  be no change, and no next page would be asked for. */
    private fun press(label: String) {
        chip(label).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        chip(label).assertIsFocused()
        ok()
    }

    private fun mostWatched() {
        show()
        waitFor { exists("most watched") }
        press("most watched")
    }

    private fun row(vararg texts: String) = compose.onNode(
        texts.map { hasText(it, substring = true) }.reduce { a, b -> a and b } and
            SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus),
    )

    private fun focus(title: String) {
        row(title).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
    }

    private fun ok() {
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
    }

    private fun scrollTo(key: String) = compose.onNode(hasScrollToKeyAction()).performScrollToKey(key)

    private fun asked() = server.asked.filter { it.startsWith("ranked") }

    private fun reels() = (0..60).map { server.ranked("m$it", "movie", "Reel $it.", "1", "2026-11-05T21:00:00+01:00") }

    @Test
    fun `16C32 by date when the page opens and most watched lists each title with its number and last day`() {
        show()
        waitFor { exists("most watched") }
        chip("by date").assertExists()
        assertTrue(!exists("all time") && asked().isEmpty())
        press("most watched")
        waitFor { exists("Quiet Ferry") }
        assertEquals(listOf("ranked all_time all Europe/Zurich 60 0"), asked())
        row("Paper Lantern", "2019", "3 times", "last 5 nov 2026").assertExists()
        row("Tin Harbour", "2019", "1.5 times", "last 2 jan 2026").assertExists()
        row("Quiet Ferry", "1 time", "last 30 dec 2025").assertExists()
        assertTrue(!exists("November 2026"))
        press("by date")
        waitFor { exists("November 2026") }
        assertTrue(!exists("Paper Lantern") && !exists("all time"))
    }

    @Test
    fun `16C32 the period and the choice are asked for and one with nothing says so`() {
        server.emptyPeriod = "last_year"
        mostWatched()
        press("shows")
        press("this year")
        waitFor { "ranked this_year shows Europe/Zurich 60 0" in asked() }
        press("last year")
        waitFor { exists("nothing matches this choice") }
        assertTrue("ranked last_year shows Europe/Zurich 60 0" in asked())
        assertTrue(!exists("Paper Lantern"))
    }

    @Test
    fun `16C32 the list loads in pages and coming back to a choice starts it at the top`() {
        server.ranking = reels()
        mostWatched()
        waitFor { exists("Reel 0.") }
        for ((away, back) in listOf("this year" to "all time", "movies" to "all", "by date" to "most watched")) {
            scrollTo("ranked-m59")
            focus("Reel 59.")
            waitFor { asked().last().endsWith(" 60 60") }
            waitFor { runCatching { scrollTo("ranked-m60") }.isSuccess }
            scrollTo("title")
            val left = asked().size
            press(away)
            // The other list's request may still be on its way: it is not counted below.
            if (away != "by date") waitFor { asked().size > left }
            val before = asked().size
            press(back)
            waitFor { asked().size > before && exists("Reel 0.") }
            assertEquals("after $away and back to $back", listOf("60 0"), asked().drop(before).map { it.split(' ').takeLast(2).joinToString(" ") })
        }
    }

    @Test
    fun `16C32 a page that failed keeps what is there and try again asks for it`() {
        server.ranking = reels()
        server.failRankedFrom = 60
        mostWatched()
        waitFor { exists("Reel 0.") }
        scrollTo("ranked-m59")
        focus("Reel 59.")
        waitFor { runCatching { scrollTo("ranked-failed") }.isSuccess }
        assertTrue(exists("couldn't load your watch history") && exists("Reel 59."))
        server.failRankedFrom = null
        chip("try again").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        ok()
        waitFor { runCatching { scrollTo("ranked-m60") }.isSuccess }
        // The button is gone; the focus is on the row above it.
        row("Reel 59.").assertIsFocused()
    }

    @Test
    fun `16C32 OK on an entry opens its title`() {
        mostWatched()
        waitFor { exists("Tin Harbour") }
        focus("Tin Harbour")
        ok()
        assertEquals("s1", opened)
    }

    @Test
    fun `16C32 the history doesn't wait for the server's config to show`() {
        server.configHold = CountDownLatch(1)
        show()
        assertTrue(!exists("most watched"))
        server.configHold!!.countDown()
        waitFor { exists("most watched") }
    }

    @Test
    fun `16C32 a server without the feature is offered no such view`() {
        server.ranks = false
        show()
        compose.waitForIdle()
        assertTrue(!exists("most watched") && !exists("by date"))
    }
}

package cloud.nalet.chino.tv.ui.history

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import cloud.nalet.chino.tv.ui.detail.Day
import cloud.nalet.chino.tv.ui.detail.MarkOutcome
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import kotlinx.coroutines.runBlocking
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
import java.util.concurrent.CountDownLatch

/**
 * A viewing in the watch history can be moved to another day or deleted
 * (change 16.C31), at the TV's 960 x 540 dp: each row has two actions the
 * remote reaches, the day question of 16.C30 moves the viewing (PATCH with the
 * day and the zone), delete asks first and cancel sends nothing, the page
 * reads again, and a failure keeps the row with its line. Today is
 * 2026-12-17 in Europe/Zurich. Nothing here runs on a TV.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class ViewingActions16C31Test {
    @get:Rule val compose = createComposeRule()

    private val server = FakeHistoryServer()
    private var opened: String? = null
    private lateinit var vm: HistoryViewModel

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }

    private fun show() {
        vm = server.viewModel()
        compose.setContent {
            ChinoTvTheme {
                Remote()
                ShellScreen { HistoryScreen(viewModel = vm, onItemSelected = { opened = it }, onZapNav = {}) }
            }
        }
        waitFor { exists("Title m3", substring = true) }
    }

    private fun waitFor(done: () -> Boolean) = compose.waitUntil(timeoutMillis = 5_000) {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        done()
    }

    private fun exists(text: String, substring: Boolean = false) =
        compose.onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isNotEmpty()

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun focusButton(text: String, index: Int = 0) {
        compose.onAllNodes(hasText(text) and hasClickAction())[index].performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
    }

    private fun pressButton(text: String, index: Int = 0) {
        focusButton(text, index)
        press(Key.DirectionCenter)
    }

    private companion object {
        /** The question's button follows the three rows' buttons of the open month in the tree. */
        const val DIALOG_CONFIRM_AFTER_3_ROWS = 3
        /** The only "cancel" on screen is the question's. */
        const val THE_ONLY_CANCEL = 0
    }

    /** The viewing id of the first row of the open month (20 Nov, m3). */
    private val first get() = server.rows.getValue("all 2026-11")[0].viewingId!!

    @Test
    fun `16C31 each row has change day and delete, the remote reaches them with Right from the row`() {
        show()
        assertEquals(3, compose.onAllNodes(hasText("change day") and hasClickAction()).fetchSemanticsNodes().size)
        assertEquals(3, compose.onAllNodes(hasText("delete") and hasClickAction()).fetchSemanticsNodes().size)
        compose.onAllNodes(hasText("Title m3", substring = true) and androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus))[0]
            .performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        press(Key.DirectionRight)
        compose.onAllNodes(hasText("change day") and hasClickAction())[0].assertIsFocused()
        press(Key.DirectionRight)
        compose.onAllNodes(hasText("delete") and hasClickAction())[0].assertIsFocused()
        // The row's main press still opens the title.
        compose.onAllNodes(hasText("Title m3", substring = true) and androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus))[0]
            .performSemanticsAction(SemanticsActions.RequestFocus)
        press(Key.DirectionCenter)
        assertEquals("m3", opened)
    }

    @Test
    fun `16C31 change day sends the day and the zone, the row moves to its month and the counts follow`() {
        show()
        val id = first
        pressButton("change day", 0)
        waitFor { exists("When did you watch it?") }
        pressButton("choose a day")
        // Down on the day part steps back from 17 Dec: the control opens on today.
        press(Key.DirectionDown)
        pressButton("change day", DIALOG_CONFIRM_AFTER_3_ROWS)
        waitFor { server.writes.isNotEmpty() && !exists("When did you watch it?") }
        assertEquals(listOf("PATCH $id tz=Europe/Zurich on=2026-12-16"), server.writes.toList())
        // The row left November (3 -> 2) and December gets a month of its own.
        waitFor { exists("December 2026", substring = true) }
        waitFor { exists("2026 (6)", substring = true) }
        compose.onNode(hasText("November 2026") and hasText("2", substring = true)).assertExists()
    }

    @Test
    fun `16C31 Today in the question sends today's day`() {
        show()
        val id = first
        pressButton("change day", 0)
        waitFor { exists("When did you watch it?") }
        pressButton("Today")
        waitFor { server.writes.isNotEmpty() }
        assertEquals(listOf("PATCH $id tz=Europe/Zurich on=2026-12-17"), server.writes.toList())
    }

    @Test
    fun `16C31 delete asks first, cancel sends nothing`() {
        show()
        pressButton("delete", 0)
        waitFor { exists("Delete this viewing?") }
        assertEquals(true, exists("It is taken off your watch history."))
        assertEquals(emptyList<String>(), server.writes.toList())
        pressButton("cancel", THE_ONLY_CANCEL)
        waitFor { !exists("Delete this viewing?") }
        assertEquals(emptyList<String>(), server.writes.toList())
        assertEquals(true, exists("Title m3", substring = true))
    }

    @Test
    fun `16C31 delete sends the viewing id, the row leaves and the count follows`() {
        show()
        val id = first
        pressButton("delete", 0)
        waitFor { exists("Delete this viewing?") }
        // The danger button of the question, not the row's.
        pressButton("delete", DIALOG_CONFIRM_AFTER_3_ROWS)
        waitFor { server.writes.isNotEmpty() }
        assertEquals(listOf("DELETE $id"), server.writes.toList())
        waitFor { compose.onAllNodes(hasText("change day") and hasClickAction()).fetchSemanticsNodes().size == 2 }
        compose.onNode(hasText("November 2026") and hasText("2", substring = true)).assertExists()
        waitFor { exists("2026 (5)", substring = true) }
    }

    @Test
    fun `16C31 a change that fails keeps the row and says so`() {
        show()
        server.failWrite = java.io.IOException("no")
        pressButton("change day", 0)
        waitFor { exists("When did you watch it?") }
        pressButton("Today")
        waitFor { exists("Couldn't change the day.") }
        assertEquals(3, compose.onAllNodes(hasText("change day") and hasClickAction()).fetchSemanticsNodes().size)
        assertEquals(true, exists("2026 (6)", substring = true))

        server.failWrite = java.io.IOException("no")
        pressButton("delete", 0)
        waitFor { exists("Delete this viewing?") }
        pressButton("delete", DIALOG_CONFIRM_AFTER_3_ROWS)
        waitFor { exists("Couldn't delete the viewing.") }
        assertEquals(3, compose.onAllNodes(hasText("change day") and hasClickAction()).fetchSemanticsNodes().size)
    }

    @Test
    fun `16C31 a viewing that is gone already counts as done and the page is read again`() {
        show()
        val id = first
        // Deleted elsewhere meanwhile: the server answers 404.
        server.failWrite = HttpException(Response.error<Unit>(404, "".toResponseBody(null)))
        pressButton("delete", 0)
        waitFor { exists("Delete this viewing?") }
        pressButton("delete", DIALOG_CONFIRM_AFTER_3_ROWS)
        waitFor { server.writes.isNotEmpty() }
        waitFor { server.asked.count { it.startsWith("months") } >= 2 }
        assertEquals(false, exists("Couldn't delete the viewing."))
        assertEquals(listOf("DELETE $id"), server.writes.toList())
    }

    @Test
    fun `16C31 the row is busy while it saves and a second press sends nothing`() {
        show()
        val id = first
        val hold = CountDownLatch(1)
        server.writeHold = hold
        val outcome = arrayOfNulls<MarkOutcome>(1)
        val t = Thread { outcome[0] = runBlocking { vm.changeDay(id, Day(2026, 12, 1)) } }
        t.start()
        waitFor { id in (vm.state.value as HistoryUiState.Ready).busy }
        runBlocking { assertEquals(MarkOutcome.Failed, vm.changeDay(id, Day(2026, 12, 2))) }
        hold.countDown()
        t.join()
        assertEquals(MarkOutcome.Done, outcome[0])
        assertEquals(listOf("PATCH $id tz=Europe/Zurich on=2026-12-01"), server.writes.toList())
        waitFor { !(vm.state.value as HistoryUiState.Ready).busy.contains(id) }
    }

    @Test
    fun `16C31 a day later than today is refused by the server and nothing changes`() {
        show()
        val id = first
        server.failWrite = HttpException(
            Response.error<Unit>(400, """{"error":"watched_on_in_future"}""".toResponseBody(null)),
        )
        val out = runBlocking { vm.changeDay(id, Day(2026, 12, 25)) }
        assertEquals(MarkOutcome.InFuture, out)
        assertEquals(false, (vm.state.value as HistoryUiState.Ready).rowFailures.containsKey(id))
    }

    @Test
    fun `16C31 a row without a viewing id shows no actions`() {
        server.rows["all 2026-11"] = server.rows.getValue("all 2026-11").map { it.copy(viewingId = null) }
        show()
        assertEquals(0, compose.onAllNodes(hasText("change day") and hasClickAction()).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodes(hasText("delete") and hasClickAction()).fetchSemanticsNodes().size)
    }

    @Test
    fun `16C31 the question of 16C30 still confirms with mark as watched by default`() {
        compose.setContent {
            ChinoTvTheme {
                Remote()
                cloud.nalet.chino.tv.ui.detail.MarkDayDialog(
                    today = Day(2026, 12, 17), onToday = {}, onDay = { MarkOutcome.Done }, onDismiss = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onAllNodes(hasText("choose a day") and hasClickAction())[0].performSemanticsAction(SemanticsActions.RequestFocus)
        press(Key.DirectionCenter)
        assertEquals(true, exists("mark as watched"))
        assertEquals(false, exists("change day"))
    }
}

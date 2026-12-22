package cloud.nalet.chino.tv.ui.player

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.media3.common.Player
import cloud.nalet.chino.tv.ui.settings.BugReportState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

private const val SEGMENT = "http://127.0.0.1:9/v1/items/t1/play/seg_00042.m4s?stream=old"
private const val MASTER = "http://127.0.0.1:9/v1/items/t1/play/master.m3u8?stream=old"

/**
 * A play that stopped for good (issue 67): the page says why, by cause, and
 * offers "try again" with the focus on it, which starts the title where it
 * stopped; "back" and "report this problem" are there too. A title that is
 * gone and one the account has no access to offer "back" alone. The player's
 * own screen, with the remote.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class PlayerStopTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val screen by lazy { PlayerOnScreen(compose) }

    @Before
    fun decoders() = screen.decoders()

    @After
    fun stop() = screen.stop()

    private lateinit var vm: PlayerViewModel

    private fun playing(): Player {
        vm = screen.viewModel()
        screen.show { PlayerScreen(viewModel = vm) }
        return screen.player()
    }

    /** The token of the stream that stopped. */
    private var failedToken = ""

    /** The player fails with [status] at [atMs] until the play stops. */
    private fun stopsWith(status: Int, atMs: Long, url: String = SEGMENT) {
        var tries = 0
        while (vm.state.value !is PlayerUiState.Error) {
            check(tries++ < 12) { "still going: ${vm.state.value}" }
            failedToken = ready.streamToken
            compose.runOnIdle { vm.onPlayerError(playerError(status, url), positionMs = atMs, playWhenReady = true) }
            screen.waitFor("the next player, or the stop") { vm.state.value !is PlayerUiState.Preparing }
        }
        screen.waitFor("the offer to report") { vm.reportsTaken.value }
    }

    private val ready get() = vm.state.value as PlayerUiState.Ready

    private fun assertShown(text: String) = compose.onNodeWithText(text).assertExists()
    private fun assertNotShown(text: String) = compose.onAllNodesWithText(text).assertCountEquals(0)

    /** The remote's focus is on the button named [name]. */
    private fun assertFocusOn(name: String) {
        compose.onNode(isFocused() and (hasText(name) or hasAnyDescendant(hasText(name)))).assertIsFocused()
    }

    @Test
    fun `a sign-in refused again stops with its sentence, and try again starts where it stopped, on another token`() {
        val opened = playing()
        // The first refusal is signed anew, and the title plays on to the next.
        compose.runOnIdle { vm.onPlayerError(playerError(401, SEGMENT), positionMs = 3_000_000, playWhenReady = true) }
        val first = screen.player(after = opened)
        stopsWith(401, atMs = 3_331_000)

        assertShown("couldn't play this title")
        assertShown("The server didn't accept your sign-in.")
        assertShown("HTTP 401")
        assertShown("back")
        assertShown("report this problem")
        assertFocusOn("try again")

        screen.press(Key.DirectionCenter)
        val again = screen.player(after = first)
        assertEquals(3_331, ready.resumePositionSec)
        assertEquals(3_331_000L, compose.runOnIdle { again.currentPosition })
        assertTrue(compose.runOnIdle { again.playWhenReady })
        assertNotEquals(failedToken, ready.streamToken)
        assertEquals("high", ready.currentQuality)
    }

    @Test
    fun `a server's problem stops with its sentence, and try again starts there with its tries afresh`() {
        screen.servedMode = "packaged"
        val first = playing()
        stopsWith(502, atMs = 1_800_000)

        assertShown("The server ran into a problem.")
        assertShown("HTTP 502")
        assertFocusOn("try again")

        screen.press(Key.DirectionCenter)
        screen.player(after = first)
        assertEquals(1_800, ready.resumePositionSec)
        assertEquals(Recovery.RetryInPlace, compose.runOnIdle { vm.recoverFromError(1_800_000, httpStatus = 502) })
    }

    @Test
    fun `a title that couldn't be prepared starts where the viewer left off once try again gets through`() {
        screen.tokenFails = IOException("timeout")
        vm = screen.viewModel()
        screen.show { PlayerScreen(viewModel = vm) }
        screen.waitFor("the stop") { vm.state.value is PlayerUiState.Error }

        assertShown("Can't reach the server.")
        assertNotShown("details")
        assertFocusOn("try again")

        screen.tokenFails = null
        screen.press(Key.DirectionCenter)
        screen.player()
        assertEquals(2_400, ready.resumePositionSec)
    }

    @Test
    fun `an answer that couldn't be read says so, and none of the app's own error`() {
        screen.tokenFails = IllegalArgumentException("Unexpected JSON token at offset 0")
        vm = screen.viewModel()
        screen.show { PlayerScreen(viewModel = vm) }
        screen.waitFor("the stop") { vm.state.value is PlayerUiState.Error }

        assertShown("The server ran into a problem.")
        assertShown("details")
        assertShown("an answer that couldn't be read")
        compose.onAllNodesWithText("JSON", substring = true).assertCountEquals(0)
        assertFocusOn("try again")
    }

    @Test
    fun `a stop that no longer offers try again has the focus on back`() {
        var cause by mutableStateOf(StopCause.ServerProblem)
        screen.show { PlayerStopScreen(cause, null, onTryAgain = {}, onBack = {}, report = BugReportState.Idle, onReport = {}) }
        assertFocusOn("try again")
        compose.runOnIdle { cause = StopCause.Removed }
        assertFocusOn("back")
        compose.runOnIdle { cause = StopCause.ServerProblem }
        assertFocusOn("try again")
    }

    @Test
    fun `a title that is gone offers back alone, with the focus`() {
        playing()
        stopsWith(404, atMs = 0, url = MASTER)

        assertShown("this title isn't in the library anymore")
        assertNotShown("couldn't play this title")
        assertNotShown("try again")
        assertShown("report this problem")
        assertFocusOn("back")
        val stopped = vm.state.value
        compose.runOnIdle { vm.tryAgain() }
        assertEquals(stopped, vm.state.value)
    }

    @Test
    fun `issue 71 a missing master is given up at the first error, with no step down`() {
        playing()
        // On the fly with qualities below: the recovery would step down.
        assertEquals("high", ready.currentQuality)
        compose.runOnIdle { vm.onPlayerError(playerError(404, MASTER), positionMs = 0, playWhenReady = true) }
        // Stopped by that one error: no next player at a lower quality.
        assertEquals(
            PlayerUiState.Error(StopCause.Removed, details = "HTTP 404"),
            compose.runOnIdle { vm.state.value },
        )
        assertShown("this title isn't in the library anymore")
    }

    @Test
    fun `no access offers back alone, which leaves the player`() {
        playing()
        stopsWith(403, atMs = 60_000)

        assertShown("you don't have access to this")
        assertNotShown("try again")
        assertFocusOn("back")
        screen.press(Key.DirectionCenter)
        assertTrue("left as BACK leaves", compose.activity.isFinishing)
    }

    @Test
    fun `a report filed says its number and gives the focus back, and the next stop offers another`() {
        val first = playing()
        stopsWith(401, atMs = 60_000)
        screen.ok("report this problem")
        screen.waitFor("the report's number") { compose.onAllNodesWithText("Filed bug #12").fetchSemanticsNodes().isNotEmpty() }
        assertNotShown("report this problem")
        assertFocusOn("try again")

        screen.press(Key.DirectionCenter)
        screen.player(after = first)
        stopsWith(401, atMs = 61_000)
        assertNotShown("Filed bug #12")
        assertShown("report this problem")
    }

    @Test
    fun `the causes, by what the server answered and what the engine says`() {
        fun cause(status: Int?, url: String = SEGMENT, code: String = "ERROR_CODE_IO_BAD_HTTP_STATUS") =
            stopCauseOf(code, status, url)
        assertEquals(StopCause.SignInRefused, cause(401))
        assertEquals(StopCause.NoAccess, cause(403))
        assertEquals(StopCause.Removed, cause(404, MASTER))
        assertEquals(StopCause.Removed, cause(410, MASTER))
        // A segment that is missing says nothing of the title.
        assertEquals(StopCause.Rejected, cause(404))
        assertEquals(StopCause.Busy, cause(429))
        assertEquals(StopCause.ServerProblem, cause(503))
        assertEquals(StopCause.NoAnswer, cause(null, code = "ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT"))
        assertEquals(StopCause.Stopped, cause(null, code = "ERROR_CODE_DECODING_FAILED"))
        assertEquals(
            listOf(StopCause.NoAccess, StopCause.Removed),
            StopCause.entries.filterNot { it.canTryAgain },
        )
    }
}

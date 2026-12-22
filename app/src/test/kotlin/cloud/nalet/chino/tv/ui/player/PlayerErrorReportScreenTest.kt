package cloud.nalet.chino.tv.ui.player

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.media3.common.Player
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Issue 64 on the player's own screen and ExoPlayer: what the screen tells an
 * error's report of its player.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class PlayerErrorReportScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val screen by lazy { PlayerOnScreen(compose) }
    private val store = ViewModelStore()
    private lateinit var vm: PlayerViewModel

    @Before
    fun decoders() = screen.decoders()

    @After
    fun stop() = screen.stop()

    /** The player open, past an error it met while it played: the player
     *  built for the step down. */
    private fun pastAnError(): Player {
        vm = screen.viewModel()
        store.put("player", vm)
        screen.show { PlayerScreen(viewModel = vm) }
        val first = screen.player()
        compose.runOnIdle { vm.onPlayerError(playerError(502), positionMs = 2_400_000, playWhenReady = true) }
        return screen.player(after = first)
    }

    private fun sent(): String {
        screen.waitFor("the report") { screen.reports.isNotEmpty() }
        return screen.reports.single()
    }

    @Test
    fun `the screen's looks at its player are what the report says of it`() {
        val player = pastAnError()
        // Paused after the error: only a look of the screen's says so.
        compose.runOnIdle { player.playWhenReady = false }
        compose.mainClock.advanceTimeBy(2_500)
        compose.runOnIdle { store.clear() }
        val report = sent()
        assertEquals(true, "\"outcome\":\"left\"" in report)
        assertEquals(report, true, "\"paused\":\"true\"" in report)
    }

    @Test
    fun `a title that plays to its end went on`() {
        val player = pastAnError()
        // An empty list is a player at its end.
        compose.runOnIdle { player.clearMediaItems() }
        val report = sent()
        assertEquals(report, true, "\"outcome\":\"went_on\"" in report)
    }
}

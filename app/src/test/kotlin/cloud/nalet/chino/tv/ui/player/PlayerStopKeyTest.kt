package cloud.nalet.chino.tv.ui.player

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.media3.common.Player
import cloud.nalet.chino.tv.KeyEventBus
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * The remote's Stop key (issue 86) leaves the player as BACK leaves a playing
 * one, with the position saved - a menu open or not, and while the title is
 * prepared or has stopped - and is nobody's outside the player.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class PlayerStopKeyTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val screen by lazy { PlayerOnScreen(compose) }

    @Before
    fun decoders() = screen.decoders()

    @After
    fun stop() = screen.stop()

    private lateinit var vm: PlayerViewModel
    private var open by mutableStateOf(true)
    private var left = 0

    private fun opened() {
        vm = screen.viewModel()
        screen.show { if (open) PlayerScreen(viewModel = vm, onClose = { left += 1; open = false }) }
    }

    /** The player open at 50:00, where the viewer moved it. */
    private fun playing(): Player {
        opened()
        val player = screen.player()
        compose.runOnIdle { player.seekTo(3_000_000) }
        return player
    }

    private fun key(action: Int, repeat: Int = 0) = compose.runOnIdle {
        KeyEventBus.dispatch(KeyEvent(0L, 0L, action, KeyEvent.KEYCODE_MEDIA_STOP, repeat))
    }

    private fun assertLeftAt50Minutes() {
        compose.waitForIdle()
        assertEquals(1, left)
        assertFalse(screen.playerIsUp)
        screen.waitFor("the position saved") { screen.saved.isNotEmpty() }
        assertEquals(3_000, screen.saved.last())
    }

    @Test
    fun `it leaves a playing title, with the position saved`() {
        val player = playing()
        assertTrue(compose.runOnIdle { player.playWhenReady })
        assertTrue(key(KeyEvent.ACTION_DOWN))
        assertLeftAt50Minutes()
    }

    @Test
    fun `it leaves with a menu open, which BACK closes first`() {
        playing()
        screen.ok("Playback speed")
        compose.onNodeWithText("1.5x").assertExists()
        assertTrue(key(KeyEvent.ACTION_DOWN))
        assertLeftAt50Minutes()
    }

    @Test
    fun `it leaves a title that stopped, and one that is still prepared`() {
        screen.tokenFails = IOException("timeout")
        opened()
        screen.waitFor("the stop") { vm.state.value is PlayerUiState.Error }
        assertTrue(key(KeyEvent.ACTION_DOWN))
        assertEquals(1, left)

        // The remote's key is still held: it leaves nothing more.
        screen.tokenHeld = CompletableDeferred()
        compose.runOnIdle {
            vm = screen.viewModel("t2")
            open = true
        }
        assertEquals(PlayerUiState.Preparing, vm.state.value)
        assertTrue(key(KeyEvent.ACTION_DOWN, repeat = 1))
        assertTrue(key(KeyEvent.ACTION_UP))
        assertEquals(1, left)
        assertTrue(key(KeyEvent.ACTION_DOWN))
        assertEquals(2, left)
    }

    @Test
    fun `outside the player it is not handled`() {
        playing()
        assertTrue(key(KeyEvent.ACTION_DOWN))
        compose.waitForIdle()
        assertFalse(key(KeyEvent.ACTION_UP))
        assertFalse(key(KeyEvent.ACTION_DOWN))
        assertEquals(1, left)
    }
}

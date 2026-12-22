package cloud.nalet.chino.tv.ui.player

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import cloud.nalet.chino.tv.data.play.SessionApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * The player's own screen and ExoPlayer in a play session (issue 468,
 * zaentrum): what it fetches is asked with the session's pass, and the session
 * ends with the remote's Home and with the screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class PlayerSessionOnScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val screen by lazy { PlayerOnScreen(compose) }
    private val appScope = CoroutineScope(SupervisorJob())
    private val routes = SessionApi { method, _ -> throw IllegalStateException("not a session route: $method") }

    @Before
    fun decoders() = screen.decoders()

    @After
    fun stop() {
        screen.stop()
        appScope.cancel()
    }

    private var shown by mutableStateOf(true)

    private fun playing(): PlayerViewModel {
        val vm = screen.viewModel(sessions = routes.sessions(appScope))
        screen.show { if (shown) PlayerScreen(viewModel = vm) }
        screen.player()
        return vm
    }

    private fun masters() = screen.server.seen.filter { "master.m3u8" in it }

    @Test
    fun `the player fetches with the session's pass`() {
        playing()
        assertEquals(1, routes.opens.size)
        assertTrue(masters().toString(), masters().isNotEmpty() && masters().all { "stream=pass-1" in it })
    }

    @Test
    fun `Home ends the session, and play takes it again`() {
        playing()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        screen.waitWithoutFrames("the end") { routes.ends == listOf("s1") }

        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertEquals("paused, it takes nothing", 1, routes.opens.size)
        val player = screen.player()
        compose.runOnIdle { player.play() }
        screen.waitFor("a session again") { routes.opens.size == 2 }
    }

    @Test
    fun `a session that opens late keeps the place, after try again too`() {
        screen.savedSec = 300
        screen.tokenFails = IOException("unreachable")
        routes.openRefusals += IOException("unreachable")
        val vm = screen.viewModel(sessions = routes.sessions(appScope))
        screen.show { if (shown) PlayerScreen(viewModel = vm) }
        screen.waitFor("the stop") { vm.state.value is PlayerUiState.Error }
        screen.tokenFails = null
        compose.runOnIdle { vm.tryAgain() }
        val player = screen.player()
        val prepared = vm.state.value
        compose.runOnIdle {
            assertEquals(300_000L, player.currentPosition)
            player.volume = 0.5f
        }

        screen.waitFor("the session") { vm.passNow("") == "pass-1" }

        // Only the pass is another: the same player, where it was.
        assertSame(prepared, vm.state.value)
        assertEquals(0, vm.reloads.value)
        compose.runOnIdle {
            assertSame(player, screen.player())
            assertEquals(300_000L, player.currentPosition)
            assertEquals(0.5f, player.volume)
            assertTrue(player.playWhenReady)
            shown = false
        }
        screen.waitFor("the end") { routes.ends == listOf("s1") }
        screen.waitFor("the place saved") { screen.saved.isNotEmpty() }
        assertTrue(screen.saved.toString(), screen.saved.all { it == 300 })
    }

    @Test
    fun `the session ends as the screen goes`() {
        playing()
        compose.runOnIdle { shown = false }
        screen.waitFor("the end") { routes.ends == listOf("s1") }
    }
}

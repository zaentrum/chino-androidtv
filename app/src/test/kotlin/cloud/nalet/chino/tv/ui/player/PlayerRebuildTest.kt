package cloud.nalet.chino.tv.ui.player

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.media3.common.Player
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the viewer set in the player holds across every rebuild of it (issue
 * 68): the speed, the volume, the mute and the audio track picked in the
 * menu, whether a new stream token, a recovery, a step down or a quality
 * picked in the menu builds the player anew. Another title starts fresh. The
 * player's own screen and ExoPlayer, set with the remote.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class PlayerRebuildTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val screen by lazy { PlayerOnScreen(compose) }

    @Before
    fun decoders() = screen.decoders()

    @After
    fun stop() = screen.stop()

    private lateinit var vm: PlayerViewModel

    /** The player open, and [set] on it by the viewer. */
    private fun playing(set: () -> Unit): Player {
        vm = screen.viewModel()
        screen.show { PlayerScreen(viewModel = vm) }
        val player = screen.player()
        assertEquals("en", player.audioLanguage())
        set()
        return player
    }

    private fun rebuilt(before: Player, rebuild: () -> Unit): Player {
        compose.runOnIdle(rebuild)
        return screen.player(after = before)
    }

    private fun newToken() {
        assertEquals(Recovery.SignAnew, vm.recoverFromError(2_400_000, httpStatus = 401))
    }

    private fun pickSpeed() {
        screen.ok("Playback speed")
        screen.ok("1.5x")
    }

    private fun pickGerman() {
        screen.ok("Audio track")
        screen.ok("German")
    }

    private fun softer() {
        screen.focus("Volume")
        repeat(4) { screen.press(Key.DirectionDown) }
    }

    private fun mute() = screen.ok("Volume")

    @Test
    fun `the speed holds across a rebuild for a new token`() {
        val first = playing(::pickSpeed)
        assertEquals(1.5f, first.playbackParameters.speed, 0.001f)
        assertEquals(1.5f, rebuilt(first, ::newToken).playbackParameters.speed, 0.001f)
    }

    @Test
    fun `the volume holds across a rebuild for a new token`() {
        val first = playing(::softer)
        assertEquals(0.8f, first.volume, 0.001f)
        assertEquals(0.8f, rebuilt(first, ::newToken).volume, 0.001f)
    }

    @Test
    fun `a muted title stays muted across a rebuild, and comes back at its volume`() {
        val first = playing { softer(); mute() }
        assertEquals(0f, first.volume, 0f)
        val second = rebuilt(first, ::newToken)
        assertEquals(0f, second.volume, 0f)
        mute()
        assertEquals(0.8f, second.volume, 0.001f)
    }

    @Test
    fun `the audio track picked in the menu holds across a rebuild for a new token`() {
        val first = playing(::pickGerman)
        screen.waitFor("German") { first.audioLanguage() == "de" }
        val second = rebuilt(first, ::newToken)
        screen.waitFor("German again") { second.audioLanguage() == "de" }
    }

    private fun setAll() {
        pickSpeed()
        pickGerman()
        mute()
    }

    private fun assertAllHeld(player: Player) {
        assertEquals(1.5f, player.playbackParameters.speed, 0.001f)
        assertEquals(0f, player.volume, 0f)
        screen.waitFor("German") { player.audioLanguage() == "de" }
    }

    @Test
    fun `all of them hold across a step down after an error`() {
        val first = playing(::setAll)
        assertAllHeld(
            rebuilt(first) { assertEquals(Recovery.StepDown("medium"), vm.recoverFromError(2_400_000, httpStatus = 502)) },
        )
    }

    @Test
    fun `all of them hold across a packaged title's reload`() {
        screen.servedMode = "packaged"
        val first = playing(::setAll)
        assertAllHeld(
            rebuilt(first) {
                repeat(IN_PLACE_TRIES) { vm.recoverFromError(2_400_000, httpStatus = 502) }
                assertTrue(vm.recoverFromError(2_400_000, httpStatus = 502) is Recovery.Reload)
            },
        )
    }

    @Test
    fun `a reload done before the next frame builds another player too, and all of them hold`() {
        screen.servedMode = "packaged"
        val first = playing(::setAll)
        val load = (vm.state.value as PlayerUiState.Ready).reloadKey
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            repeat(IN_PLACE_TRIES) { vm.recoverFromError(2_400_000, httpStatus = 502) }
            assertTrue(vm.recoverFromError(2_400_000, httpStatus = 502) is Recovery.Reload)
        }
        // Not that it is "Preparing" in between: where what it asks off the
        // main thread is answered at once, the reload is done as it returns.
        screen.waitWithoutFrames("the title prepared again") {
            (vm.state.value as? PlayerUiState.Ready)?.let { it.reloadKey != load } == true
        }
        compose.mainClock.autoAdvance = true
        assertAllHeld(screen.player(after = first))
    }

    @Test
    fun `all of them hold across a quality picked in the menu`() {
        val first = playing(::setAll)
        screen.ok("Quality")
        screen.ok("Low (480p)")
        assertAllHeld(screen.player(after = first))
        assertEquals("low", (vm.state.value as PlayerUiState.Ready).currentQuality)
    }

    @Test
    fun `another title starts at normal speed, at full volume, on the preferred audio`() {
        var shown by mutableStateOf(screen.viewModel("t1"))
        screen.show { key(shown) { PlayerScreen(viewModel = shown) } }
        val first = screen.player()
        setAll()
        assertAllHeld(first)
        val next = screen.viewModel("t2")
        compose.runOnIdle { shown = next }
        val second = screen.player(after = first)
        assertEquals(1f, second.playbackParameters.speed, 0f)
        assertEquals(1f, second.volume, 0f)
        assertEquals("en", second.audioLanguage())
    }
}

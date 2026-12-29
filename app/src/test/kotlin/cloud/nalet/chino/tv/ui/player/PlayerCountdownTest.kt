package cloud.nalet.chino.tv.ui.player

import android.os.Looper
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.media3.common.Player
import cloud.nalet.chino.tv.ChinoTvApp
import cloud.nalet.chino.tv.KeyEventBus
import cloud.nalet.chino.tv.data.api.Segment
import cloud.nalet.chino.tv.data.devices.DeviceAsk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** The countdown before a skip or the next episode stands while the title is
 *  paused (sections 11.8.2 and 11.8.3), and goes with a jump out of its part.
 *  Nothing of the test's title plays: it stands at 600 s, set to play, and the
 *  test's clock moves the countdown. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class PlayerCountdownTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val screen by lazy { PlayerOnScreen(compose) }
    private val players by lazy { (compose.activity.application as ChinoTvApp).container.askedPlayers }
    private val opened = mutableListOf<String>()
    private var onTop = true

    private val intro = Segment("intro", 590_000, 660_000)
    private val recap = Segment("recap", 590_000, 660_000)
    private val credits = Segment("credits", 590_000, 7_200_000)
    private val teaser = listOf(Segment("credits", 500_000, 580_000), Segment("preview", 590_000, 660_000))

    @Before
    fun setUp() {
        screen.decoders()
        screen.savedSec = 600
        screen.episodes = listOf("t1", "t2")
    }

    @After
    fun stop() = screen.stop()

    /** The player in the part, its card counting from 3. */
    private fun counting(card: String, vararg parts: Segment): Player {
        screen.segments = parts.toList()
        val vm = screen.viewModel()
        screen.show { PlayerScreen(viewModel = vm, onPlayNext = { opened += it }, isOnTop = { onTop }) }
        val player = screen.player()
        // The title has played long enough for the next one to follow it.
        onMain {
            vm.advanceGuard.firstFrame()
            vm.advanceGuard.playing(true)
        }
        ShadowSystemClock.advanceBy(Duration.ofSeconds(20))
        screen.waitFor("the card") { shows("$card 3s") }
        compose.mainClock.autoAdvance = false
        return player
    }

    private fun <T> onMain(run: () -> T): T = compose.runOnIdle(run)

    private fun shows(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun showsCard() = listOf("Skipping", "Up next in", "Next episode ▶ in")
        .any { compose.onAllNodesWithText(it, substring = true).fetchSemanticsNodes().isNotEmpty() }

    /** What was changed on the main thread is drawn. */
    private fun frames() {
        repeat(3) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.mainClock.advanceTimeByFrame()
        }
        compose.waitForIdle()
    }

    private fun pass(seconds: Int) {
        repeat(seconds) { compose.mainClock.advanceTimeBy(1_000) }
        frames()
    }

    private fun pause(player: Player) {
        onMain { player.pause() }
        frames()
    }

    private fun play(player: Player) {
        onMain { player.play() }
        frames()
    }

    private fun jump(player: Player, sec: Int) {
        onMain { player.seekTo(sec * 1000L) }
        frames()
    }

    private fun at(player: Player) = onMain { player.currentPosition }

    private fun ask(what: String, positionSec: Int? = null) {
        val answer = CoroutineScope(Dispatchers.Main.immediate).async {
            checkNotNull(players.current).obey(DeviceAsk("q", "a phone", 0, what, positionSec, null, null)) { false }
        }
        screen.waitFor("an answer to $what") { answer.isCompleted }
        frames()
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        frames()
    }

    /** One second left, a minute paused, then played on. */
    private fun standsAndGoesOn(card: String, vararg parts: Segment): Player {
        val player = counting(card, *parts)
        pass(2)
        check(shows("$card 1s")) { "not at 1 s" }
        pause(player)
        pass(60)
        check(shows("$card 1s")) { "did not stand" }
        assertEquals(600_000L, at(player))
        assertEquals(emptyList<String>(), opened)
        play(player)
        pass(1)
        return player
    }

    // No frame passes while the next episode is asked for: the second played
    // on is all the countdown gets.

    @Test
    fun `skip intro stands while paused and goes on from there`() {
        val player = standsAndGoesOn("Skipping intro in", intro)

        assertEquals(660_000L, at(player))
    }

    @Test
    fun `skip recap stands while paused and goes on from there`() {
        val player = standsAndGoesOn("Skipping recap in", recap)

        assertEquals(660_000L, at(player))
    }

    @Test
    fun `up next stands while paused and goes on from there`() {
        standsAndGoesOn("Up next in", credits)

        screen.waitWithoutFrames("the next episode") { opened == listOf("t2") }
    }

    @Test
    fun `the preview's card stands while paused and goes on from there`() {
        standsAndGoesOn("Next episode ▶ in", *teaser.toTypedArray())

        screen.waitWithoutFrames("the next episode") { opened == listOf("t2") }
    }

    @Test
    fun `paused twice, it goes on each time from where it stood`() {
        val player = counting("Skipping intro in", intro)

        for (stood in listOf(2, 1)) {
            pass(1)
            check(shows("Skipping intro in ${stood}s")) { "not at $stood s" }
            pause(player)
            pass(30)
            check(shows("Skipping intro in ${stood}s")) { "did not stand at $stood s" }
            play(player)
        }
        pass(1)

        assertEquals(660_000L, at(player))
    }

    @Test
    fun `a pause from another device stands it the same way`() {
        val player = counting("Skipping intro in", intro)

        ask("pause")
        pass(60)

        check(shows("Skipping intro in 3s"))
        assertEquals(600_000L, at(player))
    }

    @Test
    fun `a title that loads is not paused, the countdown goes on`() {
        val player = counting("Skipping intro in", intro)
        assertEquals(Player.STATE_BUFFERING, onMain { player.playbackState })

        pass(3)

        assertEquals(660_000L, at(player))
    }

    @Test
    fun `a jump out takes the card away, a jump back counts from the full number`() {
        val player = counting("Skipping intro in", intro)
        pass(2)

        jump(player, 100)
        check(!showsCard()) { "the card stayed" }
        pass(10)
        assertEquals(100_000L, at(player))
        assertEquals(emptyList<String>(), opened)

        jump(player, 600)
        pass(1)
        check(shows("Skipping intro in 2s") || shows("Skipping intro in 3s")) { "not from the full number" }
    }

    @Test
    fun `a jump out of the credits keeps the next episode away`() {
        val player = counting("Up next in", credits)

        jump(player, 100)
        pass(10)

        check(!showsCard())
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun `a jump from another device takes the card the same way`() {
        val player = counting("Skipping intro in", intro)

        ask("seek", positionSec = 100)
        pass(10)

        check(!showsCard())
        assertEquals(100_000L, at(player))
    }

    @Test
    fun `back cancels it while paused, and it stays away`() {
        val player = counting("Skipping intro in", intro)
        pause(player)

        back()
        check(!showsCard()) { "the card stayed" }
        play(player)
        jump(player, 100)
        jump(player, 600)
        pass(10)

        check(!showsCard()) { "the card came back" }
        assertEquals(600_000L, at(player))
    }

    @Test
    fun `the remote's play key plays on from where it stood`() {
        val player = counting("Skipping intro in", intro)
        pass(2)
        compose.runOnIdle { KeyEventBus.dispatch(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE)) }
        pass(10)
        check(shows("Skipping intro in 1s"))

        compose.runOnIdle { KeyEventBus.dispatch(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY)) }
        pass(1)

        assertEquals(660_000L, at(player))
    }

    @Test
    fun `a player that was left fires nothing once it plays again`() {
        val player = counting("Skipping intro in", intro)
        pause(player)
        onTop = false

        play(player)
        pass(10)

        assertEquals(600_000L, at(player))
    }
}

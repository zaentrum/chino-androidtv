package cloud.nalet.chino.tv.ui.player

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The remote's Home key while a title plays (issue 24): the activity stops,
 * and the player pauses and saves the place, where it played on in the
 * background. Coming back finds it paused where it was; a player that comes
 * while the app is in the background does not start; and the place is
 * saved every 10 seconds while the app is in front only. The activity is
 * the test's, driven through its stop and its start again; the player one
 * that plays as Media3 says a player plays.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class PlayerInTheBackgroundTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /** A title at [positionMs] of [durationMs], playing until it is paused. */
    private class Title(private val positionMs: Long, private val durationMs: Long) : SimpleBasePlayer(Looper.getMainLooper()) {
        private var toPlay = true

        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(listOf(MediaItemData.Builder("title").setDurationUs(durationMs * 1000).build()))
            .setPlaybackState(Player.STATE_READY)
            .setPlayWhenReady(toPlay, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setContentPositionMs { positionMs }
            .build()

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            toPlay = playWhenReady
            return Futures.immediateVoidFuture()
        }
    }

    /** The places saved, in seconds: the position and the length. */
    private val saves = mutableListOf<Pair<Int, Int>>()
    private var hidden = 0

    private var player by mutableStateOf<Player?>(null)

    /** The player screen up with [title]. */
    private fun playing(title: Player) {
        player = title
        compose.setContent {
            player?.let { PlayerInTheBackground(player = it, onHidden = { hidden += 1 }, save = { pos, dur -> saves += pos to dur }) }
        }
        compose.waitForIdle()
    }

    /** The remote's Home key: the launcher comes over the app, whose activity stops. */
    private fun home() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitForIdle()
    }

    /** The app opened again: its activity in front once more. */
    private fun openedAgain() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
    }

    @Test
    fun `issue 24 a stop of the activity while a title plays leaves the player paused and the place saved`() {
        val title = Title(positionMs = 754_400, durationMs = 1_500_000)
        playing(title)
        assertTrue(title.isPlaying)

        home()

        assertFalse("paused", title.playWhenReady)
        assertFalse(title.isPlaying)
        assertEquals(listOf(754 to 1500), saves)
        // The quality reports heard of it, as before.
        assertEquals(1, hidden)
    }

    @Test
    fun `issue 24 coming back finds the player paused where it was, and nothing starts it but the person`() {
        val title = Title(positionMs = 754_400, durationMs = 1_500_000)
        playing(title)
        home()

        openedAgain()

        assertFalse("still paused", title.playWhenReady)
        assertEquals(754_400, title.currentPosition)
        assertEquals(listOf(754 to 1500), saves)
        // The person presses play: it plays from there.
        compose.runOnIdle { title.play() }
        assertTrue(title.isPlaying)
    }

    @Test
    fun `issue 24 a player that comes while the app is in the background does not start`() {
        playing(Title(positionMs = 754_400, durationMs = 1_500_000))
        home()

        // The one up rebuilt, as the recovery from an error rebuilds it.
        val rebuilt = Title(positionMs = 754_400, durationMs = 1_500_000)
        compose.runOnIdle { player = rebuilt }
        compose.waitForIdle()

        assertFalse("paused as it comes", rebuilt.playWhenReady)
    }

    @Test
    fun `issue 24 the place is saved every 10 seconds while the app is in front, and not while it is in the background`() {
        compose.mainClock.autoAdvance = false
        playing(Title(positionMs = 754_400, durationMs = 1_500_000))
        compose.mainClock.advanceTimeBy(SAVE_EVERY_MS)
        compose.waitForIdle()
        assertEquals(1, saves.size)

        // The stop's save, and none after it for a minute in the background.
        home()
        assertEquals(2, saves.size)
        compose.mainClock.advanceTimeBy(6 * SAVE_EVERY_MS)
        compose.waitForIdle()
        assertEquals(2, saves.size)

        // In front again: saved every 10 seconds, as before.
        openedAgain()
        compose.mainClock.advanceTimeBy(SAVE_EVERY_MS)
        compose.waitForIdle()
        assertEquals(3, saves.size)
        assertEquals(List(3) { 754 to 1500 }, saves)
    }
}

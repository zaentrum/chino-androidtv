package cloud.nalet.chino.tv.ui.player

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.Player
import cloud.nalet.chino.tv.ChinoTvApp
import cloud.nalet.chino.tv.KeyEventBus
import cloud.nalet.chino.tv.data.SettingsStore
import cloud.nalet.chino.tv.data.api.Segment
import cloud.nalet.chino.tv.data.api.SidecarSubtitle
import cloud.nalet.chino.tv.data.devices.AskAnswer
import cloud.nalet.chino.tv.data.devices.DeviceAsk
import cloud.nalet.chino.tv.data.play.SessionApi
import cloud.nalet.chino.tv.data.play.refusal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.io.IOException
import java.time.Duration
import java.util.concurrent.CountDownLatch

/** Two audio tracks, each in its own folder beside the master, as chino-stream
 *  lays a package out. */
private const val PACKAGE = """#EXTM3U
#EXT-X-VERSION:7
#EXT-X-INDEPENDENT-SEGMENTS
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="English",LANGUAGE="en",DEFAULT=YES,AUTOSELECT=YES,CHANNELS="2",URI="a0/index.m3u8"
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="German",LANGUAGE="de",DEFAULT=NO,AUTOSELECT=YES,CHANNELS="2",URI="audio/1/index.m3u8"
#EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720,CODECS="avc1.64001f,mp4a.40.2",AUDIO="a"
video/index.m3u8
"""

/** What another of the person's devices asks of the player on the screen: done
 *  as the remote does it, or answered with why not (section 14.7.6). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class PlayerAsksTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val screen by lazy { PlayerOnScreen(compose) }
    private val appScope = CoroutineScope(SupervisorJob())
    private val routes = SessionApi { method, _ -> throw IllegalStateException("not a session route: $method") }
    private val players by lazy { (compose.activity.application as ChinoTvApp).container.askedPlayers }

    @Before
    fun setUp() {
        screen.decoders()
        screen.master = PACKAGE
        screen.savedSec = 600
        routes.devices = true
    }

    @After
    fun stop() {
        screen.stop()
        appScope.cancel()
        // The TV's own settings are one for the whole run, and so is who asked
        // for a next or a previous title.
        autoSkip(true)
        for (title in listOf("t0", "t2")) CarriedFrom.take(title, "viewer")
    }

    /** Auto-skip intros, the TV's own. Off where a test stands inside a part
     *  and is not about the countdown, which would move the player by itself
     *  some seconds on. */
    private fun autoSkip(on: Boolean) = runBlocking { SettingsStore(compose.activity).setAutoSkipIntro(on) }

    private var shown by mutableStateOf(true)
    private var left = 0
    private val opened = mutableListOf<String>()
    private var onTop = true
    private var onScreen by mutableStateOf<PlayerViewModel?>(null)

    /** The view model of the player on the screen; another one is another
     *  player's screen. */
    private var vm: PlayerViewModel
        get() = checkNotNull(onScreen)
        set(value) {
            onScreen = value
        }

    private fun show(sessions: Boolean = false) {
        vm = screen.viewModel(sessions = if (sessions) routes.sessions(appScope) else null)
        screen.show {
            if (shown) {
                key(vm) {
                    PlayerScreen(
                        viewModel = vm,
                        onPlayNext = { opened += it },
                        onClose = { left += 1; shown = false },
                        isOnTop = { onTop },
                    )
                }
            }
        }
    }

    private fun playing(sessions: Boolean = false): Player {
        show(sessions)
        return screen.player()
    }

    /** Asks the player on the screen; null where it did neither. */
    private fun ask(
        what: String,
        positionSec: Int? = null,
        part: String? = null,
        track: String? = null,
        from: String? = "Alex's phone",
        late: () -> Boolean = { false },
    ): AskAnswer? {
        val answer = CoroutineScope(Dispatchers.Main.immediate).async {
            val player = checkNotNull(players.current) { "no player takes asks" }
            player.obey(DeviceAsk("q", from, 0, what, positionSec, part, track), late)
        }
        screen.waitFor("an answer to $what") { answer.isCompleted }
        return answer.getCompleted()
    }

    private fun <T> onMain(read: () -> T): T = compose.runOnIdle(read)

    private fun showsFrom(name: String = "Alex's phone") =
        compose.onNodeWithText("from $name").assertExists()

    private fun hidden() {
        compose.mainClock.advanceTimeBy(9_000)
        compose.waitForIdle()
    }

    private fun key(code: Int) = compose.runOnIdle { KeyEventBus.dispatch(KeyEvent(KeyEvent.ACTION_DOWN, code)) }

    @Test
    fun `pause from a phone pauses, and shows the controls with who asked and the focus on play`() {
        val player = playing()
        hidden()
        compose.onNodeWithContentDescription("Pause").assertDoesNotExist()

        val answer = ask("pause")

        assertFalse(onMain { player.playWhenReady })
        assertEquals(AskAnswer(true, "paused", 600), answer)
        showsFrom()
        compose.onNodeWithContentDescription("Play").assertIsFocused()
    }

    @Test
    fun `the line goes with the controls, and play has the focus where they stood already`() {
        val player = playing()
        screen.focus("Playback speed")

        ask("pause")

        compose.onNodeWithContentDescription("Play").assertIsFocused()
        hidden()
        compose.onNodeWithText("from Alex's phone").assertDoesNotExist()
        assertFalse(onMain { player.playWhenReady })

        // Shown again by the TV's own remote, they say nothing of the phone.
        key(KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Play").assertExists()
        compose.onNodeWithText("from Alex's phone").assertDoesNotExist()
    }

    @Test
    fun `an ask with no name, or one of spaces, is from another device`() {
        playing()

        for (name in listOf(null, "", "   ")) {
            hidden()
            compose.onNodeWithText("from another device").assertDoesNotExist()

            ask("pause", from = name)

            compose.onNodeWithText("from another device").assertExists()
        }
    }

    @Test
    fun `a key of the TV's own remote takes the line away, the controls stay`() {
        val player = playing()

        for (code in listOf(KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_DPAD_DOWN)) {
            ask("pause")
            showsFrom()

            key(code)
            compose.waitForIdle()

            compose.onNodeWithText("from Alex's phone").assertDoesNotExist()
            compose.onNodeWithContentDescription("Playback speed").assertExists()
        }
        assertFalse(onMain { player.playWhenReady })
    }

    @Test
    fun `a click in the player takes the line away, the controls stay`() {
        playing()
        ask("pause")
        showsFrom()

        compose.onRoot().performTouchInput { click(center) }
        compose.waitForIdle()

        compose.onNodeWithText("from Alex's phone").assertDoesNotExist()
        compose.onNodeWithContentDescription("Playback speed").assertExists()
    }

    @Test
    fun `an ask leaves the focus in a menu that is open`() {
        val player = playing()
        screen.ok("Audio track")
        val row = compose.onNode(isFocused()).fetchSemanticsNode().id

        ask("pause")
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()

        assertEquals(row, compose.onNode(isFocused()).fetchSemanticsNode().id)
        assertFalse(onMain { player.playWhenReady })
    }

    @Test
    fun `a long name is cut after 32 characters`() {
        playing()

        ask("pause", from = "The telephone in the upstairs hallway")

        showsFrom("The telephone in the upstairs ha…")
    }

    @Test
    fun `play, seek, back and forward, each answered with the state after it`() {
        val player = playing()
        ask("pause")

        assertEquals(AskAnswer(true, "loading", 600), ask("play"))
        assertTrue(onMain { player.playWhenReady })
        assertEquals(AskAnswer(true, "loading", 1_200), ask("seek", positionSec = 1_200))
        assertEquals(1_200_000L, onMain { player.currentPosition })
        assertEquals(AskAnswer(true, "loading", 1_210), ask("forward"))
        assertEquals(AskAnswer(true, "loading", 1_200), ask("back"))
        // Past the end is the end, as the scrubber has it.
        assertTrue(ask("seek", positionSec = 99_999)?.positionSec in 7_199..7_200)
        assertEquals(AskAnswer.NOT_NOW, ask("seek"))
    }

    @Test
    fun `the remote's keys do the same as the asks`() {
        val player = playing()

        key(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
        assertEquals(610_000L, onMain { player.currentPosition })
        ask("back")
        key(KeyEvent.KEYCODE_MEDIA_REWIND)
        assertEquals(590_000L, onMain { player.currentPosition })
        ask("pause")
        key(KeyEvent.KEYCODE_MEDIA_PLAY)
        assertTrue(onMain { player.playWhenReady })
    }

    @Test
    fun `skip skips the part it names, and no other`() {
        autoSkip(false)
        screen.segments = listOf(
            Segment("intro", 590_000, 660_000),
            Segment("credits", 7_000_000, 7_200_000),
        )
        val player = playing()

        assertEquals("a late one for another part", AskAnswer.NOT_NOW, ask("skip", part = "credits"))
        assertEquals(AskAnswer.NOT_NOW, ask("skip"))
        assertEquals(600_000L, onMain { player.currentPosition })
        assertEquals(AskAnswer(true, "loading", 660), ask("skip", part = "intro"))
        assertEquals(660_250L, onMain { player.currentPosition })
        assertEquals("behind it", AskAnswer.NOT_NOW, ask("skip", part = "intro"))
    }

    @Test
    fun `a skip from a phone ends the countdown that ran for that part`() {
        screen.segments = listOf(Segment("intro", 590_000, 660_000))
        val player = playing()
        screen.waitFor("the countdown") {
            compose.onAllNodesWithText("Skipping intro", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        ask("skip", part = "intro")
        ask("seek", positionSec = 100)
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitForIdle()

        // Nothing takes the player back to the end of the intro.
        assertEquals(100_000L, onMain { player.currentPosition })
    }

    @Test
    fun `audio is picked by the name the title's tracks have`() {
        val player = playing()

        assertEquals(true, ask("audio", track = "audio/1")?.done)
        screen.waitFor("German") { player.audioLanguage() == "de" }
        assertEquals(true, ask("audio", track = "a0")?.done)
        screen.waitFor("English") { player.audioLanguage() == "en" }

        assertEquals(AskAnswer.refused("cannot_play"), ask("audio", track = "a7"))
        assertEquals(AskAnswer.refused("cannot_play"), ask("audio"))
        assertEquals("en", onMain { player.audioLanguage() })
    }

    @Test
    fun `a track asked for before the player knows its tracks is not now`() {
        screen.masterHeld = CountDownLatch(1)
        show()
        screen.waitFor("a player") { screen.playerIsUp }

        assertEquals(AskAnswer.NOT_NOW, ask("audio", track = "a0"))
        assertEquals(AskAnswer.NOT_NOW, ask("subtitles", track = "sub-7"))

        screen.masterHeld?.countDown()
        screen.player()
        assertEquals(AskAnswer.refused("cannot_play"), ask("audio", track = "a7"))
    }

    @Test
    fun `subtitles are picked by the sidecar's id, and none turns them off`() {
        screen.sidecars = listOf(SidecarSubtitle("sub-7", "German", "de", "/api/v1/play/subs/sub-7.vtt"))
        val player = playing(sessions = true)

        assertEquals(true, ask("subtitles", track = "sub-7")?.done)
        screen.waitFor("the subtitle on") { selectedSubtitle(player.currentTracks) != null }
        screen.waitFor("the beat says it") { routes.beats.any { it.second.subtitle?.toString() == "\"sub-7\"" } }

        assertEquals(true, ask("subtitles")?.done)
        screen.waitFor("none on") { selectedSubtitle(player.currentTracks) == null }
        screen.waitFor("the beat says none") { routes.beats.last().second.subtitle?.toString() == "null" }

        assertEquals(AskAnswer.refused("cannot_play"), ask("subtitles", track = "sub-9"))
        assertNull(onMain { selectedSubtitle(player.currentTracks) })
    }

    @Test
    fun `the beat says the speed the title plays at`() {
        val player = playing(sessions = true)
        screen.waitFor("the first beat") { routes.beats.any { it.second.rate == 1f } }

        onMain { player.setPlaybackSpeed(1.5f) }

        screen.waitFor("the speed") { routes.beats.last().second.rate == 1.5f }
    }

    @Test
    fun `a title at its end is paused, and play there is not now`() {
        val player = playing(sessions = true)
        // The test's server has no picture to play to an end: a player with
        // nothing left in it is at its end, still told to play.
        onMain { player.clearMediaItems() }
        screen.waitFor("the end") { player.playbackState == Player.STATE_ENDED }
        assertTrue(onMain { player.playWhenReady })

        screen.waitFor("the beat says it stands") { routes.beats.lastOrNull()?.second?.state == "paused" }
        assertEquals(AskAnswer.NOT_NOW, ask("play"))
        assertTrue(onMain { player.playWhenReady })
    }

    @Test
    fun `the beat says what plays, and says at once what was done`() {
        autoSkip(false)
        screen.segments = listOf(Segment("recap", 590_000, 660_000))
        playing(sessions = true)

        screen.waitFor("what plays") { routes.beats.any { it.second.audio == "a0" && it.second.durationSec == 7_200 } }
        val first = routes.beats.last().second
        assertEquals("loading" to 600, first.state to first.positionSec)
        assertEquals(1f, first.rate)
        assertEquals("\"recap\"", first.part.toString())

        val before = routes.beats.size
        ask("pause")
        screen.waitFor("paused") { routes.beats.size > before && routes.beats.last().second.state == "paused" }
        ask("seek", positionSec = 1_200)
        screen.waitFor("the move") { routes.beats.last().second.positionSec == 1_200 }
        assertEquals("null", routes.beats.last().second.part.toString())
    }

    @Test
    fun `what this TV can't do is answered so`() {
        val player = playing()

        assertEquals(AskAnswer.refused("cannot_play"), ask("volume"))
        assertEquals(AskAnswer.refused("cannot_play"), ask("start"))
        assertEquals("a film has no next episode", AskAnswer.NOT_NOW, ask("next"))
        assertEquals(AskAnswer.NOT_NOW, ask("previous"))
        assertTrue(onMain { player.playWhenReady })
        compose.onNodeWithText("from Alex's phone").assertDoesNotExist()
    }

    @Test
    fun `next and previous go where the remote's buttons go`() {
        screen.episodes = listOf("t0", "t1", "t2")
        playing()

        assertEquals(AskAnswer(true, "loading", 0), ask("next"))
        assertEquals(listOf("t2"), opened)
        assertEquals(AskAnswer(true, "loading", 0), ask("previous"))
        assertEquals(listOf("t2", "t0"), opened)
        // The player of the one asked for says who asked.
        assertEquals("Alex's phone", CarriedFrom.take("t0", "viewer"))
    }

    @Test
    fun `who asked goes to the player of that title and that account, and to no other`() {
        screen.episodes = listOf("t0", "t1", "t2")
        val first = playing()
        ask("next")

        // Another title opened by hand, then the asked one for another account.
        vm = screen.viewModel("t0")
        val second = screen.player(after = first)
        compose.onNodeWithText("from", substring = true).assertDoesNotExist()
        vm = screen.viewModel("t2", account = "somebody")
        val third = screen.player(after = second)
        compose.onNodeWithText("from", substring = true).assertDoesNotExist()

        vm = screen.viewModel("t2")
        screen.player(after = third)
        screen.waitFor("the line") {
            compose.onAllNodesWithText("from Alex's phone").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `who asked is carried for 20 seconds and no longer`() {
        CarriedFrom.hold("Alex's phone", "t2", "viewer")
        ShadowSystemClock.advanceBy(Duration.ofSeconds(19))
        assertEquals("Alex's phone", CarriedFrom.take("t2", "viewer"))

        CarriedFrom.hold("Alex's phone", "t2", "viewer")
        ShadowSystemClock.advanceBy(Duration.ofSeconds(20))
        assertNull(CarriedFrom.take("t2", "viewer"))
    }

    @Test
    fun `a next that is late by the time the episode is known goes nowhere`() {
        screen.episodes = listOf("t1", "t2")
        var late = false
        screen.whenNextAsked = { late = true }
        playing()

        assertNull(ask("next", late = { late }))

        assertEquals(emptyList<String>(), opened)
        assertNull(CarriedFrom.take("t2", "viewer"))
    }

    @Test
    fun `no next episode is not now`() {
        screen.episodes = listOf("t0", "t1")
        playing()

        assertEquals(AskAnswer.NOT_NOW, ask("next"))
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun `stop leaves the player, as the remote's Stop does`() {
        playing()

        assertEquals(AskAnswer(true, positionSec = 600), ask("stop"))

        assertEquals(1, left)
        screen.waitFor("the player gone") { !screen.playerIsUp }
        assertNull("nothing takes asks any more", players.current)
    }

    @Test
    fun `an ask that arrives as the player is left does nothing`() {
        val player = playing()
        onTop = false

        for (what in listOf("play", "pause", "seek", "stop", "next")) {
            assertEquals(what, AskAnswer.NOT_NOW, ask(what, positionSec = 5))
        }
        assertEquals(0, left)
        assertEquals(600_000L, onMain { player.currentPosition })
    }

    @Test
    fun `while the title is prepared it is not now, and stop leaves`() {
        screen.tokenHeld = CompletableDeferred()
        show()
        compose.waitForIdle()

        assertEquals(AskAnswer.NOT_NOW, ask("play"))
        assertEquals(AskAnswer(true), ask("stop"))
        assertEquals(1, left)
    }

    @Test
    fun `at the limit of streams play is refused with it, and opens nothing`() {
        routes.everyOpen = { refusal(409, """{"error":"too_many_streams","maxStreams":1,"sessions":[]}""") }
        show(sessions = true)
        screen.waitFor("the dialog") { vm.playingElsewhere.value != null }

        assertEquals(AskAnswer.refused("too_many_streams"), ask("play"))

        assertEquals(1, routes.opens.size)
        assertFalse(screen.playerIsUp)
    }

    @Test
    fun `a title whose rights went is not there to play`() {
        routes.everyOpen = { refusal(404, """{"error":"title_not_found"}""") }
        show(sessions = true)
        screen.waitFor("the stop") { vm.state.value is PlayerUiState.Error }

        assertEquals(AskAnswer.refused("title_not_found"), ask("play"))
        assertFalse(screen.playerIsUp)
    }

    @Test
    fun `a trailer that isn't there is not there to play`() {
        vm = screen.viewModel(mode = PlayMode.Extra("t1", "x1"))
        screen.show { PlayerScreen(viewModel = vm, onClose = { left += 1 }) }
        screen.waitFor("not available") { vm.state.value is PlayerUiState.NotAvailable }

        assertEquals(AskAnswer.refused("title_not_found"), ask("play"))
    }

    @Test
    fun `a stream an admin stopped is not started again from a phone`() {
        val player = playing(sessions = true)
        routes.everyBeat = { refusal(410, """{"error":"session_ended","by":"admin"}""") }
        // The pause is a change: its beat hears of the stop.
        ask("pause")
        screen.waitFor("the stop") { vm.state.value is PlayerUiState.StreamStopped }
        screen.waitFor("the player gone") { !screen.playerIsUp }

        assertEquals(AskAnswer.refused("session_ended"), ask("play"))

        assertEquals(1, routes.opens.size)
        assertFalse(onMain { player.isPlaying })
    }

    @Test
    fun `handed over, the place is saved, the state from before is answered and the player leaves`() {
        val player = playing(sessions = true)
        screen.waitFor("the first beat") { routes.beats.isNotEmpty() }

        val handover = CoroutineScope(Dispatchers.Main.immediate).async {
            players.obey(DeviceAsk("q", "Alex's phone", 0, "handover", itemId = "t1"), "viewer") { false }
        }
        screen.waitFor("handed over") { handover.isCompleted }

        assertEquals(AskAnswer.done("playing", 600), handover.getCompleted())
        assertEquals(listOf(600), screen.saved.toList())
        assertEquals(1, left)
        assertFalse(onMain { player.isPlaying })
    }

    @Test
    fun `a title another device took over ends the player`() {
        playing(sessions = true)
        routes.everyBeat = { refusal(410, """{"error":"session_ended","by":"self","moved":true}""") }
        // The pause is a change: its beat hears of the move.
        ask("pause")

        screen.waitFor("the player gone") { !screen.playerIsUp }

        assertEquals(1, left)
    }

    @Test
    fun `a player that could not load answers not now`() {
        screen.tokenFails = IOException("unreachable")
        show()
        screen.waitFor("the stop") { vm.state.value is PlayerUiState.Error }

        assertEquals(AskAnswer.NOT_NOW, ask("play"))
    }
}

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.tv.data.devices

import android.view.KeyEvent
import cloud.nalet.chino.tv.data.api.InfoAudio
import cloud.nalet.chino.tv.data.play.OpenedPlaySession
import cloud.nalet.chino.tv.data.play.TookPlaySession
import cloud.nalet.chino.tv.data.play.refusal
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** A title another device starts on the TV, and the stream it moves here or
 *  takes from here: whose player plays, whose place is saved, and what is on
 *  the screen, at each step that can go wrong. The stage fails where two
 *  play. */
class DeviceStartTest {
    private fun stage(block: suspend TestScope.(Stage) -> Unit) = runTest { block(Stage(this)) }

    private val notNow = AskAnswer.NOT_NOW

    private fun answer(status: Int, code: String? = null, by: String? = null) = refusal(
        status,
        if (code == null) "{}" else """{"error":"$code"${by?.let { ""","by":"$it"""" }.orEmpty()}}""",
    )

    /** Nothing came of it: the other device plays on, nothing was saved for it
     *  from here, and nothing of the start is on the screen. */
    private fun Stage.stayedThere() {
        assertTrue("the other device plays on", server.other.plays)
        assertEquals(emptyList<String>(), server.saves.filter { it.startsWith("tv item-1 ") })
        assertEquals(emptyList<TvPlayer>(), screens.filter { it.order != null })
    }

    /** The title moved here by the person, on this TV. */
    private fun TestScope.movedHere(stage: Stage, account: String = "anna") =
        backgroundScope.async(start = CoroutineStart.UNDISPATCHED) {
            stage.players.startHere(StartWish("item-1", session = "old"), account)
        }

    @Test
    fun `a title moved here on this TV starts as another device's does, and names no sender`() = stage { stage ->
        val answer = stage.outcome(movedHere(stage))

        assertEquals(AskAnswer.done("playing", 601), answer)
        assertTrue(stage.top.plays)
        assertFalse(stage.server.other.plays)
        assertEquals(listOf("open item-1 from old", "take old s1"), stage.server.calls.take(2))
        assertEquals(emptyList<String>(), stage.top.did.filter { it.startsWith("from") })
    }

    @Test
    fun `a move here the person ends says nothing, one that fails says why`() = stage { _ ->
        val ended = Stage(this)
        val first = movedHere(ended)
        ended.pass(500)
        assertTrue(ended.players.takesKey(KeyEvent.KEYCODE_DPAD_CENTER, down = true, repeat = 0))
        assertNull(ended.outcome(first))
        ended.stayedThere()

        val missing = Stage(this)
        missing.why = "title_not_found"
        assertEquals("title_not_found", missing.outcome(movedHere(missing))?.reason)

        val behind = Stage(this)
        behind.inFront = false
        assertEquals(notNow, behind.outcome(movedHere(behind)))
        behind.stayedThere()

        val busy = Stage(this)
        busy.loadsInMs = null
        busy.start()
        busy.pass(500)
        assertEquals("one at a time", notNow, busy.outcome(movedHere(busy)))
    }

    @Test
    fun `a title is moved here and goes on where the other device stood`() = stage { stage ->
        val start = stage.start()
        stage.pass(900)
        assertTrue(stage.server.other.plays)
        assertFalse(stage.top.plays)
        val answer = stage.outcome(start)

        assertEquals(AskAnswer.done("playing", 601), answer)
        assertEquals("item-1", stage.top.itemId)
        assertTrue(stage.top.plays)
        assertFalse(stage.server.other.plays)
        // Its own place first, then this TV's, and none before the take.
        assertEquals(listOf("other item-1 601", "tv item-1 601"), stage.server.saves)
        assertEquals(listOf("open item-1 from old", "take old s1"), stage.server.calls.take(2))
        assertEquals("from Alex's phone", stage.top.did.last())
    }

    @Test
    fun `whatever the time it loads the other device plays on until the take`() = stage { stage ->
        // Fifteen seconds and a little leave time for a take, nineteen none.
        for ((loadsInMs, moves) in listOf(1_000L to true, 15_500L to true, 19_000L to false, null to false)) {
            val one = Stage(this)
            one.loadsInMs = loadsInMs
            val answer = one.outcome(one.start())
            if (moves) {
                assertEquals("$loadsInMs", true, answer?.done)
                assertTrue(one.top.plays)
            } else {
                assertEquals("$loadsInMs", notNow, answer)
                one.stayedThere()
                assertEquals(0, one.server.calls.count { it.startsWith("take") })
            }
        }
        assertEquals(0, stage.screens.size)
    }

    @Test
    fun `loading is given up four seconds before the end`() = stage { stage ->
        stage.loadsInMs = null
        val start = stage.start()
        stage.pass(15_900)
        assertTrue(start.isActive)
        stage.pass(200)
        assertEquals(notNow, start.await())
    }

    @Test
    fun `a take that is out is finished past that point`() = stage { stage ->
        stage.loadsInMs = 15_500
        stage.server.takes += { stage.server.handOver(tookMs = 3_000) }
        val answer = stage.outcome(stage.start())
        assertEquals(true, answer?.done)
        assertTrue(stage.top.plays)
    }

    @Test
    fun `an ask read late is neither done nor answered`() = stage { stage ->
        assertNull(stage.start(lateMs = 20_001).await())
        assertEquals(emptyList<String>(), stage.server.calls)
    }

    @Test
    fun `a take without an answer is sent once more as it was`() = stage { stage ->
        stage.server.takes += {
            stage.server.handOver()
            throw IOException("lost")
        }
        stage.server.takes += { TookPlaySession(600, "playing") }
        assertEquals(AskAnswer.done("playing", 600), stage.outcome(stage.start()))
        assertEquals(listOf("take old s1", "take old s1"), stage.server.calls.filter { it.startsWith("take") })
        assertEquals(1, stage.server.opened.size)
    }

    @Test
    fun `after a server error or a session that ran out it is opened and taken once more`() = stage { _ ->
        val again = listOf<suspend () -> TookPlaySession>(
            { throw answer(500) },
            { throw answer(502) },
            { throw answer(410, "session_ended", by = "timeout") },
        )
        for ((i, first) in again.withIndex()) {
            val stage = Stage(this)
            stage.server.takes += first
            assertEquals("case $i", true, stage.outcome(stage.start())?.done)
            assertEquals(
                listOf("open item-1 from old", "take old s1", "open item-1 from old", "take old s2"),
                stage.server.calls.take(4),
            )
        }
        // Twice, and the title stays where it is.
        for ((i, both) in again.withIndex()) {
            val stage = Stage(this)
            stage.server.takes += both
            stage.server.takes += both
            assertEquals("case $i", notNow, stage.outcome(stage.start()))
            assertEquals(2, stage.server.calls.count { it.startsWith("take") })
            stage.stayedThere()
        }
    }

    @Test
    fun `the second session's take is also sent once more`() = stage { stage ->
        repeat(3) { stage.server.takes += { throw IOException("lost") } }
        assertEquals(true, stage.outcome(stage.start())?.done)
        assertEquals(
            listOf("take old s1", "take old s1", "take old s2", "take old s2"),
            stage.server.calls.filter { it.startsWith("take") },
        )
    }

    @Test
    fun `a refused take is not sent again`() = stage { _ ->
        val refused = listOf(409 to "other_title", 409 to "not_waiting", 404 to null, 503 to "devices_unavailable", 410 to "session_ended")
        for ((status, code) in refused) {
            val stage = Stage(this)
            stage.server.takes += { throw answer(status, code, by = "admin") }
            assertEquals("$status $code", notNow, stage.outcome(stage.start()))
            assertEquals(1, stage.server.calls.count { it.startsWith("take") })
            stage.stayedThere()
        }
    }

    @Test
    fun `a refused opening says why and leaves the other device alone`() = stage { _ ->
        // To take over: neither the limit nor a missing session is the title's.
        for ((status, code, why) in listOf(
            Triple(409, "too_many_streams", "not_now"),
            Triple(404, "title_not_found", "title_not_found"),
            Triple(503, "session_unchecked", "not_now"),
            Triple(500, null, "not_now"),
        )) {
            val stage = Stage(this)
            stage.server.openings += { throw answer(status, code) }
            assertEquals("$status $code", AskAnswer.refused(why), stage.outcome(stage.start()))
            stage.stayedThere()
        }
        // An ordinary one: its own code.
        for ((code, status) in listOf("too_many_streams" to 409, "title_not_found" to 404)) {
            val stage = Stage(this)
            stage.server.openings += { throw answer(status, code) }
            assertEquals(AskAnswer.refused(code), stage.outcome(stage.start(session = null)))
            assertEquals(0, stage.screens.size)
        }
    }

    @Test
    fun `where the server knows nothing to take it is an ordinary start`() = stage { stage ->
        stage.server.fromKept = false
        stage.server.other.pause()
        val answer = stage.outcome(stage.start(paused = false))
        assertEquals(AskAnswer.done("playing", 300), answer)
        assertEquals(0, stage.server.calls.count { it.startsWith("take") })
        assertEquals(listOf("tv item-1 300"), stage.server.saves)
    }

    @Test
    fun `a start without a session begins where it is told, paused or not`() = stage { _ ->
        for (paused in listOf(true, false)) {
            val stage = Stage(this)
            stage.server.other.pause()
            val answer = stage.outcome(stage.start(session = null, positionSec = 77, paused = paused))
            assertEquals(AskAnswer.done(if (paused) "paused" else "playing", 77), answer)
            assertEquals(!paused, stage.top.plays)
        }
    }

    @Test
    fun `the other device's pause is taken over`() = stage { stage ->
        stage.server.takes += { stage.server.handOver(paused = true) }
        assertEquals("paused", stage.outcome(stage.start())?.state)
        assertFalse(stage.top.plays)
        assertEquals("tv item-1 601", stage.server.saves.last())
    }

    @Test
    fun `the take's place never lies past the end, and no place is the player's own`() = stage { _ ->
        val past = Stage(this)
        past.server.takes += { past.server.handOver().copy(positionSec = 9_999) }
        assertEquals(3_599, past.outcome(past.start())?.positionSec)
        val none = Stage(this)
        none.server.takes += { none.server.handOver().copy(positionSec = null) }
        assertEquals(300, none.outcome(none.start())?.positionSec)
    }

    @Test
    fun `what plays here is left with its place, and is back where nothing comes of it`() = stage { _ ->
        for (moves in listOf(true, false)) {
            val stage = Stage(this)
            val here = TvPlayer(stage, "item-9", atMs = 50_000, plays = true)
            stage.show(here)
            if (!moves) stage.server.takes += { throw answer(503) }
            val answer = stage.outcome(stage.start())
            assertEquals(moves, answer?.done)
            assertEquals(1, stage.screens.size)
            assertEquals("tv item-9 50", stage.server.saves.first())
            assertEquals(listOf("vacate"), here.did)
            assertEquals(if (moves) "item-1" else "item-9", stage.top.itemId)
            assertTrue(stage.top.plays)
            if (!moves) {
                assertEquals(50, stage.top.positionMs() / 1000)
                stage.stayedThere()
            }
        }
    }

    /** Still loading it says no place, and saves none. */
    @Test
    fun `a title that was still loading is back unless it was stopped`() = stage { _ ->
        for ((why, stops) in listOf(null to false, null to true, "session_ended" to false)) {
            val stage = Stage(this)
            val here = TvPlayer(stage, "item-9")
            here.knowsPlace = false
            here.why = why
            stage.show(here)
            stage.loadsInMs = null
            val start = stage.start()
            stage.pass(500)
            assertEquals("item-1", stage.top.itemId)
            if (stops) stage.ask("stop")
            assertEquals(notNow, stage.outcome(start))
            val back = if (why == null && !stops) listOf("item-9") else emptyList()
            assertEquals("$why $stops", back, stage.screens.map { it.itemId })
            assertEquals(emptyList<String>(), stage.server.saves)
        }
    }

    @Test
    fun `a paused title here is back paused`() = stage { stage ->
        stage.show(TvPlayer(stage, "item-9", atMs = 50_000, plays = false))
        stage.loadsInMs = null
        assertEquals(notNow, stage.outcome(stage.start()))
        assertEquals("item-9", stage.top.itemId)
        assertFalse(stage.top.plays)
    }

    @Test
    fun `a title the account can't have takes nothing away`() = stage { stage ->
        val here = TvPlayer(stage, "item-9", atMs = 50_000, plays = true)
        stage.show(here)
        stage.why = "title_not_found"
        assertEquals(AskAnswer.refused("title_not_found"), stage.outcome(stage.start()))
        assertEquals(here, stage.top)
        assertTrue(here.plays)
        assertEquals(emptyList<String>(), stage.server.calls)
    }

    /** What ends a start before its take is sent, at each step. */
    @Test
    fun `anything done here before the take ends it`() = stage { _ ->
        val ends = mapOf<String, Stage.() -> Unit>(
            "a key" to { players.takesKey(KeyEvent.KEYCODE_BACK, down = true, repeat = 0) },
            "the app put away" to {
                inFront = false
                players.putAway()
            },
            "the player left" to { screens.lastOrNull()?.let(::close) },
        )
        for ((what, end) in ends) {
            for (atMs in listOf(20L, 500L, 1_000L)) {
                val stage = Stage(this)
                val start = stage.start()
                stage.pass(atMs)
                stage.end()
                if (what == "the player left" && atMs == 20L) {
                    // Nothing is on the screen to be left yet.
                    assertEquals(true, stage.outcome(start)?.done)
                    continue
                }
                assertEquals("$what at $atMs", notNow, stage.outcome(start))
                assertEquals("$what at $atMs", 0, stage.server.calls.count { it.startsWith("take") })
                stage.stayedThere()
            }
        }
    }

    /** A TV sent to standby, or to another input, tells the app so a moment
     *  later, or not at all: it is looked at again before the take. */
    @Test
    fun `an app that is in front no more takes nothing over`() = stage { stage ->
        val start = stage.start()
        stage.pass(500)
        stage.inFront = false
        assertEquals(notNow, stage.outcome(start))
        assertEquals(0, stage.server.calls.count { it.startsWith("take") })
        stage.stayedThere()
    }

    @Test
    fun `nor does it begin where nothing is to be taken`() = stage { stage ->
        stage.server.other.pause()
        val start = stage.start(session = null)
        stage.pass(500)
        stage.inFront = false
        assertEquals(notNow, stage.outcome(start))
        assertEquals(emptyList<String>(), stage.server.saves)
        assertEquals(0, stage.screens.size)
    }

    @Test
    fun `another account ends it`() = stage { stage ->
        val start = stage.start()
        stage.account = "ben"
        assertEquals(notNow, stage.outcome(start))
        stage.stayedThere()
        // And what the first account's connection still brings.
        assertEquals(
            notNow,
            stage.players.obey(DeviceAsk(id = "a3", what = "start", itemId = "item-1", endsAtMs = 40_000), "anna") { false },
        )
    }

    @Test
    fun `once the take is sent a key does nothing, and a stop ends it`() = stage { _ ->
        val pressed = Stage(this)
        val start = pressed.start()
        pressed.pass(1_250)
        assertEquals(1, pressed.server.calls.count { it.startsWith("take") })
        assertTrue(pressed.players.takesKey(KeyEvent.KEYCODE_BACK, down = true, repeat = 0))
        assertEquals(true, pressed.outcome(start)?.done)

        val stopped = Stage(this)
        val other = stopped.start()
        stopped.pass(1_250)
        val stop = async { stopped.ask("stop") }
        assertEquals(notNow, stopped.outcome(other))
        assertEquals(AskAnswer.done(), stop.await())
        stopped.pass(5_000)
        assertEquals(0, stopped.screens.size)
        assertEquals(listOf("other"), stopped.server.saves.map { it.substringBefore(' ') })
    }

    @Test
    fun `a stop ends a start at every step, and what played stays closed`() = stage { _ ->
        for (atMs in listOf(200L, 900L, 1_250L)) {
            val stage = Stage(this)
            stage.show(TvPlayer(stage, "item-9", atMs = 50_000, plays = true))
            val start = stage.start()
            stage.pass(atMs)
            assertEquals("$atMs", AskAnswer.done(), stage.ask("stop"))
            assertEquals("$atMs", notNow, stage.outcome(start))
            assertEquals("$atMs", 0, stage.screens.size)
        }
    }

    @Test
    fun `after the take a stop is an ordinary one`() = stage { stage ->
        stage.saveMs = 800
        val start = stage.start()
        stage.pass(1_700)
        assertTrue(stage.top.plays)
        val here = stage.top
        val stop = async { stage.ask("stop") }
        assertEquals(true, stage.outcome(start)?.done)
        assertEquals(true, stop.await()?.done)
        assertEquals("stop", here.did[here.did.lastIndex - 1])
        assertEquals(0, stage.screens.size)
    }

    @Test
    fun `put away after the take was sent the title stands at its place`() = stage { stage ->
        val start = stage.start()
        stage.pass(1_250)
        stage.inFront = false
        stage.players.putAway()
        assertEquals(AskAnswer.done("paused", 601), stage.outcome(start))
        assertFalse(stage.top.plays)
        assertEquals("tv item-1 601", stage.server.saves.last())
    }

    @Test
    fun `an app put away starts nothing`() = stage { stage ->
        stage.inFront = false
        assertEquals(notNow, stage.outcome(stage.start()))
        assertEquals(emptyList<String>(), stage.server.calls)
    }

    @Test
    fun `a second start and every other ask but stop wait`() = stage { stage ->
        val first = stage.start()
        stage.pass(500)
        assertEquals(notNow, stage.outcome(stage.start(itemId = "item-2")))
        for (what in listOf("play", "pause", "handover", "next")) assertEquals(what, notNow, stage.ask(what))
        assertEquals(true, stage.outcome(first)?.done)
        assertEquals("item-1", stage.top.itemId)
        assertEquals(1, stage.server.opened.size)
    }

    @Test
    fun `a screen that is not the started player is never taken away`() = stage { stage ->
        stage.loadsInMs = null
        val start = stage.start()
        stage.pass(500)
        val above = TvPlayer(stage, "item-7")
        stage.show(above)
        assertEquals(notNow, stage.outcome(start))
        assertEquals(above, stage.top)
    }

    @Test
    fun `an extra starts at its head and saves nothing`() = stage { stage ->
        stage.server.other.pause()
        val answer = stage.outcome(stage.start(session = null, extraId = "x1", positionSec = 0))
        assertEquals(AskAnswer.done("playing", 0), answer)
        assertEquals("x1", stage.top.extraId)
        assertEquals(emptyList<String>(), stage.server.saves)
    }

    @Test
    fun `the tracks are the ones named or the nearest to them`() = stage { _ ->
        val surround = InfoAudio(language = "en", channels = 6, rendition = "a5", group = "g1")
        val stereo = InfoAudio(language = "en", channels = 2, rendition = "a0", group = "g1")
        val comment = InfoAudio(language = "en", channels = 2, rendition = "a3", group = "g2")

        suspend fun did(
            audio: String?,
            known: List<InfoAudio>,
            more: List<InfoAudio> = known,
            plays: Set<String>,
            subtitle: String? = null,
            said: Boolean = false,
        ): List<String> {
            val stage = Stage(this)
            stage.setUp = {
                tracks = known
                moreTracks = more
                playable = plays
            }
            stage.outcome(stage.start(audio = audio, subtitle = subtitle, subtitleSaid = said))
            return stage.top.did.filter { it.startsWith("audio") || it.startsWith("subtitles") }
        }
        assertEquals(listOf("audio a5"), did("a5", listOf(stereo, surround), plays = setOf("a0", "a5")))
        // Its stereo twin, found only where 5.1 is asked for.
        assertEquals(listOf("audio a0"), did("a5", listOf(comment, stereo), listOf(comment, stereo, surround), setOf("a0", "a3")))
        // No twin: one of its language. None at all: the player's own.
        assertEquals(listOf("audio a3"), did("a5", listOf(comment), listOf(comment, surround), setOf("a3")))
        assertEquals(emptyList<String>(), did("a9", listOf(stereo), plays = setOf("a0")))
        // Left out is the player's own choice, null is none.
        assertEquals(emptyList<String>(), did(null, listOf(stereo), plays = setOf("a0")))
        assertEquals(listOf("subtitles null"), did(null, listOf(stereo), plays = setOf("a0"), said = true))
        assertEquals(listOf("subtitles sub-1"), did(null, listOf(stereo), plays = setOf("a0"), subtitle = "sub-1", said = true))
    }

    @Test
    fun `a title is handed over with the state from before the pause`() = stage { stage ->
        stage.server.other.pause()
        val here = TvPlayer(stage, "item-1", atMs = 125_400, plays = true)
        stage.show(here)
        assertEquals(AskAnswer.done("playing", 125), stage.ask("handover", "item-1"))
        assertEquals(listOf("pause", "leave"), here.did)
        assertEquals(listOf("tv item-1 125"), stage.server.saves)
        assertEquals(0, stage.screens.size)
        // Nothing is left to hand over.
        assertEquals(notNow, stage.ask("handover", "item-1"))
        assertEquals(1, stage.server.saves.size)
    }

    @Test
    fun `a handover is refused for another title and before the place is known`() = stage { stage ->
        stage.server.other.pause()
        val here = TvPlayer(stage, "item-1", atMs = 125_000, plays = true)
        stage.show(here)
        assertEquals(notNow, stage.ask("handover", "item-2"))
        here.knowsPlace = false
        assertEquals(notNow, stage.ask("handover", "item-1"))
        assertTrue(here.plays)
        here.knowsPlace = true
        assertEquals(true, stage.ask("handover", "item-1")?.done)
    }

    @Test
    fun `a title of another account is not handed over`() = stage { stage ->
        val here = TvPlayer(stage, "item-1", atMs = 125_000, plays = true)
        stage.server.other.pause()
        stage.show(here)
        val answer = stage.players.obey(DeviceAsk(id = "a4", what = "handover", itemId = "item-1"), "ben") { false }
        assertEquals(notNow, answer)
        assertTrue(here.plays)
    }

    @Test
    fun `an order ends once`() = runTest {
        val order = StartOrder(StartWish("item-1"), "", 20_000, { testScheduler.currentTime }, this)
        order.fail("cannot_play")
        order.finish(AskAnswer.done())
        order.press()
        assertEquals(AskAnswer.refused("cannot_play"), order.result())
    }

    @Test
    fun `no take after a sleep past the end`() = runTest {
        var sleptMs = 0L
        val order = StartOrder(StartWish("item-1"), "", 20_000, { testScheduler.currentTime + sleptMs }, this)
        assertTrue(order.mayTake())
        sleptMs = 16_000
        assertFalse(order.mayTake())
        order.stop()
    }

    @Test
    fun `nothing plays after a sleep past the end`() = stage { stage ->
        // The TV slept while the title loaded: the order's own timer is behind,
        // and nobody waits for the title any more.
        var sleptMs = 0L
        val order = StartOrder(StartWish("item-1"), "", 20_000, { stage.server.now() + sleptMs }, backgroundScope)
        val player = TvPlayer(stage, "item-1", order = order)
        backgroundScope.launch { carryOut(order, player) { null } }
        stage.pass(500)
        sleptMs = 16_000
        stage.pass(1_000)
        assertEquals(notNow, order.over)
        assertFalse(player.plays)
        assertEquals(emptyList<String>(), stage.server.saves)
    }

    @Test
    fun `where a title goes on`() {
        assertEquals(90_000, goOnAtMs(90, 5_000, 100_000))
        assertEquals(5_000, goOnAtMs(null, 5_000, 100_000))
        assertEquals(99_000, goOnAtMs(500, 0, 100_000))
        assertEquals(500_000, goOnAtMs(500, 0, null))
        assertEquals(0, goOnAtMs(-4, 0, 100_000))
    }

    @Test
    fun `a session that runs out while it waits is opened once`() = stage { stage ->
        stage.server.openings += { OpenedPlaySession("s1", "pass-s1", from = "old") }
        stage.server.openings += {
            delay(200)
            OpenedPlaySession("s2", "pass-s2", from = null)
        }
        stage.server.takes += { throw answer(410, "session_ended", by = "timeout") }
        stage.server.other.pause()
        // Gone meanwhile, there is nothing to take: it goes on as asked.
        assertEquals(AskAnswer.done("playing", 300), stage.outcome(stage.start()))
        runCurrent()
        assertEquals(1, stage.server.calls.count { it.startsWith("take") })
    }

    @Test
    fun `while a title is started here the volume's keys pass and every other does nothing`() = stage { stage ->
        stage.loadsInMs = null
        val players = stage.players
        assertFalse(players.takesKey(KeyEvent.KEYCODE_DPAD_CENTER, down = true, repeat = 0))
        val start = stage.start()
        stage.pass(500)
        for (key in listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_MUTE)) {
            assertFalse(players.takesKey(key, down = true, repeat = 0))
            assertFalse(players.takesKey(key, down = false, repeat = 0))
        }
        assertTrue(start.isActive)
        // Held since before it: its repeats and its release do nothing, and
        // end nothing. So does the release of one pressed just before.
        assertTrue(players.takesKey(KeyEvent.KEYCODE_DPAD_LEFT, down = true, repeat = 3))
        assertTrue(players.takesKey(KeyEvent.KEYCODE_DPAD_LEFT, down = false, repeat = 0))
        assertTrue(players.takesKey(KeyEvent.KEYCODE_DPAD_UP, down = false, repeat = 0))
        stage.pass(500)
        assertTrue(start.isActive)
        // The first press ends it, and is its own to the release.
        assertTrue(players.takesKey(KeyEvent.KEYCODE_DPAD_CENTER, down = true, repeat = 0))
        assertTrue(players.takesKey(KeyEvent.KEYCODE_DPAD_CENTER, down = true, repeat = 1))
        assertEquals(notNow, stage.outcome(start))
        assertTrue(players.takesKey(KeyEvent.KEYCODE_DPAD_CENTER, down = false, repeat = 0))
        assertFalse(players.takesKey(KeyEvent.KEYCODE_DPAD_CENTER, down = false, repeat = 0))
        assertFalse(players.takesKey(KeyEvent.KEYCODE_DPAD_CENTER, down = true, repeat = 0))
    }

    @Test
    fun `a title that began just in time is not closed while its place is saved`() = stage { stage ->
        stage.loadsInMs = 15_700
        stage.saveMs = 1_000
        stage.server.other.pause()
        val start = stage.start(session = null)
        stage.pass(15_950)
        assertTrue("it began", stage.top.plays)
        assertEquals("playing", stage.outcome(start)?.state)
        assertEquals(1, stage.screens.size)
    }

    @Test
    fun `a key held over the start's end stays without effect to its release`() = stage { stage ->
        stage.loadsInMs = 1_000
        stage.server.other.pause()
        val players = stage.players
        val start = stage.start(session = null)
        stage.pass(500)
        assertTrue(players.takesKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, down = true, repeat = 1))
        assertEquals(true, stage.outcome(start)?.done)
        // The title plays by now.
        assertTrue(players.takesKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, down = true, repeat = 9))
        assertTrue(players.takesKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, down = false, repeat = 0))
        assertFalse(players.takesKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, down = true, repeat = 0))
    }

    @Test
    fun `after the take keys work again once the start's time is up`() = stage { stage ->
        stage.server.takes += { never() }
        stage.loadsInMs = 1_000
        val start = stage.start()
        stage.pass(2_000)
        assertTrue(stage.players.takesKey(KeyEvent.KEYCODE_BACK, down = true, repeat = 0))
        assertTrue(stage.players.takesKey(KeyEvent.KEYCODE_BACK, down = false, repeat = 0))
        assertTrue(start.isActive)
        stage.pass(18_500)
        assertFalse(stage.players.takesKey(KeyEvent.KEYCODE_BACK, down = true, repeat = 0))
    }
}

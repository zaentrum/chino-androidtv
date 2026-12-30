package cloud.nalet.chino.tv.data.devices

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** This TV as a remote, over time: what the connection says and what is asked
 *  (change 14.C22). */
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteDevicesTest {
    private class Sent(val atMs: Long, val account: String, val ref: String, val by: String?, val ask: Ask)

    /** A device that answers as the test says, 50 ms after being asked. */
    private class Asker(private val now: () -> Long) : DeviceAsker {
        val sent = mutableListOf<Sent>()

        /** How long the next answers take; null: none comes. */
        var takes: Long? = 50
        var reply: (Ask) -> AskReply = { AskReply(Outcome.Done) }
        var out = 0

        override suspend fun ask(account: String, ref: String, by: String?, ask: Ask): AskReply {
            sent += Sent(now(), account, ref, by, ask)
            out++
            try {
                delay(takes ?: awaitCancellation())
                return reply(ask)
            } finally {
                out--
            }
        }

        val asked: List<String> get() = sent.map { it.ask.does }
    }

    private class Remote(scope: TestScope) {
        private val test = scope
        val asker = Asker { test.testScheduler.currentTime }
        val remote = RemoteDevices(scope.backgroundScope, { test.testScheduler.currentTime }, asker)
        val state get() = remote.state.value

        fun pass(ms: Long) {
            test.advanceTimeBy(ms)
            test.runCurrent()
        }

        fun press(ask: Ask, ref: String = "d") {
            remote.press(ref, ask)
            test.runCurrent()
        }

        init {
            remote.account("me")
            remote.inFront()
        }

        val heard = remote.heardFor("me")
    }

    private fun playing(item: String = "e1", state: String = "playing", volume: Double? = 40.0, muted: Boolean = false) =
        DevicePlaying(
            session = "s-$item", itemId = item, title = "Show", state = state, positionSec = 100.0, ageMs = 0.0,
            durationSec = 1_000.0, rate = 1.0, volume = volume, muted = muted, startedAt = "2026-11-15T18:00:00Z",
        )

    private fun device(ref: String = "d", playing: DevicePlaying? = playing(), connected: Boolean = true) =
        OtherDevice(ref = ref, name = "Bedroom", playing = playing, connected = connected, can = listOf("play", "pause"))

    private fun test(body: Remote.() -> Unit) = runTest {
        val remote = Remote(this)
        remote.body()
    }

    /** A remote whose controls are open about one device that plays. */
    private fun open(body: Remote.() -> Unit) = test {
        heard.hello("self", listOf(device()))
        remote.open("d")
        body()
    }

    private val forward = Ask(Control.Forward, "forward", "e1")
    private val pause = Ask(Control.Toggle, "pause")

    @Test
    fun `an ask names this TV, and shows its answer until the device is heard of`() = open {
        asker.reply = { AskReply(Outcome.Done, state = "paused", positionSec = 222.0) }
        press(pause)
        assertEquals("self", asker.sent.single().by)
        assertEquals("me", asker.sent.single().account)
        assertEquals(setOf(Control.Toggle), state.pending["d"]?.controls)
        pass(50)
        assertTrue(state.pending.isEmpty())
        val shown = state.shown("d", testNow())!!
        assertEquals("paused" to 222.0, shown.state to shown.positionSec)
        heard.device(device())
        assertEquals("playing", state.shown("d", testNow())!!.state)
    }

    private fun Remote.testNow(): Long = asker.sent.lastOrNull()?.atMs?.plus(50) ?: 0

    @Test
    fun `a word of the device between an ask and its answer is what shows`() = open {
        asker.reply = { AskReply(Outcome.Done, state = "paused", positionSec = 222.0) }
        press(pause)
        pass(20)
        heard.device(device(playing = playing(state = "loading")))
        pass(30)
        assertEquals("loading", state.shown("d", 50)!!.state)
    }

    @Test
    fun `an answer after 2,9 s counts, one that doesn't come in 3 s is none`() = open {
        asker.takes = 2_900
        asker.reply = { AskReply(Outcome.Done, state = "paused") }
        press(pause)
        pass(2_900)
        assertEquals("paused", state.shown("d", 2_900)!!.state)
        assertNull(state.trouble())
        asker.takes = null
        press(Ask(Control.Toggle, "play"))
        pass(2_999)
        assertNull(state.trouble())
        pass(1)
        assertEquals(Trouble.NoAnswer, state.trouble())
        assertEquals(0, asker.out)
    }

    @Test
    fun `each refusal, and what says nothing`() = open {
        for ((outcome, trouble) in listOf(
            Outcome.CannotPlay to Trouble.CannotPlay,
            Outcome.NeedsClick to Trouble.NeedsClick,
            Outcome.NoAnswer to Trouble.NoAnswer,
            Outcome.Refused to null,
        )) {
            asker.reply = { AskReply(outcome) }
            press(pause)
            pass(50)
            assertEquals(outcome.name, trouble, state.trouble())
        }
        asker.reply = { AskReply(Outcome.CannotPlay) }
        press(Ask(Control.Subtitles, "subtitles", "e1", track = "s1"))
        pass(50)
        assertNull("a refused track says nothing", state.trouble())
    }

    @Test
    fun `the sentence goes with the next press and with the next word of the device`() = open {
        asker.reply = { AskReply(Outcome.NeedsClick) }
        press(pause)
        pass(50)
        press(pause)
        assertNull(state.trouble())
        pass(50)
        heard.device(device())
        assertNull(state.trouble())
        // Heard of before the answer: nothing to say at all.
        press(pause)
        heard.device(device())
        pass(50)
        assertNull(state.trouble())
    }

    @Test
    fun `one ask at a time, also over controls closed and opened again`() = open {
        asker.takes = 1_000
        press(pause)
        remote.close()
        remote.open("d")
        press(forward)
        pass(999)
        assertEquals(listOf("pause"), asker.asked)
        pass(1)
        assertEquals(listOf("pause", "forward"), asker.asked)
    }

    @Test
    fun `14_C22 one ask out at a time holds over putting away and coming back`() = open {
        asker.takes = 2_000
        press(pause)
        remote.putAway()
        pass(100)
        remote.inFront()
        heard.hello("self", listOf(device()))
        press(forward)
        pass(1_899)
        assertEquals(listOf("pause"), asker.asked)
        assertEquals(1, asker.out)
        pass(1)
        assertEquals(listOf("pause", "forward"), asker.asked)
    }

    @Test
    fun `14_C22 a choice ends with its device, also before the server has told the list anew`() = test {
        val both = listOf(device("d"), device("other", playing(item = "x")))
        heard.hello("self", both)
        remote.choose("d")
        remote.close()
        remote.putAway()
        heard.gone("d")
        remote.inFront()
        heard.hello("self", both)
        assertNull(state.chosen)
    }

    @Test
    fun `nothing is asked while the controls are closed`() = open {
        remote.close()
        press(pause)
        assertTrue(asker.sent.isEmpty())
    }

    @Test
    fun `nothing for a title that isn't playing any more`() = open {
        press(forward)
        press(forward)
        press(Ask(Control.Next, "next", "e1"))
        heard.device(device(playing = playing(item = "e2")))
        pass(5_000)
        assertEquals(listOf("forward"), asker.asked)
    }

    @Test
    fun `after closing only the last level goes out, and a mute behind it`() = open {
        press(forward)
        press(forward)
        press(Ask(Control.Volume, "volume", level = 50))
        press(Ask(Control.Volume, "volume", level = 60))
        press(Ask(Control.Mute, "volume", muted = true))
        remote.close()
        pass(5_000)
        assertEquals(listOf("forward", "volume", "volume"), asker.asked)
        assertEquals(listOf(null, 60, null), asker.sent.map { it.ask.level })
        assertEquals(true, asker.sent.last().ask.muted)
    }

    @Test
    fun `levels go out two a second, the last one always`() = open {
        for (level in listOf(50, 60, 70, 80)) {
            press(Ask(Control.Volume, "volume", level = level))
            assertEquals(level, state.shown("d", 0)!!.level)
            pass(100)
        }
        pass(2_000)
        assertEquals(listOf(50, 80), asker.sent.map { it.ask.level })
        assertEquals(500L, asker.sent[1].atMs - asker.sent[0].atMs)
    }

    @Test
    fun `a level and then mute go out in that order, without the rest of the half second`() = open {
        press(Ask(Control.Volume, "volume", level = 50))
        pass(100)
        press(Ask(Control.Volume, "volume", level = 60))
        press(Ask(Control.Mute, "volume", muted = true))
        pass(200)
        assertEquals(listOf(50, 60, null), asker.sent.map { it.ask.level })
        assertEquals(listOf(0L, 100L, 150L), asker.sent.map { it.atMs })
        assertEquals(true, state.shown("d", 0)!!.muted)
    }

    @Test
    fun `the controls close when their device plays nothing, or leaves`() = open {
        heard.hello("self", listOf(device(), device("other")))
        heard.device(device(playing = null))
        assertNull(state.controls)
        // The button goes on with the other.
        assertEquals("other", state.elsewhere()?.device?.ref)
        remote.open("other")
        heard.gone("other")
        assertNull(state.controls)
        assertNull(state.elsewhere())
    }

    @Test
    fun `the next episode keeps the controls, another device's end does too`() = open {
        heard.device(device(playing = playing(item = "e2")))
        assertEquals("d", state.controls)
        heard.device(device("other"))
        heard.gone("other")
        assertEquals("d", state.controls)
    }

    @Test
    fun `a title the account isn't told keeps the controls`() = open {
        heard.device(device(playing = DevicePlaying(session = "s", state = "playing")))
        assertEquals("d", state.controls)
        press(pause)
        assertEquals(listOf("pause"), asker.asked)
    }

    @Test
    fun `a choice stays until its device stops, and doesn't come back with it`() = test {
        heard.hello("self", listOf(device("d"), device("other", playing(item = "x"))))
        remote.choose("d")
        remote.close()
        assertEquals("d", state.elsewhere()?.device?.ref)
        heard.gone("d")
        heard.device(device("d"))
        assertNull(state.chosen)
    }

    @Test
    fun `without a connection to the server the list stays ten seconds, and what waits goes`() = open {
        press(forward)
        press(forward)
        heard.down()
        assertEquals("d", state.elsewhere()?.device?.ref)
        pass(9_999)
        assertEquals("d", state.elsewhere()?.device?.ref)
        pass(1)
        assertNull(state.elsewhere())
        assertTrue(state.unreachable)
        assertEquals("the controls stay", "d", state.controls)
        press(pause)
        assertEquals(listOf("forward"), asker.asked)
        heard.hello("self", listOf(device()))
        assertEquals("d", state.elsewhere()?.device?.ref)
        assertEquals("d", state.controls)
    }

    @Test
    fun `a server back within ten seconds is not missed`() = open {
        heard.down()
        pass(5_000)
        heard.down()
        pass(4_000)
        heard.hello("self", listOf(device()))
        pass(20_000)
        assertEquals("d", state.elsewhere()?.device?.ref)
    }

    @Test
    fun `no connection to the device drops what waits`() = open {
        press(forward)
        press(forward)
        heard.device(device(connected = false))
        pass(5_000)
        press(pause)
        assertEquals(listOf("forward"), asker.asked)
        assertEquals("d", state.controls)
    }

    @Test
    fun `put away, nothing is shown until hello, and then what it says`() = open {
        press(forward)
        press(forward)
        remote.putAway()
        assertNull(state.elsewhere())
        assertEquals("d", state.controls)
        assertTrue(state.pending.isEmpty())
        pass(3_600_000)
        remote.inFront()
        heard.hello("self", listOf(device(playing = null)))
        assertNull(state.controls)
        assertEquals(listOf("forward"), asker.asked)
    }

    @Test
    fun `back in front without a word of the server, ten seconds and it says so`() = open {
        remote.putAway()
        pass(60_000)
        assertTrue(!state.unreachable)
        remote.inFront()
        pass(10_000)
        assertTrue(state.unreachable)
    }

    @Test
    fun `an answer to an ask made before the app was put away is nothing`() = open {
        asker.reply = { AskReply(Outcome.NeedsClick) }
        press(pause)
        remote.putAway()
        heard.hello("self", listOf(device()))
        pass(50)
        assertNull(state.trouble())
    }

    @Test
    fun `another account has nothing of the one before`() = open {
        asker.takes = 1_000
        press(pause)
        press(forward)
        remote.account("you")
        assertEquals(RemoteState(account = "you"), state)
        // The old connection's late word.
        heard.hello("self", listOf(device()))
        pass(5_000)
        assertNull(state.elsewhere())
        assertEquals(listOf("pause"), asker.asked)
    }

    @Test
    fun `a device the next hello hasn't is gone, with what waited for it`() = open {
        press(forward)
        press(forward)
        heard.hello("self", emptyList())
        assertNull(state.controls)
        heard.device(device())
        pass(5_000)
        assertEquals(listOf("forward"), asker.asked)
    }
}

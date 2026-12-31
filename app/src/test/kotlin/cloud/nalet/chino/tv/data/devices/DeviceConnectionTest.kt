package cloud.nalet.chino.tv.data.devices

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.coroutines.CoroutineContext

/** The connection of a device: opened, heard, lost and opened again, and the
 *  asks on it done in turn - never late. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeviceConnectionTest {
    /** What the player was asked, and when. */
    private val done = mutableListOf<Pair<Long, DeviceAsk>>()

    /** How long the player takes over an ask. */
    private var takes = 0L

    private val players = AskedPlayers()

    private val bearers = Channel<Unit>(Channel.UNLIMITED)

    private fun TestScope.connection(
        server: FakeDeviceServer,
        spread: Double = 0.0,
        main: CoroutineContext = StandardTestDispatcher(testScheduler),
        players: AskedPlayers = this@DeviceConnectionTest.players,
        outlives: CoroutineScope? = null,
    ): Job {
        val connection = DeviceConnection(
            transport = server,
            players = players,
            now = { testScheduler.currentTime },
            main = main,
            awaitNewBearer = { bearers.receive() },
            spread = { spread },
            outlives = outlives,
        )
        val job = backgroundScope.launch { connection.run(TV) }
        runCurrent()
        return job
    }

    private fun TestScope.player() = AskedPlayer { ask, late ->
        done += testScheduler.currentTime to ask
        delay(takes)
        if (late()) null else AskAnswer.done("playing", ask.positionSec)
    }.also(players::take)

    private fun TestScope.server() = FakeDeviceServer { testScheduler.currentTime }

    private fun FakeDeviceServer.hear(text: String, scope: TestScope) {
        say(text)
        scope.runCurrent()
    }

    private val asked get() = done.map { it.second.id }

    /** A main thread that runs nothing until it is free. */
    private class HeldThread : CoroutineDispatcher() {
        private val waiting = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            waiting.add(block)
        }

        fun free() {
            while (waiting.isNotEmpty()) waiting.removeFirst().run()
        }
    }

    @Test
    fun `an ask is done and answered with the state after it`() = runTest {
        val server = server()
        player()
        connection(server)

        server.hear(hello(), this)
        server.hear(ask("q1"), this)

        assertEquals(TV, server.connects.single().second)
        // It holds for three seconds more, by this app's clock too.
        assertEquals(DeviceAsk("q1", "Alex's phone", SERVER_TIME + 3_000, "seek", positionSec = 1200, endsAtMs = 3_000), done.single().second)
        assertEquals(listOf("q1" to AskAnswer(true, "playing", 1200)), server.answers)
    }

    @Test
    fun `an event the connection was cut in is not done, and the next connection starts over`() = runTest {
        val server = server()
        player()
        connection(server)
        server.hear(hello(), this)

        // Its data is there; the blank line that ends it never comes.
        server.hear(ask("q1").trimEnd(), this)
        server.cut()
        runCurrent()
        advanceTimeBy(1_001)

        assertEquals(2, server.connects.size)
        server.hear(hello(SERVER_TIME + 1_000), this)
        server.hear(ask("q2", madeAt = SERVER_TIME + 1_000), this)
        assertEquals(listOf("q2"), asked)
    }

    @Test
    fun `the pauses are 1, 2, 4 and then 8 seconds, and 1 again after a connection that stood a minute`() = runTest {
        val server = server()
        repeat(6) { server.refusals.add(IOException("no server")) }
        connection(server)

        advanceTimeBy(40_000)
        assertEquals(listOf(0L, 1_000L, 3_000L, 7_000L, 15_000L, 23_000L, 31_000L), server.connects.map { it.first })

        server.hear(hello(), this)
        repeat(3) {
            advanceTimeBy(20_000)
            server.hear(": hb\n\n", this)
        }
        server.cut()
        runCurrent()
        val lost = testScheduler.currentTime
        advanceTimeBy(1_001)
        assertEquals(lost + 1_000, server.connects.last().first)
    }

    @Test
    fun `a connection greeted and closed at once does not start the pauses over`() = runTest {
        val server = server()
        connection(server)

        /** How long after the cut the next one is asked for. */
        fun pauseAfterCut(): Long {
            server.cut()
            runCurrent()
            val lost = testScheduler.currentTime
            advanceTimeBy(8_001)
            return server.connects.last().first - lost
        }
        val pauses = (1..5).map {
            server.hear(hello(), this)
            pauseAfterCut()
        }
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 8_000L), pauses)

        // One that stood a millisecond short of the minute did not stand.
        server.hear(hello(), this)
        advanceTimeBy(30_000)
        server.hear(": hb\n\n", this)
        advanceTimeBy(server.connects.last().first + 59_999 - testScheduler.currentTime)

        assertEquals(8_000L, pauseAfterCut())
    }

    @Test
    fun `each pause may be a little longer`() = runTest {
        val server = server()
        repeat(3) { server.refusals.add(IOException("no server")) }
        connection(server, spread = 1.0)

        advanceTimeBy(20_000)

        assertEquals(listOf(0L, 1_250L, 3_750L, 8_750L), server.connects.map { it.first })
    }

    @Test
    fun `a refusal is waited for as long as it says, not the pauses of a cut line`() = runTest {
        val server = server()
        server.refusals.add(DeviceRefused(429, 90_000))
        server.refusals.add(DeviceRefused(404))
        player()
        connection(server, spread = 1.0)

        advanceTimeBy(89_999)
        assertEquals(listOf(0L), server.connects.map { it.first })
        advanceTimeBy(60_002)

        assertEquals(listOf(0L, 90_000L, 150_000L), server.connects.map { it.first })
        server.hear(hello(), this)
        server.hear(ask("q1"), this)
        assertEquals(listOf("q1"), asked)
    }

    @Test
    fun `after replaced no other connection is opened`() = runTest {
        val server = server()
        val job = connection(server)
        server.hear(hello(), this)

        server.hear(": replaced\n\n", this)
        advanceTimeBy(600_000)

        assertEquals(1, server.connects.size)
        assertTrue(job.isCompleted)
        assertEquals(setOf(0), server.closed)
    }

    @Test
    fun `a server that ends is connected to again, after a pause`() = runTest {
        for (why in listOf("server", "gone")) {
            val server = server()
            connection(server)
            server.hear(hello(), this)

            server.hear(": $why\n\n", this)
            server.cut()
            runCurrent()
            assertEquals(why, 1, server.connects.size)
            advanceTimeBy(1_001)

            assertEquals(why, 2, server.connects.size)
        }
    }

    @Test
    fun `45 seconds of nothing end a connection, a comment every 20 seconds keeps it`() = runTest {
        val server = server()
        connection(server)
        server.hear(hello(), this)

        repeat(10) {
            advanceTimeBy(20_000)
            server.hear(": hb\n\n", this)
        }
        assertEquals(1, server.connects.size)
        assertEquals(emptySet<Int>(), server.closed)

        advanceTimeBy(44_999)
        assertEquals(emptySet<Int>(), server.closed)
        advanceTimeBy(2)
        assertEquals(setOf(0), server.closed)
        advanceTimeBy(1_001)
        assertEquals(2, server.connects.size)
    }

    @Test
    fun `a new bearer ends the connection and opens the next at once`() = runTest {
        val server = server()
        connection(server)
        server.hear(hello(), this)
        advanceTimeBy(30_000)

        bearers.send(Unit)
        runCurrent()

        assertEquals(setOf(0), server.closed)
        assertEquals(listOf(0L, 30_000L), server.connects.map { it.first })
    }

    @Test
    fun `two asks at once are done one after the other`() = runTest {
        val server = server()
        player()
        takes = 500
        connection(server)
        server.hear(hello(), this)

        server.say(ask("q1", """"do":"pause""""))
        server.say(ask("q2", """"do":"play""""))
        runCurrent()
        assertEquals(listOf("q1"), asked)
        assertEquals(emptyList<String>(), server.answers.map { it.first })

        advanceTimeBy(1_001)

        assertEquals(listOf("q1" to 0L, "q2" to 500L), done.map { it.second.id to it.first })
        assertEquals(listOf("q1", "q2"), server.answers.map { it.first })
    }

    @Test
    fun `an ask that waited behind another past its time is neither done nor answered`() = runTest {
        val server = server()
        player()
        takes = 5_000
        connection(server)
        server.hear(hello(), this)

        server.say(ask("q1", """"do":"pause""""))
        server.say(ask("q2", """"do":"play""""))
        advanceTimeBy(20_000)

        // The first was begun in time and its player found it late after.
        assertEquals(listOf("q1"), asked)
        assertEquals(emptyList<String>(), server.answers.map { it.first })
    }

    @Test
    fun `an ask read after the network stalled is neither done nor answered`() = runTest {
        val server = server()
        player()
        connection(server)
        server.hear(hello(), this)

        advanceTimeBy(30_000)
        server.hear(ask("q1", """"do":"play""""), this)

        assertEquals(emptyList<String>(), asked)
        assertEquals(emptyList<String>(), server.answers.map { it.first })
    }

    @Test
    fun `an app that was held still does nothing with an ask behind its hello`() = runTest {
        val server = server()
        player()
        connection(server)

        // The hello and the ask are both there already, read 30 s late: the
        // server's clock is counted from when the request was sent, not from
        // when the hello is read.
        advanceTimeBy(30_000)
        server.say(hello())
        server.say(ask("q1", """"do":"play""""))
        runCurrent()

        assertEquals(emptyList<String>(), asked)
        assertEquals(emptyList<String>(), server.answers.map { it.first })
    }

    @Test
    fun `an ask whose time passes while the main thread is held is neither done nor answered`() = runTest {
        val server = server()
        player()
        val held = HeldThread()
        connection(server, main = held)
        server.hear(hello(), this)

        // In time as it is taken in turn; the thread it is done on is not
        // free until long after.
        server.hear(ask("q1", """"do":"play""""), this)
        advanceTimeBy(30_000)
        held.free()
        runCurrent()

        assertEquals(emptyList<String>(), asked)
        assertEquals(emptyList<String>(), server.answers.map { it.first })
    }

    @Test
    fun `an answer that is slow to arrive holds up no ask`() = runTest {
        val server = server()
        player()
        connection(server)
        server.hear(hello(), this)
        server.holdsAnswers = CompletableDeferred()

        server.hear(ask("q1", """"do":"pause""""), this)
        server.hear(ask("q2", """"do":"play""""), this)

        assertEquals(listOf("q1", "q2"), asked)
    }

    @Test
    fun `an ask holds until its time and no longer`() = runTest {
        val server = server()
        player()
        connection(server)
        server.hear(hello(), this)

        advanceTimeBy(3_000)
        server.hear(ask("on time"), this)
        advanceTimeBy(1)
        server.hear(ask("late"), this)

        assertEquals(listOf("on time"), asked)
    }

    @Test
    fun `where the time can't be told an ask is not done`() = runTest {
        val server = server()
        player()
        connection(server)

        // Before any hello, then with a hello that names no time, then an ask
        // that says no time itself.
        server.hear(ask("before"), this)
        server.hear("event: hello\ndata: {\"ref\":\"d_1\",\"devices\":[]}\n\n", this)
        server.hear(ask("no arrived"), this)
        server.cut()
        advanceTimeBy(1_001)
        server.hear(hello(), this)
        server.hear("event: ask\ndata: {\"id\":\"no until\",\"do\":\"play\"}\n\n", this)

        assertEquals(emptyList<String>(), asked)
        assertEquals(emptyList<String>(), server.answers.map { it.first })
    }

    @Test
    fun `with no player up the answer is not now`() = runTest {
        val server = server()
        val player = player()
        players.leave(player)
        connection(server)
        server.hear(hello(), this)

        server.hear(ask("q1"), this)

        assertEquals(listOf("q1" to AskAnswer(false, reason = "not_now")), server.answers)
    }

    @Test
    fun `the player that came last is the one asked`() = runTest {
        val server = server()
        val asked = mutableListOf<String>()
        fun named(name: String) = AskedPlayer { _, _ -> asked += name; AskAnswer.done() }
        val first = named("first")
        val next = named("next")
        connection(server)
        server.hear(hello(), this)

        players.take(first)
        players.take(next)
        server.hear(ask("q1"), this)
        players.leave(first)
        server.hear(ask("q2"), this)

        assertEquals(listOf("next", "next"), asked)
    }

    @Test
    fun `a player that fails leaves the next ask to be done`() = runTest {
        val server = server()
        val gate = CompletableDeferred<Unit>()
        var first = true
        players.take { _, _ ->
            if (first) {
                first = false
                gate.await()
                error("released")
            }
            AskAnswer.done("paused")
        }
        connection(server)
        server.hear(hello(), this)

        server.say(ask("q1"))
        server.say(ask("q2"))
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(listOf("q1" to AskAnswer(false, reason = "not_now"), "q2" to AskAnswer(true, "paused")), server.answers)
    }

    /** A `start` takes up to twenty seconds: what comes after it is answered
     *  meanwhile, and it goes on where the connection is let go of. */
    @Test
    fun `a start under way holds up no ask after it, and outlives the connection`() = runTest {
        val server = server()
        val starting = AskedPlayers(now = { testScheduler.currentTime }, mayStart = { true })
        starting.pages = StartPages { _, _, _ -> {} }
        val job = connection(server, players = starting, outlives = backgroundScope)
        server.hear(hello(), this)
        server.hear(ask("q1", """"do":"start","itemId":"t9","subtitle":null""", madeAt = SERVER_TIME + 17_000), this)

        // A subtitle of none is one that is said.
        assertEquals(true, starting.starting?.wish?.subtitleSaid)
        server.hear(ask("q2", """"do":"pause""""), this)
        assertEquals(listOf("q2" to AskAnswer.NOT_NOW), server.answers)

        job.cancel()
        runCurrent()
        assertEquals("t9", starting.starting?.wish?.itemId)

        advanceTimeBy(16_100)
        runCurrent()
        assertNull(starting.starting)
    }
}

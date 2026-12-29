package cloud.nalet.chino.tv.data.play

import cloud.nalet.chino.tv.data.api.RetrofitFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

/** What a beat says to a server that shows it to the person's other devices,
 *  and when. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayBeatDevicesTest {
    private val playing = PlayReport(
        positionSec = 100,
        height = 720,
        durationSec = 2_483,
        rate = 1f,
        audio = "a0",
        tracksKnown = true,
    )

    /** A session that is open and was told [first] a while ago. */
    private fun TestScope.session(server: FakeSessionServer, tellsMore: Boolean = true, first: PlayReport = playing): PlaySession {
        val session = playSession(server, tellsMore = tellsMore)
        runCurrent()
        session.report(first)
        advanceTimeBy(2_000)
        server.beats.clear()
        return session
    }

    private fun PlayBeat.json() = RetrofitFactory.json.encodeToString(PlayBeat.serializer(), this)

    @Test
    fun `everything that plays is said, none of it left to guess`() = runTest {
        val server = FakeSessionServer()
        val session = session(server, first = PlayReport())

        session.report(playing)
        advanceTimeBy(501)

        assertEquals(
            """{"state":"playing","positionSec":100,"height":720,"durationSec":2483,"rate":1.0,""" +
                """"audio":"a0","subtitle":null,"part":null}""",
            server.beats.single().second.json(),
        )
    }

    @Test
    fun `a subtitle and a part are named where they are on`() = runTest {
        val server = FakeSessionServer()
        val session = session(server)

        session.report(playing.copy(subtitle = "emb:2", part = "intro", audio = "audio/1", rate = 1.25f))
        advanceTimeBy(501)

        assertEquals(
            """{"state":"playing","positionSec":100,"height":720,"durationSec":2483,"rate":1.25,""" +
                """"audio":"audio/1","subtitle":"emb:2","part":"intro"}""",
            server.beats.single().second.json(),
        )
    }

    @Test
    fun `another title is loading until its player says otherwise`() = runTest {
        val server = FakeSessionServer()
        val session = session(server)

        session.show("t2", atOnce = true)
        runCurrent()

        assertEquals("loading", server.beats.single().second.state)
    }

    @Test
    fun `before the player knows its tracks neither audio nor subtitle is said`() = runTest {
        val server = FakeSessionServer()
        val session = session(server)

        session.report(PlayReport(positionSec = 0, loading = true))
        advanceTimeBy(501)

        assertEquals("""{"state":"loading","positionSec":0,"part":null}""", server.beats.single().second.json())
    }

    @Test
    fun `a track the server would refuse the beat for is left out`() = runTest {
        val server = FakeSessionServer()
        val session = session(server)

        session.report(playing.copy(audio = "a 0", subtitle = "x".repeat(65)))
        advanceTimeBy(501)

        val beat = server.beats.single().second
        assertNull(beat.audio)
        assertNull(beat.subtitle)
        assertEquals("playing", beat.state)
    }

    @Test
    fun `each change is said at once`() = runTest {
        val changes = mapOf(
            "paused" to playing.copy(paused = true),
            "loading" to playing.copy(loading = true),
            "length" to playing.copy(durationSec = 2_484),
            "speed" to playing.copy(rate = 1.5f),
            "audio" to playing.copy(audio = "a1"),
            "subtitle" to playing.copy(subtitle = "s1"),
            "part" to playing.copy(part = "credits"),
        )
        for ((what, report) in changes) {
            val server = FakeSessionServer()
            val session = session(server)

            session.report(report)
            advanceTimeBy(501)

            assertEquals(what, 1, server.beats.size)
            session.close()
        }
    }

    @Test
    fun `a move is said at once, a position that only runs on is not`() = runTest {
        val server = FakeSessionServer()
        val session = session(server)

        session.report(playing.copy(positionSec = 101, height = 1080))
        advanceTimeBy(5_000)
        assertEquals(0, server.beats.size)

        session.report(playing.copy(positionSec = 900), moved = true)
        advanceTimeBy(501)

        assertEquals(900, server.beats.single().second.positionSec)
    }

    @Test
    fun `changes on top of each other make one beat every half second, with the last`() = runTest {
        val server = FakeSessionServer()
        val session = session(server)

        for (n in 1..20) {
            session.report(playing.copy(positionSec = 100 + n), moved = true)
            advanceTimeBy(50)
        }
        advanceTimeBy(1_000)

        assertEquals(3, server.beats.size)
        assertEquals(120, server.beats.last().second.positionSec)
    }

    @Test
    fun `the usual beat goes on every 30 seconds`() = runTest {
        val server = FakeSessionServer()
        val session = session(server)

        session.report(playing.copy(positionSec = 130))
        advanceTimeBy(60_000)

        assertEquals(2, server.beats.size)
    }

    @Test
    fun `a change hurries no beat while beats go unanswered`() = runTest {
        val server = FakeSessionServer()
        val session = session(server)
        server.everyBeat = Answer.Refused(IOException("no network"))

        for (n in 1..40) {
            session.report(playing.copy(positionSec = 100 + n), moved = true)
            advanceTimeBy(1_000)
        }

        // The first at once, then as beats without an answer are sent again.
        assertEquals(4, server.beats.size)
    }

    @Test
    fun `a server without devices is told what it always was`() = runTest {
        val server = FakeSessionServer()
        val session = session(server, tellsMore = false)

        session.report(playing.copy(loading = true, subtitle = "s1", part = "intro"), moved = true)
        advanceTimeBy(10_000)
        assertEquals(0, server.beats.size)
        advanceTimeBy(30_000)

        assertEquals("""{"state":"playing","positionSec":100,"height":720}""", server.beats.single().second.json())
    }

    @Test
    fun `zap says nothing of it, a player does`() = runTest {
        val api = SessionApi { _, _ -> error("nothing else is asked") }
        api.devices = true
        val sessions = api.sessions(backgroundScope) { testScheduler.currentTime }
        val zap = sessions.zap("t1") { null }
        val play = sessions.play("t2", null) { null }
        play.settled()
        zap.settled()

        zap.report(playing.copy(loading = true))
        play.report(playing.copy(loading = true))
        advanceTimeBy(1_500)

        assertEquals(listOf("loading"), api.beats.map { it.second.state })
    }
}

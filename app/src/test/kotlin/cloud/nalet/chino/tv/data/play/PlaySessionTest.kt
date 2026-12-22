package cloud.nalet.chino.tv.data.play

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * A play session against the routes as a test scripts them, on the test's
 * clock: opened, kept alive, ended as the player is left, asked for again
 * where it was lost, and never brought back once it was stopped.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaySessionTest {
    private val server = FakeSessionServer()

    private fun TestScope.later(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun PlaySession.open(): SessionState.Open = state.value as SessionState.Open

    @Test
    fun `it opens with this TV's id, name and kind, and the title`() = runTest {
        val session = playSession(server)
        assertEquals(SessionState.Opening, session.state.value)
        runCurrent()

        val body = server.opens.single()
        assertEquals("play", body.kind)
        assertEquals("t1", body.itemId)
        assertNull(body.extraId)
        assertEquals(PlayDevice("installation-1", "Living room TV", "tv"), body.device)
        assertEquals("chino-androidtv test", body.client)
        assertEquals("pass-1", session.pass())
    }

    @Test
    fun `it says it is alive every 30 seconds, paused or playing, and names the title only as it changes`() = runTest {
        val session = playSession(server)
        runCurrent()
        later(29_000)
        assertEquals(0, server.beats.size)

        session.report(PlayReport(paused = false, positionSec = 29, height = 1080))
        later(1_000)
        assertEquals("s1" to PlayBeat("playing", positionSec = 29, height = 1080), server.beats.single())

        // A paused player goes on saying it is there.
        session.report(PlayReport(paused = true, positionSec = 40, height = 1080))
        later(30_000)
        assertEquals(PlayBeat("paused", positionSec = 40, height = 1080), server.beats[1].second)

        session.show("t2", atOnce = true)
        runCurrent()
        assertEquals("t2", server.beats[2].second.itemId)
        later(30_000)
        assertNull(server.beats[3].second.itemId)
        assertEquals("one session through", 1, server.opens.size)
    }

    @Test
    fun `leaving ends it`() = runTest {
        val session = playSession(server)
        runCurrent()
        session.close()
        runCurrent()
        assertEquals(listOf("s1"), server.ends)
        assertEquals(SessionState.Closed, session.state.value)
        later(120_000)
        assertEquals(0, server.beats.size)
    }

    @Test
    fun `left before the opening is answered, what it opens is ended`() = runTest {
        server.openAnswers += Answer.Late(2_000)
        val session = playSession(server)
        runCurrent()
        session.close()
        later(3_000)
        assertEquals(listOf("s1"), server.ends)
        assertEquals(SessionState.Closed, session.state.value)
    }

    @Test
    fun `an opening is waited for five seconds, and a late session is ended`() = runTest {
        server.openAnswers += Answer.Late(8_000)
        val session = playSession(server)
        later(4_999)
        assertEquals(SessionState.Opening, session.state.value)
        later(1)
        assertEquals(SessionState.None, session.state.value)
        later(3_500)
        assertEquals(listOf("s1"), server.ends)
    }

    @Test
    fun `a server without the routes is played without, and not asked again by this player`() = runTest {
        server.everyOpen = Answer.Refused(refusal(404, "404 page not found"))
        val keeps = mutableListOf<Boolean>()
        val session = playSession(server, keeps = keeps)
        runCurrent()
        assertEquals(SessionState.None, session.state.value)
        session.report(PlayReport(paused = false))
        later(10 * 60_000)
        assertEquals(1, server.opens.size)
        assertEquals(listOf(false), keeps)
    }

    @Test
    fun `one 404 on a beat changes nothing on a server that keeps sessions`() = runTest {
        server.beatAnswers += Answer.Refused(refusal(404, "404 page not found"))
        val session = playSession(server)
        session.report(PlayReport(paused = false))
        advanceTimeBy(31_000)
        runCurrent()
        assertEquals("pass-1", session.pass())
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(2, server.beats.size)
        assertEquals(1, server.opens.size)
    }

    @Test
    fun `a 404 on a retried opening is not the last try on a server known to keep sessions`() = runTest {
        server.openAnswers += Answer.Refused(refusal(500))
        server.openAnswers += Answer.Refused(refusal(404, "404 page not found"))
        val session = playSession(server, known = true)
        session.report(PlayReport(paused = false))
        advanceTimeBy(6_000)
        runCurrent()
        assertEquals(2, server.opens.size)
        advanceTimeBy(58_000)
        runCurrent()
        assertEquals("at the slow pace", 2, server.opens.size)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals("pass-1", session.pass())
    }

    @Test
    fun `a 404 after a session ran out is tried again, the player having had one`() = runTest {
        server.openAnswers += Answer.Ok
        server.openAnswers += Answer.Refused(refusal(404, "404 page not found"))
        server.beatAnswers += Answer.Refused(refusal(410, ENDED_BY_TIME))
        val session = playSession(server)
        session.report(PlayReport(paused = false))
        advanceTimeBy(31_000)
        runCurrent()
        assertEquals(SessionState.None, session.state.value)
        advanceTimeBy(61_000)
        runCurrent()
        assertEquals("pass-2", session.pass())
    }

    @Test
    fun `a retry answered title_not_found does not take a playing title away`() = runTest {
        server.openAnswers += Answer.Refused(refusal(500))
        server.openAnswers += Answer.Refused(refusal(404, """{"error":"title_not_found"}"""))
        val session = playSession(server)
        session.report(PlayReport(paused = false))
        advanceTimeBy(6_000)
        runCurrent()
        assertEquals(SessionState.None, session.state.value)
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals("pass-1", session.pass())
    }

    @Test
    fun `left at the limit, a stop's answer opens nothing until the player is back`() = runTest {
        server.openAnswers += Answer.Refused(
            refusal(409, """{"error":"too_many_streams","maxStreams":1,"sessions":[{"id":"o1","device":{"name":"Phone"}}]}"""),
        )
        val session = playSession(server)
        runCurrent()
        // "stop" is pressed, and the remote's Home right after it.
        backgroundScope.launch { session.stopOther("o1") }
        session.park()
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(listOf("o1"), server.ends)
        assertEquals(1, server.opens.size)

        session.resume()
        runCurrent()
        assertEquals("pass-1", session.pass())
    }

    @Test
    fun `a title the account may not see is missing`() = runTest {
        server.openAnswers += Answer.Refused(refusal(404, """{"error":"title_not_found"}"""))
        val session = playSession(server)
        runCurrent()
        assertEquals(SessionState.Missing, session.state.value)
        later(10 * 60_000)
        assertEquals(1, server.opens.size)
    }

    @Test
    fun `at the limit it waits, and opens once a stream in the way is stopped`() = runTest {
        server.openAnswers += Answer.Refused(
            refusal(409, """{"error":"too_many_streams","maxStreams":1,"sessions":[{"id":"o1","device":{"name":"Phone"}}]}"""),
        )
        val session = playSession(server)
        val settled = backgroundScope.async { session.settled() }
        runCurrent()
        val busy = session.state.value as SessionState.Busy
        assertEquals(1, busy.maxStreams)
        assertEquals("Phone", busy.sessions.single().device.name)
        assertTrue(!settled.isCompleted)

        backgroundScope.async { session.stopOther("o1") }
        runCurrent()
        assertEquals(listOf("o1"), server.ends)
        assertEquals("pass-1", (settled.await() as SessionState.Open).pass)
    }

    private fun limit() = Answer.Refused(
        refusal(409, """{"error":"too_many_streams","maxStreams":1,"sessions":[{"id":"o1","device":{"name":"Phone"}}]}"""),
    )

    @Test
    fun `the limit is not asked about while the title plays`() = runTest {
        val session = playSession(server)
        runCurrent()
        // It ran out, and as many streams play meanwhile as the account may.
        server.beatAnswers += Answer.Refused(refusal(410, ENDED_BY_TIME))
        server.openAnswers += limit()
        server.openAnswers += limit()
        later(30_000)
        assertEquals(SessionState.None, session.state.value)
        assertEquals(2, server.opens.size)

        later(5_000)
        assertEquals(SessionState.None, session.state.value)
        later(10_000)
        assertEquals("pass-2", session.pass())
    }

    @Test
    fun `a paused player back from a session that ran out plays on at the limit`() = runTest {
        val session = playSession(server)
        runCurrent()
        session.report(PlayReport(paused = true))
        server.beatAnswers += Answer.Refused(refusal(410, ENDED_BY_TIME))
        later(30_000)
        assertEquals(SessionState.Parked, session.state.value)

        server.openAnswers += limit()
        session.report(PlayReport(paused = false))
        runCurrent()
        assertEquals(SessionState.None, session.state.value)
    }

    @Test
    fun `a first opening that got no answer is never answered with the limit later`() = runTest {
        server.openAnswers += Answer.Never
        server.openAnswers += limit()
        val session = playSession(server)
        later(5_000)
        assertEquals(SessionState.None, session.state.value)

        later(5_000)
        assertEquals(2, server.opens.size)
        assertEquals(SessionState.None, session.state.value)
    }

    @Test
    fun `another title opened after a session was let go is asked about at the limit`() = runTest {
        val session = playSession(server)
        runCurrent()
        session.park()
        runCurrent()
        session.show("t2")
        server.openAnswers += limit()
        session.resume()
        runCurrent()
        assertTrue("${session.state.value}", session.state.value is SessionState.Busy)
    }

    @Test
    fun `an opening that failed is asked for again with growing pauses while the title plays`() = runTest {
        server.everyOpen = Answer.Refused(refusal(500))
        val session = playSession(server)
        runCurrent()
        assertEquals(SessionState.None, session.state.value)

        val asked = mutableListOf<Long>()
        var seen = server.opens.size
        repeat(300) {
            later(1_000)
            if (server.opens.size > seen) asked += testScheduler.currentTime
            seen = server.opens.size
        }
        assertEquals(listOf(5_000L, 15_000L, 35_000L, 75_000L, 135_000L, 195_000L, 255_000L), asked)

        // The server is back: the film goes into a session.
        server.everyOpen = Answer.Ok
        later(60_000)
        assertEquals("pass-1", session.pass())
    }

    @Test
    fun `a lost session is not asked for while the player is paused`() = runTest {
        server.openAnswers += Answer.Refused(IOException("unreachable"))
        val session = playSession(server)
        runCurrent()
        session.report(PlayReport(paused = true))
        later(120_000)
        assertEquals(1, server.opens.size)
        session.report(PlayReport(paused = false))
        later(1_000)
        assertEquals("pass-1", session.pass())
    }

    @Test
    fun `a lost session is not asked for while the player is left, and at once as it is back`() = runTest {
        server.openAnswers += Answer.Refused(refusal(502))
        val session = playSession(server)
        runCurrent()
        session.park()
        later(120_000)
        assertEquals(1, server.opens.size)
        session.resume()
        later(1_000)
        assertEquals("pass-1", session.pass())
    }

    @Test
    fun `a 503 session_unchecked is asked once more after its Retry-After`() = runTest {
        server.openAnswers += Answer.Refused(refusal(503, """{"error":"session_unchecked"}""", retryAfter = 2))
        val session = playSession(server)
        later(1_999)
        assertEquals(1, server.opens.size)
        later(1)
        assertEquals("pass-1", session.pass())
    }

    @Test
    fun `a beat without an answer stops nothing, goes again early a few times, then at its usual pace`() = runTest {
        val session = playSession(server)
        runCurrent()
        server.everyBeat = Answer.Refused(IOException("no route"))
        val sent = mutableListOf<Long>()
        var seen = 0
        repeat(140) {
            later(1_000)
            if (server.beats.size > seen) sent += testScheduler.currentTime
            seen = server.beats.size
        }
        assertEquals(listOf(30_000L, 35_000L, 40_000L, 45_000L, 75_000L, 105_000L, 135_000L), sent)
        assertEquals("pass-1", session.pass())
    }

    @Test
    fun `a beat answered 401 or 500 again and again falls back to the usual pace`() = runTest {
        for (status in listOf(401, 500)) {
            val server = FakeSessionServer()
            val session = playSession(server)
            runCurrent()
            server.everyBeat = Answer.Refused(refusal(status, "{}"))
            val from = testScheduler.currentTime
            val sent = mutableListOf<Long>()
            var seen = 0
            repeat(110) {
                later(1_000)
                if (server.beats.size > seen) sent += testScheduler.currentTime - from
                seen = server.beats.size
            }
            assertEquals("$status", listOf(30_000L, 35_000L, 40_000L, 45_000L, 75_000L, 105_000L), sent)
            assertEquals("pass-1", session.pass())
            session.close()
            runCurrent()
        }
    }

    @Test
    fun `a beat that is never answered is given up, and a renewal does not wait for it`() = runTest {
        val session = playSession(server)
        runCurrent()
        server.everyBeat = Answer.Never
        later(30_000)
        assertEquals(1, server.beats.size)

        val renewed = backgroundScope.async { session.renew() }
        runCurrent()
        assertEquals("pass-2", (renewed.await() as SessionState.Open).pass)

        // The next one, never answered either, is given up after 5 seconds
        // and sent again.
        later(30_000)
        assertEquals(2, server.beats.size)
        later(5_000)
        assertEquals(3, server.beats.size)
    }

    @Test
    fun `an end that is never answered is given up`() = runTest {
        val session = playSession(server)
        runCurrent()
        server.endAnswers += Answer.Never
        val closed = session.close()
        later(4_999)
        assertTrue(!closed.isCompleted)
        later(1)
        assertTrue(closed.isCompleted)
    }

    @Test
    fun `a session that ran out is opened again without a word`() = runTest {
        val session = playSession(server)
        runCurrent()
        later(20_000)
        server.beatAnswers += Answer.Refused(refusal(410, ENDED_BY_TIME))
        later(10_000)
        assertEquals("pass-2", session.pass())
        assertEquals(2, server.opens.size)
    }

    @Test
    fun `a paused player whose session ran out takes no place back until it plays`() = runTest {
        val session = playSession(server)
        runCurrent()
        session.report(PlayReport(paused = true))
        server.beatAnswers += Answer.Refused(refusal(410, ENDED_BY_TIME))
        later(30_000)
        assertEquals(SessionState.Parked, session.state.value)
        later(10 * 60_000)
        assertEquals(1, server.opens.size)

        session.report(PlayReport(paused = false))
        runCurrent()
        assertEquals("pass-2", session.pass())
    }

    @Test
    fun `two sessions in a row that run out at once are played without, and asked for again later`() = runTest {
        val session = playSession(server)
        runCurrent()
        // Each opening beats once, within ten seconds of it.
        repeat(2) {
            server.beatAnswers += Answer.Refused(refusal(410, ENDED_BY_TIME))
            val check = backgroundScope.async { session.check() }
            later(1_000)
            check.await()
        }
        assertEquals(SessionState.None, session.state.value)
        assertEquals(2, server.opens.size)
        later(6_000)
        assertEquals("pass-3", session.pass())
    }

    @Test
    fun `a stream an admin stopped stays stopped`() = runTest {
        val session = playSession(server)
        runCurrent()
        server.beatAnswers += Answer.Refused(refusal(410, ENDED_BY_ADMIN))
        later(30_000)
        assertEquals(SessionState.Stopped("admin", "Ada"), session.state.value)

        session.park()
        session.resume()
        session.report(PlayReport(paused = false))
        session.show("t2", atOnce = true)
        backgroundScope.async { session.renew() }
        backgroundScope.async { session.check() }
        later(10 * 60_000)
        assertEquals(SessionState.Stopped("admin", "Ada"), session.state.value)
        assertEquals(1, server.opens.size)
    }

    @Test
    fun `a stop that answers a beat on its way as the player leaves holds`() = runTest {
        val session = playSession(server)
        runCurrent()
        val late = object : PlaySessionPort by server {
            override suspend fun beat(id: String, body: PlayBeat) {
                kotlinx.coroutines.delay(1_000)
                throw refusal(410, ENDED_BY_ADMIN)
            }
        }
        val other = playSession(late)
        runCurrent()
        val check = backgroundScope.async { other.check() }
        runCurrent()
        other.park()
        later(2_000)
        other.resume()
        later(1_000)
        assertEquals(SessionState.Stopped("admin", "Ada"), other.state.value)
        check.cancel()
        session.close()
    }

    @Test
    fun `a session this app replaced with its own next one says nothing`() = runTest {
        val openings = PlayOpenings()
        val first = playSession(server, openings = openings)
        runCurrent()
        playSession(server, openings = openings)
        runCurrent()
        server.beatAnswers += Answer.Refused(refusal(410, ENDED_BY_SELF))
        backgroundScope.async { first.check() }
        runCurrent()
        assertEquals(SessionState.Closed, first.state.value)
    }

    @Test
    fun `stopped from another device of the account`() = runTest {
        val session = playSession(server)
        runCurrent()
        server.beatAnswers += Answer.Refused(refusal(410, ENDED_BY_SELF))
        later(30_000)
        assertEquals(SessionState.Stopped("self"), session.state.value)
    }

    @Test
    fun `left, it is ended, and opened again as it plays`() = runTest {
        val session = playSession(server)
        runCurrent()
        session.park()
        runCurrent()
        assertEquals(listOf("s1"), server.ends)
        assertEquals(SessionState.Parked, session.state.value)
        later(10 * 60_000)
        assertEquals("no beat while it is left", 0, server.beats.size)

        session.report(PlayReport(paused = false))
        runCurrent()
        assertEquals("pass-2", session.open().pass)
    }

    @Test
    fun `left while the opening is under way, it opens as the player is back`() = runTest {
        server.openAnswers += Answer.Late(2_000)
        val session = playSession(server)
        runCurrent()
        session.park()
        later(3_000)
        assertEquals(listOf("s1"), server.ends)
        assertEquals(SessionState.Parked, session.state.value)
        session.resume()
        runCurrent()
        assertEquals("pass-2", session.pass())
    }

    @Test
    fun `back while the end of what was opened too late is unanswered, it still opens again`() = runTest {
        server.openAnswers += Answer.Late(2_000)
        server.endAnswers += Answer.Never
        val session = playSession(server)
        runCurrent()
        session.park()
        later(2_000)
        session.resume()
        later(1_000)
        assertEquals("pass-2", session.pass())
    }

    @Test
    fun `an opening before the dawn of a beat takes its pace from the server`() = runTest {
        val slow = object : PlaySessionPort by server {
            override suspend fun open(body: OpenPlaySession) = server.open(body).copy(beatSeconds = 10)
        }
        playSession(slow)
        runCurrent()
        later(10_000)
        assertEquals(1, server.beats.size)
    }
}

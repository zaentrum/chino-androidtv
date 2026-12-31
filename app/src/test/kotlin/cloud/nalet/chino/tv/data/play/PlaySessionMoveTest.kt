@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package cloud.nalet.chino.tv.data.play

import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MOVED = """{"error":"session_ended","by":"self","moved":true}"""

/** A session that takes another device's over, and one that was taken. */
class PlaySessionMoveTest {
    private val server = FakeSessionServer()

    private fun TestScope.after(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun `until it has taken over it says nothing, however long`() = runTest {
        val session = playSession(server, from = "old", tellsMore = true)
        runCurrent()
        assertEquals("old", server.opens.single().from)
        assertTrue(session.waits)
        session.report(PlayReport(positionSec = 5))
        after(100_000)
        assertEquals(emptyList<Pair<String, PlayBeat>>(), server.beats)

        assertEquals(TakeAnswer.Taken(600, paused = true), session.take())
        assertEquals(listOf("old" to "s1"), server.takes)
        session.tookOver()
        runCurrent()
        assertEquals("it says at once what plays", listOf("s1"), server.beats.map { it.first })
        after(31_000)
        assertEquals(2, server.beats.size)
    }

    @Test
    fun `left while it waits it is not ended until it closes`() = runTest {
        val session = playSession(server, from = "old")
        runCurrent()
        session.park()
        runCurrent()
        assertEquals("the take names it", emptyList<String>(), server.ends)
        session.close()
        runCurrent()
        assertEquals(listOf("s1"), server.ends)
    }

    @Test
    fun `left while its take is out it ends once that is answered`() = runTest {
        val session = playSession(server, from = "old")
        runCurrent()
        server.takeAnswers += Answer.Late(2_000)
        val take = backgroundScope.async { session.take() }
        runCurrent()
        session.park()
        after(2_100)
        assertTrue(take.getCompleted() is TakeAnswer.Taken)
        session.tookOver()
        runCurrent()
        assertEquals(listOf("s1"), server.ends)
    }

    @Test
    fun `a take that is not answered in ten seconds has no answer`() = runTest {
        val session = playSession(server, from = "old")
        runCurrent()
        server.takeAnswers += Answer.Never
        val take = backgroundScope.async { session.take() }
        after(9_900)
        assertFalse(take.isCompleted)
        after(200)
        assertEquals(TakeAnswer.NoAnswer, take.getCompleted())
    }

    @Test
    fun `an opening that is refused is one that cannot take, and is not asked again`() = runTest {
        server.openAnswers += Answer.Refused(refusal(409, """{"error":"too_many_streams"}"""))
        val session = playSession(server, from = "old")
        runCurrent()
        assertTrue(session.cannotTake)
        assertFalse(session.waits)
        after(200_000)
        assertEquals(1, server.opens.size)
    }

    @Test
    fun `a beat told that it moved ends it for good`() = runTest {
        val session = playSession(server)
        runCurrent()
        server.beatAnswers += Answer.Refused(refusal(410, MOVED))
        after(31_000)
        assertEquals(SessionState.Moved, session.state.value)
        session.resume()
        session.report(PlayReport(positionSec = 9))
        after(200_000)
        assertEquals(1, server.opens.size)
        assertEquals(SessionState.Moved, session.state.value)
    }

    @Test
    fun `one let go of is not ended`() = runTest {
        val session = playSession(server)
        runCurrent()
        session.drop()
        after(100_000)
        session.close()
        runCurrent()
        assertEquals(emptyList<String>(), server.ends)
        assertEquals(emptyList<Pair<String, PlayBeat>>(), server.beats)
        assertEquals("its saves name it still", "s1", session.lastId)
    }
}

package cloud.nalet.chino.tv.data.addons

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * 19.C16: a contribution in its place, on a clock moved by hand - a group
 * in search waits 3 seconds and no longer, a page shows its blocks after 0.4
 * seconds, a timer is disarmed once its answer came, and nothing settles a
 * place that went, asked again, or whose account is no longer the one active.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ContentPlaceTest {
    private val find = contributionListOf(Json.parseToJsonElement(LIST))!!.contributions.first { it.key == "find" }
    private val answered = ContentRead.Answered(contentOf(Json.parseToJsonElement(FIND_EL), find)!!)

    /** The reads asked, each waiting for the answer the test gives it. */
    private class Reads {
        val asked = mutableListOf<String>()
        val answers = mutableListOf<CompletableDeferred<ContentRead>>()
        var stopped = 0

        suspend fun read(account: String): ContentRead {
            asked += account
            val answer = CompletableDeferred<ContentRead>().also { answers += it }
            try {
                return answer.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                stopped++
                throw e
            }
        }
    }

    private fun TestScope.places(): CoroutineScope = CoroutineScope(Job() + UnconfinedTestDispatcher(testScheduler))

    // ─── askContent ─────────────────────────────────────────────────────────

    @Test
    fun aGroupAnsweredInTimeStaysAndItsTimerIsDisarmed() = runTest {
        val scope = places()
        val clock = HandClock()
        val reads = Reads()
        val settled = mutableListOf<ContentRead>()
        askContent(scope, Place.Group, clock, { reads.read("a") }) { settled += it }
        assertEquals(1, clock.armed)
        clock.advance(2_999)
        assertTrue(settled.isEmpty())
        reads.answers.single().complete(answered)
        assertEquals(listOf<ContentRead>(answered), settled)
        assertEquals(0, clock.armed)
        // The 3 seconds pass, and 10 more: the group stays.
        clock.advance(1)
        clock.advance(10_000)
        assertEquals(listOf<ContentRead>(answered), settled)
        scope.cancel()
    }

    @Test
    fun aGroupNotAnsweredWithin3SecondsIsLeftOutAndItsReadStopped() = runTest {
        val scope = places()
        val clock = HandClock()
        val reads = Reads()
        val settled = mutableListOf<ContentRead>()
        askContent(scope, Place.Group, clock, { reads.read("a") }) { settled += it }
        clock.advance(2_999)
        assertTrue(settled.isEmpty())
        clock.advance(1)
        assertEquals(listOf(NOT_ANSWERED_IN_TIME), settled)
        assertEquals(ContentRead.Failed(504), NOT_ANSWERED_IN_TIME)
        assertEquals(1, reads.stopped)
        // An answer after it changes nothing.
        reads.answers.single().complete(answered)
        clock.advance(60_000)
        assertEquals(listOf(NOT_ANSWERED_IN_TIME), settled)
        scope.cancel()
    }

    @Test
    fun aSectionAndAPageWaitAsLongAsTheirReadTakes() = runTest {
        for (place in listOf(Place.Section, Place.Page)) {
            val scope = places()
            val clock = HandClock()
            val reads = Reads()
            val settled = mutableListOf<ContentRead>()
            askContent(scope, place, clock, { reads.read("a") }) { settled += it }
            assertEquals("$place", 0, clock.armed)
            clock.advance(120_000)
            assertTrue("$place", settled.isEmpty())
            reads.answers.single().complete(answered)
            assertEquals("$place", listOf<ContentRead>(answered), settled)
            scope.cancel()
        }
    }

    @Test
    fun aStoppedAskSettlesNothingAndLeavesNoTimer() = runTest {
        val scope = places()
        val clock = HandClock()
        val reads = Reads()
        val settled = mutableListOf<ContentRead>()
        val stop = askContent(scope, Place.Group, clock, { reads.read("a") }) { settled += it }
        stop()
        assertEquals(0, clock.armed)
        assertEquals(1, reads.stopped)
        reads.answers.single().complete(answered)
        clock.advance(10_000)
        assertTrue(settled.isEmpty())
        scope.cancel()
    }

    @Test
    fun aReadThatCantBeStoppedSettlesNothingOnceItsPlaceWentOrItsTimePassed() = runTest {
        // A read that finishes whatever it is told: its answer comes after
        // the place stopped asking, or after a group's 3 seconds.
        for (place in listOf(Place.Page, Place.Group)) {
            val scope = places()
            val clock = HandClock()
            val gate = CompletableDeferred<ContentRead>()
            val settled = mutableListOf<ContentRead>()
            val stop = askContent(scope, place, clock, { withContext(NonCancellable) { gate.await() } }) { settled += it }
            if (place == Place.Group) clock.advance(GROUP_WITHIN_MS) else stop()
            gate.complete(answered)
            assertEquals("$place", if (place == Place.Group) listOf(NOT_ANSWERED_IN_TIME) else emptyList(), settled)
            scope.cancel()
        }
    }

    @Test
    fun blocksComeAfterTheirTimeUnlessStoppedFirst() {
        val clock = HandClock()
        var shown = 0
        blocksAfter(clock, BLOCKS_AFTER_MS) { shown++ }
        clock.advance(399)
        assertEquals(0, shown)
        clock.advance(1)
        assertEquals(1, shown)
        assertEquals(400L, BLOCKS_AFTER_MS)

        val stop = blocksAfter(clock, BLOCKS_AFTER_MS) { shown++ }
        stop()
        assertEquals(0, clock.armed)
        clock.advance(1_000)
        assertEquals(1, shown)

        // Never after the page went, even where a clock runs a timer it was
        // told to clear.
        val careless = HandClock(runsCancelled = true)
        blocksAfter(careless, BLOCKS_AFTER_MS) { shown++ }()
        careless.advance(1_000)
        assertEquals(1, shown)
    }

    // ─── a place ────────────────────────────────────────────────────────────

    private class Tv {
        var account: String? = "a"
    }

    private fun TestScope.place(place: Place, tv: Tv, clock: HandClock, reads: Reads) =
        ContentPlace(places(), clock, place, { tv.account }) { reads.read(it) }

    @Test
    fun aPageShowsNothingThenBlocksThenWhatItIs() = runTest {
        val clock = HandClock()
        val reads = Reads()
        val page = place(Place.Page, Tv(), clock, reads)
        page.open()
        assertEquals(Shown.Nothing, page.shown.value)
        clock.advance(399)
        assertEquals(Shown.Nothing, page.shown.value)
        clock.advance(1)
        assertEquals(Shown.Blocks, page.shown.value)
        reads.answers.single().complete(answered)
        assertEquals(Shown.Drawn(answered.content), page.shown.value)
        assertEquals(0, clock.armed)
    }

    @Test
    fun aPageAnsweredWithinItsFirstMomentNeverShowsBlocks() = runTest {
        val clock = HandClock()
        val reads = Reads()
        val page = place(Place.Page, Tv(), clock, reads)
        page.open()
        clock.advance(100)
        reads.answers.single().complete(answered)
        assertEquals(Shown.Drawn(answered.content), page.shown.value)
        // Its blocks' timer went with the answer.
        assertEquals(0, clock.armed)
        clock.advance(1_000)
        assertEquals(Shown.Drawn(answered.content), page.shown.value)
    }

    @Test
    fun aPageThatCouldntLoadIsAskedAgainAndAnEarlierAnswerIsIgnored() = runTest {
        val clock = HandClock()
        val reads = Reads()
        val page = place(Place.Page, Tv(), clock, reads)
        page.open()
        reads.answers[0].complete(ContentRead.Failed(502))
        assertEquals(Shown.Failed(502), page.shown.value)
        page.retry()
        assertEquals(Shown.Nothing, page.shown.value)
        page.retry()
        assertEquals(1, reads.stopped)
        // The second read's answer comes after the third was asked.
        reads.answers[1].complete(answered)
        assertEquals(Shown.Nothing, page.shown.value)
        reads.answers[2].complete(ContentRead.Failed(404))
        assertEquals(Shown.Gone, page.shown.value)
    }

    @Test
    fun aReadAgainKeepsWhatShowsUntilItsAnswerAndOneThatFailedChangesNothing() = runTest {
        val clock = HandClock()
        val reads = Reads()
        val page = place(Place.Page, Tv(), clock, reads)
        page.open()
        reads.answers[0].complete(answered)
        // An action the addon took: read again, what shows stays meanwhile.
        page.readAgain()
        assertEquals(listOf("a", "a"), reads.asked)
        clock.advance(1_000)
        assertEquals(Shown.Drawn(answered.content), page.shown.value)
        reads.answers[1].complete(ContentRead.Failed(502))
        assertEquals(Shown.Drawn(answered.content), page.shown.value)
        val now = ContentRead.Answered(ContributionContent.ListOf(emptyList(), ""))
        page.readAgain()
        reads.answers[2].complete(now)
        assertEquals(Shown.Empty(""), page.shown.value)
        assertEquals(0, clock.armed)
    }

    @Test
    fun aReadAgainAnsweredForAnotherAccountChangesNothing() = runTest {
        val clock = HandClock()
        val reads = Reads()
        val tv = Tv()
        val page = place(Place.Page, tv, clock, reads)
        page.open()
        reads.answers[0].complete(answered)
        // An action asked for the page to be read again; another account
        // is active before the answer, which says the page is gone.
        page.readAgain()
        assertEquals(listOf("a", "a"), reads.asked)
        tv.account = "b"
        reads.answers[1].complete(ContentRead.Failed(404))
        assertEquals(Shown.Drawn(answered.content), page.shown.value)
        assertEquals(0, clock.armed)
    }

    @Test
    fun aReadAskedAgainTwiceSettlesOnlyTheLater() = runTest {
        val clock = HandClock()
        val reads = Reads()
        val page = place(Place.Page, Tv(), clock, reads)
        page.open()
        reads.answers[0].complete(answered)
        page.readAgain()
        page.readAgain()
        // The first read again was stopped when the second was asked:
        // its answer, that the page is gone, settles nothing.
        assertEquals(1, reads.stopped)
        reads.answers[1].complete(ContentRead.Failed(404))
        assertEquals(Shown.Drawn(answered.content), page.shown.value)
        reads.answers[2].complete(ContentRead.Failed(404))
        assertEquals(Shown.Gone, page.shown.value)
        assertEquals(0, clock.armed)
    }

    @Test
    fun noOneActiveReadsNothingAgain() = runTest {
        val clock = HandClock()
        val reads = Reads()
        val tv = Tv()
        val page = place(Place.Page, tv, clock, reads)
        page.open()
        reads.answers[0].complete(answered)
        tv.account = null
        page.readAgain()
        assertEquals(listOf("a"), reads.asked)
        assertEquals(Shown.Drawn(answered.content), page.shown.value)
    }

    @Test
    fun anAnswerForAnotherAccountShowsNowhere() = runTest {
        val clock = HandClock()
        val reads = Reads()
        val tv = Tv()
        val page = place(Place.Page, tv, clock, reads)
        page.open()
        assertEquals(listOf("a"), reads.asked)
        tv.account = "b"
        reads.answers.single().complete(answered)
        assertEquals(Shown.Nothing, page.shown.value)
    }

    @Test
    fun noOneActiveAsksNothing() = runTest {
        val clock = HandClock()
        val reads = Reads()
        val tv = Tv().apply { account = null }
        val page = place(Place.Page, tv, clock, reads)
        page.open()
        assertTrue(reads.asked.isEmpty())
        assertEquals(0, clock.armed)
        clock.advance(1_000)
        assertEquals(Shown.Nothing, page.shown.value)
    }

    @Test
    fun aClosedPlaceSettlesNothingAndLeavesNoTimer() = runTest {
        val clock = HandClock()
        val reads = Reads()
        val group = place(Place.Group, Tv(), clock, reads)
        group.open()
        assertEquals(2, clock.armed)
        group.close()
        assertEquals(0, clock.armed)
        assertEquals(1, reads.stopped)
        reads.answers.single().complete(answered)
        clock.advance(10_000)
        assertEquals(Shown.Nothing, group.shown.value)
    }

    @Test
    fun aGroupShowsItsCardsOnlyOnceAnswered() = runTest {
        val clock = HandClock()
        val reads = Reads()
        val group = place(Place.Group, Tv(), clock, reads)
        group.open()
        clock.advance(1_000)
        // A group never shows blocks.
        assertEquals(Shown.Nothing, group.shown.value)
        reads.answers.single().complete(answered)
        assertTrue(group.shown.value is Shown.Drawn)
        assertEquals(3, cardsShown(group.shown.value))
        assertEquals(0, clock.armed)
    }
}

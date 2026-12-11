package cloud.nalet.chino.tv.data.addons

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/**
 * 19.C16: the list kept for the server and the account and dropped when
 * either changes; no contributions while the server can't be reached; an
 * answer for another server or another account dropped (19.8).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ContributionsStoreTest {
    private val server = "https://media.example.org/api"
    private val otherServer = "https://other.example.org/api"

    private class MemoryKept(var copy: KeptList? = null) : KeptLists {
        override fun read(): KeptList? = copy

        override suspend fun keep(copy: KeptList) {
            this.copy = copy
        }

        override suspend fun drop(subject: ListSubject) {
            if (copy?.subject == subject) copy = null
        }

        override suspend fun dropAllBut(subject: ListSubject?) {
            if (copy != null && copy?.subject != subject) copy = null
        }
    }

    /** The TV as the store sees it: what the server offers, who is active,
     *  and the list's reads, each answered by the test. */
    private class Tv(var server: String, override val kept: MemoryKept = MemoryKept()) : ContributionsParts {
        var offeredNow: Boolean? = true
        var learned = 0
        var learnsOffered: Boolean? = null
        var account: String? = "account-a"
        val asked = mutableListOf<Pair<String, String?>>()
        val answers = ArrayDeque<CompletableDeferred<ListAnswer>>()

        override fun offered() = offeredNow

        override suspend fun learnOffered() {
            learned++
            learnsOffered?.let { offeredNow = it }
        }

        override fun subject() = account?.let { ListSubject(server, it) }

        override suspend fun fetch(account: String, tag: String?): ListAnswer {
            asked += account to tag
            val gate = CompletableDeferred<ListAnswer>()
            answers.addLast(gate)
            return gate.await()
        }

        /** Answers the read asked first of those still waiting. */
        fun answer(a: ListAnswer) = answers.removeFirst().complete(a)

        fun noAnswer() = answers.removeFirst().completeExceptionally(IOException("no route to host"))
    }

    private fun ok(body: String, tag: String = LIST_ETAG) = ListAnswer(200, tag, Json.parseToJsonElement(body))

    private fun keptList(server: String, account: String = "account-a", body: String = LIST, tag: String = LIST_ETAG) =
        KeptList(server, account, tag, body)

    private fun TestScope.reads(): CoroutineScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))

    private fun ContributionsStore.keys() = view.value.contributions.map { it.key }

    @Test
    fun theKeptCopyIsDrawnAtOnceAndAskedAgainWithItsTag() = runTest {
        val tv = Tv(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(tv)
        store.accountChanged()
        assertEquals(listOf("find", "about", "more", "discover", "kept", "title"), store.keys())
        assertEquals(ListKnown.Waiting, store.view.value.known)

        reads().launch { store.read() }
        assertEquals(listOf<Pair<String, String?>>("account-a" to LIST_ETAG), tv.asked)
        tv.answer(ListAnswer(304))
        assertEquals(6, store.keys().size)
        assertEquals(ListKnown.Answered, store.view.value.known)
        assertEquals(LIST_ETAG, tv.kept.copy?.tag)
    }

    @Test
    fun anAnswerReplacesTheCopyAndIsKeptForTheServerAndTheAccount() = runTest {
        val tv = Tv(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        tv.answer(ok(LIST_NONE, tag = "\"none\""))
        assertEquals(emptyList<String>(), store.keys())
        assertEquals("2026-12-10T23:12:37Z", store.view.value.readAt)
        assertEquals(ListSubject(server, "account-a"), tv.kept.copy?.subject)
        assertEquals("\"none\"", tv.kept.copy?.tag)

        // Asked with no copy: no tag.
        val fresh = Tv(server)
        val first = ContributionsStore(fresh)
        first.accountChanged()
        reads().launch { first.read() }
        assertEquals(listOf<Pair<String, String?>>("account-a" to null), fresh.asked)
        fresh.answer(ok(LIST))
        assertEquals(6, first.keys().size)
        assertEquals(LIST_ETAG, fresh.kept.copy?.tag)
    }

    @Test
    fun aServerThatServesNoListHasItsCopyDropped() = runTest {
        val tv = Tv(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        tv.answer(ListAnswer(404))
        assertEquals(emptyList<String>(), store.keys())
        assertNull(tv.kept.copy)
        assertEquals(ListKnown.Answered, store.view.value.known)
    }

    @Test
    fun anErrorBeforeAnyAnswerIsAFailureAndAfterOneKeepsWhatShows() = runTest {
        val tv = Tv(server)
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        tv.answer(ListAnswer(502))
        assertEquals(ListKnown.Failed(502), store.view.value.known)

        reads().launch { store.read() }
        tv.answer(ListAnswer(0)) // an answer that couldn't be read
        assertEquals(ListKnown.Failed(0), store.view.value.known)

        reads().launch { store.read() }
        tv.answer(ok(LIST))
        assertEquals(6, store.keys().size)

        reads().launch { store.read() }
        tv.answer(ListAnswer(503))
        assertEquals(6, store.keys().size)
        assertEquals(ListKnown.Answered, store.view.value.known)
        assertEquals(LIST_ETAG, tv.kept.copy?.tag)
    }

    @Test
    fun anOkThatIsntAListIsTheServersFailureNotAnOk() = runTest {
        val tv = Tv(server)
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        // A schema this app doesn't read.
        tv.answer(ListAnswer(200, "\"odd\"", Json.parseToJsonElement("""{"schema": "9", "contributions": []}""")))
        assertEquals(ListKnown.Failed(0), store.view.value.known)
        reads().launch { store.read() }
        tv.answer(ListAnswer(200, "\"odd\"", null))
        assertEquals(ListKnown.Failed(0), store.view.value.known)
        assertNull(tv.kept.copy)
    }

    @Test
    fun aFailureOfTheAccountBeforeIsForgottenWhenItComesBack() = runTest {
        val tv = Tv(server)
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        tv.answer(ListAnswer(502))
        assertEquals(ListKnown.Failed(502), store.view.value.known)

        tv.account = "account-b"
        store.accountChanged()
        tv.account = "account-a"
        store.accountChanged()
        assertEquals(ListKnown.Waiting, store.view.value.known)
    }

    @Test
    fun theUnchangedCopyIsWhatShowsEvenWhereTheTvsCopyWentMeanwhile() = runTest {
        val tv = Tv(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        // The copy couldn't be read back while the read was out.
        tv.kept.copy = null
        tv.answer(ListAnswer(304))
        assertEquals(6, store.keys().size)
        assertEquals(ListKnown.Answered, store.view.value.known)
    }

    @Test
    fun aListHeldForOneAccountIsNeverAnothers() = runTest {
        val tv = Tv(server)
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        tv.answer(ok(LIST))
        assertEquals(6, store.keys().size)

        // Another account is active before the store is told: what shows
        // and what is asked is never the first one's.
        tv.account = "account-b"
        assertEquals(emptyList<String>(), store.viewNow().contributions)
        reads().launch { store.read() }
        assertEquals("account-b" to null, tv.asked.last())
    }

    @Test
    fun anAccountThatSignsInAgainSeesNothingOfItsListUntilItIsAnswered() = runTest {
        val tv = Tv(server)
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        tv.answer(ok(LIST))
        assertEquals(6, store.keys().size)

        // Signed in again in its own place: its list went, and shows again
        // only once a read after it answers.
        store.forget("account-a")
        assertEquals(emptyList<String>(), store.keys())
        assertNull(tv.kept.copy)
        reads().launch { store.read() }
        assertEquals("account-a" to null, tv.asked.last())
        tv.answer(ListAnswer(304))
        assertEquals(emptyList<String>(), store.keys())
        reads().launch { store.read() }
        tv.answer(ok(LIST))
        assertEquals(6, store.keys().size)
    }

    @Test
    fun whileTheServerCantBeReachedNothingShowsAndTheCopyStays() = runTest {
        val tv = Tv(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        tv.noAnswer()
        assertEquals(emptyList<String>(), store.keys())
        assertEquals(ListKnown.Unreachable, store.view.value.known)
        assertEquals(LIST_ETAG, tv.kept.copy?.tag)

        // The next answer shows the list again.
        reads().launch { store.read() }
        tv.answer(ListAnswer(304))
        assertEquals(6, store.keys().size)
        assertEquals(ListKnown.Answered, store.view.value.known)
    }

    @Test
    fun aServerThatDoesntOfferTheListIsAskedNothingAndItsCopyGoes() = runTest {
        val tv = Tv(server, MemoryKept(keptList(server)))
        tv.offeredNow = false
        val store = ContributionsStore(tv)
        store.accountChanged()
        assertEquals(emptyList<String>(), store.keys())
        assertEquals(ListKnown.Off, store.view.value.known)

        // It said so: it isn't asked again what it offers, nor the list.
        store.read()
        assertTrue(tv.asked.isEmpty())
        assertNull(tv.kept.copy)
        assertEquals(0, tv.learned)
    }

    @Test
    fun whatTheServerOffersIsAskedFirstWhereItHasntSaid() = runTest {
        val tv = Tv(server)
        tv.offeredNow = null
        tv.learnsOffered = true
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        assertEquals(1, tv.learned)
        assertEquals(1, tv.asked.size)
    }

    @Test
    fun aColdStartWithoutTheServerKeepsTheCopyAndShowsNothingUntilItAnswers() = runTest {
        // The app starts again; /api/config hasn't answered in this process.
        val tv = Tv(server, MemoryKept(keptList(server)))
        tv.offeredNow = null
        val store = ContributionsStore(tv)
        store.accountChanged()
        // Drawn at once from the copy, as 19.8 has it.
        assertEquals(6, store.keys().size)
        assertEquals(ListKnown.Waiting, store.view.value.known)

        // The question gets no answer: nothing asked, nothing shows, and
        // the copy stays for when the server answers.
        store.read()
        assertEquals(1, tv.learned)
        assertTrue(tv.asked.isEmpty())
        assertEquals(ListKnown.Unreachable, store.view.value.known)
        assertEquals(emptyList<String>(), store.keys())
        assertEquals(LIST_ETAG, tv.kept.copy?.tag)

        // The server answers: the list is asked with the copy's tag.
        tv.learnsOffered = true
        reads().launch { store.read() }
        assertEquals(listOf<Pair<String, String?>>("account-a" to LIST_ETAG), tv.asked)
        tv.answer(ListAnswer(304))
        assertEquals(ListKnown.Answered, store.view.value.known)
        assertEquals(6, store.keys().size)
    }

    @Test
    fun aReadOfTheAccountBeforeThatGotNoAnswerLeavesTheNewAccountsListAlone() = runTest {
        val tv = Tv(server)
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }

        // Another account is chosen while the first one's read waits.
        tv.account = "account-b"
        store.accountChanged()
        reads().launch { store.read() }
        tv.answers.removeAt(1).complete(ok(LIST))
        assertEquals(6, store.keys().size)

        // The first account's read gets no answer: the second's list stays.
        tv.noAnswer()
        assertEquals(ListKnown.Answered, store.view.value.known)
        assertEquals(6, store.keys().size)
    }

    @Test
    fun anotherAccountChosenDropsTheList() = runTest {
        val tv = Tv(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        tv.answer(ListAnswer(304))
        assertEquals(6, store.keys().size)

        tv.account = "account-b"
        store.accountChanged()
        assertEquals(emptyList<String>(), store.keys())
        assertNull(tv.kept.copy)

        // Back on the first account: its list is asked again, not drawn from
        // a copy the switch dropped.
        tv.account = "account-a"
        store.accountChanged()
        assertEquals(emptyList<String>(), store.keys())
        assertEquals(ListKnown.Waiting, store.view.value.known)
    }

    @Test
    fun anAnswerForAnotherAccountIsDropped() = runTest {
        val tv = Tv(server)
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        // Another account is chosen while the first one's read is out.
        tv.account = "account-b"
        store.accountChanged()
        tv.answer(ok(LIST))
        assertEquals(emptyList<String>(), store.keys())
        assertNull(tv.kept.copy)
        assertEquals(ListKnown.Waiting, store.view.value.known)
    }

    @Test
    fun anotherServerDropsTheList() = runTest {
        // The app builds its graph again for another server: a store of its
        // own, whose first look drops the other server's copy.
        val kept = MemoryKept(keptList(otherServer))
        val tv = Tv(server, kept)
        val store = ContributionsStore(tv)
        assertEquals(emptyList<String>(), store.viewNow().contributions)
        store.accountChanged()
        assertNull(kept.copy)
        assertEquals(emptyList<String>(), store.keys())
    }

    @Test
    fun anAnswerForAnotherServerIsDropped() = runTest {
        val tv = Tv(server)
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        tv.server = otherServer
        tv.answer(ok(LIST))
        assertNull(tv.kept.copy)
        assertEquals(emptyList<String>(), store.keys())
    }

    @Test
    fun theReadAskedLastKeepsWhatItIsAnswered() = runTest {
        val tv = Tv(server)
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        reads().launch { store.read() }
        // The later read answers first; the earlier one's answer after it
        // keeps nothing, and its failure says nothing.
        tv.answers.removeLast().complete(ok(LIST_NONE, tag = "\"none\""))
        tv.answer(ok(LIST))
        assertEquals(emptyList<String>(), store.keys())
        assertEquals("\"none\"", tv.kept.copy?.tag)

        reads().launch { store.read() }
        reads().launch { store.read() }
        tv.answers.removeLast().complete(ListAnswer(304))
        tv.noAnswer()
        assertEquals(ListKnown.Answered, store.view.value.known)
    }

    @Test
    fun anAccountThatLeftDuringAReadKeepsNothing() = runTest {
        val tv = Tv(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        // Deleted, say: it leaves while it is still the one signed in.
        store.forget("account-a")
        assertNull(tv.kept.copy)
        tv.answer(ok(LIST))
        assertNull(tv.kept.copy)
        assertEquals(emptyList<String>(), store.keys())
    }

    @Test
    fun anAccountThatLeftDuringAReadThatGotNoAnswerMarksNothing() = runTest {
        val tv = Tv(server)
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        store.forget("account-a")
        tv.noAnswer()
        assertEquals(ListKnown.Waiting, store.view.value.known)
    }

    @Test
    fun aCopyKeptFromAnEarlierStartGoesWithItsAccount() = runTest {
        // Nothing read since the app started: the copy alone names her.
        val tv = Tv(server, MemoryKept(keptList(server)))
        tv.account = null
        val store = ContributionsStore(tv)
        store.forget("account-a")
        assertNull(tv.kept.copy)

        // Another's stays.
        val other = Tv(server, MemoryKept(keptList(server, account = "account-b")))
        other.account = null
        ContributionsStore(other).forget("account-a")
        assertEquals(ListSubject(server, "account-b"), other.kept.copy?.subject)
    }

    @Test
    fun signingOutDropsTheList() = runTest {
        val tv = Tv(server, MemoryKept(keptList(server)))
        val store = ContributionsStore(tv)
        store.accountChanged()
        reads().launch { store.read() }
        tv.answer(ListAnswer(304))
        tv.account = null
        store.forget("account-a")
        assertNull(tv.kept.copy)
        assertEquals(emptyList<String>(), store.keys())

        // Another account's copy is not the one that left.
        val other = Tv(server, MemoryKept(keptList(server, account = "account-b")))
        other.account = "account-b"
        val second = ContributionsStore(other)
        second.accountChanged()
        second.forget("account-a")
        assertEquals(ListSubject(server, "account-b"), other.kept.copy?.subject)
        assertEquals(6, second.keys().size)
    }

    @Test
    fun withoutAnAccountNothingIsAsked() = runTest {
        val tv = Tv(server)
        tv.account = null
        val store = ContributionsStore(tv)
        store.read()
        assertTrue(tv.asked.isEmpty())
        assertEquals(ListKnown.Waiting, store.view.value.known)
    }

    @Test
    fun theListIsAskedAtOnceAndEveryFiveMinutes() = runTest {
        var reads = 0
        val job = launch { keepReading({ reads++ }) }
        runCurrent()
        assertEquals(1, reads)
        advanceTimeBy(CONTRIBUTIONS_POLL_MS - 1)
        assertEquals(1, reads)
        advanceTimeBy(2)
        assertEquals(2, reads)
        advanceTimeBy(CONTRIBUTIONS_POLL_MS)
        assertEquals(3, reads)
        // The app in the background: no read until it is in front again,
        // which reads at once.
        job.cancel()
        advanceTimeBy(3 * CONTRIBUTIONS_POLL_MS)
        assertEquals(3, reads)
        assertEquals(5 * 60_000L, CONTRIBUTIONS_POLL_MS)
    }
}

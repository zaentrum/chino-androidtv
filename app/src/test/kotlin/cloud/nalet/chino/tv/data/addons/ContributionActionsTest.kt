package cloud.nalet.chino.tv.data.addons

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 19.C16: an addon's actions on a TV (19.7), as chino-web's
 * lib/contributionActions.ts and the phone have them: the request, what an
 * answer comes to, the 15 seconds an action is waited for on a clock moved
 * by hand, the send for the account it was pressed for, the question, one
 * press at a time, the content read again and the toasts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ContributionActionsTest {
    private val c = Contribution("sample", "Sample addon", "kept", Slot.Page, Template.List, "kept", "list-video")

    private fun action(
        key: String = "let-go",
        with: Map<String, JsonPrimitive> = mapOf("id" to JsonPrimitive(8)),
        danger: Boolean = false,
        confirm: String = "",
        label: String = key,
    ) = ContentAction(key, label, with, danger, confirm)

    private fun json(text: String) = Json.parseToJsonElement(text)

    // ─── the request ────────────────────────────────────────────────────────

    @Test
    fun anActionGoesToPortalApisRouteWithItsValuesAsItsBody() {
        assertEquals("/api/portal/contributions/chino/sample/kept/actions/let-go", actionPath(c, "let-go"))
        // Each part of the route is encoded on its own.
        assertEquals(
            "/api/portal/contributions/chino/a%20b/k%2Fx/actions/go%3F",
            actionPath(c.copy(addon = "a b", key = "k/x"), "go?"),
        )
        assertEquals("""{"id":8}""", actionBody(action()))
        assertEquals(
            """{"id":"4","kind":"movie"}""",
            actionBody(action(with = mapOf("id" to JsonPrimitive("4"), "kind" to JsonPrimitive("movie")))),
        )
        assertEquals("{}", actionBody(action(with = emptyMap())))
    }

    // ─── what it came to ────────────────────────────────────────────────────

    @Test
    fun aTakenActionShowsTheToastPortalApiFilled() {
        assertEquals(ActionOutcome.Done("Kept Pioneer One"), outcomeOf(200, json("""{"done":{"toast":"Kept Pioneer One"}}""")))
        assertEquals(ActionOutcome.Done("Kept Pioneer One"), outcomeOf(201, json("""{"done":{"toast":"  Kept Pioneer One  "}}""")))
        // No toast declared, or nothing readable: taken, without a toast.
        assertEquals(ActionOutcome.Done(""), outcomeOf(204, null))
        assertEquals(ActionOutcome.Done(""), outcomeOf(299, json("""{"done":{}}""")))
        assertEquals(ActionOutcome.Done(""), outcomeOf(200, json("""{"done":"Kept"}""")))
        assertEquals(ActionOutcome.Done(""), outcomeOf(200, json("""[{"done":{"toast":"Kept"}}]""")))
        assertEquals(ActionOutcome.Done(""), outcomeOf(200, json("""{"toast":"Kept"}""")))
        assertEquals(ActionOutcome.Done(""), outcomeOf(200, json("""{"done":{"toast":3}}""")))
    }

    @Test
    fun aToastIsPlainTextOf120CharactersAtTheMost() {
        val long = "k".repeat(200)
        assertEquals(120, toastOf(json("""{"done":{"toast":"$long"}}""")).length)
        assertTrue(toastOf(json("""{"done":{"toast":"$long"}}""")).endsWith("…"))
    }

    @Test
    fun aFourHundredIsRefusedAndAnythingElseWasntAnswered() {
        for (status in listOf(400, 401, 403, 404, 409, 422, 429, 499)) {
            assertEquals("$status", ActionOutcome.Failed(refused = true, status = status), outcomeOf(status, null))
        }
        for (status in listOf(500, 502, 503, 504, 302, 199, 300)) {
            assertEquals("$status", ActionOutcome.Failed(refused = false, status = status), outcomeOf(status, null))
        }
        // A failed answer's body says nothing.
        assertEquals(ActionOutcome.Failed(refused = false, status = 500), outcomeOf(500, json("""{"done":{"toast":"Kept"}}""")))
        assertEquals(ActionOutcome.Failed(refused = false, status = null), NOT_ANSWERED)
    }

    // ─── 15 seconds at the most ─────────────────────────────────────────────

    @Test
    fun anActionNothingAnswersIsGivenUpAfterFifteenSeconds() = runTest {
        // The web's bound (contributionActions.ts), in milliseconds.
        assertEquals(15_000L, ACTION_TIMEOUT_MS)
        val clock = HandClock()
        var stopped = false
        val came = async {
            withinTime(clock, ACTION_TIMEOUT_MS) {
                try {
                    awaitCancellation()
                } finally {
                    stopped = true
                }
            }
        }
        runCurrent()
        clock.advance(ACTION_TIMEOUT_MS - 1)
        runCurrent()
        assertFalse(came.isCompleted)
        clock.advance(1)
        runCurrent()
        assertEquals(NOT_ANSWERED, came.await())
        // The request was stopped.
        assertTrue(stopped)
        assertEquals(0, clock.armed)
    }

    @Test
    fun anAnswerInTimeStopsTheTimer() = runTest {
        val clock = HandClock()
        val answer = CompletableDeferred<ActionOutcome>()
        val came = async { withinTime(clock, ACTION_TIMEOUT_MS) { answer.await() } }
        runCurrent()
        assertEquals(1, clock.armed)
        clock.advance(ACTION_TIMEOUT_MS - 1)
        answer.complete(ActionOutcome.Done("Kept"))
        runCurrent()
        assertEquals(ActionOutcome.Done("Kept"), came.await())
        assertEquals(0, clock.armed)
        // Later, the clock runs nothing.
        clock.advance(ACTION_TIMEOUT_MS)
    }

    @Test
    fun aTimerThatRunsLateChangesNothingOnceTheAnswerCame() = runTest {
        // A clock that runs even a timer it was told to stop.
        val clock = HandClock(runsCancelled = true)
        val came = async { withinTime(clock, ACTION_TIMEOUT_MS) { ActionOutcome.Done("Kept") } }
        runCurrent()
        clock.advance(ACTION_TIMEOUT_MS)
        assertEquals(ActionOutcome.Done("Kept"), came.await())
    }

    @Test
    fun aSendThatBrokeOrStoppedByItselfWasntAnswered() = runTest {
        val clock = HandClock()
        assertEquals(NOT_ANSWERED, withinTime(clock) { throw IllegalStateException("no route") })
        assertEquals(0, clock.armed)
        // At once, not after fifteen seconds.
        assertEquals(NOT_ANSWERED, withinTime(clock) { throw CancellationException("stopped on its way") })
        assertEquals(0, clock.armed)
    }

    @Test
    fun stoppingTheCallerStopsTheRequestAndItsTimer() = runTest {
        val clock = HandClock()
        var stopped = false
        val sending = async {
            withinTime(clock) {
                try {
                    awaitCancellation()
                } finally {
                    stopped = true
                }
            }
        }
        runCurrent()
        assertEquals(1, clock.armed)
        sending.cancel()
        runCurrent()
        assertTrue(stopped)
        assertEquals(0, clock.armed)
    }

    private suspend fun withinTime(clock: HandClock, send: suspend () -> ActionOutcome) = withinTime(clock, ACTION_TIMEOUT_MS, send)

    @Test
    fun inTimeGivesWhatCameOrTheLateValue() = runTest {
        val clock = HandClock()
        assertEquals("came", inTime(clock, 10, "late") { "came" })
        val late = async { inTime<String>(clock, 10, "late") { awaitCancellation() } }
        runCurrent()
        clock.advance(10)
        runCurrent()
        assertEquals("late", late.await())
    }

    // ─── for the account it was pressed for ─────────────────────────────────

    @Test
    fun anActionIsSentForTheAccountActiveAtItsRouteWithItsValues() = runBlocking {
        val posted = mutableListOf<Pair<String, String>>()
        val outcome = sendAction(
            signedIn = { true },
            post = { path, body -> posted += path to body; ContentAnswer(200, json("""{"done":{"toast":"Kept Pioneer One"}}""")) },
            c = c,
            action = action(),
        )
        assertEquals(ActionOutcome.Done("Kept Pioneer One"), outcome)
        assertEquals(listOf("/api/portal/contributions/chino/sample/kept/actions/let-go" to """{"id":8}"""), posted)
        assertEquals(
            ActionOutcome.Failed(refused = true, status = 409),
            sendAction({ true }, { _, _ -> ContentAnswer(409, null) }, c, action()),
        )
    }

    @Test
    fun anotherAccountActiveSendsNothingAndAnythingThatThrowsWasntAnswered() = runBlocking {
        var posts = 0
        assertEquals(ActionOutcome.Dropped, sendAction({ false }, { _, _ -> posts++; ContentAnswer(200, null) }, c, action()))
        assertEquals(0, posts)
        assertEquals(NOT_ANSWERED, sendAction({ error("no key store") }, { _, _ -> ContentAnswer(200, null) }, c, action()))
        assertEquals(NOT_ANSWERED, sendAction({ true }, { _, _ -> throw java.io.IOException("no answer") }, c, action()))
        // A send stopped is stopped, not failed.
        try {
            sendAction({ true }, { _, _ -> throw CancellationException("stopped") }, c, action())
            fail("a stopped send settled")
        } catch (e: CancellationException) {
            // stopped
        }
    }

    // ─── the question ───────────────────────────────────────────────────────

    @Test
    fun anActionAsksFirstOnlyWhereTheAddonDeclaresAQuestion() {
        assertNull(questionOf(action(confirm = "")))
        assertEquals(
            Question(title = "let go", sentence = "Let go of Pioneer One?", cancel = "cancel", confirm = "let go", danger = true),
            questionOf(action(label = "let go", confirm = "Let go of Pioneer One?", danger = true)),
        )
        assertEquals(false, questionOf(action(label = "keep", confirm = "Keep it?", danger = false))?.danger)
    }

    @Test
    fun aFailureSaysWhatTheAddonDid() {
        assertEquals("That didn't work: Sample addon refused it.", actionFailed(true, "Sample addon"))
        assertEquals("That didn't work: Sample addon didn't answer.", actionFailed(false, "Sample addon"))
    }

    // ─── one press at a time ────────────────────────────────────────────────

    @Test
    fun eachRowsActionIsAButtonOfItsOwn() {
        val a = action(with = mapOf("id" to JsonPrimitive(8), "kind" to JsonPrimitive("movie")))
        val b = action(with = mapOf("kind" to JsonPrimitive("movie"), "id" to JsonPrimitive(8)))
        assertEquals(actionId(a), actionId(b))
        assertNotEquals(actionId(action()), actionId(action(with = mapOf("id" to JsonPrimitive(4)))))
        assertNotEquals(actionId(action(key = "keep")), actionId(action(key = "let-go")))
        // A number and a text of the same digits are other values.
        assertNotEquals(actionId(action()), actionId(action(with = mapOf("id" to JsonPrimitive("8")))))
    }

    @Test
    fun aButtonRestsWhileItIsSentAndASecondPressSendsNothing() = runTest {
        var changes = 0
        val runs = ActionRuns(backgroundScope) { changes++ }
        val answer = CompletableDeferred<ActionOutcome>()
        var sends = 0
        val settled = mutableListOf<ActionOutcome>()
        val eight = action()
        val four = action(with = mapOf("id" to JsonPrimitive(4)))
        assertTrue(runs.run(eight, { sends++; answer.await() }) { settled += it })
        assertTrue(runs.busy(eight))
        assertFalse(runs.busy(four))
        assertEquals(1, changes)
        // The same button again: nothing sent.
        assertFalse(runs.run(eight, { sends++; answer.await() }) { settled += it })
        runCurrent()
        assertEquals(1, sends)
        // Another row's button goes.
        assertTrue(runs.run(four, { ActionOutcome.Done("") }) { settled += it })
        runCurrent()
        assertEquals(listOf<ActionOutcome>(ActionOutcome.Done("")), settled)
        answer.complete(ActionOutcome.Done("Kept"))
        runCurrent()
        assertEquals(listOf<ActionOutcome>(ActionOutcome.Done(""), ActionOutcome.Done("Kept")), settled)
        assertFalse(runs.busy(eight))
        assertEquals(4, changes)
    }

    @Test
    fun aSendThatBrokeSettlesAsNotAnswered() = runTest {
        val runs = ActionRuns(backgroundScope) {}
        val settled = mutableListOf<ActionOutcome>()
        runs.run(action(), { throw IllegalStateException("broke") }) { settled += it }
        runCurrent()
        assertEquals(listOf(NOT_ANSWERED), settled)
        assertFalse(runs.busy(action()))
    }

    @Test
    fun onceThePageWentNothingSettlesAndNothingIsSent() = runTest {
        var changes = 0
        val runs = ActionRuns(backgroundScope) { changes++ }
        val answer = CompletableDeferred<ActionOutcome>()
        var reached = false
        runs.run(action(), { answer.await().also { reached = true } }) { fail("settled after the page went") }
        runCurrent()
        runs.stop()
        assertFalse(runs.busy(action()))
        answer.complete(ActionOutcome.Done("Kept"))
        runCurrent()
        // The request was not stopped: it may have reached the addon.
        assertTrue(reached)
        assertEquals(1, changes)
        assertFalse(runs.run(action(), { fail("sent after the page went"); NOT_ANSWERED }) { fail("settled") })
    }

    // ─── the content read again ─────────────────────────────────────────────

    @Test
    fun aReadAgainThatFailedChangesNothingButAContributionGoneShows() {
        val before = ContentRead.Answered(ContributionContent.ListOf(emptyList(), "Nothing kept yet."))
        val after = ContentRead.Answered(ContributionContent.ListOf(emptyList(), "Nothing kept now."))
        assertEquals(after, afterReread(before, after))
        assertEquals(ContentRead.Failed(404), afterReread(before, ContentRead.Failed(404)))
        assertEquals(before, afterReread(before, ContentRead.Failed(500)))
        assertEquals(before, afterReread(before, ContentRead.Failed(403)))
        assertEquals(before, afterReread(before, ContentRead.Failed(null)))
        assertEquals(before, afterReread(before, ContentRead.Loading))
    }

    // ─── the toasts ─────────────────────────────────────────────────────────

    @Test
    fun aToastLeavesByItselfAfterFiveSeconds() {
        // The design system's toast's time, in milliseconds.
        assertEquals(5_000L, TOAST_MS)
        val clock = HandClock()
        val seen = mutableListOf<List<String>>()
        val toasts = Toasts(clock) { list -> seen += list.map { it.text } }
        toasts.show("Kept Pioneer One")
        assertEquals(listOf("Kept Pioneer One"), toasts.shown.map { it.text })
        clock.advance(TOAST_MS - 1)
        assertEquals(1, toasts.shown.size)
        clock.advance(1)
        assertEquals(emptyList<Toast>(), toasts.shown)
        assertEquals(listOf(listOf("Kept Pioneer One"), emptyList<String>()), seen)
    }

    @Test
    fun threeShowAtTheMostTheNewestLast() {
        val clock = HandClock()
        val toasts = Toasts(clock) {}
        toasts.show("one")
        clock.advance(1_000)
        toasts.show("two")
        toasts.show("three")
        toasts.show("four")
        assertEquals(listOf("two", "three", "four"), toasts.shown.map { it.text })
        // The one that went has no timer left.
        assertEquals(3, clock.armed)
        assertEquals(3, toasts.shown.map { it.id }.toSet().size)
        clock.advance(TOAST_MS - 1_000)
        assertEquals(listOf("two", "three", "four"), toasts.shown.map { it.text })
        clock.advance(1_000)
        assertEquals(emptyList<Toast>(), toasts.shown)
    }

    @Test
    fun aToastWithNothingToSayShowsNothing() {
        val clock = HandClock()
        var told = 0
        val toasts = Toasts(clock) { told++ }
        toasts.show("")
        assertEquals(emptyList<Toast>(), toasts.shown)
        assertEquals(0, clock.armed)
        assertEquals(0, told)
    }

    @Test
    fun clearedEveryToastGoesAndNoTimerRuns() {
        val clock = HandClock()
        val seen = mutableListOf<Int>()
        val toasts = Toasts(clock) { seen += it.size }
        toasts.show("one")
        toasts.show("two")
        toasts.clear()
        assertEquals(emptyList<Toast>(), toasts.shown)
        assertEquals(0, clock.armed)
        assertEquals(listOf(1, 2, 0), seen)
        // A clock that runs even stopped timers changes nothing either.
        val late = HandClock(runsCancelled = true)
        val shown = mutableListOf<Int>()
        val more = Toasts(late) { shown += it.size }
        more.show("one")
        more.clear()
        late.advance(TOAST_MS)
        assertEquals(listOf(1, 0), shown)
    }
}

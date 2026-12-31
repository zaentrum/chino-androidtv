package cloud.nalet.chino.tv.data.devices

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A title this TV starts on another of the person's devices, moves from one to
 *  another or takes to itself (casting.md 14.7.3 and 14.7.7): what is asked of
 *  whom, what is said, and which device counts as chosen. */
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteMovesTest {
    private class Remote(scope: TestScope) {
        private val test = scope

        /** The presses asked of other devices, and the starts. */
        val asked = mutableListOf<String>()
        val starts = mutableListOf<Pair<String, StartWish>>()
        val here = mutableListOf<StartWish>()
        var moves = true

        /** The presses of a title's page that started it on this TV after
         *  all. */
        var cameHere = 0

        var askAnswers: suspend (Ask) -> AskReply = { AskReply(Outcome.Done) }
        var startAnswers: suspend () -> StartReply = { StartReply() }
        var hereAnswers: suspend () -> AskAnswer? = { AskAnswer.done("playing", 0) }

        val remote = RemoteDevices(
            scope.backgroundScope,
            { test.testScheduler.currentTime },
            { _, ref, _, ask -> asked += "$ref ${ask.does}"; askAnswers(ask) },
            moving = { moves },
            starter = { _, ref, _, wish ->
                starts += ref to wish
                asked += "$ref start"
                startAnswers()
            },
            here = { wish ->
                here += wish
                hereAnswers()
            },
        )
        val state get() = remote.state.value
        val heard = run {
            remote.account("me")
            remote.inFront()
            remote.heardFor("me")
        }

        fun pass(ms: Long) {
            test.advanceTimeBy(ms)
            test.runCurrent()
        }

        fun now() = test.runCurrent()

        /** [what], under way. */
        fun later(what: suspend () -> Unit) {
            test.backgroundScope.launch { what() }
            now()
        }

        fun hello(vararg devices: OtherDevice) = heard.hello("self", devices.toList())

        /** What the row of [ref], null: this TV's, means in the list [about]
         *  a device. */
        fun means(ref: String?, about: String? = "tv"): RowMeans =
            checkNotNull(
                rowMeans(
                    ref?.let { state.devices.getValue(it).device },
                    ListCase(about?.let { state.devices[it]?.device }, state.chosen),
                    state.moves,
                ),
            ) { "the row of $ref means nothing" }

        fun pick(ref: String?, about: String? = "tv") {
            remote.pick(means(ref, about), about)
            now()
        }
    }

    private fun film(item: String = "e1", state: String = "playing", session: String? = "s-1", position: Double? = 60.0) =
        DevicePlaying(
            session = session, itemId = item, title = "Show", code = "S01E03", state = state, positionSec = position,
            ageMs = 1_000.0, durationSec = 1_000.0, rate = 1.0, audio = "a0",
        )

    private val all = listOf("play", "pause", "stop", "start")
    private fun tv(playing: DevicePlaying? = film(), can: List<String> = all) =
        OtherDevice(ref = "tv", name = "Living Room TV", playing = playing, can = can)
    private fun tablet(playing: DevicePlaying? = null, can: List<String> = all, connected: Boolean = true) =
        OtherDevice(ref = "tablet", name = "Kitchen tablet", playing = playing, can = can, connected = connected)

    private fun remote(vararg devices: OtherDevice, body: Remote.() -> Unit) = runTest {
        val remote = Remote(this)
        remote.hello(*devices)
        remote.now()
        remote.body()
    }

    private val page = PagePress("play", "f1", "Film", over = false)
    private val noTracks: suspend (String) -> ChosenTracks = { ChosenTracks() }

    // ---- from one device to another

    @Test
    fun `a move asks the other device to start from where the title stands`() = remote(tv(), tablet()) {
        startAnswers = { awaitCancellation() }
        remote.open("tv")
        pass(4_000)
        pick("tablet")

        val (ref, wish) = starts.single()
        assertEquals("tablet", ref)
        // 60 s, a second old when it came, and four more since.
        assertEquals(StartWish("e1", null, 65, "a0", null, subtitleSaid = true, paused = false, session = "s-1"), wish)
        assertEquals(Button("tablet", About.Loading), state.button())
        assertEquals(Leaving("e1", null, "Show", "S01E03"), state.starting?.leaving)
        assertNull(state.controls)
    }

    @Test
    fun `a paused title moves paused, an extra as what it is, a place nobody says is left out`() =
        remote(tv(film(state = "paused", position = null).copy(extraId = "x1")), tablet()) {
            pick("tablet")
            val wish = starts.single().second
            assertTrue(wish.paused)
            assertEquals("x1", wish.extraId)
            assertNull(wish.positionSec)
        }

    @Test
    fun `the device a title was moved to counts as chosen`() = remote(tv(), tablet()) {
        pick("tablet")
        assertEquals("tablet", state.chosen)
        assertNull(state.starting)
        assertNull(state.said)
    }

    @Test
    fun `a move has 21 seconds, and a second press does nothing meanwhile`() = remote(tv(), tablet(), tv().copy(ref = "cellar", playing = null)) {
        startAnswers = { awaitCancellation() }
        val toTablet = means("tablet")
        val toCellar = means("cellar")
        val toHere = means(null)
        remote.pick(toTablet, "tv")
        now()
        for (again in listOf(toTablet, toCellar, toHere)) remote.pick(again, "tv")
        pass(20_900)
        assertEquals("tablet", state.starting?.ref)
        assertEquals(1, starts.size)
        assertEquals(emptyList<StartWish>(), here)

        pass(200)
        assertNull(state.starting)
        assertEquals(Failed("tablet", "Kitchen tablet", Trouble.NoAnswer, word = state.devices["tablet"]?.word), state.said)
        assertNull(state.chosen)
        assertEquals(Button("tv", About.Plays), state.button())
    }

    @Test
    fun `while a start is out no row changes the choice`() = remote(tv(), tablet(), tablet().copy(ref = "cellar")) {
        startAnswers = { awaitCancellation() }
        remote.choose("tv")
        now()
        val chooses = means("cellar", about = null)
        val toHere = means(null)
        pick("tablet")

        remote.pick(chooses, null)
        remote.pick(toHere, "tv")
        now()

        assertEquals("tv", state.chosen)
        assertEquals("tablet", state.starting?.ref)
        assertEquals(1, starts.size)
    }

    @Test
    fun `why a title was not started is said, and the next press takes it away`() = remote(tv(), tablet()) {
        for (trouble in listOf(Trouble.CannotPlay, Trouble.NeedsClick, Trouble.TooManyStreams, Trouble.NoAnswer)) {
            startAnswers = { StartReply(trouble) }
            pick("tablet")
            assertEquals(trouble, state.said?.trouble)
            assertFalse(state.said!!.thisTv)
            assertNull(state.chosen)
        }
        startAnswers = { awaitCancellation() }
        pick("tablet")
        assertNull(state.said)
    }

    @Test
    fun `a start waits for the ask that is out`() = remote(tv(null), tablet(film())) {
        val first = CompletableDeferred<Unit>()
        askAnswers = {
            first.await()
            AskReply(Outcome.Done, state = "paused")
        }
        remote.open("tablet")
        remote.press("tablet", Ask(Control.Toggle, "pause"))
        now()
        remote.close()
        remote.pick(RowMeans(RowDoes.Turn, "tablet"), null)
        remote.close()
        assertTrue(onPage(page, noTracks))
        now()
        assertEquals(listOf("tablet pause"), asked)
        first.complete(Unit)
        now()
        assertEquals(listOf("tablet pause", "tablet start"), asked)
    }

    @Test
    fun `a stop of the device gives the start up without a word`() {
        for (queued in listOf(false, true)) remote(tablet(film())) {
            startAnswers = { awaitCancellation() }
            if (queued) askAnswers = { awaitCancellation() }
            remote.pick(RowMeans(RowDoes.Turn, "tablet"), null)
            if (queued) remote.press("tablet", Ask(Control.Toggle, "pause"))
            now()
            assertTrue(onPage(page, noTracks))
            now()
            assertEquals("queued: $queued", "tablet", state.starting?.ref)
            remote.press("tablet", Ask(Control.Stop, "stop"))
            now()
            pass(4_000)
            assertNull("queued: $queued", state.starting)
            assertNull("queued: $queued", state.said)
            assertNull(state.waiting)
            assertEquals("queued: $queued", if (queued) 0 else 1, starts.size)
            // Behind an ask that is not answered, the stop goes with it, as
            // all that waits does (AskQueue).
            if (!queued) assertTrue("$asked", "tablet stop" in asked)
        }
    }

    @Test
    fun `a row does what it meant as it was pressed, or nothing`() = remote(tv(), tablet()) {
        val move = means("tablet")
        val toHere = means(null)
        // The TV goes on to the next title before OK is pressed.
        heard.device(tv(film(item = "e2", session = "s-2")))
        remote.pick(move, "tv")
        remote.pick(toHere, "tv")
        // It stops: the row would choose now.
        heard.device(tv(null))
        remote.pick(move, "tv")
        now()
        assertEquals(emptyList<String>(), asked)
        assertEquals(emptyList<StartWish>(), here)
        assertNull(state.chosen)
        // It left.
        val choose = means("tablet", about = null)
        heard.gone("tablet")
        remote.pick(choose, null)
        assertNull(state.chosen)
    }

    @Test
    fun `another account ends a start without a word, and its own goes out`() = remote(tv(), tablet()) {
        startAnswers = {
            delay(5_000)
            StartReply(Trouble.CannotPlay)
        }
        pick("tablet")
        remote.account("other")
        now()
        val next = remote.heardFor("other")
        next.hello("self", listOf(tv(), tablet()))
        pass(10_000)
        assertNull(state.starting)
        assertNull(state.said)
        assertNull(state.chosen)
        startAnswers = { awaitCancellation() }
        pick("tablet")
        assertEquals("tablet", state.starting?.ref)
    }

    @Test
    fun `what comes of a start of the account before is said to nobody`() = runTest {
        for (ends in listOf(StartReply(), StartReply(Trouble.CannotPlay), null)) {
            val answers = mapOf("before" to CompletableDeferred<StartReply?>(), "after" to CompletableDeferred())
            val chosen = mutableListOf<String>()
            val starts = DeviceMoves(
                word = { null },
                send = { ref, _ -> answers.getValue(ref).await() },
                here = { null },
                choose = { chosen += it },
                changed = {},
            )
            val leaving = Leaving("e1", null, "Show")
            backgroundScope.launch { starts.startElsewhere("before", "Laptop", leaving) { StartWish("e1") } }
            runCurrent()
            starts.reset()
            backgroundScope.launch { starts.startElsewhere("after", "Cellar", leaving) { StartWish("e1") } }
            runCurrent()

            answers.getValue("before").complete(ends)
            runCurrent()
            assertEquals("$ends", MovesState(starting = Starting("after", "Cellar", leaving)), starts.state)
            assertEquals("$ends", emptyList<String>(), chosen)

            answers.getValue("after").complete(StartReply())
            runCurrent()
            assertEquals(MovesState(), starts.state)
            assertEquals(listOf("after"), chosen)
        }
    }

    // ---- to this TV

    @Test
    fun `this TV's row starts the title here and ends the choice`() = remote(tv(film(state = "paused", position = 90.0)), tablet()) {
        remote.choose("tv")
        now()
        pick(null)
        assertEquals(
            StartWish("e1", null, 90, "a0", null, subtitleSaid = true, paused = true, session = "s-1", local = true),
            here.single(),
        )
        assertNull(state.chosen)
        assertNull(state.said)
        assertNull(state.controls)
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `a move here says this TV's reason, or that the other device doesn't answer`() = remote(tv()) {
        val said = mapOf(
            "cannot_play" to (Trouble.CannotPlay to true),
            "title_not_found" to (Trouble.CannotPlay to true),
            "too_many_streams" to (Trouble.TooManyStreams to true),
            "not_now" to (Trouble.NoAnswer to false),
        )
        for ((reason, expected) in said) {
            hereAnswers = { AskAnswer.refused(reason) }
            pick(null)
            assertEquals(reason, expected, state.said?.let { it.trouble to it.thisTv })
            assertEquals("Living Room TV", state.said?.name)
        }
        // The person did something else before it was there.
        hereAnswers = { null }
        pick(null)
        assertNull(state.said)
    }

    @Test
    fun `while a title comes here no other start goes out`() = remote(tv(), tablet()) {
        hereAnswers = {
            delay(10_000)
            AskAnswer.done("playing", 0)
        }
        val move = means("tablet")
        pick(null)
        remote.pick(move, "tv")
        pass(5_000)
        assertEquals(emptyList<String>(), asked)
        pass(6_000)
        pick("tablet")
        assertEquals(1, starts.size)
    }

    // ---- while nothing plays

    @Test
    fun `the chosen device stands ready until the choice ends`() = remote(tv(null), tablet()) {
        assertNull(state.button())
        pick("tablet", about = null)
        assertEquals(Button("tablet", About.Ready), state.button())
        assertEquals(emptyList<String>(), asked)
        // This TV's row ends it.
        pick(null, about = "tablet")
        assertNull(state.chosen)
        assertNull(state.button())
        assertEquals(emptyList<StartWish>(), here)
    }

    @Test
    fun `a choice stays while its device plays nothing, and ends with its leaving, another account or the app's closing`() =
        remote(tv(), tablet()) {
            remote.choose("tv")
            heard.device(tv(null))
            assertEquals("tv", state.chosen)
            assertNull("the controls closed", state.controls)
            assertEquals(Button("tv", About.Ready), state.button())

            heard.gone("tv")
            assertNull(state.chosen)
            heard.device(tv(null))
            assertNull(state.chosen)

            // Not in the list the server tells anew.
            pick("tv", about = null)
            hello(tablet())
            assertNull(state.chosen)

            pick("tablet", about = null)
            remote.putAway()
            assertEquals("kept while put away", "tablet", state.chosen)
            assertNull(state.button())
            remote.inFront()
            hello(tv(null), tablet())
            assertEquals(Button("tablet", About.Ready), state.button())
            remote.closing()
            assertNull(state.chosen)

            pick("tablet", about = null)
            remote.account("other")
            assertNull(state.chosen)
        }

    @Test
    fun `a server that moves nothing keeps the list and the button as they were`() = remote(tv(), tablet()) {
        moves = false
        hello(tv(), tablet())
        assertNull(rowMeans(state.devices.getValue("tablet").device, ListCase(tv(), null), state.moves))
        remote.choose("tv")
        assertFalse(onPage(page, noTracks))
        heard.device(tv(null))
        assertNull(state.button())
    }

    // ---- from a title's page

    private fun Remote.chooseIdle(ref: String = "tv") = pick(ref, about = null)

    /** A press of **play** on a title's page. */
    private fun Remote.onPage(press: PagePress = page, tracks: suspend (String) -> ChosenTracks = noTracks) =
        remote.startsOnChosen(press, tracks) { cameHere++ }

    /** The app was put away and is back, the list not told anew yet. */
    private fun Remote.backInFront() {
        remote.putAway()
        remote.inFront()
    }

    @Test
    fun `just after the app is back a press waits for the list, and the list decides`() = remote(tv(null), tablet()) {
        chooseIdle()
        startAnswers = { awaitCancellation() }
        backInFront()

        assertTrue(onPage())
        now()
        assertEquals("play", state.waiting?.button)
        assertTrue(state.awaitingList)
        assertEquals(emptyList<String>(), asked)

        pass(1_900)
        hello(tv(null), tablet())
        now()
        assertEquals(listOf("tv start"), asked)
        assertFalse(state.awaitingList)
        assertEquals("the button still works", "play", state.waiting?.button)
        pass(30_000)
        assertEquals("never here besides", 0, cameHere)
    }

    @Test
    fun `the chosen device that has the title plays on, told by the list`() = remote(tv(film(item = "f1", state = "paused"))) {
        remote.choose("tv")
        remote.close()
        backInFront()
        assertTrue(onPage())
        now()
        assertEquals(emptyList<String>(), asked)
        hello(tv(film(item = "f1", state = "paused")))
        now()
        assertEquals(listOf("tv play"), asked)
        assertEquals(0, cameHere)
    }

    @Test
    fun `where the list says no, or doesn't come in two seconds, the title starts here`() {
        val lists: List<Pair<String, (Remote.() -> Unit)?>> = listOf(
            "the chosen one is gone" to { hello(tablet()) },
            "it isn't connected" to { hello(tv(null).copy(connected = false), tablet()) },
            "nothing is moved any more" to {
                moves = false
                hello(tv(null), tablet())
            },
            "no list" to null,
        )
        for ((what, comes) in lists) remote(tv(null), tablet()) {
            chooseIdle()
            backInFront()
            assertTrue(what, onPage())
            now()
            if (comes == null) {
                pass(1_900)
                assertEquals(what, 0, cameHere)
                assertEquals(what, "play", state.waiting?.button)
                pass(200)
            } else {
                comes()
                now()
            }
            assertEquals(what, 1, cameHere)
            assertNull(what, state.waiting)
            assertFalse(what, state.awaitingList)
            // A list that comes later starts nothing more.
            moves = true
            hello(tv(null), tablet())
            pass(30_000)
            assertEquals(what, 1, cameHere)
            assertEquals(what, emptyList<String>(), asked)
        }
    }

    @Test
    fun `a press waits the same where the connection to the list was lost`() = remote(tv(null), tablet()) {
        chooseIdle()
        heard.down()
        assertTrue(onPage())
        now()
        assertTrue(state.awaitingList)
        assertEquals("nothing is asked of a list that may be old", emptyList<String>(), asked)
        hello(tv(null), tablet())
        now()
        assertEquals(listOf("tv start"), asked)
        assertEquals(0, cameHere)
    }

    @Test
    fun `what ends the wait leaves nothing to start, and the last press alone counts`() {
        val ends = mapOf<String, Remote.() -> Unit>(
            "back" to { remote.stopWaiting() },
            "put away again" to { remote.putAway() },
            "another account" to { remote.account("other") },
            "the app closed" to { remote.closing() },
            "a row of the list" to { remote.pick(RowMeans(RowDoes.Unchoose, null), "tv") },
        )
        for ((what, end) in ends) remote(tv(null), tablet()) {
            chooseIdle()
            backInFront()
            assertTrue(what, onPage())
            now()
            end()
            now()
            assertNull(what, state.waiting)
            assertFalse(what, state.awaitingList)
            pass(30_000)
            assertEquals(what, 0, cameHere)
            assertEquals(what, emptyList<String>(), asked)
        }
        remote(tv(null), tablet()) {
            chooseIdle()
            backInFront()
            assertTrue(onPage())
            pass(1_500)
            assertTrue(onPage(page.copy(button = "start over")))
            pass(1_500)
            assertEquals("the first press is dropped", 0, cameHere)
            assertEquals("start over", state.waiting?.button)
            pass(600)
            assertEquals(1, cameHere)
        }
    }

    @Test
    fun `without moves this TV's row stays one to read, chosen or not`() = remote(tv(), tablet(film("e2"))) {
        moves = false
        hello(tv(), tablet(film("e2")))
        remote.choose("tv")
        assertNull(rowMeans(null, ListCase(tv(), state.chosen), state.moves))
    }

    @Test
    fun `a title starts on the chosen device with the page's place and this TV's tracks`() = remote(tv(null), tablet()) {
        assertFalse(onPage(page, noTracks))
        chooseIdle()
        startAnswers = { awaitCancellation() }
        assertTrue(onPage(page.copy(positionSec = 700)) { ChosenTracks("a1", "s2", subtitleSaid = true) })
        now()
        assertEquals(StartWish("f1", null, 700, "a1", "s2", subtitleSaid = true), starts.single().second)
        assertEquals("play", state.waiting?.button)
        assertEquals("Film", state.starting?.leaving?.title)
        // Pressed again it is still that device's, and asked once.
        assertTrue(onPage(page, noTracks))
        now()
        assertEquals(1, starts.size)
        pass(21_000)
        assertNull(state.waiting)
        assertEquals(Trouble.NoAnswer, state.said?.trouble)
        assertEquals("tv", state.chosen)
    }

    @Test
    fun `tracks that can't be read are left to the other device, and no place to the title there`() = remote(tv(null)) {
        chooseIdle()
        assertTrue(onPage(page) { error("no answer") })
        now()
        assertEquals(StartWish("f1"), starts.single().second)
    }

    @Test
    fun `the title that is there already plays on, and start over begins it`() = remote(tv(film(item = "f1", state = "paused"))) {
        remote.choose("tv")
        remote.close()
        assertTrue(onPage(page, noTracks))
        now()
        assertEquals(listOf("tv play"), asked)
        assertNull(state.waiting)

        assertTrue(onPage(page.copy(button = "start over", over = true, positionSec = 700), noTracks))
        now()
        assertEquals(0, starts.single().second.positionSec)
    }

    @Test
    fun `a play that isn't answered is said`() = remote(tv(film(item = "f1", state = "paused"))) {
        remote.choose("tv")
        remote.close()
        askAnswers = { awaitCancellation() }
        onPage(page, noTracks)
        pass(3_000)
        assertEquals(Failed("tv", "Living Room TV", Trouble.NoAnswer, word = state.devices["tv"]?.word), state.said)
        assertNull(state.waiting)
        remote.dismissSaid()
        assertNull(state.said)
    }

    @Test
    fun `an extra of the title is not the title`() = remote(tv(film(item = "f1").copy(extraId = "x1"))) {
        remote.choose("tv")
        remote.close()
        onPage(page, noTracks)
        now()
        assertEquals(listOf("tv start"), asked)
    }

    @Test
    fun `the last choice counts while the tracks were read`() {
        val changes: List<Pair<String, Remote.() -> Unit>> = listOf(
            "another device" to { pick("tablet", about = "tv") },
            "this TV" to { pick(null, about = "tv") },
            "another account" to { remote.account("other") },
        )
        for ((what, change) in changes) remote(tv(null), tablet()) {
            chooseIdle()
            val read = CompletableDeferred<ChosenTracks>()
            assertTrue(onPage(page) { read.await() })
            now()
            change()
            now()
            read.complete(ChosenTracks())
            now()
            assertEquals(what, emptyList<String>(), asked)
            assertNull(what, state.waiting)
        }
    }

    @Test
    fun `a device that can't start, or isn't there, leaves the title here`() = remote(tv(null, can = listOf("play")), tablet()) {
        remote.choose("tv")
        remote.close()
        assertFalse(onPage(page, noTracks))
        chooseIdle("tablet")
        heard.device(tablet(connected = false))
        assertFalse(onPage(page, noTracks))
        assertEquals(emptyList<String>(), asked)
    }

    // ---- from this TV's player

    private fun Remote.inPlayer(ref: String): RowMeans = checkNotNull(
        rowMeans(state.devices.getValue(ref).device, ListCase(null, state.chosen, inPlayer = true), state.moves),
    )

    private val own = Leaving("f1", null, "Film")

    @Test
    fun `the player's title goes with the session that is ready at the press`() = remote(tv(null), tablet()) {
        var moved: Boolean? = null
        val meant = inPlayer("tv")
        later {
            moved = remote.moveFromPlayer(meant, own) {
                delay(1_000)
                StartWish("f1", positionSec = 30, session = "s-own")
            }
        }
        // "loading on" at once, the ask once the session is there.
        assertEquals("f1", state.starting?.leaving?.itemId)
        assertEquals(emptyList<String>(), asked)
        pass(1_000)
        assertEquals(true, moved)
        assertEquals("s-own", starts.single().second.session)
        assertEquals("tv", state.chosen)
    }

    @Test
    fun `handed over, the device is chosen before it answers`() = remote(tv(null), tablet()) {
        startAnswers = { awaitCancellation() }
        val meant = inPlayer("tv")
        later { remote.moveFromPlayer(meant, own) { StartWish("f1", session = "s-own") } }
        remote.handedOver("another")
        assertNull(state.chosen)
        remote.handedOver("f1")
        assertEquals("tv", state.chosen)
    }

    @Test
    fun `a player without a session moves nothing and says so`() = remote(tv(null), tablet()) {
        var moved: Boolean? = null
        val meant = inPlayer("tv")
        later { moved = remote.moveFromPlayer(meant, own) { null } }
        assertEquals(false, moved)
        assertEquals(Trouble.NoAnswer, state.said?.trouble)
        assertEquals(emptyList<String>(), asked)
        // What plays there since is no place for it.
        heard.device(tv(film()))
        later { moved = remote.moveFromPlayer(meant, own) { StartWish("f1", session = "s-own") } }
        assertEquals(emptyList<String>(), asked)
    }
}

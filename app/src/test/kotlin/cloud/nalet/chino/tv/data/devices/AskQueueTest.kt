package cloud.nalet.chino.tv.data.devices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The order of what is asked of one device (people.md, A person's own
 *  devices; change 14.C22). */
class AskQueueTest {
    private val queue = AskQueue()
    private var now = 1_000L

    /** What the device plays. */
    private var title: String? = "e1"
    private var state: String? = "playing"
    private var muted: Boolean? = false

    private val toggle = Ask(Control.Toggle, "pause")
    private val play = Ask(Control.Toggle, "play")
    private val back = Ask(Control.Back, "back", "e1")
    private val forward = Ask(Control.Forward, "forward", "e1")
    private val next = Ask(Control.Next, "next", "e1")
    private val previous = Ask(Control.Previous, "previous", "e1")
    private val stop = Ask(Control.Stop, "stop")
    private val skip = Ask(Control.Skip, "skip", "e1", part = "intro")
    private val seek = Ask(Control.Seek, "seek", "e1", positionSec = 100)
    private val audio = Ask(Control.Audio, "audio", "e1", track = "a1", twin = "a2")
    private val subtitles = Ask(Control.Subtitles, "subtitles", "e1", track = null)
    private val mute = Ask(Control.Mute, "volume", muted = true)

    private fun level(to: Int) = Ask(Control.Volume, "volume", level = to)

    private fun turn(): Turn = queue.turn(now, title, state, muted)

    private fun sends(): Ask? = (turn() as? Turn.Send)?.ask

    /** Sends and answers what waits, and says what went out. */
    private fun drain(outcome: Outcome = Outcome.Done): List<Ask> {
        val sent = mutableListOf<Ask>()
        if (queue.out != null) queue.answered(outcome)
        while (true) {
            when (val turn = turn()) {
                is Turn.Send -> {
                    sent += turn.ask
                    queue.answered(outcome)
                }
                is Turn.Wait -> now += turn.ms
                Turn.None -> return sent
            }
        }
    }

    @Test
    fun `one ask is out at a time`() {
        queue.press(forward)
        assertEquals(forward, sends())
        queue.press(back)
        assertEquals(Turn.None, turn())
        queue.answered(Outcome.Done)
        assertEquals(back, sends())
    }

    @Test
    fun `back and forward wait their turn, ten at most`() {
        queue.press(forward)
        sends()
        repeat(10) { assertTrue(queue.press(forward)) }
        assertFalse(queue.press(forward))
        assertFalse(queue.press(back))
        assertEquals(10, drain().size)
    }

    @Test
    fun `a second press on any other button does nothing until it is answered`() {
        for (ask in listOf(toggle, next, previous, stop, skip, audio, subtitles, mute)) {
            val queue = AskQueue()
            assertTrue(ask.does, queue.press(ask))
            assertFalse(ask.does, queue.press(ask))
            queue.turn(now, title, state, muted)
            assertFalse(ask.does, queue.press(ask))
            queue.answered(Outcome.Done)
            assertTrue(ask.does, queue.press(ask))
        }
    }

    @Test
    fun `stop, next and previous drop all that waits but the level, and go next`() {
        for (leaves in listOf(stop, next, previous)) {
            queue.lost()
            now += 1_000
            queue.press(forward)
            sends()
            listOf(back, audio, subtitles, toggle, skip, level(50), leaves).forEach(queue::press)
            assertEquals(listOf(leaves, level(50)), drain())
        }
    }

    @Test
    fun `play, pause and mute go next, before what waits`() {
        queue.press(forward)
        sends()
        listOf(back, audio, toggle, mute).forEach(queue::press)
        assertEquals(listOf("pause", "volume", "back", "audio"), drain().map { it.does })
    }

    @Test
    fun `a place and skip drop the steps and the place that wait`() {
        queue.press(audio)
        sends()
        listOf(forward, back, seek, skip).forEach(queue::press)
        assertEquals(listOf(skip), drain())
        queue.press(audio)
        sends()
        listOf(forward, seek, seek.copy(positionSec = 200)).forEach(queue::press)
        assertEquals(listOf(seek.copy(positionSec = 200)), drain())
    }

    @Test
    fun `nothing but steps and tracks waits longer than one answer`() {
        queue.press(forward)
        sends()
        listOf(back, audio, level(20), skip).forEach(queue::press)
        assertEquals(listOf("volume", "skip", "audio"), drain().map { it.does })
    }

    @Test
    fun `no answer drops all that waits but the level`() {
        queue.press(forward)
        sends()
        listOf(back, audio, toggle, level(30)).forEach(queue::press)
        queue.answered(Outcome.NoAnswer)
        assertEquals(listOf(level(30)), drain())
    }

    @Test
    fun `a refusal drops the steps that wait`() {
        for (outcome in listOf(Outcome.CannotPlay, Outcome.NeedsClick, Outcome.Refused)) {
            queue.press(toggle)
            sends()
            listOf(back, forward, audio.copy(twin = null)).forEach(queue::press)
            queue.answered(outcome)
            assertEquals(outcome.name, listOf("audio"), drain().map { it.does })
        }
    }

    @Test
    fun `another title drops what is about the one before`() {
        queue.press(toggle)
        sends()
        listOf(forward, next, audio, level(40)).forEach(queue::press)
        title = "e2"
        queue.answered(Outcome.Done)
        assertEquals(listOf(level(40)), drain())
    }

    @Test
    fun `a play, pause or mute the device says is so already is dropped as it says so`() {
        queue.press(forward)
        sends()
        queue.press(toggle)
        queue.press(mute)
        // Paused and muted at the device itself, and then not any more: what
        // waited would undo that.
        queue.heard(title, "paused", true)
        queue.heard(title, "playing", false)
        assertEquals(emptyList<Ask>(), drain())
        queue.press(forward)
        sends()
        queue.press(play)
        state = "playing"
        assertEquals(emptyList<Ask>(), drain())
    }

    @Test
    fun `a level goes out two a second at most, and the last one always`() {
        queue.press(level(10))
        assertEquals(level(10), sends())
        queue.answered(Outcome.Done)
        queue.press(level(20))
        assertEquals(Turn.Wait(500), turn())
        now += 100
        queue.press(level(30))
        assertEquals(Turn.Wait(400), turn())
        now += 400
        assertEquals(level(30), sends())
    }

    @Test
    fun `level then mute go out as pressed, the level without the rest of its half second`() {
        queue.press(level(10))
        sends()
        queue.answered(Outcome.Done)
        queue.press(level(20))
        queue.press(mute)
        assertEquals(level(20), sends())
        assertEquals(20 to true, queue.sound())
        queue.answered(Outcome.Done)
        assertEquals(mute.copy(behindLevel = true), sends())
    }

    @Test
    fun `stop, next, previous, play and pause go before the sound that waits`() {
        for (goes in listOf(stop, next, previous, toggle)) {
            queue.lost()
            now += 1_000
            queue.press(level(20))
            sends()
            queue.press(mute)
            queue.press(goes)
            assertEquals(listOf(goes, mute.copy(behindLevel = true)), drain())
        }
    }

    @Test
    fun `level then mute behind an ask that is out keep their order, and the mute is not measured against now`() {
        queue.press(forward)
        sends()
        queue.press(level(20))
        queue.press(mute)
        // Muted now: the level would bring the sound back.
        queue.heard(title, state, true)
        assertEquals(listOf(level(20), mute.copy(behindLevel = true)), drain())
    }

    @Test
    fun `14_C22 a mute that waits is judged so already once no level is ahead of it`() {
        val unmute = mute.copy(muted = false)
        queue.press(level(20))
        sends()
        queue.press(unmute)
        // The level is out: the sound is not judged yet.
        queue.heard(title, state, false)
        assertEquals(setOf(Control.Volume, Control.Mute), queue.controls)
        queue.answered(Outcome.Done)
        // The level brought the sound back: there is nothing left to ask.
        assertEquals(emptyList<Ask>(), drain())
        // The same behind a level that still waits, and one that is muted
        // again since is asked.
        queue.press(forward)
        now += 1_000
        sends()
        listOf(level(30), unmute).forEach(queue::press)
        assertEquals(listOf(level(30)), drain())
        now += 1_000
        queue.press(level(40))
        sends()
        queue.press(mute)
        assertEquals(listOf(mute.copy(behindLevel = true)), drain())
    }

    @Test
    fun `level, mute, close, both go out`() {
        queue.press(level(20))
        sends()
        queue.press(mute)
        queue.closed()
        assertEquals(listOf(mute.copy(behindLevel = true)), drain())
        queue.press(forward)
        now += 1_000
        sends()
        listOf(back, level(30), mute).forEach(queue::press)
        queue.closed()
        assertEquals(listOf(level(30), mute.copy(behindLevel = true)), drain())
    }

    @Test
    fun `the mute behind the level stays where the level does`() {
        for (leaves in listOf<Ask?>(stop, next, previous, null)) {
            queue.lost()
            now += 1_000
            queue.press(forward)
            sends()
            listOf(audio, level(20), mute).forEach(queue::press)
            if (leaves == null) queue.answered(Outcome.NoAnswer) else queue.press(leaves)
            assertEquals(listOfNotNull(leaves, level(20), mute.copy(behindLevel = true)), drain())
        }
    }

    @Test
    fun `mute then level leaves the level alone, which brings the sound back`() {
        queue.press(forward)
        sends()
        queue.press(mute)
        queue.press(level(20))
        assertEquals(20 to false, queue.sound())
        assertEquals(listOf(level(20)), drain())
        // A mute already on its way goes before the level.
        queue.press(mute)
        assertEquals(mute, sends())
        queue.press(level(30))
        assertEquals(30 to false, queue.sound())
        assertEquals(listOf(level(30)), drain())
    }

    @Test
    fun `a mute with no level before it is dropped where all but the level is`() {
        queue.press(forward)
        sends()
        queue.press(mute)
        queue.closed()
        assertEquals(emptyList<Ask>(), drain())
    }

    @Test
    fun `a refused 5_1 track is asked once more as its stereo twin`() {
        queue.press(audio)
        assertEquals(audio, sends())
        assertTrue(queue.answered(Outcome.CannotPlay))
        assertEquals(audio.copy(track = "a2", twin = null), sends())
        assertFalse(queue.answered(Outcome.CannotPlay))
        assertEquals(Turn.None, turn())
    }

    @Test
    fun `the twin goes before other tracks and steps, behind what may not wait two answers`() {
        queue.press(audio)
        sends()
        listOf(forward, subtitles, level(30), skip).forEach(queue::press)
        queue.press(toggle)
        queue.answered(Outcome.CannotPlay)
        assertEquals(listOf("pause", "volume", "skip", "audio", "subtitles"), drain().map { it.does })
    }

    @Test
    fun `the twin goes with its press`() {
        val ends: List<() -> Unit> = listOf(
            { queue.closed() },
            { queue.lost() },
            { queue.heard("e2", state, muted) },
            { queue.press(stop) },
        )
        for (end in ends) {
            queue.lost()
            queue.press(audio)
            sends()
            end()
            assertFalse(queue.answered(Outcome.CannotPlay))
        }
    }

    @Test
    fun `no connection drops all, the level too`() {
        queue.press(forward)
        sends()
        listOf(back, level(30), mute).forEach(queue::press)
        queue.lost()
        assertEquals(emptyList<Ask>(), drain())
    }

    // ── A random run against a model of the rules ─────────────────────────

    /** The rules said another way: what waits is a bag, and what goes next is
     *  the least of it by lane and by when it was pressed. */
    private class Model {
        data class Waits(val ask: Ask, val lane: Int, val at: Double)

        var out: Ask? = null
        val bag = mutableListOf<Waits>()
        var noTwin = false
        private var count = 0
        private var levelAt: Long? = null

        private fun has(control: Control) = out?.control == control || bag.any { it.ask.control == control }

        private fun put(ask: Ask, lane: Int, at: Double = (++count).toDouble()) = bag.add(Waits(ask, lane, at))

        private fun sound(w: Waits) = w.ask.control == Control.Volume || w.ask.behindLevel

        fun press(ask: Ask): Boolean {
            when (ask.control) {
                Control.Back, Control.Forward -> {
                    if (bag.count { it.ask.control == Control.Back || it.ask.control == Control.Forward } == 10) return false
                    put(ask, 2)
                }
                Control.Seek -> {
                    bag.removeAll { it.ask.does in listOf("back", "forward", "seek") }
                    put(ask, 1)
                }
                Control.Volume -> {
                    bag.removeAll { it.ask.does == "volume" }
                    put(ask, 1)
                }
                Control.Mute -> {
                    if (has(Control.Mute)) return false
                    val level = bag.firstOrNull { it.ask.control == Control.Volume }
                    when {
                        // Right behind the level that waits.
                        level != null -> put(ask.copy(behindLevel = true), 1, level.at + 0.5)
                        // The level is on its way: the mute is what goes next
                        // of the sound.
                        out?.control == Control.Volume -> put(ask.copy(behindLevel = true), 1, 0.0)
                        else -> put(ask, 0)
                    }
                }
                else -> {
                    if (has(ask.control)) return false
                    when (ask.control) {
                        Control.Skip -> {
                            bag.removeAll { it.ask.does in listOf("back", "forward", "seek") }
                            put(ask, 1)
                        }
                        Control.Stop, Control.Next, Control.Previous -> {
                            bag.removeAll { !sound(it) }
                            noTwin = true
                            put(ask, 0)
                        }
                        Control.Toggle -> put(ask, 0)
                        else -> put(ask, 2)
                    }
                }
            }
            return true
        }

        private fun dropStale(title: String?, state: String?, muted: Boolean?) {
            // The sound is judged only with no level ahead of the mute.
            val level = has(Control.Volume)
            bag.removeAll { (ask) ->
                ask.title != null && ask.title != title ||
                    ask.does == "play" && state == "playing" ||
                    ask.does == "pause" && state == "paused" ||
                    ask.control == Control.Mute && !level && ask.muted == muted
            }
        }

        fun turn(now: Long, title: String?, state: String?, muted: Boolean?): Turn {
            if (out != null) return Turn.None
            dropStale(title, state, muted)
            val wait = (levelAt ?: -10_000L) + 500 - now
            val hurried = bag.any { it.ask.control == Control.Mute && it.ask.behindLevel }
            val next = bag.filter { it.ask.control != Control.Volume || wait <= 0 || hurried }
                .minWithOrNull(compareBy<Waits> { it.lane }.thenBy { it.at })
            if (next == null) return if (bag.isEmpty()) Turn.None else Turn.Wait(wait)
            bag.remove(next)
            out = next.ask
            noTwin = false
            if (next.ask.control == Control.Volume) levelAt = now
            return Turn.Send(next.ask)
        }

        fun answered(outcome: Outcome): Boolean {
            val ask = out ?: return false
            out = null
            if (outcome == Outcome.NoAnswer) bag.removeAll { !sound(it) }
            else if (outcome != Outcome.Done) bag.removeAll { it.ask.does == "back" || it.ask.does == "forward" }
            if (outcome != Outcome.CannotPlay || ask.twin == null || noTwin) return false
            put(ask.copy(track = ask.twin, twin = null), 2, 0.0)
            return true
        }

        fun heard(title: String?, state: String?, muted: Boolean?) {
            dropStale(title, state, muted)
            if (out?.title != null && out?.title != title) noTwin = true
        }

        fun closed() {
            bag.removeAll { !sound(it) }
            noTwin = true
        }

        fun lost() {
            bag.clear()
            noTwin = true
        }
    }

    @Test
    fun `a random run matches the model of the rules`() {
        var sent = 0
        repeat(4_000) { seed ->
            val random = Random(seed)
            val queue = AskQueue()
            val model = Model()
            var now = 0L
            var title = "e1"
            var state = "playing"
            var muted = false
            val log = mutableListOf<String>()
            fun said() = "seed $seed: ${log.takeLast(30)}"

            repeat(120) {
                when (random.nextInt(20)) {
                    in 0..8 -> {
                        val ask = when (random.nextInt(14)) {
                            0 -> Ask(Control.Toggle, if (random.nextBoolean()) "play" else "pause")
                            1 -> Ask(Control.Back, "back", title)
                            2, 3 -> Ask(Control.Forward, "forward", title)
                            4 -> Ask(Control.Next, "next", title)
                            5 -> Ask(Control.Previous, "previous", title)
                            6 -> Ask(Control.Stop, "stop")
                            7 -> Ask(Control.Skip, "skip", title, part = "intro")
                            8 -> Ask(Control.Seek, "seek", title, positionSec = random.nextInt(100))
                            9 -> Ask(Control.Audio, "audio", title, track = "a1", twin = "a2".takeIf { random.nextBoolean() })
                            10 -> Ask(Control.Subtitles, "subtitles", title, track = "s".takeIf { random.nextBoolean() })
                            11, 12 -> Ask(Control.Volume, "volume", level = 1 + random.nextInt(100))
                            else -> Ask(Control.Mute, "volume", muted = random.nextBoolean())
                        }
                        log += "press $ask"
                        assertEquals(said(), model.press(ask), queue.press(ask))
                    }
                    in 9..13 -> {
                        val turn = model.turn(now, title, state, muted)
                        log += "turn $now -> $turn"
                        val got = queue.turn(now, title, state, muted)
                        assertEquals(said(), turn, got)
                        if (got is Turn.Send) {
                            sent++
                            // Nothing goes out about a title that isn't playing.
                            got.ask.title?.let { assertEquals(said(), title, it) }
                        }
                    }
                    in 14..16 -> {
                        val outcome = Outcome.entries[random.nextInt(Outcome.entries.size)]
                        log += "answered $outcome"
                        assertEquals(said(), model.answered(outcome), queue.answered(outcome))
                    }
                    17 -> {
                        if (random.nextInt(3) == 0) title = "e" + (1 + random.nextInt(3))
                        state = listOf("playing", "paused", "loading").random(random)
                        muted = random.nextBoolean()
                        log += "heard $title $state $muted"
                        model.heard(title, state, muted)
                        queue.heard(title, state, muted)
                    }
                    18 -> {
                        if (random.nextBoolean()) {
                            log += "closed"
                            model.closed()
                            queue.closed()
                            // After closing only the sound goes out.
                            assertTrue(said(), queue.controls.all { it == Control.Volume || it == Control.Mute || it == queue.out?.control })
                        } else if (random.nextInt(3) == 0) {
                            log += "lost"
                            model.lost()
                            queue.lost()
                        }
                    }
                    else -> now += random.nextLong(0, 700)
                }
                assertEquals(said(), model.out, queue.out)
                assertEquals(said(), model.bag.map { it.ask.control }.toSet() + listOfNotNull(model.out?.control), queue.controls)
            }
        }
        assertTrue("sent $sent", sent > 20_000)
    }

    @Test
    fun `nothing out and nothing waiting is idle`() {
        assertTrue(queue.idle)
        assertNull(queue.latest(Control.Volume))
        queue.press(toggle)
        assertFalse(queue.idle)
        drain()
        assertTrue(queue.idle)
    }
}

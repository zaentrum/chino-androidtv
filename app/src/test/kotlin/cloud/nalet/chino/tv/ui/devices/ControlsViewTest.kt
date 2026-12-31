package cloud.nalet.chino.tv.ui.devices

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import cloud.nalet.chino.tv.data.devices.Answered
import cloud.nalet.chino.tv.data.devices.Ask
import cloud.nalet.chino.tv.data.devices.AskReply
import cloud.nalet.chino.tv.data.devices.Control
import cloud.nalet.chino.tv.data.devices.DevicePlaying
import cloud.nalet.chino.tv.data.devices.Known
import cloud.nalet.chino.tv.data.devices.OtherDevice
import cloud.nalet.chino.tv.data.devices.Outcome
import cloud.nalet.chino.tv.data.devices.Pending
import cloud.nalet.chino.tv.data.devices.RemoteDevices
import cloud.nalet.chino.tv.data.devices.RemoteState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the full controls offer and ask (change 14.C22). */
@OptIn(ExperimentalCoroutinesApi::class)
class ControlsViewTest {
    private val everything =
        listOf("play", "pause", "seek", "back", "forward", "previous", "next", "stop", "skip", "audio", "subtitles", "volume")

    private val playing = DevicePlaying(
        itemId = "e1", title = "Show", state = "playing", positionSec = 100.0, ageMs = 0.0, durationSec = 600.0,
        volume = 80.0, muted = false,
    )

    private val whole = RemoteTitle(
        hasPrevious = true,
        hasNext = true,
        audio = listOf(AudioRow("a0", "English", null), AudioRow("a1", "German", null)),
    )

    private fun view(
        can: List<String> = everything,
        playing: DevicePlaying = this.playing,
        title: RemoteTitle = whole,
        connected: Boolean = true,
        unreachable: Boolean = false,
        blank: Boolean = false,
        pending: Pending? = null,
        answered: Answered? = null,
    ): ControlsView {
        val device = OtherDevice(ref = "d", can = can, playing = playing, connected = connected)
        val state = RemoteState(
            account = "a",
            told = true,
            unreachable = unreachable,
            devices = mapOf("d" to Known(device, 0, 1)),
            answered = answered?.let { mapOf("d" to it) }.orEmpty(),
            pending = pending?.let { mapOf("d" to it) }.orEmpty(),
        )
        return controlsView(state, device, title, nowMs = 0, blank = blank)
    }

    @Test
    fun `can decides what is there, the title which episodes`() {
        val all = view()
        assertTrue(all.canToggle && all.previous && all.back && all.forward && all.next && all.stop && all.tracks && all.volume)
        val none = view(can = emptyList())
        assertFalse(none.canToggle || none.previous || none.back || none.forward || none.next || none.stop || none.tracks || none.volume)
        assertNull(none.skip)
        val film = view(title = RemoteTitle())
        assertFalse(film.previous || film.next || film.tracks)
        val first = view(title = whole.copy(hasPrevious = false))
        assertFalse(first.previous)
        assertTrue(first.next)
        assertFalse(view(title = whole.copy(hasNext = false)).next)
        assertFalse(view(can = everything - "next").next)
        assertFalse(view(can = everything - "volume").volume)
        assertFalse(view(playing = playing.copy(volume = null)).volume)
    }

    @Test
    fun `play or pause by what the device is doing`() {
        assertEquals(Ask(Control.Toggle, "pause"), view().toggle())
        assertEquals(Ask(Control.Toggle, "play"), view(playing = playing.copy(state = "paused")).toggle())
        assertEquals(Ask(Control.Toggle, "pause"), view(playing = playing.copy(state = "loading")).toggle())
    }

    @Test
    fun `off without a connection to it or to the server`() {
        assertFalse(view().off)
        assertTrue(view(connected = false).off)
        assertFalse(view(connected = false).devicesOff)
        assertTrue(view(unreachable = true).off)
        assertTrue(view(unreachable = true).devicesOff)
    }

    @Test
    fun `14_C22 while the list is not the server's every button stays where it was, off, with no place`() {
        val before = playing.copy(part = "intro", state = "paused", muted = true)
        assertEquals(
            view(playing = before).copy(off = true, devicesOff = true, positionSec = null, durationSec = null),
            view(playing = before, blank = true),
        )
    }

    @Test
    fun `14_C22 muted, a step up starts from the level the person set last where the device hasn't said it`() {
        // The level was answered and then the sound put off; the device still
        // says the level it had.
        val answered = Answered(word = 1, atMs = 0, level = 30, muted = true)
        assertEquals(40, view(answered = answered).levelStep(1)?.level)
        // Not answered yet: the level that is out, the mute behind it.
        assertEquals(40, view(pending = Pending(level = 30, muted = true)).levelStep(1)?.level)
    }

    @Test
    fun `14_C22 on a device that has seek alone each press steps from the place that is on its way`() = runTest {
        val sent = mutableListOf<Int?>()
        val remote = RemoteDevices(
            backgroundScope,
            { testScheduler.currentTime },
            asker = { _, _, _, ask ->
                sent += ask.positionSec
                delay(200)
                AskReply(Outcome.Done)
            },
        )
        val device = OtherDevice(ref = "d", can = listOf("seek"), playing = playing.copy(state = "paused"))
        remote.account("a")
        remote.inFront()
        remote.heardFor("a").hello("self", listOf(device))
        remote.open("d")
        repeat(3) {
            remote.press("d", controlsView(remote.state.value, device, whole, testScheduler.currentTime).step(1)!!)
            runCurrent()
        }
        advanceTimeBy(1_000)
        runCurrent()
        // The one out, and the one that waited for the newest place: 30 s on.
        assertEquals(listOf<Int?>(110, 130), sent)
    }

    @Test
    fun `14_C22 the place is not counted on while the app is put away`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val app = object : LifecycleOwner {
                val registry = LifecycleRegistry.createUnsafe(this)
                override val lifecycle: Lifecycle get() = registry
            }
            app.registry.currentState = Lifecycle.State.RESUMED
            var ticks = 0
            val counting = launch { countPlace(app.registry, moving = true) { ticks++ } }
            advanceTimeBy(1_100)
            runCurrent()
            assertEquals(3, ticks)
            app.registry.currentState = Lifecycle.State.CREATED
            advanceTimeBy(10_000)
            runCurrent()
            assertEquals(3, ticks)
            // Back in front: at once, and on.
            app.registry.currentState = Lifecycle.State.STARTED
            runCurrent()
            assertEquals(4, ticks)
            counting.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `14_C22 back leads to where the focus was as the controls opened`() {
        assertEquals(listOf(BackTo.Button, BackTo.Place, BackTo.First), OpenedFrom("p", onButton = true, place = null).wayBack())
        assertEquals(listOf(BackTo.Place, BackTo.Button, BackTo.First), OpenedFrom("p", onButton = false, place = null).wayBack())
    }

    @Test
    fun `skip while the device says an intro or a recap plays`() {
        assertEquals(Ask(Control.Skip, "skip", "e1", part = "intro"), view(playing = playing.copy(part = "intro")).skipAsk())
        assertEquals("recap", view(playing = playing.copy(part = "recap")).skip)
        assertNull(view(playing = playing.copy(part = "credits")).skip)
        assertNull(view(can = everything - "skip", playing = playing.copy(part = "intro")).skip)
    }

    @Test
    fun `an ask is tied to the extra where there is one`() {
        val extra = view(playing = playing.copy(itemId = "film", extraId = "x1"))
        assertEquals("x1", extra.step(1)?.title)
        assertEquals("x1", extra.nextEpisode().title)
        assertNull(extra.stopAsk().title)
    }

    @Test
    fun `left and right are back and forward, or a place where it steps no other way`() {
        assertEquals("back", view().step(-1)?.does)
        assertEquals("forward", view().step(1)?.does)
        val seeks = view(can = listOf("seek"))
        assertEquals(Ask(Control.Seek, "seek", "e1", positionSec = 90), seeks.step(-1))
        assertEquals(Ask(Control.Seek, "seek", "e1", positionSec = 110), seeks.step(1))
        assertEquals(0, view(can = listOf("seek"), playing = playing.copy(positionSec = 4.0, state = "paused")).step(-1)?.positionSec)
        assertEquals(600, view(can = listOf("seek"), playing = playing.copy(positionSec = 598.0, state = "paused")).step(1)?.positionSec)
    }

    @Test
    fun `no place in a title of no told length`() {
        val unknown = view(can = listOf("seek"), playing = playing.copy(durationSec = null))
        assertFalse(unknown.steps)
        assertNull(unknown.step(1))
        assertNull(view(can = emptyList()).step(1))
    }

    @Test
    fun `the level goes in tens and stays within 0 and 100`() {
        assertEquals(90, view().levelStep(1)?.level)
        assertEquals(70, view().levelStep(-1)?.level)
        assertEquals(100, view(playing = playing.copy(volume = 95.0)).levelStep(1)?.level)
        assertNull(view(playing = playing.copy(volume = 100.0)).levelStep(1))
        assertNull(view(playing = playing.copy(volume = 0.0)).levelStep(-1))
        // The level that waits counts, not what the device still has.
        assertEquals(40, view(pending = Pending(level = 30)).levelStep(1)?.level)
    }

    @Test
    fun `muted, a step up is one over the device's level and a step down asks nothing`() {
        val muted = view(playing = playing.copy(muted = true, volume = 40.0))
        assertEquals(50, muted.levelStep(1)?.level)
        assertNull(muted.levelStep(-1))
        assertEquals(Ask(Control.Mute, "volume", muted = false), muted.mute())
        assertEquals(Ask(Control.Mute, "volume", muted = true), view().mute())
        // Pressed again while the step is out: still one over what it has.
        assertEquals(50, view(playing = playing.copy(muted = true, volume = 40.0), pending = Pending(muted = true)).levelStep(1)?.level)
    }

    @Test
    fun `what is pressed and not answered is busy`() {
        assertEquals(setOf(Control.Stop), view(pending = Pending(controls = setOf(Control.Stop))).busy)
        assertTrue(view().busy.isEmpty())
    }
}

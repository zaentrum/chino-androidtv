package cloud.nalet.chino.tv.data.devices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which of the other devices is shown, and where its title is (change
 *  14.C22). */
class OtherDevicesTest {
    private fun playing(
        state: String = "playing",
        position: Double? = 100.0,
        startedAt: String? = "2026-11-15T18:00:00Z",
        age: Double? = 0.0,
        rate: Double? = 1.0,
        duration: Double? = 1_000.0,
    ) = DevicePlaying(
        itemId = "e1", title = "Show", state = state, positionSec = position, ageMs = age, durationSec = duration,
        rate = rate, volume = 40.0, muted = false, startedAt = startedAt,
    )

    private fun device(ref: String, name: String? = ref, playing: DevicePlaying? = null, connected: Boolean = true) =
        OtherDevice(ref = ref, name = name, playing = playing, connected = connected)

    private fun state(vararg devices: OtherDevice, word: Long = 1) = RemoteState(
        account = "a",
        told = true,
        devices = devices.associate { it.ref to Known(it, heardAtMs = 0, word = word) },
    )

    @Test
    fun `the device that began last, until the person chooses another`() {
        val old = device("a", playing = playing(startedAt = "2026-11-15T18:00:00Z"))
        val new = device("b", playing = playing(startedAt = "2026-11-15T18:30:00.5Z"))
        val idle = device("c")
        assertEquals("b", state(old, new, idle).elsewhere()?.device?.ref)
        assertEquals("a", state(old, new, idle).copy(chosen = "a").elsewhere()?.device?.ref)
        // A choice that plays nothing is none.
        assertEquals("b", state(old, new, idle).copy(chosen = "c").elsewhere()?.device?.ref)
        assertNull(state(idle).elsewhere())
    }

    @Test
    fun `nothing before the server has told, and nothing after ten seconds without it`() {
        val one = state(device("a", playing = playing()))
        assertNull(one.copy(told = false).elsewhere())
        assertNull(one.copy(unreachable = true).elsewhere())
        assertEquals("a", one.copy(downAtMs = 5).elsewhere()?.device?.ref)
    }

    @Test
    fun `a device without a connection keeps its place among them`() {
        val one = state(device("a", playing = playing(), connected = false))
        assertEquals("a", one.elsewhere()?.device?.ref)
    }

    @Test
    fun `the list has the controls' device first and the others by name`() {
        val all = state(device("1", "bedroom"), device("2", "Attic"), device("3", "kitchen")).copy(controls = "3")
        assertEquals(listOf("3", "2", "1"), all.listed().map { it.ref })
        assertEquals(listOf("2", "1", "3"), all.copy(controls = null).listed().map { it.ref })
    }

    @Test
    fun `the place is counted on while it plays`() {
        val one = state(device("a", playing = playing(position = 100.0, age = 400.0, rate = 1.5)))
        assertEquals(100.0 + (400 + 2_000) * 1.5 / 1000, one.shown("a", 2_000)!!.positionSec!!, 0.001)
        val paused = state(device("a", playing = playing(state = "paused", age = 400.0)))
        assertEquals(100.0, paused.shown("a", 9_000)!!.positionSec!!, 0.001)
        val loading = state(device("a", playing = playing(state = "loading")))
        assertEquals(100.0, loading.shown("a", 9_000)!!.positionSec!!, 0.001)
    }

    @Test
    fun `the place stays within the title, and stands without a connection`() {
        val end = state(device("a", playing = playing(position = 999.0)))
        assertEquals(1_000.0, end.shown("a", 60_000)!!.positionSec!!, 0.001)
        val gone = state(device("a", playing = playing(), connected = false))
        assertEquals(100.0, gone.shown("a", 60_000)!!.positionSec!!, 0.001)
        val down = state(device("a", playing = playing())).copy(downAtMs = 3_000)
        assertEquals(103.0, down.shown("a", 60_000)!!.positionSec!!, 0.001)
        assertNull(state(device("a", playing = playing(position = null))).shown("a", 0)!!.positionSec)
    }

    @Test
    fun `an answer shows until the device is next heard of`() {
        val one = state(device("a", playing = playing()), word = 7)
        val answer = Answered(word = 7, atMs = 2_000, state = "paused", positionSec = 200.0, level = 50, muted = true)
        val answered = one.copy(answered = mapOf("a" to answer))
        assertEquals(Shown("paused", 200.0, 50, true), answered.shown("a", 9_000))
        val newer = answered.copy(answered = mapOf("a" to answer.copy(word = 6)))
        assertEquals(Shown("playing", 109.0, 40, false), newer.shown("a", 9_000))
    }

    @Test
    fun `an answered place counts on from the answer`() {
        val one = state(device("a", playing = playing(age = 5_000.0)))
        val answered = one.copy(answered = mapOf("a" to Answered(word = 1, atMs = 2_000, positionSec = 110.0)))
        assertEquals(113.0, answered.shown("a", 5_000)!!.positionSec!!, 0.001)
    }

    @Test
    fun `the level and mute being asked show before the answer`() {
        val one = state(device("a", playing = playing())).copy(pending = mapOf("a" to Pending(level = 70, muted = true)))
        assertEquals(70, one.shown("a", 0)!!.level)
        assertEquals(true, one.shown("a", 0)!!.muted)
    }

    @Test
    fun `a sentence shows until anything newer than its press is heard`() {
        val one = state(device("a", playing = playing()), word = 3)
            .copy(controls = "a", notice = Notice("a", Trouble.NoAnswer, word = 3))
        assertEquals(Trouble.NoAnswer, one.trouble())
        assertNull(one.copy(devices = mapOf("a" to Known(one.devices["a"]!!.device, 0, 4))).trouble())
        assertNull(one.copy(controls = "b").trouble())
        assertNull(one.copy(devices = emptyMap()).trouble())
    }
}

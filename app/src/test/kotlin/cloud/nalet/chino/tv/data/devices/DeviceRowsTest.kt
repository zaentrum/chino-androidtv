package cloud.nalet.chino.tv.data.devices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a row of the list of devices does (casting.md 14.7.3 and 14.7.7). */
class DeviceRowsTest {
    private val film = DevicePlaying(session = "s-1", itemId = "e1", title = "Show", state = "playing")

    private fun device(ref: String, playing: DevicePlaying? = null, can: List<String> = listOf("start"), connected: Boolean = true) =
        OtherDevice(ref = ref, name = ref, playing = playing, can = can, connected = connected)

    private val plays = device("tv", film)
    private val idle = device("tablet")

    @Test
    fun `while a title plays, an idle device that can start takes it`() {
        val list = ListCase(plays, chosen = null)
        assertEquals(RowDoes.Move, rowDoes(idle, list, moves = true))
        assertEquals(null, rowDoes(plays, list, moves = true))
        assertEquals(RowDoes.Here, thisRowDoes(list, moves = true))
    }

    @Test
    fun `a title the server says no stream of stays where it is`() {
        for (playing in listOf(film.copy(session = null), film.copy(session = ""), film.copy(itemId = null))) {
            val list = ListCase(device("tv", playing), chosen = "tv")
            assertEquals("$playing", null, rowDoes(idle, list, moves = true))
            assertEquals("$playing", RowDoes.Unchoose, thisRowDoes(list, moves = true))
            assertEquals("$playing", null, thisRowDoes(list.copy(chosen = null), moves = true))
        }
    }

    @Test
    fun `a device that plays turns the controls to it, except in a player`() {
        val other = device("laptop", film.copy(itemId = "e2"), can = emptyList())
        assertEquals(RowDoes.Turn, rowDoes(other, ListCase(plays, null), moves = true))
        assertEquals(RowDoes.Turn, rowDoes(other, ListCase(plays, null), moves = false))
        assertEquals(null, rowDoes(other, ListCase(null, null, inPlayer = true), moves = true))
    }

    @Test
    fun `while nothing plays an idle device is chosen, the chosen one is a row to read`() {
        val list = ListCase(idle, chosen = "tablet")
        val other = device("laptop")
        assertEquals(null, rowDoes(idle, list, moves = true))
        assertEquals(RowDoes.Choose, rowDoes(other, list, moves = true))
        assertEquals(RowDoes.Unchoose, thisRowDoes(list, moves = true))
        // Choosing the chosen one again is nothing.
        assertEquals(null, rowDoes(idle, ListCase(null, "tablet"), moves = true))
    }

    @Test
    fun `in a player a row moves this title, and this TV's row does nothing`() {
        val list = ListCase(null, chosen = "tablet", inPlayer = true)
        assertEquals(RowDoes.Move, rowDoes(idle, list, moves = true))
        assertEquals(null, thisRowDoes(list, moves = true))
    }

    @Test
    fun `a device that can't start takes nothing, and a server that moves nothing moves nothing`() {
        val list = ListCase(plays, null)
        assertEquals(null, rowDoes(device("a", can = listOf("play")), list, moves = true))
        assertEquals(null, rowDoes(device("b", connected = false), list, moves = true))
        assertEquals(null, rowDoes(idle, list, moves = false))
        assertEquals(null, thisRowDoes(list, moves = false))
    }

    @Test
    fun `a player offers the list only while another device can start a title`() {
        assertTrue(offersDevices(listOf(plays, idle), moves = true))
        assertTrue(offersDevices(listOf(device("a", film)), moves = true))
        assertFalse(offersDevices(listOf(device("a", film, can = listOf("play"))), moves = true))
        assertFalse(offersDevices(listOf(device("a", connected = false)), moves = true))
        assertFalse(offersDevices(listOf(idle), moves = false))
        assertFalse(offersDevices(emptyList(), moves = true))
    }

    @Test
    fun `a row means what it does, to whom, and with which title`() {
        val list = ListCase(plays, null)
        assertEquals(RowMeans(RowDoes.Move, "tablet", "tv", "e1"), rowMeans(idle, list, moves = true))
        assertEquals(RowMeans(RowDoes.Here, null, "tv", "e1"), rowMeans(null, list, moves = true))
        val extra = ListCase(device("tv", film.copy(extraId = "x1")), null)
        assertEquals("x1", rowMeans(idle, extra, moves = true)?.title)
        assertEquals(RowMeans(RowDoes.Choose, "tablet"), rowMeans(idle, ListCase(null, null), moves = true))
        assertEquals(null, rowMeans(plays, list, moves = true))
    }
}

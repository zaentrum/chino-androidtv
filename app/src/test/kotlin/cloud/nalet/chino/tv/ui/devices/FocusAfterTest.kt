package cloud.nalet.chino.tv.ui.devices

import org.junit.Assert.assertEquals
import org.junit.Test

/** Where the focus goes as the list of devices changes under it (casting.md
 *  14.7.3). */
class FocusAfterTest {
    private val keys = listOf("", "a", "b", "c", "d")

    @Test
    fun `it opens on the first row that does something`() {
        assertEquals("b", focusAfter(keys, listOf("b", "d"), on = null, at = 0))
        assertEquals("", focusAfter(keys, listOf("", "b"), on = null, at = 0))
        assertEquals(null, focusAfter(keys, emptyList(), on = null, at = 0))
    }

    @Test
    fun `it stays on the same device while that row does something`() {
        assertEquals("c", focusAfter(listOf("", "c", "a"), listOf("", "c", "a"), on = "c", at = 3))
    }

    @Test
    fun `a row that is gone, or only to read by now, leaves it on the next, else the last before`() {
        // Gone: what stands where it was.
        assertEquals("c", focusAfter(listOf("", "a", "c", "d"), listOf("a", "c", "d"), on = "b", at = 2))
        // Still there and only to read.
        assertEquals("d", focusAfter(keys, listOf("a", "d"), on = "b", at = 2))
        // Nothing after it.
        assertEquals("b", focusAfter(listOf("", "a", "b"), listOf("a", "b"), on = "d", at = 4))
    }
}

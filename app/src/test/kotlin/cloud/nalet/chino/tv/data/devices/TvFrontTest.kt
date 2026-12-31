package cloud.nalet.chino.tv.data.devices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whether a title may be started on the TV from another device. */
class TvFrontTest {
    private var screenOn = true

    private fun front() = TvFront { screenOn }.apply {
        resumed = true
        focused = true
    }

    @Test
    fun `the app resumed, its window focused, the screen on and no screen saver`() {
        assertTrue(front().canStart())
        val away = listOf<TvFront.() -> Unit>(
            { resumed = false },
            { focused = false },
            { dreaming = true },
            { screenOn = false },
        )
        for ((i, one) in away.withIndex()) {
            screenOn = true
            val front = front()
            front.one()
            assertFalse("case $i", front.canStart())
        }
    }

    @Test
    fun `a dialog that asks counts until it is gone, once`() {
        val first = AskingDialogs.shown()
        val second = AskingDialogs.shown()
        first()
        first()
        assertEquals(true, AskingDialogs.up)
        second()
        assertEquals(false, AskingDialogs.up)
    }
}

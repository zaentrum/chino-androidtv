package cloud.nalet.chino.tv.ui.devices

import android.view.KeyEvent as NativeKeyEvent
import androidx.compose.ui.input.key.KeyEvent
import cloud.nalet.chino.tv.data.devices.DevicePlaying
import cloud.nalet.chino.tv.data.devices.Known
import cloud.nalet.chino.tv.data.devices.OtherDevice
import cloud.nalet.chino.tv.data.devices.RemoteState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The remote's own keys while the controls are open (change 14.C22). */
@RunWith(RobolectricTestRunner::class)
class RemoteKeysTest {
    private val device = OtherDevice(
        ref = "d",
        can = listOf("play", "pause", "back", "forward", "next", "previous"),
        playing = DevicePlaying(itemId = "e1", state = "playing", positionSec = 100.0, durationSec = 600.0),
    )

    private val view = controlsView(
        RemoteState(account = "a", told = true, devices = mapOf("d" to Known(device, 0, 1))),
        device,
        RemoteTitle(hasPrevious = true, hasNext = true),
        nowMs = 0,
    )

    private val asked = mutableListOf<String>()

    /** True where the key stays with the controls. */
    private fun key(code: Int, repeat: Int = 0, view: ControlsView = this.view): Boolean =
        mediaKey(KeyEvent(NativeKeyEvent(0L, 0L, NativeKeyEvent.ACTION_DOWN, code, repeat)), view) { asked += it.does }

    @Test
    fun `14_C22 play and pause held down ask once`() {
        key(NativeKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        key(NativeKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, repeat = 1)
        key(NativeKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, repeat = 2)
        assertEquals(listOf("pause"), asked)
    }

    @Test
    fun `14_C22 while the buttons are off the media keys ask nothing and reach nothing of this TV`() {
        val off = view.copy(off = true)
        for (code in listOf(
            NativeKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            NativeKeyEvent.KEYCODE_MEDIA_PAUSE,
            NativeKeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            NativeKeyEvent.KEYCODE_MEDIA_REWIND,
            NativeKeyEvent.KEYCODE_MEDIA_NEXT,
            NativeKeyEvent.KEYCODE_MEDIA_PREVIOUS,
        )) {
            assertTrue(key(code, view = off))
        }
        assertEquals(emptyList<String>(), asked)
    }
}

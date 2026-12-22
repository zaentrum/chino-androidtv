package cloud.nalet.chino.tv.ui.navigation

import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type

/**
 * A press of OK belongs to the screen it went down on. Where it opened
 * another screen - a notice its addon's page, a page's item on more, a row
 * of settings its page - its repeats while it is held and its release do
 * nothing on the screen it opened. Else a held OK would press what has the
 * focus there once it is let go: a page's first action, a title's play.
 */
internal class OkPress {
    private companion object {
        /** The keys a clickable takes for OK: the remote's, a keyboard's
         *  Enter and Space. */
        val OK_KEYS = setOf(
            android.view.KeyEvent.KEYCODE_DPAD_CENTER,
            android.view.KeyEvent.KEYCODE_ENTER,
            android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
            android.view.KeyEvent.KEYCODE_SPACE,
        )
    }

    /** Whether [e] is the person pressing OK: it going down, or being let go -
     *  a control acts at the one or the other. The repeats of a held one are
     *  none. */
    fun presses(e: KeyEvent): Boolean =
        e.nativeKeyEvent.keyCode in OK_KEYS &&
            (e.type == KeyEventType.KeyUp || e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0)

    // The screen the press went down on, while it is held.
    private var downOn: Any? = null
    private var held = false

    /** Whether [e] is dropped: a repeat or the release of an OK that went
     *  down on another screen than the one showing, [screen]. */
    fun drops(e: KeyEvent, screen: Any?): Boolean {
        if (e.nativeKeyEvent.keyCode !in OK_KEYS) return false
        return when (e.type) {
            KeyEventType.KeyDown -> if (e.nativeKeyEvent.repeatCount == 0) {
                downOn = screen
                held = true
                false
            } else {
                held && screen != downOn
            }
            KeyEventType.KeyUp -> {
                val drop = held && screen != downOn
                held = false
                downOn = null
                drop
            }
            else -> false
        }
    }
}

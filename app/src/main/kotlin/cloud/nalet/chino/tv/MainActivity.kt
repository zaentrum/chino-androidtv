package cloud.nalet.chino.tv

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.tv.material3.Surface
import cloud.nalet.chino.tv.ui.navigation.ChinoTvNavHost
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme

/**
 * Process-wide hook so PlayerScreen can claim DPAD_UP regardless of which
 * View has focus inside MainActivity. PlayerView grabs focus when its
 * controller hides and consumes DPAD keys before they reach Compose or any
 * View.OnKeyListener; intercepting at the Activity's dispatchKeyEvent — the
 * first point in the dispatch chain — sidesteps that race. Callers register
 * a handler when the player mounts and clear it on unmount.
 */
object KeyEventBus {
    @Volatile private var handler: ((KeyEvent) -> Boolean)? = null
    fun register(h: (KeyEvent) -> Boolean) { handler = h }
    fun clear(h: (KeyEvent) -> Boolean) { if (handler === h) handler = null }
    fun dispatch(e: KeyEvent): Boolean = handler?.invoke(e) ?: false
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as ChinoTvApp).container
        setContent {
            ChinoTvTheme {
                Surface { ChinoTvNavHost(container = container) }
            }
        }
    }

    // In front: the app's connection to the person's other devices stands.
    override fun onStart() {
        super.onStart()
        (application as ChinoTvApp).container.appIsInFront(true)
    }

    override fun onStop() {
        (application as ChinoTvApp).container.appIsInFront(false)
        super.onStop()
    }

    // Closed for good, not only put away: what was chosen ends with it.
    override fun onDestroy() {
        if (isFinishing) (application as ChinoTvApp).container.appIsClosing()
        super.onDestroy()
    }

    // What a start from another device needs to know of the app (TvFront).
    override fun onResume() {
        super.onResume()
        front.resumed = true
    }

    override fun onPause() {
        front.resumed = false
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        front.focused = hasFocus
    }

    private val front get() = (application as ChinoTvApp).container.front

    // A title being started from another device takes the keys first.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        takenByAStart(event) || KeyEventBus.dispatch(event) || super.dispatchKeyEvent(event)

    private fun takenByAStart(event: KeyEvent): Boolean =
        (application as ChinoTvApp).container.askedPlayers.takesKey(
            event.keyCode,
            down = event.action == KeyEvent.ACTION_DOWN,
            repeat = event.repeatCount,
        )
}

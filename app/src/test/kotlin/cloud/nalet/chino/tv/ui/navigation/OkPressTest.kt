package cloud.nalet.chino.tv.ui.navigation

import android.view.KeyEvent as NativeKeyEvent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A press of OK belongs to the screen it went down on: where it opened
 * another screen on its way down, as a notice opens its addon's page, its
 * repeats while it is held and its release press nothing there.
 */
@RunWith(RobolectricTestRunner::class)
class OkPressTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var nav: NavHostController
    private var pressed = 0

    private fun show() {
        compose.setContent {
            nav = rememberNavController()
            val okPress = remember { OkPress() }
            Remote()
            Box(modifier = Modifier.fillMaxSize().onPreviewKeyEvent { okPress.drops(it, nav.currentBackStackEntry?.id) }) {
                NavHost(nav, startDestination = "notice") {
                    // Opens its page on OK's way down, as a notice does.
                    composable("notice") {
                        Focused(
                            Modifier.onKeyEvent { e ->
                                val first = e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0
                                if (first && e.nativeKeyEvent.keyCode in opensOn) {
                                    nav.navigate("page")
                                    true
                                } else {
                                    false
                                }
                            }.focusable(),
                        )
                    }
                    // Its first action has the focus.
                    composable("page") { Focused(Modifier.clickable { pressed++ }) }
                }
            }
        }
        compose.waitForIdle()
    }

    @androidx.compose.runtime.Composable
    private fun Focused(modifier: Modifier) {
        val focus = remember { FocusRequester() }
        Box(modifier = Modifier.size(100.dp).focusRequester(focus).then(modifier))
        LaunchedEffect(Unit) { focus.requestFocus() }
    }

    /** The remote's input: a TV is in keyboard mode. */
    @OptIn(ExperimentalComposeUiApi::class)
    @androidx.compose.runtime.Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }

    /** The keys a notice opens its page on: OK, and Space as a keyboard's. */
    private val opensOn = setOf(NativeKeyEvent.KEYCODE_DPAD_CENTER, NativeKeyEvent.KEYCODE_SPACE)

    private fun key(action: Int, code: Int = NativeKeyEvent.KEYCODE_DPAD_CENTER, repeat: Int = 0) {
        compose.onRoot().performKeyPress(KeyEvent(NativeKeyEvent(0L, 0L, action, code, repeat)))
        compose.waitForIdle()
    }

    @Test
    fun aHeldOkThatOpenedAScreenPressesNothingThereAndTheNextPressDoes() {
        show()
        key(NativeKeyEvent.ACTION_DOWN)
        assertEquals("page", nav.currentDestination?.route)
        // Held: the key repeats, then it is let go.
        key(NativeKeyEvent.ACTION_DOWN, repeat = 1)
        key(NativeKeyEvent.ACTION_DOWN, repeat = 2)
        key(NativeKeyEvent.ACTION_UP)
        assertEquals("the page's first action was pressed by the OK that opened the page", 0, pressed)
        // The next press is the page's own.
        key(NativeKeyEvent.ACTION_DOWN)
        key(NativeKeyEvent.ACTION_UP)
        assertEquals(1, pressed)
        // Held on the page, it is the page's too.
        key(NativeKeyEvent.ACTION_DOWN)
        key(NativeKeyEvent.ACTION_DOWN, repeat = 1)
        key(NativeKeyEvent.ACTION_UP)
        assertEquals(2, pressed)
    }

    @Test
    fun aHeldSpaceThatOpenedAScreenPressesNothingThereAsAClickableTakesSpaceForOk() {
        show()
        val space = NativeKeyEvent.KEYCODE_SPACE
        key(NativeKeyEvent.ACTION_DOWN, space)
        assertEquals("page", nav.currentDestination?.route)
        key(NativeKeyEvent.ACTION_DOWN, space, repeat = 1)
        key(NativeKeyEvent.ACTION_UP, space)
        assertEquals("the page's first action was pressed by the Space that opened the page", 0, pressed)
        // The next press is the page's own.
        key(NativeKeyEvent.ACTION_DOWN, space)
        key(NativeKeyEvent.ACTION_UP, space)
        assertEquals(1, pressed)
    }

    @Test
    fun otherKeysPassAsTheyAre() {
        val press = OkPress()
        val left = KeyEvent(NativeKeyEvent(0L, 0L, NativeKeyEvent.ACTION_DOWN, NativeKeyEvent.KEYCODE_DPAD_LEFT, 3))
        assertEquals(false, press.drops(left, "a"))
        // ENTER is OK too, and a release with no press seen passes.
        assertEquals(false, press.drops(KeyEvent(NativeKeyEvent(0L, 0L, NativeKeyEvent.ACTION_UP, NativeKeyEvent.KEYCODE_ENTER, 0)), "a"))
        assertEquals(false, press.drops(KeyEvent(NativeKeyEvent(0L, 0L, NativeKeyEvent.ACTION_DOWN, NativeKeyEvent.KEYCODE_ENTER, 0)), "a"))
        assertEquals(true, press.drops(KeyEvent(NativeKeyEvent(0L, 0L, NativeKeyEvent.ACTION_DOWN, NativeKeyEvent.KEYCODE_ENTER, 1)), "b"))
        assertEquals(true, press.drops(KeyEvent(NativeKeyEvent(0L, 0L, NativeKeyEvent.ACTION_UP, NativeKeyEvent.KEYCODE_ENTER, 0)), "b"))
        // Let go, the guard holds nothing: the next release passes.
        assertEquals(false, press.drops(KeyEvent(NativeKeyEvent(0L, 0L, NativeKeyEvent.ACTION_UP, NativeKeyEvent.KEYCODE_ENTER, 0)), "b"))
    }
}

package cloud.nalet.chino.tv.ui.theme

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Issue 59: which of a person's keys move the focus a screen holds
 * ([HeldFocus]), on every screen that holds one: the remote's arrows and a
 * keyboard's Tab, forward and back. A number key or a media key moves nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class HeldFocusTest {
    @get:Rule val compose = createComposeRule()

    private val held = HeldFocus()
    private val items = List(3) { FocusRequester() }
    private lateinit var scope: CoroutineScope

    private fun show() {
        compose.setContent {
            Remote()
            scope = rememberCoroutineScope()
            Row(Modifier.holdsFocus(held)) {
                items.forEachIndexed { i, item ->
                    Box(Modifier.size(40.dp).testTag("item $i").focusRequester(item).focusable())
                }
            }
        }
        compose.waitForIdle()
    }

    /** The screen gives the focus to the item [i]; whether it did. */
    private fun give(i: Int): Boolean {
        var given: Boolean? = null
        compose.runOnIdle { scope.launch { given = held.give(items[i]) } }
        compose.waitForIdle()
        return checkNotNull(given)
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun assertFocusOn(i: Int) {
        compose.onNodeWithTag("item $i").assertIsFocused()
    }

    @Test
    fun `issue 59 Tab moves the focus for the person, and the screen gives it nowhere after`() {
        show()
        assertTrue(give(0))
        press(Key.Tab)
        assertFocusOn(1)
        assertFalse("the screen gave the focus on after Tab", give(2))
        assertFocusOn(1)
    }

    @Test
    fun `issue 59 Tab with Shift, back through the items, moves it for the person too`() {
        show()
        assertTrue(give(2))
        compose.onRoot().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        compose.waitForIdle()
        assertFocusOn(1)
        assertFalse("the screen gave the focus on after Shift and Tab", give(0))
        assertFocusOn(1)
    }

    @Test
    fun `issue 59 a number key or a media key is no move of the person's`() {
        show()
        // Before the screen put the focus anywhere, where a key that counted
        // would be a move at once.
        compose.runOnIdle { items[0].requestFocus() }
        press(Key.One)
        press(Key.MediaPlayPause)
        assertTrue("a key that moves nothing counted as a move", give(2))
        assertFocusOn(2)
    }

    /** The remote's input: a TV is in keyboard mode (Robolectric starts in
     *  touch mode). */
    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }
}

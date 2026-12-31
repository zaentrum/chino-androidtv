package cloud.nalet.chino.tv.ui.player

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cloud.nalet.chino.tv.data.devices.AskingDialogs
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import cloud.nalet.chino.tv.data.play.OtherPlayDevice
import cloud.nalet.chino.tv.data.play.OtherPlaySession
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The two states of a play session the person sees, as the remote finds them:
 * **playing elsewhere** and **this stream was stopped**.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class PlayingElsewhereDialogTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val tablet = OtherPlaySession("o1", OtherPlayDevice("Kitchen tablet", "tablet"), "Harbour Light")
    private val phone = OtherPlaySession("o2", OtherPlayDevice("Phone", "phone"))

    private val elsewhere = mutableStateOf(PlayingElsewhere(2, listOf(tablet, phone)))
    private val stopped = mutableListOf<String>()

    /** [content] as a TV shows it: driven by the remote's keys. */
    private fun show(content: @Composable () -> Unit) = compose.setContent {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
        ChinoTvTheme { content() }
    }

    private fun dialog() = show {
        PlayingElsewhereDialog(elsewhere = elsewhere.value, onStop = { stopped += it }, onCancel = {})
    }

    private fun stopNamed(name: String) = compose.onNode(hasContentDescription(name))

    @Test
    fun `each stop says whose stream it stops, and the focus starts on cancel`() {
        dialog()
        compose.onNode(hasText("cancel")).assertIsFocused()
        stopNamed("stop Kitchen tablet, Harbour Light").performSemanticsAction(SemanticsActions.OnClick)
        stopNamed("stop Phone").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("o1", "o2"), stopped)
    }

    @Test
    fun `as the pressed row goes, the focus is on cancel again`() {
        dialog()
        stopNamed("stop Kitchen tablet, Harbour Light").performSemanticsAction(SemanticsActions.RequestFocus)
        stopNamed("stop Kitchen tablet, Harbour Light").assertIsFocused()
        elsewhere.value = PlayingElsewhere(2, listOf(phone))
        compose.waitForIdle()
        compose.onNode(hasText("cancel")).assertIsFocused()
    }

    /** No title is started from another device over a dialog that asks. */
    @Test
    fun `while it is up the app is asking something`() {
        var shown by mutableStateOf(true)
        show { if (shown) PlayingElsewhereDialog(elsewhere = elsewhere.value, onStop = {}, onCancel = {}) }
        compose.waitForIdle()
        assertEquals(true, AskingDialogs.up)
        shown = false
        compose.waitForIdle()
        assertEquals(false, AskingDialogs.up)
    }

    @Test
    fun `the remote's BACK is cancel`() {
        var cancelled = 0
        show { PlayingElsewhereDialog(elsewhere = elsewhere.value, onStop = { stopped += it }, onCancel = { cancelled++ }) }
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, cancelled)
        assertEquals(emptyList<String>(), stopped)
    }

    @Test
    fun `a stopped stream says who, and back has the focus`() {
        show { StreamStoppedScreen(by = "admin", name = "Ada", onBack = {}) }
        compose.onNode(hasText("this stream was stopped")).assertExists()
        compose.onNode(hasText("Ada, an admin of this server, stopped it.")).assertExists()
        compose.onNode(hasText("back")).assertIsFocused()
    }
}

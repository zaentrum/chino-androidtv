package cloud.nalet.chino.tv.ui.onboarding

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.ServerConfigStore
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 3.C1, figure 3.4: connect to a server on a TV - headed "connect to a
 * server" with no sentence under it; the field labelled "Server address",
 * with its hint, showing "media.example.com" until something is typed, and
 * with the focus as the screen opens; **connect** under it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class ConnectToAServerTest {
    @get:Rule val compose = createComposeRule()

    private fun show(address: String = "") {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = ServerSetupViewModel(
            store = ServerConfigStore(ctx),
            presetUrl = "",
            prefillUrl = address,
            forgetAccount = {},
        )
        compose.setContent {
            ChinoTvTheme {
                Remote()
                ShellScreen { ServerSetupScreen(viewModel = vm, onConnected = {}) }
            }
        }
        compose.waitForIdle()
    }

    private fun count(text: String) =
        compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun `3_C1 the words of figure 3_4`() {
        show()
        for (words in listOf(
            "connect to a server",
            "Server address",
            "The app adds https:// when you leave it out.",
            "media.example.com",
            "connect",
        )) {
            assertEquals(words, 1, count(words))
        }
        for (gone in listOf("connect to your server", "Enter the address of your Chino server.", "https://media.example.com")) {
            assertEquals(gone, 0, count(gone))
        }
    }

    @Test
    fun `3_C1 the field has the focus as the screen opens`() {
        show()
        compose.onNode(hasTestTag(SERVER_ADDRESS_TAG)).assertIsFocused()
    }

    @Test
    fun `3_C1 the label stands over the field, the hint under it, connect under both`() {
        show()
        fun bounds(text: String) = compose.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val field = compose.onNode(hasTestTag(SERVER_ADDRESS_TAG)).fetchSemanticsNode().boundsInRoot
        assertTrue(bounds("Server address").bottom <= field.top)
        assertTrue(bounds("The app adds https:// when you leave it out.").top >= field.bottom)
        assertTrue(bounds("connect").top >= bounds("The app adds https:// when you leave it out.").bottom)
    }

    @Test
    fun `connect with an address that is none says so and keeps it`() = saysUnreachable("localhost:8765http:")

    @Test
    fun `connect with only https says so and keeps it`() = saysUnreachable("https://")

    private fun saysUnreachable(typed: String) {
        show(typed)
        compose.onNode(hasText("connect") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        val says = "Couldn't reach that server. Check the address and that it's online."
        compose.waitUntil(10_000) { count(says) == 1 }
        compose.onNode(hasTestTag(SERVER_ADDRESS_TAG)).assertTextEquals(typed)
    }

    /** The remote's input: a TV is in keyboard mode. */
    @OptIn(ExperimentalComposeUiApi::class)
    @androidx.compose.runtime.Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }
}

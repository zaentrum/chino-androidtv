package cloud.nalet.chino.tv.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.SettingsStore
import cloud.nalet.chino.tv.data.AccountSettings
import cloud.nalet.chino.tv.data.LastKnownInMemory
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.feedback.BugReporter
import cloud.nalet.chino.tv.feedback.FilePendingReportStore
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Settings with the remote: a language menu and the report dialog that close
 * - a pick, BACK - give the focus back to the row or the button that opened
 * them, never to the first item on the screen (the rail's Home, where the
 * next OK would leave Settings). The screen as the shell hosts it, edge to
 * edge.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class SettingsFocusTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private lateinit var viewModel: SettingsViewModel
    private var zapOpened = 0

    @Before
    fun settings() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        // No server: nothing here reaches it.
        val api = java.lang.reflect.Proxy.newProxyInstance(
            ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
        ) { _, _, _ -> throw IllegalStateException("no server") } as ChinoApi
        viewModel = SettingsViewModel(
            store = SettingsStore(ctx),
            telemetry = Telemetry(ctx) { null },
            bugReporter = BugReporter(api, emptyMap(), FilePendingReportStore(ctx.cacheDir)),
            serverHost = "media.test",
            takesReports = { true },
            subtitleLanguages = { listOf("en", "de", "zh-Hans") },
            // A server without lists by kind: no watchlist group.
            kindsOffered = { false },
            kindsOfferedNow = { false },
            accountSettings = AccountSettings(
                api, CoroutineScope(SupervisorJob() + Dispatchers.IO), activeChanges = { 0 }, lastKnown = LastKnownInMemory(),
            ) { ActiveChoice("viewer", 0) },
        )
        compose.setContent {
            ChinoTvTheme {
                Remote()
                ShellScreen {
                    SettingsScreen(
                        viewModel = viewModel,
                        onProfile = {},
                        onHistory = {},
                        onChangeServer = {},
                        serverHost = "media.test",
                        onZapNav = { zapOpened++ },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }

    @OptIn(ExperimentalTestApi::class)
    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** The audio select, then the subtitle select. */
    private fun languageRow(index: Int) = compose.onNode(hasContentDescription(listOf("Audio", "Subtitles")[index]))

    @Test
    fun `a language picked in the menu leaves the focus on its row`() {
        languageRow(1).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        press(Key.DirectionCenter)
        // The menu opens on the language set (Off); one down is the next.
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        compose.onNode(hasText("subtitles")).assertDoesNotExist()
        languageRow(1).assertIsFocused()
    }

    @Test
    fun `BACK from a language menu leaves the focus on its row`() {
        languageRow(0).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        press(Key.DirectionCenter)
        compose.onNode(hasText("audio")).assertExists()
        back()
        compose.onNode(hasText("audio")).assertDoesNotExist()
        languageRow(0).assertIsFocused()
    }

    /** The remote's BACK, as a TV sends it: down and up, through the
     *  activity - the focused item first, then the screen's BACK. */
    private fun remoteBack() {
        compose.runOnUiThread {
            compose.activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK))
            compose.activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK))
        }
        compose.waitForIdle()
    }

    @Test
    fun `the remote's first BACK closes a language menu`() {
        languageRow(1).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        press(Key.DirectionCenter)
        compose.onNode(hasText("subtitles")).assertExists()
        remoteBack()
        compose.onNode(hasText("subtitles")).assertDoesNotExist()
        languageRow(1).assertIsFocused()
    }

    @Test
    fun `the rail's Zap opens Zap from Settings`() {
        compose.onNode(hasContentDescription("Zap")).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        press(Key.DirectionCenter)
        assertEquals(1, zapOpened)
    }

    private fun button(label: String) = compose.onNode(hasText(label) and hasClickAction())

    private fun switch(label: String) = compose.onNode(hasText(label) and hasRole(Role.Switch))

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Role, role)

    private fun row(text: String) = compose.onNode(hasText(text, substring = true) and hasClickAction())

    @Test
    fun `opened from the rail, the focus is on the rail's Settings, never Home`() {
        compose.onNode(hasContentDescription("Settings")).assertIsFocused()
    }

    /** The page's controls in reading order (section 16.3). */
    private fun controls() = listOf(
        row("account"),
        button("watch history"),
        languageRow(0),
        languageRow(1),
        switch("Auto-skip intros"),
        switch("Auto-play next episode"),
        compose.onNode(hasContentDescription(COUNTDOWN)),
    )

    @Test
    fun `RIGHT from the rail lands on the first control, then goes to the next in reading order, LEFT back to the rail`() {
        compose.onNode(hasContentDescription("Settings")).assertIsFocused()
        controls().forEach {
            press(Key.DirectionRight)
            it.assertIsFocused()
        }
        controls().dropLast(1).asReversed().forEach {
            press(Key.DirectionLeft)
            it.assertIsFocused()
        }
        press(Key.DirectionLeft)
        compose.onNode(hasContentDescription("Settings")).assertIsFocused()
    }

    @Test
    fun `16_C35 nothing past the last control, and DOWN from the last stays on the page`() {
        button("change server").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        press(Key.DirectionRight)
        button("report a bug").assertIsFocused()
        press(Key.DirectionRight)
        button("Privacy policy").assertIsFocused()
        press(Key.DirectionRight)
        button("Privacy policy").assertIsFocused()
        press(Key.DirectionDown)
        button("Privacy policy").assertIsFocused()
    }

    @Test
    fun `BACK from the report dialog leaves the focus on its button`() {
        val button = compose.onNode(hasText("report a bug") and hasClickAction())
        button.performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        press(Key.DirectionCenter)
        compose.onNode(hasText("something else")).assertExists()
        back()
        compose.onNode(hasText("something else")).assertDoesNotExist()
        button.assertIsFocused()
    }
}

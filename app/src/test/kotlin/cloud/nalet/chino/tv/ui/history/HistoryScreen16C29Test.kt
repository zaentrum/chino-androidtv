package cloud.nalet.chino.tv.ui.history

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.AccountSettings
import cloud.nalet.chino.tv.data.LastKnownInMemory
import cloud.nalet.chino.tv.data.SettingsStore
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.feedback.BugReporter
import cloud.nalet.chino.tv.feedback.FilePendingReportStore
import cloud.nalet.chino.tv.ui.settings.SettingsScreen
import cloud.nalet.chino.tv.ui.settings.SettingsViewModel
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * What the page of the watch history draws and does (change 16.C29, sections
 * 16.5.1, 16.8 and 16.9), at the TV's 960 x 540 dp: headings with their
 * counts, OK on a heading with the focus staying on it, a viewing's day in a
 * square, the words of the two states, and the row in settings that opens it.
 * Nothing here runs on a TV: the focus is Robolectric's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class HistoryScreen16C29Test {
    @get:Rule val compose = createComposeRule()

    private val server = FakeHistoryServer()
    private var opened: String? = null

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }

    private lateinit var vm: HistoryViewModel

    private fun show() {
        vm = server.viewModel()
        compose.setContent {
            ChinoTvTheme {
                Remote()
                ShellScreen { HistoryScreen(viewModel = vm, onItemSelected = { opened = it }, onZapNav = {}) }
            }
        }
        waitFor { (vm.state.value as? HistoryUiState.Ready)?.reading == false }
    }

    private fun waitFor(done: () -> Boolean) = compose.waitUntil(timeoutMillis = 5_000) {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        done()
    }

    private fun exists(text: String, substring: Boolean = false) =
        compose.onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isNotEmpty()

    private fun heading(text: String) = compose.onNode(hasText(text, substring = true) and androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus))

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun focus(text: String) {
        heading(text).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
    }

    @Test
    fun `16C29 a heading for each year with its total and for each month with its count`() {
        show()
        waitFor { exists("November 2026", substring = true) }
        heading("2026 (6)").assertExists()
        heading("2025 (4)").assertExists()
        // The open year shows its months; the other year's stay hidden.
        heading("November 2026").assertExists()
        heading("October 2026").assertExists()
        heading("December 2025").assertDoesNotExist()
        // A month's count beside its name.
        compose.onNode(hasText("November 2026") and hasText("3", substring = true)).assertExists()
    }

    @Test
    fun `16C29 a viewing shows its day of the viewer's zone in a square and its title with the year`() {
        show()
        waitFor { exists("Title m3", substring = true) }
        // The viewings of the open month, newest first: 20 Nov, 2 Nov (00:30
        // at +01:00: the 1st in UTC) for the movie; the day leads each row.
        val rows = compose.onAllNodes(hasText("Title m3", substring = true)).fetchSemanticsNodes()
        val texts = rows.map { it.config[androidx.compose.ui.semantics.SemanticsProperties.Text].map { t -> t.text } }
        assertEquals(listOf("20", "2"), texts.map { it.first() })
        assertEquals(true, texts.all { "Title m3" in it && "2001" in it })
        // The episode leads with its show, then its name.
        waitFor { exists("Show", substring = true) }
    }

    @Test
    fun `16C29 OK on a month heading closes and opens it and the focus stays on it`() {
        show()
        waitFor { exists("Title m3", substring = true) }
        focus("November 2026")
        press(Key.DirectionCenter)
        assertEquals(false, exists("Title m3", substring = true))
        heading("November 2026").assertIsFocused()
        press(Key.DirectionCenter)
        waitFor { exists("Title m3", substring = true) }
        heading("November 2026").assertIsFocused()
    }

    @Test
    fun `16C29 OK on a year heading closes its months and the focus stays on it`() {
        show()
        waitFor { exists("November 2026", substring = true) }
        focus("2026 (6)")
        press(Key.DirectionCenter)
        assertEquals(false, exists("November 2026", substring = true))
        heading("2026 (6)").assertIsFocused()
        // The other year opens, its months collapsed: nothing is read for them.
        focus("2025 (4)")
        press(Key.DirectionCenter)
        waitFor { exists("December 2025", substring = true) }
        heading("2025 (4)").assertIsFocused()
        assertEquals(false, exists("Title m4", substring = true))
        assertEquals(0, server.asked.count { it.contains("2025-12") })
    }

    @Test
    fun `16C29 OK on a viewing opens its title`() {
        show()
        waitFor { exists("Title m2", substring = true) || exists("Title m3", substring = true) }
        compose.onAllNodes(hasText("Title m3", substring = true) and androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus))[0]
            .performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        press(Key.DirectionCenter)
        assertEquals("m3", opened)
    }

    @Test
    fun `16C29 the choice stays shown and the page says nothing matches this choice`() {
        show()
        waitFor { exists("Title m3", substring = true) }
        compose.onNode(hasText("shows") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        waitFor { exists("nothing matches this choice") }
        assertEquals(false, exists("nothing watched yet"))
        compose.onNode(hasText("shows") and hasClickAction()).assertExists()
        compose.onNode(hasText("movies") and hasClickAction()).assertExists()
    }

    @Test
    fun `16C29 with nothing watched at all the page says nothing watched yet and its line`() {
        server.months["all"] = emptyList()
        show()
        waitFor { exists("nothing watched yet") }
        assertEquals(true, exists("A movie or an episode shows here once you finish it, or mark it as watched."))
        assertEquals(false, exists("nothing matches this choice"))
    }

    @Test
    fun `16C29 a month that couldn't load keeps the months and offers try again for that month`() {
        server.failMonth = "2026-11"
        show()
        waitFor { exists("couldn't load this month") }
        heading("2026 (6)").assertExists()
        heading("October 2026").assertExists()
        compose.onNode(hasText("try again") and hasClickAction()).assertExists()
        compose.onNode(hasText("try again") and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        press(Key.DirectionCenter)
        waitFor { exists("Title m3", substring = true) }
        assertEquals(false, exists("couldn't load this month"))
        // The retry's button is gone; the focus is on the month's heading.
        heading("November 2026").assertIsFocused()
    }

    // ---- the row in settings

    private var historyOpened = 0

    private fun showSettings(withRow: Boolean) {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val api = java.lang.reflect.Proxy.newProxyInstance(
            ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
        ) { _, _, _ -> throw IllegalStateException("no server") } as ChinoApi
        val settingsVm = SettingsViewModel(
            store = SettingsStore(ctx),
            telemetry = Telemetry(ctx) { null },
            bugReporter = BugReporter(api, emptyMap(), FilePendingReportStore(ctx.cacheDir)),
            serverHost = "media.test",
            takesReports = { false },
            subtitleLanguages = { listOf("en") },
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
                        viewModel = settingsVm,
                        onSwitchAccount = {},
                        onProfile = {},
                        onHistory = if (withRow) ({ historyOpened++ }) else null,
                        onDeleteAccount = {},
                        onZapNav = {},
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `16C29 settings' account group has watch history beside the account row, and OK opens it`() {
        showSettings(withRow = true)
        compose.onNode(hasText("see your account") and hasClickAction()).assertExists()
        compose.onNode(hasText("watch history") and hasClickAction()).assertExists()
        // Right of the account row, before switch account.
        compose.onNode(hasText("see your account") and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        press(Key.DirectionRight)
        compose.onNode(hasText("watch history") and hasClickAction()).assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals(1, historyOpened)
    }

    @Test
    fun `16C29 without the row opened there is no watch history in settings`() {
        showSettings(withRow = false)
        compose.onNode(hasText("watch history") and hasClickAction()).assertDoesNotExist()
    }
}

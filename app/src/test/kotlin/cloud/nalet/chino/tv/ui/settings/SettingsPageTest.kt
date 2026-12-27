package cloud.nalet.chino.tv.ui.settings

import cloud.nalet.chino.tv.data.AppSettings
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.core.DataStore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.BuildConfig
import cloud.nalet.chino.tv.data.AccountSettings
import cloud.nalet.chino.tv.data.LastKnownInMemory
import cloud.nalet.chino.tv.data.SettingsStore
import cloud.nalet.chino.tv.data.addons.Contribution
import cloud.nalet.chino.tv.data.addons.Slot
import cloud.nalet.chino.tv.data.addons.Template
import cloud.nalet.chino.tv.data.api.AccountSettingsResponse
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.FeedbackResponse
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.feedback.BugReporter
import cloud.nalet.chino.tv.feedback.FilePendingReportStore
import cloud.nalet.chino.tv.ui.addons.ListedReads
import cloud.nalet.chino.tv.ui.addons.LocalAddonReads
import cloud.nalet.chino.tv.ui.profile.ProfileScreen
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.isFocused
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import retrofit2.HttpException
import retrofit2.Response

/**
 * The one settings page as Android TV has it (section 16.3, changes 16.C1,
 * 16.C2, 16.C4, 16.C6, 16.C8, 16.C11, 16.C13, 16.C35, 16.C36), and the
 * account page and the privacy policy it opens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class SettingsPageTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val ctx get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    /** How the server answers a report. */
    private var reportAnswers: () -> FeedbackResponse = { FeedbackResponse(id = 482) }
    private val reports = mutableListOf<String>()

    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        when (method.name) {
            "accountSettings" -> AccountSettingsResponse(false, emptyList())
            "submitFeedbackParts" -> {
                reports += okio.Buffer().also { (args!![0] as okhttp3.RequestBody).writeTo(it) }.readUtf8()
                try {
                    reportAnswers()
                } catch (e: Exception) {
                    @Suppress("UNCHECKED_CAST")
                    (args.last() as Continuation<Any?>).resumeWith(Result.failure(e))
                    COROUTINE_SUSPENDED
                }
            }
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw IllegalStateException("not asked here")
        }
    } as ChinoApi

    private var profileOpened = 0
    private var historyOpened = 0
    private var serverOpened = 0
    private var privacyOpened = 0

    /** The TV's own settings start as a new install's: nothing kept. The
     *  store is one for the whole run, so what a test chose is cleared. */
    @Before
    fun fresh() = runBlocking<Unit> {
        val ds = SettingsStore::class.java.getDeclaredField("ds").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (ds.get(SettingsStore(ctx)) as DataStore<Preferences>).edit { it.clear() }
    }

    private val account = Account("viewer", "Robin Hale", "robin@example.com", "a", "r", Long.MAX_VALUE, 0)

    private fun show(reportsTaken: Boolean = true, addons: Boolean = true, kinds: Boolean = true) {
        val viewModel = SettingsViewModel(
            store = SettingsStore(ctx),
            telemetry = Telemetry(ctx) { null },
            bugReporter = BugReporter(api, emptyMap(), FilePendingReportStore(ctx.cacheDir)),
            serverHost = "media.example.com",
            takesReports = { reportsTaken },
            subtitleLanguages = { listOf("en", "de") },
            kindsOffered = { kinds },
            kindsOfferedNow = { kinds },
            homeRowsOffered = { true },
            homeRowsOfferedNow = { true },
            accountSettings = AccountSettings(
                api, CoroutineScope(SupervisorJob() + Dispatchers.IO), activeChanges = { 0 }, lastKnown = LastKnownInMemory(),
            ) { ActiveChoice("viewer", 0) },
        )
        val listed = ListedReads(
            if (addons) listOf(Contribution("shelf", "Shelf", "find", Slot.SearchGroup, Template.Cards, "find", "puzzle"))
            else emptyList(),
        )
        compose.setContent {
            ChinoTvTheme {
                Remote()
                CompositionLocalProvider(LocalAddonReads provides listed) {
                    ShellScreen {
                        SettingsScreen(
                            viewModel = viewModel,
                            onProfile = { profileOpened++ },
                            onHistory = { historyOpened++ },
                            onChangeServer = { serverOpened++ },
                            serverHost = "media.example.com",
                            onPrivacy = { privacyOpened++ },
                            version = "1.4.0",
                            activeAccount = account,
                            onZapNav = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        waitFor { exists("home rows") && exists("Separate movies and shows") == kinds && exists("report a bug") == reportsTaken }
    }

    private fun waitFor(done: () -> Boolean) = compose.waitUntil(timeoutMillis = 10_000) {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        done()
    }

    private fun exists(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun focus(matcher: SemanticsMatcher) {
        compose.onNode(matcher).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
    }

    private fun role(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun switch(name: String) = hasText(name) and role(Role.Switch)

    private fun state(name: String) = compose.onNode(switch(name)).fetchSemanticsNode().config[SemanticsProperties.ToggleableState]

    private fun texts(): List<String> {
        val out = mutableListOf<String>()
        fun walk(node: SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.Text)?.forEach { out += it.text }
            node.children.forEach(::walk)
        }
        walk(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode())
        return out
    }

    private val groups = listOf(
        "account", "language", "binge watching", "watchlist", "home rows", "server", "feedback", "addons", "about",
    )

    @Test
    fun `16_C1 the groups in their order, named in lowercase`() {
        show()
        // The feedback group's button and the dialog aside, each name once.
        assertEquals(groups, texts().filter { it in groups })
    }

    @Test
    fun `16_C1 a server without reports, addons or lists by kind leaves those groups out`() {
        show(reportsTaken = false, addons = false, kinds = false)
        assertEquals(groups - listOf("watchlist", "feedback", "addons"), texts().filter { it in groups })
        assertTrue(!exists("report a bug"))
    }

    @Test
    fun `16_C13 the account group holds who is signed in and watch history, and no account actions`() {
        show()
        focus(hasText("Robin Hale") and hasClickAction())
        compose.onNode(hasText("Robin Hale")).assert(hasText("robin@example.com"))
        press(Key.DirectionCenter)
        assertEquals(1, profileOpened)
        press(Key.DirectionDown)
        compose.onNode(hasText("watch history") and hasClickAction()).assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals(1, historyOpened)
        listOf("switch account", "delete account", "sign out", "see your account").forEach { assertTrue(it, !exists(it)) }
    }

    @Test
    fun `16_C35 OK on a switch's line flips it, and again flips it back`() {
        show()
        // A server without playback_settings: the TV's own setting.
        val own = SettingsStore(ctx)
        for ((name, kept) in listOf<Pair<String, suspend () -> Boolean>>(
            "Auto-skip intros" to { own.flow.first().autoSkipIntro },
            "Auto-play next episode" to { own.flow.first().autoPlayNext },
        )) {
            focus(switch(name))
            assertEquals(ToggleableState.On, state(name))
            compose.onNode(switch(name)).assert(!hasText("on") and !hasText("off"))
            press(Key.DirectionCenter)
            waitFor { state(name) == ToggleableState.Off }
            assertEquals(false, runBlocking { kept() })
            compose.onNode(switch(name)).assertIsFocused()
            press(Key.Enter)
            waitFor { state(name) == ToggleableState.On }
            assertEquals(true, runBlocking { kept() })
        }
    }

    @Test
    fun `16_C4 binge watching has no credits switch, and the countdown is 3 s at first`() {
        show()
        assertTrue(!exists("Auto-skip credits") && !exists("Auto-skip intros & recaps"))
        compose.onNode(hasContentDescription(COUNTDOWN)).assert(hasText("3 s"))
        // Before the TV's settings are read, too.
        assertEquals(3, AppSettings().countdownSec)
    }

    @Test
    fun `16_C35 a held OK presses a switch once`() {
        var presses = 0
        compose.setContent {
            ChinoTvTheme {
                Remote()
                SwitchRow(label = "a switch", value = false, onChange = { presses++ })
            }
        }
        compose.waitForIdle()
        focus(switch("a switch"))
        compose.onRoot().performKeyInput {
            keyDown(Key.DirectionCenter)
            advanceEventTime(2_000)
            keyUp(Key.DirectionCenter)
        }
        compose.waitForIdle()
        assertEquals(1, presses)
    }

    @Test
    fun `16_C11 the report dialog keeps the focus in all four directions`() {
        show()
        openReport()
        fun on(choice: String) =
            compose.onNode(isFocused() and hasAnyDescendant(hasText(choice))).assertExists()
        on("playback won't start")
        for (key in listOf(Key.DirectionUp, Key.DirectionLeft, Key.DirectionRight)) {
            press(key)
            on("playback won't start")
        }
        repeat(5) { press(Key.DirectionDown) }
        on("something else")
        for (key in listOf(Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)) {
            press(key)
            on("something else")
        }
    }

    @Test
    fun `16_C4 the countdown's list is headed by its name, 1 s to 15 s, the one set focused, and a pick keeps the focus`() {
        show()
        focus(hasContentDescription(COUNTDOWN))
        press(Key.DirectionCenter)
        assertTrue(exists(COUNTDOWN.lowercase()))
        compose.onNode(hasText("3 s") and role(Role.Button).not() and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
            .assertIsSelected().assertIsFocused()
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        waitFor { !exists(COUNTDOWN.lowercase()) && exists("4 s") }
        compose.onNode(hasContentDescription(COUNTDOWN)).assert(hasText("4 s")).assertIsFocused()
        assertEquals(4, runBlocking { SettingsStore(ctx).flow.first().countdownSec })
    }

    @Test
    fun `16_C2 a select's list is headed by the setting's name in lowercase, and BACK keeps the focus on the select`() {
        show()
        for (name in listOf("Audio", "Subtitles")) {
            focus(hasContentDescription(name))
            press(Key.DirectionCenter)
            assertTrue(exists(name.lowercase()))
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            assertTrue(!exists(name.lowercase()))
            compose.onNode(hasContentDescription(name)).assertIsFocused()
        }
    }

    @Test
    fun `16_C6 the server group names the address it is connected to, with change server`() {
        show()
        compose.onNode(hasText("Connected to")).assert(hasText("media.example.com"))
        focus(hasText("change server") and hasClickAction())
        press(Key.DirectionCenter)
        assertEquals(1, serverOpened)
    }

    @Test
    fun `16_C8 about, last, has the version and the privacy policy`() {
        show()
        compose.onNode(hasText("Version")).assert(hasText("1.4.0"))
        focus(hasText("Privacy policy") and hasClickAction())
        press(Key.DirectionCenter)
        assertEquals(1, privacyOpened)
        assertTrue(BuildConfig.VERSION_NAME.isNotBlank())
    }

    private fun openReport() {
        focus(hasText("report a bug") and hasClickAction())
        press(Key.DirectionCenter)
    }

    @Test
    fun `16_C11 the report dialog says where it goes over the choices, and sent, closes with a toast`() {
        show()
        openReport()
        val words = listOf(
            "Goes to: the people who run this server", "What's going wrong? Pick the closest match.",
            "playback won't start", "video stutters or freezes", "audio out of sync", "subtitles wrong or missing",
            "the app is slow", "something else",
        )
        words.forEach { assertTrue(it, exists(it)) }
        compose.onNode(isFocused() and hasAnyDescendant(hasText("playback won't start"))).assertExists()
        press(Key.DirectionCenter)
        waitFor { exists("Report sent as #482") }
        compose.waitForIdle()
        assertTrue(texts().toString(), !exists("something else"))
        compose.onNode(hasText("report a bug") and hasClickAction()).assertIsFocused()
        assertTrue(reports.single(), "playback won't start" in reports.single())
    }

    @Test
    fun `16_C11 a report already there is said so`() {
        show()
        reportAnswers = { FeedbackResponse(id = 7, duplicate = true) }
        openReport()
        press(Key.DirectionCenter)
        waitFor { exists("Already reported as #7, your details added") }
    }

    @Test
    fun `16_C11 a report that couldn't be sent says why, and the choices stay`() {
        show()
        reportAnswers = { throw java.io.IOException("unreachable") }
        openReport()
        press(Key.DirectionCenter)
        waitFor { exists("Couldn't send the report. Can't reach the server.") }
        assertTrue(exists("something else"))
        reportAnswers = { throw HttpException(Response.error<Any>(503, "".toResponseBody())) }
        press(Key.DirectionCenter)
        waitFor { exists("Bug reporting is switched off on this server, so this report can't be sent.") }
    }

    // ---- the account page (change 16.C13, figure 16.16)

    private var signedOut = 0
    private var deleteOpened = 0

    private fun showAccount() {
        compose.setContent {
            ChinoTvTheme {
                Remote()
                ShellScreen {
                    ProfileScreen(
                        onZapNav = {},
                        activeAccount = account,
                        onSignOut = { signedOut++ },
                        onDeleteAccount = { deleteOpened++ },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `16_C13 the account page opens on sign out, delete account right of it`() {
        showAccount()
        val signOut = compose.onNode(hasText("sign out") and hasClickAction())
        waitFor { runCatching { signOut.assertIsFocused() }.isSuccess }
        assertTrue(exists("Robin Hale") && exists("robin@example.com") && !exists("switch account"))
        press(Key.DirectionRight)
        compose.onNode(hasText("delete account") and hasClickAction()).assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals(1, deleteOpened)
        press(Key.DirectionLeft)
        press(Key.DirectionCenter)
        assertEquals(1, signedOut)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }

    private fun SemanticsMatcher.not() = SemanticsMatcher("not $description") { !matches(it) }
}

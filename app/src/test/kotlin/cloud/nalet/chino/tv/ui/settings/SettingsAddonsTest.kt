package cloud.nalet.chino.tv.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.AccountSettings
import cloud.nalet.chino.tv.data.LastKnownInMemory
import cloud.nalet.chino.tv.data.SettingsStore
import cloud.nalet.chino.tv.data.addons.Contribution
import cloud.nalet.chino.tv.data.addons.ContributionsView
import cloud.nalet.chino.tv.data.addons.ListKnown
import cloud.nalet.chino.tv.data.addons.Slot
import cloud.nalet.chino.tv.data.addons.Template
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.feedback.BugReporter
import cloud.nalet.chino.tv.feedback.FilePendingReportStore
import cloud.nalet.chino.tv.ui.addons.ListedReads
import cloud.nalet.chino.tv.ui.addons.LocalAddonReads
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import com.dropbox.differ.SimpleImageComparator
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Settings' group **addons** on a TV (19.10, figure 19.21, 19.12, 19.13):
 * last on the page, after feedback, there while the person's list names a
 * contribution - each addon by its name, what it adds under it in the app's
 * words. It holds nothing to press: the focus passes it by, and the page's
 * last controls bring it into view along with themselves, DOWN on them the
 * page's end where it is taller than that room. It follows the list as it
 * is read again. In the TV's dp: 960 × 540, 2 px each; the shell's gutter
 * 12 dp at the bottom.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class SettingsAddonsTest {
    @get:Rule val compose = createComposeRule()

    private fun c(addon: String, name: String, key: String, slot: Slot) =
        Contribution(addon, name, key, slot, Template.Cards, key, "puzzle")

    private val sample = listOf(
        c("sample", "Sample addon", "discover", Slot.Page),
        c("sample", "Sample addon", "find", Slot.SearchGroup),
        c("sample", "Sample addon", "title", Slot.Detail),
        c("sample", "Sample addon", "more", Slot.TitleSection),
        c("requests", "requests", "asked", Slot.Page),
    )

    private fun show(reads: ListedReads?, takesReports: Boolean = true, changeServer: Boolean = true) {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val api = java.lang.reflect.Proxy.newProxyInstance(
            ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
        ) { _, _, _ -> throw IllegalStateException("no server") } as ChinoApi
        val viewModel = SettingsViewModel(
            store = SettingsStore(ctx),
            telemetry = Telemetry(ctx) { null },
            bugReporter = BugReporter(api, emptyMap(), FilePendingReportStore(ctx.cacheDir)),
            serverHost = "media.test",
            takesReports = { takesReports },
            subtitleLanguages = { listOf("en", "de") },
            kindsOffered = { false },
            kindsOfferedNow = { false },
            accountSettings = AccountSettings(
                api, CoroutineScope(SupervisorJob() + Dispatchers.IO), activeChanges = { 0 }, lastKnown = LastKnownInMemory(),
            ) { ActiveChoice("viewer", 0) },
        )
        compose.setContent {
            ChinoTvTheme {
                Remote()
                CompositionLocalProvider(LocalAddonReads provides reads) {
                    ShellScreen {
                        SettingsScreen(
                            viewModel = viewModel,
                            onSwitchAccount = {},
                            onProfile = {},
                            onDeleteAccount = {},
                            onChangeServer = if (changeServer) ({}) else null,
                            serverHost = "media.test",
                            onZapNav = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    /** Where [text] lies on the screen, in the TV's dp: its top and bottom,
     *  unclipped - off the screen too. */
    private fun place(text: String): Pair<Float, Float> {
        val n = compose.onNode(hasText(text)).fetchSemanticsNode()
        return n.positionInRoot.y / 2f to (n.positionInRoot.y + n.size.height) / 2f
    }

    private val clearBottom = 540f - 12f

    private fun firstControl() = compose.onAllNodes((hasText("on") or hasText("off")) and hasClickAction())[0]

    private fun downTo(label: String) {
        firstControl().performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        var downs = 0
        while (compose.onAllNodes(isFocused() and hasText(label)).fetchSemanticsNodes().isEmpty()) {
            press(Key.DirectionDown)
            assertTrue("never came down to $label", ++downs < 20)
        }
    }

    /** The texts of the group's rows, each row one node: its name, then what
     *  it adds. */
    private fun rows(): List<List<String>> =
        compose.onAllNodes(hasText("Sample addon") or hasText("requests") or hasText("Addon 1"), useUnmergedTree = false)
            .fetchSemanticsNodes().map(::texts)

    private fun texts(n: SemanticsNode): List<String> = n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private val options = RoborazziOptions(
        compareOptions = RoborazziOptions.CompareOptions(
            imageComparator = SimpleImageComparator(maxDistance = 0.02f),
            resultValidator = { it.pixelDifferences <= it.pixelCount * 0.005 },
        ),
    )

    @Test
    fun theGroupIsLastWithItsSentenceAndEachAddonByItsNameWithWhatItAdds() {
        show(ListedReads(sample))
        assertTrue(shows("addons"))
        assertTrue(shows("What the people who run this server added to the app."))
        assertEquals(
            "each addon once, in the list's order, a row each",
            listOf(listOf("Sample addon", "search · a title's page · pages"), listOf("requests", "pages")),
            rows(),
        )
        // After feedback, the page's last group.
        downTo("report a problem")
        val (_, feedbackEnd) = place("Tell the people who run this server. The app's and the device's details go with your report.")
        val (top, _) = place("addons")
        assertTrue("after feedback: $top dp below $feedbackEnd dp", top > feedbackEnd)
    }

    @Test
    fun theGroupHoldsNothingToPressAndTheFocusPassesItBy() {
        show(ListedReads(sample))
        downTo("report a problem")
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        compose.onNode(isFocused()).assert(hasText("report a problem"))
        val group = compose.onAllNodes(hasText("Sample addon") or hasText("addons") or hasText("requests"))
            .fetchSemanticsNodes()
        assertTrue("nothing of it can be pressed or focused", group.none {
            SemanticsActions.OnClick in it.config || SemanticsProperties.Focused in it.config
        })
    }

    @Test
    fun theLastControlBringsTheGroupIntoViewWithItself() {
        show(ListedReads(sample))
        downTo("report a problem")
        val (_, bottom) = place("pages")
        assertTrue("the group's last line at $bottom dp", bottom <= clearBottom + 0.5f)
        compose.onRoot().captureRoboImage("src/test/screenshots/settings_addons_group.png", roborazziOptions = options)
    }

    @Test
    fun changeServerLastBringsTheGroupIntoViewWithItself() {
        show(ListedReads(sample), takesReports = false)
        downTo("change server")
        val (_, bottom) = place("pages")
        assertTrue("the group's last line at $bottom dp", bottom <= clearBottom + 0.5f)
    }

    @Test
    fun aGroupTallerThanTheRoomIsSeenWholeByDownOnTheLastControl() {
        val many = (1..9).map { c("addon-$it", "Addon $it", "find", Slot.SearchGroup) }
        show(ListedReads(many))
        downTo("report a problem")
        val (_, before) = place("Addon 9")
        assertTrue("not in view with the last control alone: $before dp", before > clearBottom)
        press(Key.DirectionDown)
        compose.onNode(isFocused()).assert(hasText("report a problem"))
        val (_, after) = place("Addon 9")
        assertTrue("the page's end in view: $after dp", after <= 540f + 0.5f)
    }

    @Test
    fun aListThatNamesNothingHasNoGroup() {
        show(ListedReads(emptyList()))
        assertTrue(!shows("addons"))
        assertTrue(!shows("What the people who run this server added to the app."))
    }

    @Test
    fun noListAtAllHasNoGroup() {
        show(null)
        assertTrue(!shows("addons"))
    }

    @Test
    fun theGroupFollowsTheListAsItIsReadAgain() {
        val reads = ListedReads(sample)
        show(reads)
        assertTrue(shows("Sample addon"))
        // Every contribution of the sample switched off: requests alone.
        compose.runOnIdle { reads.listNow.value = ContributionsView(sample.takeLast(1), "2026-11-02T12:05:00Z", ListKnown.Answered) }
        compose.waitForIdle()
        assertTrue(!shows("Sample addon"))
        assertEquals(listOf(listOf("requests", "pages")), rows())
        // Nothing left: no group.
        compose.runOnIdle { reads.listNow.value = ContributionsView(emptyList(), "2026-11-02T12:10:00Z", ListKnown.Answered) }
        compose.waitForIdle()
        assertTrue(!shows("addons"))
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }
}

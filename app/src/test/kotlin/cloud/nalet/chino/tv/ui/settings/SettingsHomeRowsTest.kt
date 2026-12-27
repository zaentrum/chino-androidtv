package cloud.nalet.chino.tv.ui.settings

import androidx.compose.runtime.Composable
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
import androidx.compose.ui.test.SemanticsNodeInteraction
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
import cloud.nalet.chino.tv.data.api.AccountSettingsChange
import cloud.nalet.chino.tv.data.api.AccountSettingsResponse
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.HomeRowsChange
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.feedback.BugReporter
import cloud.nalet.chino.tv.feedback.FilePendingReportStore
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The home group of settings (change 16.C28 of the specification): after the
 * watchlist group, a switch for each row of home named as the row is, all on at first; the rows switched off are the account's,
 * kept by the server as home_rows_hidden next to the other settings.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class SettingsHomeRowsTest {
    @get:Rule val compose = createComposeRule()

    /** The account's settings as the server keeps them. */
    private var keptHidden: List<String> = emptyList()
    private var keptByKind = true
    private var reads = 0

    /** Holds the saves until [answerHeld]. */
    private var holdSaves = false
    private val held = mutableListOf<Continuation<Any?>>()
    private val heldChanges = mutableListOf<AccountSettingsChange>()

    private fun apply(change: HomeRowsChange): List<String> = (keptHidden + change.add).filter { it !in change.remove }.distinct()

    /** The oldest held save answered as the server keeps it. */
    private fun answerHeld() {
        waitFor { held.isNotEmpty() }
        val cont = held.removeAt(0)
        val change = heldChanges.removeAt(0)
        keptHidden = apply(change.homeRowsHidden!!)
        compose.runOnIdle { cont.resumeWith(Result.success(AccountSettingsResponse(keptByKind, keptHidden))) }
        compose.waitForIdle()
    }

    /** Every PATCH body that came in. */
    private val patches = mutableListOf<AccountSettingsChange>()
    private var saveFails: Throwable? = null

    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        when (method.name) {
            "accountSettings" -> {
                reads++
                AccountSettingsResponse(keptByKind, keptHidden)
            }
            "changeAccountSettings" -> {
                val change = args!![0] as AccountSettingsChange
                patches += change
                if (holdSaves) {
                    @Suppress("UNCHECKED_CAST")
                    held += args.last() as Continuation<Any?>
                    heldChanges += change
                    return@newProxyInstance COROUTINE_SUSPENDED
                }
                val failure = saveFails
                if (failure != null) {
                    // Answered as a suspending call fails: checked exceptions
                    // can't leave a proxy.
                    @Suppress("UNCHECKED_CAST")
                    (args.last() as Continuation<Any?>).resumeWith(Result.failure(failure))
                    return@newProxyInstance COROUTINE_SUSPENDED
                }
                change.homeRowsHidden?.let { keptHidden = apply(it) }
                change.watchlistByKind?.let { keptByKind = it }
                AccountSettingsResponse(keptByKind, keptHidden)
            }
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw IllegalStateException("not asked here")
        }
    } as ChinoApi

    private val rows = listOf(
        "continue watching", "next up", "recently added movies", "recently added shows", "top rated",
    )
    private val ids = listOf(
        "continue-watching", "next-up", "recently-added-movies", "recently-added-shows", "top-rated",
    )

    private lateinit var viewModel: SettingsViewModel

    private fun show(watchlistKinds: Boolean = true, homeRows: Boolean = true, atHome: Boolean = false) {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val settings = AccountSettings(
            api, CoroutineScope(SupervisorJob() + Dispatchers.IO), activeChanges = { 0 }, lastKnown = LastKnownInMemory(),
        ) { ActiveChoice("viewer", 0) }
        viewModel = SettingsViewModel(
            store = SettingsStore(ctx),
            telemetry = Telemetry(ctx) { null },
            bugReporter = BugReporter(api, emptyMap(), FilePendingReportStore(ctx.cacheDir)),
            serverHost = "media.test",
            takesReports = { false },
            subtitleLanguages = { listOf("en", "de") },
            kindsOffered = { watchlistKinds },
            kindsOfferedNow = { watchlistKinds },
            accountSettings = settings,
            homeRowsOffered = { homeRows },
            homeRowsOfferedNow = { homeRows },
        )
        compose.setContent {
            ChinoTvTheme {
                Remote()
                ShellScreen { SettingsScreen(viewModel = viewModel, serverHost = "media.test", onZapNav = {}, focusHomeGroup = atHome) }
            }
        }
        compose.waitForIdle()
        if (homeRows) waitFor { exists("recently added movies") && !viewModel.homeRows.value.busy }
        else compose.waitUntil(5_000) { shadowOf(android.os.Looper.getMainLooper()).idle(); !viewModel.homeRows.value.busy && !viewModel.listsByKind.value.busy }
    }

    private fun waitFor(done: () -> Boolean) = compose.waitUntil(timeoutMillis = 5_000) {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        done()
    }

    private fun exists(text: String, substring: Boolean = false) =
        compose.onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isNotEmpty()

    private fun textOf(node: SemanticsNode): String? =
        node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }

    /** The page's texts in the order it reads, geometry aside: rows below
     *  the screen's edge are not laid out. */
    private fun textsInOrder(): List<String> {
        val out = mutableListOf<String>()
        fun walk(node: SemanticsNode) {
            textOf(node)?.let { out += it }
            node.children.forEach(::walk)
        }
        walk(compose.onRoot().fetchSemanticsNode())
        return out
    }

    /** A switch's state as the tests read it: "on" or "off". */
    private fun stateOf(node: SemanticsNode): String = when (node.config[SemanticsProperties.ToggleableState]) {
        androidx.compose.ui.state.ToggleableState.On -> "on"
        else -> "off"
    }

    /** The switches of the page in its order; the last five are the home
     *  group's. */
    private fun homeSwitches(): List<SemanticsNode> =
        compose.onAllNodes(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Switch))
            .fetchSemanticsNodes()
            // By their place on the page: a focused row is drawn over the
            // others, and so comes last in the tree.
            .sortedBy { it.positionInRoot.y + it.size.height / 2 }
            .takeLast(5)

    private fun switchOf(row: String): SemanticsNodeInteraction {
        val id = homeSwitches()[rows.indexOf(row)].id
        return compose.onNode(SemanticsMatcher("the switch of $row") { it.id == id })
    }

    private fun label(row: String) = stateOf(switchOf(row).fetchSemanticsNode())

    private fun press(node: SemanticsNodeInteraction) {
        node.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun `16_C28 the home group comes after watchlist, a switch for each row named as it is, all on at first`() {
        show()
        assertTrue(exists("home rows"))
        val order = textsInOrder().filter { it == "watchlist" || it == "home rows" || it == "language" || it in rows }
        assertEquals(listOf("language", "watchlist", "home rows") + rows, order)
        // No line under the group or a switch (16.C36).
        assertTrue(!exists("Choose which rows home shows.", substring = true))
        assertTrue(!exists("Shows this row on home."))
        assertEquals(List(5) { "on" }, rows.map(::label))
    }

    @Test
    fun `16_C28 the rows the account has switched off show off, the others on`() {
        keptHidden = listOf("next-up", "top-rated")
        show()
        assertEquals(listOf("on", "off", "on", "on", "off"), rows.map(::label))
    }

    @Test
    fun `16_C28 a press saves the row's id in home_rows_hidden alone, and a press again takes it out`() {
        show()
        press(switchOf("recently added shows"))
        waitFor { patches.isNotEmpty() && !viewModel.homeRows.value.busy }
        assertEquals(
            listOf(AccountSettingsChange(homeRowsHidden = HomeRowsChange(add = listOf("recently-added-shows"), remove = emptyList()))),
            patches.toList(),
        )
        assertEquals("off", label("recently added shows"))
        press(switchOf("next up"))
        waitFor { patches.size == 2 && !viewModel.homeRows.value.busy }
        // Only the row changed, not the list.
        assertEquals(HomeRowsChange(add = listOf("next-up"), remove = emptyList()), patches.last().homeRowsHidden)
        press(switchOf("recently added shows"))
        waitFor { patches.size == 3 && !viewModel.homeRows.value.busy }
        assertEquals(HomeRowsChange(add = emptyList(), remove = listOf("recently-added-shows")), patches.last().homeRowsHidden)
        assertEquals(listOf("on", "off", "on", "on", "on"), rows.map(::label))
        // Separate movies and shows was never part of these saves.
        assertTrue(patches.all { it.watchlistByKind == null })
    }

    @Test
    fun `16_C28 a save that failed puts the switch back and says so`() {
        show()
        saveFails = java.io.IOException("the server can't be reached")
        press(switchOf("top rated"))
        waitFor { exists("Couldn't save the setting. Can't reach the server.") }
        // The switch and home go back to the choice last saved.
        assertEquals("on", label("top rated"))
        assertEquals(emptySet<String>(), viewModel.homeRows.value.hidden)
        // The banner stays until a switch is used again.
        saveFails = null
        press(switchOf("next up"))
        waitFor { patches.size == 2 && compose.onAllNodes(hasText("Couldn't save", substring = true)).fetchSemanticsNodes().isEmpty() }
        assertEquals("off", label("next up"))
    }

    @Test
    fun `16_C28 the group is there where the server doesn't fill lists by kind`() {
        keptHidden = listOf("next-up")
        show(watchlistKinds = false)
        assertTrue(!exists("watchlist"))
        assertEquals(listOf("on", "off", "on", "on", "on"), rows.map(::label))
    }

    @Test
    fun `16_C28 a switch changes at once, and a quick second change waits for the first, each sending its own row`() {
        show()
        holdSaves = true
        press(switchOf("next up"))
        press(switchOf("top rated"))
        // At once, on the page and for home.
        assertEquals(listOf("on", "off", "on", "on", "off"), rows.map(::label))
        assertEquals(setOf("next-up", "top-rated"), viewModel.homeRows.value.hidden)
        waitFor { held.size == 1 }
        Thread.sleep(200)
        // One request at a time: the second waits.
        assertEquals(1, patches.size)
        assertEquals(HomeRowsChange(listOf("next-up"), emptyList()), patches[0].homeRowsHidden)
        answerHeld()
        waitFor { held.size == 1 }
        assertEquals(HomeRowsChange(listOf("top-rated"), emptyList()), patches[1].homeRowsHidden)
        answerHeld()
        waitFor { !viewModel.homeRows.value.busy && label("top rated") == "off" }
        assertEquals(listOf("next-up", "top-rated"), keptHidden)
        assertEquals(listOf("on", "off", "on", "on", "off"), rows.map(::label))
    }

    @Test
    fun `16_C28 a change made on another device from an older copy is kept, as only the changed row is sent`() {
        show()
        // Another device hid top rated after this copy was read.
        keptHidden = listOf("top-rated")
        press(switchOf("next up"))
        waitFor { patches.isNotEmpty() && !viewModel.homeRows.value.busy }
        // The server's answer is the saved choice: both rows are hidden.
        assertEquals(listOf("on", "off", "on", "on", "off"), rows.map(::label))
    }

    @Test
    fun `16_C28 settings opened from manage home has the focus on the first switch of the home group`() {
        show(atHome = true)
        waitFor { compose.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(switchOf("continue watching").fetchSemanticsNode().id, compose.onNode(isFocused()).fetchSemanticsNode().id)
    }

    @Test
    fun `16_C28 where the server doesn't say features home_rows the group is left out, and nothing is read for it`() {
        reads = 0
        show(watchlistKinds = false, homeRows = false)
        assertTrue(!exists("home rows"))
        assertTrue(!exists("recently added movies"))
        assertEquals(0, reads)
    }

    @Test
    fun `16_C28 where only lists by kind are offered the watchlist group shows and the home group does not`() {
        show(watchlistKinds = true, homeRows = false)
        assertTrue(exists("watchlist"))
        assertTrue(!exists("home rows"))
        assertTrue(!exists("recently added movies"))
    }

    @Test
    fun `16_C28 the remote walks the switches in order, RIGHT to the next`() {
        show()
        switchOf("continue watching").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        for (row in rows.drop(1)) {
            compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
            compose.waitForIdle()
            assertEquals(switchOf(row).fetchSemanticsNode().id, compose.onNode(isFocused()).fetchSemanticsNode().id)
        }
    }

    @Test
    fun `16_C28 the rows switched off are kept on the device by account under a digest, and go with the account`() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val prefs = ctx.getSharedPreferences("home_rows_test", android.content.Context.MODE_PRIVATE)
        val onDevice = cloud.nalet.chino.tv.data.LastKnownOnDevice(prefs)
        onDevice.keepHiddenRows("parent", setOf("next-up"))
        onDevice.keepHiddenRows("child", emptySet())
        assertEquals(setOf("next-up"), onDevice.hiddenRowsOf("parent"))
        assertEquals(emptySet<String>(), onDevice.hiddenRowsOf("child"))
        assertEquals(null, onDevice.hiddenRowsOf("guest"))
        assertTrue(prefs.all.keys.toString(), prefs.all.keys.none { "parent" in it || "child" in it })
        onDevice.forget("parent")
        assertEquals(null, onDevice.hiddenRowsOf("parent"))
        assertEquals(emptySet<String>(), onDevice.hiddenRowsOf("child"))
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }
}

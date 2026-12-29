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
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.AccountSettings
import cloud.nalet.chino.tv.data.LastKnownInMemory
import cloud.nalet.chino.tv.data.SettingsStore
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.feedback.BugReporter
import cloud.nalet.chino.tv.feedback.FilePendingReportStore
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The devices group of settings (change 14.C16 of the specification): one
 * switch, Show on my other devices, on at first and kept on this TV, only
 * where the server has features.devices.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class SettingsDevicesTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw IllegalStateException("not asked here")
        }
    } as ChinoApi

    /** As a new install: nothing kept. The store is one for the whole run, so
     *  what another test chose is cleared. */
    @Before
    fun nothingKept() = runBlocking<Unit> {
        val ds = SettingsStore::class.java.getDeclaredField("ds").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (ds.get(SettingsStore(app)) as DataStore<Preferences>).edit { it.clear() }
    }

    private lateinit var viewModel: SettingsViewModel

    private fun model(offered: suspend () -> Boolean, offeredNow: Boolean) = SettingsViewModel(
        store = SettingsStore(app),
        telemetry = Telemetry(app) { null },
        bugReporter = BugReporter(api, emptyMap(), FilePendingReportStore(app.cacheDir)),
        serverHost = "media.test",
        kindsOffered = { false },
        kindsOfferedNow = { false },
        accountSettings = AccountSettings(
            api, CoroutineScope(SupervisorJob() + Dispatchers.IO), activeChanges = { 0 }, lastKnown = LastKnownInMemory(),
        ) { ActiveChoice("viewer", 0) },
        devicesOffered = offered,
        devicesOfferedNow = { offeredNow },
    )

    private fun show(offered: Boolean = true, offeredNow: Boolean = offered, answer: (suspend () -> Boolean)? = null) {
        viewModel = model(answer ?: { offered }, offeredNow)
        compose.setContent {
            ChinoTvTheme {
                Remote()
                ShellScreen { SettingsScreen(viewModel = viewModel, serverHost = "media.test", onZapNav = {}) }
            }
        }
        compose.waitForIdle()
        if (offered && answer == null) waitFor { exists(SWITCH) }
    }

    private fun waitFor(done: () -> Boolean) = compose.waitUntil(timeoutMillis = 5_000) {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        done()
    }

    private fun exists(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun textsInOrder(): List<String> {
        val out = mutableListOf<String>()
        fun walk(node: SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }?.let { out += it }
            node.children.forEach(::walk)
        }
        walk(compose.onRoot().fetchSemanticsNode())
        return out
    }

    private fun switch() = compose.onNode(hasText(SWITCH))

    private fun shownState() = switch().fetchSemanticsNode().config[SemanticsProperties.ToggleableState]

    private fun kept() = runBlocking { SettingsStore(app).shownOnDevices.first() }

    private fun press() {
        switch().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun `14_C16 the group devices has the one switch, on at first`() {
        show()
        val order = textsInOrder()
        val group = order.indexOf("devices")
        assertTrue("$order", group >= 0)
        assertEquals(SWITCH, order[group + 1])
        assertTrue("$order", order.indexOf("binge watching") < group)
        assertTrue("$order", group < order.indexOf("about"))
        assertEquals(ToggleableState.On, shownState())
    }

    @Test
    fun `14_C16 a server without devices has no such group`() {
        show(offered = false)
        assertTrue(!exists("devices"))
        assertTrue(!exists(SWITCH))
    }

    @Test
    fun `14_C16 the group comes once the server has said it has devices`() {
        val said = kotlinx.coroutines.CompletableDeferred<Boolean>()
        show(offered = true, offeredNow = false, answer = { said.await() })
        assertTrue(!exists(SWITCH))
        said.complete(true)
        waitFor { exists(SWITCH) }
        assertEquals(ToggleableState.On, shownState())
    }

    @Test
    fun `14_C16 switched off it stays off on this TV`() {
        show()
        press()
        waitFor { !kept() }
        waitFor { shownState() == ToggleableState.Off }
        // As the page finds it when it is opened again.
        val again = model({ true }, offeredNow = true)
        waitFor { again.devicesShown.value == false }
        press()
        waitFor { kept() }
        waitFor { shownState() == ToggleableState.On }
    }

    @Test
    fun `14_C16 the switch is read after the countdown and before the privacy policy`() {
        show()
        compose.onNode(hasContentDescription(COUNTDOWN)).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        switch().assertIsFocusedNode()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        assertTrue(compose.onNode(isFocused()).fetchSemanticsNode().id != switch().fetchSemanticsNode().id)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.waitForIdle()
        switch().assertIsFocusedNode()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertIsFocusedNode() =
        assertEquals(fetchSemanticsNode().id, compose.onNode(isFocused()).fetchSemanticsNode().id)

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Remote() {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
    }

    private companion object {
        const val SWITCH = "Show on my other devices"
    }
}

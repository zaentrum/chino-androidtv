package cloud.nalet.chino.tv.ui.detail

import android.os.Looper
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import cloud.nalet.chino.tv.data.WrongKey
import cloud.nalet.chino.tv.data.model.WrongState
import cloud.nalet.chino.tv.ui.library.hungUnder
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Wrong movie, wrong show, wrong episode on the title page with the remote
 * (6.C31): the menu button at the end of the title row and of an episode's
 * actions, its menu, the keys, what a screen reader is told, and whose state
 * the page shows. A 1920 × 1080 TV.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class WrongMenuScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val server = WrongServer()
    private var vm by mutableStateOf<DetailViewModel?>(null)
    private var left = 0

    private fun show(id: String) {
        val first = vm == null
        val page = server.page(id)
        vm = page
        if (first) {
            compose.setContent {
                ChinoTvTheme {
                    WrongRemote()
                    ShellScreen {
                        vm?.let { key(it) { DetailScreen(viewModel = it, onPlay = { _, _ -> }, onBack = { left++ }) } }
                    }
                }
            }
        }
        compose.waitUntil(5_000) {
            // A later page loads with no new content set: what comes back to
            // the main thread for it has to be run.
            shadowOf(Looper.getMainLooper()).idle()
            page.state.value is DetailUiState.Ready && page.account.value != null
        }
        compose.waitForIdle()
    }

    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        settle()
    }

    private fun ok() = press(Key.DirectionCenter)

    /** The remote's BACK, down and up, through the activity. */
    private fun back() {
        compose.runOnUiThread {
            compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        }
        settle()
    }

    private fun button(name: String) = compose.onNode(hasContentDescription("more for $name") and hasClickAction())

    private val anyButton = SemanticsMatcher("a menu's button") { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith("more for ") }
    }

    private fun item(text: String) = compose.onNode(hasText(text) and hasClickAction())

    private fun menu(name: String) = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "more for $name")

    private fun focus(matcher: SemanticsMatcher) {
        compose.onNode(matcher and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        settle()
    }

    private fun open(name: String) {
        focus(hasContentDescription("more for $name"))
        ok()
    }

    /** The row of the episode [title]: its one target that plays. */
    private fun row(title: String) = hasText(title) or hasAnyDescendant(hasText(title))

    private fun focusRow(title: String) {
        compose.onAllNodes(row(title) and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.RequestFocus)
        settle()
    }

    private fun focused(): List<SemanticsNode> = compose.onAllNodes(isFocused()).fetchSemanticsNodes()

    private fun described(nodes: List<SemanticsNode>): List<String> = nodes.map { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString() +
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString { it.text }
    }

    @Test
    fun `without the server's offer there is no button, on a movie, a show or an episode`() {
        server.offered = false
        show("m1")
        compose.onAllNodes(anyButton).assertCountEquals(0)
        show("s1")
        compose.onAllNodes(anyButton).assertCountEquals(0)
        focus(hasContentDescription("like"))
        press(Key.DirectionRight)
        compose.onNode(hasContentDescription("like") and hasClickAction()).assertIsFocused()
    }

    @Test
    fun `the button is the last stop of the title's row`() {
        show("m1")
        focus(hasContentDescription("like"))
        press(Key.DirectionRight)
        button("Quiet Orchard").assertIsFocused()
        press(Key.DirectionRight)
        button("Quiet Orchard").assertIsFocused()
        press(Key.DirectionLeft)
        compose.onNode(hasContentDescription("like") and hasClickAction()).assertIsFocused()
    }

    /** A movie and a show open with nothing focused, and the remote's first
     *  press puts it on play; an episode's page lands on the episode's row. */
    @Test
    fun `the page opens with the focus where it opens without the button`() {
        for ((id, opens, first) in listOf(
            Triple("m1", "", "play"),
            Triple("s1", "", "play S01E01"),
            Triple("e2", "Part 2", "Part 3"),
        )) {
            for (offered in listOf(false, true)) {
                server.offered = offered
                show(id)
                val say = "$id, ${if (offered) "with" else "without"} the button"
                assertEquals(say, offered, compose.onAllNodes(anyButton).fetchSemanticsNodes().isNotEmpty())
                val at = described(focused()).joinToString()
                if (opens.isEmpty()) assertEquals(say, "", at) else assertTrue("$say: $at", opens in at)
                press(Key.DirectionDown)
                val then = described(focused()).joinToString()
                assertTrue("$say, after the first press: $then", first in then)
            }
        }
    }

    @Test
    fun `the page does not wait for the server's word, and the button that comes late moves no focus`() {
        val answered = CompletableDeferred<Unit>()
        server.configWaits = answered
        show("m1")
        compose.onAllNodes(anyButton).assertCountEquals(0)
        focus(hasContentDescription("like"))

        answered.complete(Unit)
        settle()
        button("Quiet Orchard").assertExists()
        compose.onNode(hasContentDescription("like") and hasClickAction()).assertIsFocused()
        press(Key.DirectionRight)
        button("Quiet Orchard").assertIsFocused()
    }

    @Test
    fun `OK opens the menu on its item, presses it and the menu stays, BACK closes the menu alone`() {
        show("m1")
        open("Quiet Orchard")
        item("wrong movie").assertIsFocused()
        assertEquals("opening sends nothing", emptyList<String>(), server.presses)

        ok()
        assertEquals(listOf("PUT m1 ada"), server.presses)
        item("wrong movie · reported").assertIsFocused()

        ok()
        assertEquals(listOf("PUT m1 ada", "DELETE m1 ada"), server.presses)
        item("wrong movie").assertIsFocused()

        back()
        compose.onNode(menu("Quiet Orchard")).assertDoesNotExist()
        button("Quiet Orchard").assertIsFocused()
        assertEquals("the page is not left", 0, left)

        // Opened again it shows what was said.
        ok()
        item("wrong movie").assertIsFocused()
    }

    @Test
    fun `an OK held down presses once, and the arrows stay in the menu`() {
        show("m1")
        open("Quiet Orchard")
        compose.onRoot().performKeyInput {
            keyDown(Key.DirectionCenter)
            advanceEventTime(1_500)
            keyUp(Key.DirectionCenter)
        }
        settle()
        assertEquals(listOf("PUT m1 ada"), server.presses)
        for (arrow in listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)) {
            press(arrow)
            item("wrong movie · reported").assertIsFocused()
        }
    }

    @Test
    fun `a screen reader has the button and the menu named, and is told what the item comes to say`() {
        show("s1")
        open("Paper Station")
        compose.onNode(menu("Paper Station")).assertExists()
        item("wrong show").assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        ok()
        item("wrong show · reported").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        )
    }

    @Test
    fun `a press that doesn't arrive says not sent and is made again by the next`() {
        server.said["ada/m1"] = WrongState.Checked
        server.holds = true
        show("m1")
        open("Quiet Orchard")
        ok()
        item("wrong movie · reported").assertIsFocused()
        ok()
        assertEquals("further presses ignored", listOf("PUT m1 ada"), server.presses)
        server.refuse()
        settle()
        item("wrong movie · checked · not sent").assertIsFocused()
        ok()
        assertEquals(listOf("PUT m1 ada", "PUT m1 ada"), server.presses)
        server.answer(WrongState.Reported)
        settle()
        item("wrong movie · reported").assertIsFocused()
    }

    @Test
    fun `an episode's button is the last at its row's end`() {
        show("s1")
        focusRow("Part 1")
        // Watched, add to list's two parts, then the menu.
        repeat(4) { press(Key.DirectionRight) }
        button("S01E01").assertIsFocused()
        press(Key.DirectionRight)
        button("S01E01").assertIsFocused()
        ok()
        item("wrong episode").assertIsFocused()
        ok()
        assertEquals(listOf("PUT e1 ada"), server.presses)
        item("wrong episode · reported").assertIsFocused()
        back()
        button("S01E01").assertIsFocused()
        // The other rows and the show say nothing of it.
        open("S01E02")
        item("wrong episode").assertIsFocused()
        back()
        open("Paper Station")
        item("wrong show").assertIsFocused()
    }

    @Test
    fun `a file of several episodes has one button, for the first of them`() {
        server.said["ada/e3"] = WrongState.Corrected
        server.said["ada/e4"] = WrongState.Checked
        show("s1")
        compose.onAllNodes(hasContentDescription("more for S01E04")).assertCountEquals(0)
        open("S01E03–04")
        item("wrong episode · corrected").assertIsFocused()
        ok()
        assertEquals(listOf("PUT e3 ada"), server.presses)
    }

    @Test
    fun `a season shut and opened, and the page opened again, show the same`() {
        server.said["ada/e1"] = null
        server.refusing = 503
        show("s1")
        open("S01E01")
        ok()
        item("wrong episode · not sent").assertIsFocused()
        back()
        focus(hasText("Season 1"))
        ok()
        compose.onAllNodes(hasContentDescription("more for S01E01")).assertCountEquals(0)
        ok()
        open("S01E01")
        item("wrong episode · not sent").assertIsFocused()
        back()
        show("s1")
        open("S01E01")
        item("wrong episode · not sent").assertIsFocused()
    }

    @Test
    fun `another account starts empty, and a late answer goes to the one that pressed`() {
        server.holds = true
        show("m1")
        open("Quiet Orchard")
        ok()
        back()

        server.active = "ben"
        server.changes++
        show("m1")
        open("Quiet Orchard")
        item("wrong movie").assertIsFocused()
        server.refuse()
        settle()
        item("wrong movie").assertIsFocused()
        ok()
        assertEquals(listOf("PUT m1 ada", "PUT m1 ben"), server.presses)
        server.answer(WrongState.Reported)
        settle()
        back()

        server.active = "ada"
        server.changes++
        show("m1")
        open("Quiet Orchard")
        item("wrong movie · not sent").assertIsFocused()
    }

    @Test
    fun `the page does not wait to know who it was opened for, and takes what was read once it does`() {
        server.said["ada/m1"] = WrongState.Checked
        val known = CountDownLatch(1)
        try {
            val page = server.page("m1") {
                known.await(30, TimeUnit.SECONDS)
                "ada"
            }
            compose.waitUntil(3_000) {
                shadowOf(Looper.getMainLooper()).idle()
                page.state.value is DetailUiState.Ready
            }
            assertEquals("not known yet", null, page.account.value)

            known.countDown()
            compose.waitUntil(3_000) {
                shadowOf(Looper.getMainLooper()).idle()
                server.titles.shown.value[WrongKey("ada", "m1")]?.state == WrongState.Checked
            }
        } finally {
            known.countDown()
        }
    }

    @Test
    fun `a read after another account was chosen is not taken for the page's`() {
        show("m1")
        val page = vm!!
        server.active = "ben"
        server.changes++
        server.said["ben/m1"] = WrongState.Checked
        compose.runOnUiThread {
            page.onScreenResumed()
            page.onScreenResumed()
        }
        settle()
        open("Quiet Orchard")
        item("wrong movie").assertIsFocused()
    }

    @Test
    fun `back in front the page reads what became of the word`() {
        server.said["ada/m1"] = WrongState.Reported
        show("m1")
        open("Quiet Orchard")
        item("wrong movie · reported").assertIsFocused()
        server.said["ada/m1"] = WrongState.Checked
        compose.runOnUiThread {
            vm!!.onScreenResumed()
            vm!!.onScreenResumed()
        }
        settle()
        item("wrong movie · checked").assertIsFocused()
    }

    /** The page shown again: the first resume is the one it opened with. */
    private fun comeBack() {
        compose.runOnUiThread {
            vm!!.onScreenResumed()
            vm!!.onScreenResumed()
        }
        settle()
    }

    @Test
    fun `a no holds for the session, an ask that failed is made again`() {
        server.configFails = true
        show("s1")
        compose.onAllNodes(anyButton).assertCountEquals(0)

        server.configFails = false
        server.offered = false
        comeBack()
        assertEquals("asked again after a failure", 2, server.configAsks)

        server.offered = true
        comeBack()
        assertEquals("a no is not asked again", 2, server.configAsks)
        compose.onAllNodes(anyButton).assertCountEquals(0)
        assertEquals("without the menu the show is not read again", 1, server.itemReads.count { it == "s1" })
    }

    @Test
    fun `back on a show the page reads its word again, and nothing else of it`() {
        server.said["ada/s1"] = WrongState.Reported
        show("s1")
        server.said["ada/s1"] = WrongState.Corrected
        server.series = server.series.copy(title = "Paper Junction")
        comeBack()
        assertEquals("Paper Station", (vm!!.state.value as DetailUiState.Ready).item.title)
        open("Paper Station")
        item("wrong show · corrected").assertIsFocused()
        // Not the stale word's take back: a press reports anew.
        ok()
        assertEquals(listOf("PUT s1 ada"), server.presses)
    }

    @Test
    fun `back on a show the page reads its episodes' words again`() {
        show("s1")
        server.said["ada/e1"] = WrongState.Checked
        comeBack()
        open("S01E01")
        item("wrong episode · checked").assertIsFocused()
    }

    @Test
    fun `opened on an episode the page takes the show's word too`() {
        server.said["ada/s1"] = WrongState.Checked
        show("e2")
        open("Paper Station")
        item("wrong show · checked").assertIsFocused()
    }

    @Test
    fun `an episode on a page of its own has the button`() {
        server.showFails = true
        server.said["ada/e2"] = WrongState.Corrected
        show("e2")
        open("Part 2")
        item("wrong episode · corrected").assertIsFocused()
        ok()
        assertEquals(listOf("PUT e2 ada"), server.presses)
    }

    private fun bounds(matcher: SemanticsMatcher): Rect = compose.onNode(matcher).fetchSemanticsNode().boundsInRoot

    /** The safe area of the 1920 × 1080 screen: 96 px at the sides, 54 above
     *  and below. */
    private fun assertInSafeArea(menu: Rect) {
        assertTrue("$menu", menu.left >= 96f && menu.right <= 1824f && menu.top >= 54f && menu.bottom <= 1026f)
    }

    @Test
    fun `the title's menu hangs under its button, and BACK and a second opening place it there again`() {
        show("m1")
        open("Quiet Orchard")
        val at = bounds(menu("Quiet Orchard"))
        val under = bounds(hasContentDescription("more for Quiet Orchard") and hasClickAction())
        assertInSafeArea(at)
        assertTrue("$at under $under", at.top >= under.bottom && at.top - under.bottom <= 8f)
        assertEquals("right edges", under.right, at.right, 1f)
    }

    @Test
    fun `at the screen's foot and side the longest item is moved in, and not cut`() {
        server.said["ada/e6"] = WrongState.Reported
        server.refusing = 503
        show("s1")
        open("S01E06")
        ok()
        val row = bounds(hasText("wrong episode · reported · not sent") and hasClickAction())
        val at = bounds(menu("S01E06"))
        val button = bounds(hasContentDescription("more for S01E06") and hasClickAction())
        assertInSafeArea(at)
        assertTrue("$row in $at", row.left >= at.left && row.right <= at.right)
        assertTrue("$at beside $button", at.bottom <= button.top || at.top >= button.bottom)
    }

    @Test
    fun `where a menu hangs`() {
        val screen = IntSize(1000, 600)
        val margin = IntOffset(50, 30)
        fun at(button: Rect) = hungUnder(button, IntSize(300, 100), screen, margin, 4)
        // Under the button, right edges together.
        assertEquals(IntOffset(140, 144), at(Rect(400f, 100f, 440f, 140f)))
        // No room to its left: left edges together.
        assertEquals(IntOffset(100, 144), at(Rect(100f, 100f, 140f, 140f)))
        // Past the side: moved in.
        assertEquals(IntOffset(650, 144), at(Rect(950f, 100f, 990f, 140f)))
        // The foot near: still under it, closer.
        assertEquals(IntOffset(140, 470), at(Rect(400f, 430f, 440f, 468f)))
        // No room under it: above.
        assertEquals(IntOffset(140, 396), at(Rect(400f, 500f, 440f, 540f)))
        // None above either: inside the screen all the same.
        assertEquals(
            IntOffset(140, 30),
            hungUnder(Rect(400f, 40f, 440f, 580f), IntSize(300, 100), screen, margin, 4),
        )
    }
}

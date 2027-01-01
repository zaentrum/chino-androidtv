package cloud.nalet.chino.tv.ui.addons

import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.addons.ACTION_TIMEOUT_MS
import cloud.nalet.chino.tv.data.addons.ActionOutcome
import cloud.nalet.chino.tv.data.addons.AddonRoute
import cloud.nalet.chino.tv.data.addons.ContentAction
import cloud.nalet.chino.tv.data.addons.ContentRead
import cloud.nalet.chino.tv.data.addons.Contribution
import cloud.nalet.chino.tv.data.addons.ContributionContent
import cloud.nalet.chino.tv.data.addons.HandClock
import cloud.nalet.chino.tv.data.addons.Leads
import cloud.nalet.chino.tv.data.addons.Slot
import cloud.nalet.chino.tv.data.addons.TOAST_MS
import cloud.nalet.chino.tv.data.addons.Template
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import com.dropbox.differ.SimpleImageComparator
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 19.C16, 19.7: an addon's actions on a TV - a page for one thing's buttons
 * and a list row's actions on a held OK. The question first where the addon
 * declares one, its focus on **cancel**, BACK or cancel sending nothing; a
 * button that rests while it is sent; the toast and the content read again
 * once the addon took it; the warning banner, no toast, where it failed;
 * the focus back on the row or the button once the menu or the question
 * goes, and on the page's first where the content read again took away what
 * had it. Nothing settles once another account is active or the page went.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class AddonActionsScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val clock = HandClock()

    private val asked = Contribution("requests", "requests", "requests", Slot.Page, Template.List, "requests", "list-video")
    private val title = Contribution("requests", "requests", "title", Slot.Detail, Template.Detail, "", "")

    private val list = ContentRead.Answered(ContributionContent.ListOf(ITEMS, ""))
    private val wingIt = ContentRead.Answered(ContributionContent.OneThing(WING_IT))

    /** What the page's reads answer, read by read: the last answer again
     *  once the test gave no more. */
    private val answers = mutableListOf<ContentRead>()
    private fun answerNext(c: Contribution): ContentRead =
        answers.removeFirstOrNull() ?: if (c.key == "title") wingIt else list

    private val stack = mutableStateListOf<Any>()

    private fun page(c: Contribution, values: Map<String, String> = emptyMap()) = Leads.Page(AddonRoute(c.addon, c.key, values))

    private fun show(reads: ListedReads, start: Any) {
        stack += start
        compose.setContent {
            val context = LocalContext.current
            val pictures = remember(context) { paintedPictures(context) }
            @Suppress("DEPRECATION")
            CompositionLocalProvider(
                LocalAddonPictures provides pictures,
                coil.compose.LocalImageLoader provides pictures,
                LocalAddonReads provides reads,
                LocalAddonNow provides { PAGES_NOW },
                LocalAddonGo provides RecordedGo(pages = true) { leads -> stack += leads },
                LocalPageTimers provides clock,
            ) {
                ChinoTvTheme {
                    RemoteInput()
                    val holder = rememberSaveableStateHolder()
                    ShellScreen {
                        when (val at = stack.lastOrNull()) {
                            is Leads.Page -> holder.SaveableStateProvider("${stack.lastIndex} ${at.route}") {
                                AddonPageScreen(at.route, FrameNav(), activeAccount = null, onBack = { stack.removeAt(stack.lastIndex) })
                            }
                            else -> Text("elsewhere", modifier = Modifier.focusable())
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun reads(): ListedReads = ListedReads(listOf(asked, title)) { c, _ -> answerNext(c) }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    /** OK held for a second, as a remote holds it: long enough for a held
     *  OK, then its key repeated to whatever has the focus by then. */
    private fun holdOk() {
        compose.onRoot().performKeyInput { keyDown(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onRoot().performKeyInput {
            advanceEventTime(1_000)
            keyUp(Key.DirectionCenter)
        }
        compose.waitForIdle()
    }

    private fun pressBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun advance(ms: Long) {
        compose.runOnIdle { clock.advance(ms) }
        compose.waitForIdle()
    }

    private fun focused(): String {
        val node = compose.onNode(isFocused(), useUnmergedTree = true).fetchSemanticsNode()
        val out = mutableListOf<String>()
        fun collect(n: SemanticsNode) {
            n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.forEach { out += it.text }
            n.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.forEach { out += it }
            n.children.forEach { collect(it) }
        }
        collect(node)
        return out.joinToString(" | ")
    }

    private fun assertFocusOn(what: String, says: String) {
        val now = focused()
        assertTrue("$what: the focus is on \"$now\", not $says", now.contains(says))
    }

    private fun shows(text: String): Boolean = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** Whether a toast, or the banner, says [text] now: they are read as
     *  their regions say them. */
    private fun says(text: String): Boolean = said().any { it == text || it == "warning: $text" }

    /** What the polite live regions say now, each that says something. */
    private fun said(): List<String> = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        .fetchSemanticsNodes().flatMap { it.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() } }

    private fun menuNamed(name: String): Boolean =
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, name)).fetchSemanticsNodes().isNotEmpty()

    /** The sends wait for the test: [release] completes the one waiting. */
    private fun ListedReads.held(): MutableList<CompletableDeferred<ActionOutcome>> {
        val waiting = mutableListOf<CompletableDeferred<ActionOutcome>>()
        acting = { CompletableDeferred<ActionOutcome>().also { synchronized(waiting) { waiting += it } }.await() }
        return waiting
    }

    private fun release(waiting: MutableList<CompletableDeferred<ActionOutcome>>, outcome: ActionOutcome) {
        compose.runOnIdle { synchronized(waiting) { waiting.removeAt(0) }.complete(outcome) }
        compose.waitForIdle()
    }

    private val options = RoborazziOptions(
        compareOptions = RoborazziOptions.CompareOptions(
            imageComparator = SimpleImageComparator(maxDistance = 0.02f),
            resultValidator = { it.pixelDifferences <= it.pixelCount * 0.005 },
        ),
    )

    // ─── a page for one thing ───────────────────────────────────────────────

    @Test
    fun aButtonRestsWhileItsActionIsSentThenItsToastShowsAndThePageIsReadAgain() {
        val reads = reads()
        val waiting = reads.held()
        show(reads, page(title, mapOf("item" to "wing-it")))
        assertFocusOn("the page's first action", "request")
        val readsBefore = reads.asked.size
        press(Key.DirectionCenter)
        assertEquals(listOf("title request"), reads.acted.toList())
        // It rests: a second press sends nothing, and it keeps the focus.
        press(Key.DirectionCenter)
        assertEquals(1, reads.acted.size)
        assertFocusOn("while it is sent", "request")
        release(waiting, ActionOutcome.Done("Asked for Wing It!"))
        assertTrue("the toast", says("Asked for Wing It!"))
        assertTrue("heard politely", said().contains("Asked for Wing It!"))
        assertEquals("read again", readsBefore + 1, reads.asked.size)
        // It goes by itself after five seconds.
        advance(TOAST_MS - 1)
        assertTrue(says("Asked for Wing It!"))
        advance(1)
        assertTrue(!says("Asked for Wing It!"))
        // Taken, the button sends again.
        press(Key.DirectionCenter)
        assertEquals(2, reads.acted.size)
    }

    @Test
    fun aButtonRestingShowsTheSpinnerBeforeItsLabelDimmed() {
        val reads = reads()
        val waiting = reads.held()
        show(reads, page(title, mapOf("item" to "wing-it")))
        press(Key.DirectionCenter)
        compose.onNode(isFocused()).captureRoboImage("src/test/screenshots/addons_action_resting_focused.png", roborazziOptions = options)
        release(waiting, ActionOutcome.Done("Asked for Wing It!"))
    }

    @Test
    fun theQuestionAsksFirstWithItsFocusOnCancelAndCancelOrBackSendNothing() {
        val reads = reads()
        show(reads, page(title, mapOf("item" to "wing-it")))
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        assertFocusOn("the third action", "remove")
        press(Key.DirectionCenter)
        assertTrue("the question, titled with the action's label", menuNamed("remove"))
        assertTrue(shows("Remove Wing It! from the requests?"))
        assertFocusOn("the question", "cancel")
        compose.onRoot().captureRoboImage("src/test/screenshots/addons_question_focused.png", roborazziOptions = options)
        // The focus stays in the dialog.
        press(Key.DirectionLeft)
        press(Key.DirectionUp)
        press(Key.DirectionDown)
        assertFocusOn("in the dialog", "cancel")
        press(Key.DirectionCenter)
        assertTrue(reads.acted.isEmpty())
        assertTrue("the question went", !menuNamed("remove"))
        assertFocusOn("back on the button that asked", "remove")
        press(Key.DirectionCenter)
        assertFocusOn("the question again", "cancel")
        pressBack()
        assertTrue(reads.acted.isEmpty())
        assertTrue("BACK closed the question, and the page stays", !menuNamed("remove") && stack.size == 1)
        assertFocusOn("back on the button that asked", "remove")
    }

    @Test
    fun theQuestionsConfirmingButtonSendsTheActionAndTheFocusComesBackToItsButton() {
        val reads = reads()
        show(reads, page(title, mapOf("item" to "wing-it")))
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        press(Key.DirectionRight)
        assertFocusOn("the confirming button, after cancel", "remove")
        press(Key.DirectionCenter)
        assertEquals(listOf("title remove"), reads.acted.toList())
        assertTrue(!menuNamed("remove"))
        assertFocusOn("back on the button", "remove")
    }

    @Test
    fun anActionThatFailedShowsTheBannerAndNoToastUntilAnActionWorks() {
        val reads = reads()
        val waiting = reads.held()
        show(reads, page(title, mapOf("item" to "wing-it")))
        val readsBefore = reads.asked.size
        press(Key.DirectionCenter)
        release(waiting, ActionOutcome.Failed(refused = true, status = 409))
        assertTrue(says("That didn't work: requests refused it."))
        assertTrue(said().contains("warning: That didn't work: requests refused it."))
        assertEquals("nothing on the page changes", readsBefore, reads.asked.size)
        assertFocusOn("the button keeps the focus", "request")
        compose.onRoot().captureRoboImage("src/test/screenshots/addons_action_failed_focused.png", roborazziOptions = options)
        press(Key.DirectionCenter)
        release(waiting, ActionOutcome.Failed(refused = false, status = 502))
        assertTrue("new words are heard at once", says("That didn't work: requests didn't answer."))
        assertTrue(!says("That didn't work: requests refused it."))
        // The same failure again is heard again: the region is empty a moment.
        press(Key.DirectionCenter)
        release(waiting, ActionOutcome.Failed(refused = false, status = 502))
        assertTrue("empty a moment", !says("That didn't work: requests didn't answer."))
        compose.mainClock.advanceTimeBy(SAID_AGAIN_AFTER_MS)
        compose.waitForIdle()
        assertTrue("then heard again", says("That didn't work: requests didn't answer."))
        press(Key.DirectionCenter)
        release(waiting, ActionOutcome.Done("Asked for Wing It!"))
        assertTrue("an action that works takes the banner away", !says("That didn't work: requests didn't answer."))
        assertTrue(says("Asked for Wing It!"))
    }

    @Test
    fun anActionNothingAnswersFor15SecondsFailedAndItsButtonSendsAgain() {
        val reads = reads()
        reads.acting = { awaitCancellation() }
        show(reads, page(title, mapOf("item" to "wing-it")))
        press(Key.DirectionCenter)
        advance(ACTION_TIMEOUT_MS - 1)
        assertTrue(!says("That didn't work: requests didn't answer."))
        press(Key.DirectionCenter)
        assertEquals("it still rests", 1, reads.acted.size)
        advance(1)
        assertTrue(says("That didn't work: requests didn't answer."))
        press(Key.DirectionCenter)
        assertEquals(2, reads.acted.size)
    }

    @Test
    fun anActionWhoseContributionIsGoneAsksForTheListAgain() {
        val reads = reads()
        reads.acting = { ActionOutcome.Failed(refused = true, status = 404) }
        show(reads, page(title, mapOf("item" to "wing-it")))
        press(Key.DirectionCenter)
        assertTrue(says("That didn't work: requests refused it."))
        assertEquals(1, reads.listAskedAgain)
    }

    @Test
    fun whatAnActionComesToOnceAnotherAccountIsActiveSettlesNothing() {
        val reads = reads()
        val waiting = reads.held()
        show(reads, page(title, mapOf("item" to "wing-it")))
        val readsBefore = reads.asked.size
        press(Key.DirectionCenter)
        reads.who = "someone else"
        release(waiting, ActionOutcome.Done("Asked for Wing It!"))
        assertTrue(!says("Asked for Wing It!"))
        assertEquals(readsBefore, reads.asked.size)
    }

    @Test
    fun whatAnActionComesToOnceThePageWentSettlesNothing() {
        val reads = reads()
        val waiting = reads.held()
        show(reads, page(title, mapOf("item" to "wing-it")))
        press(Key.DirectionCenter)
        compose.runOnIdle { stack += "elsewhere" }
        compose.waitForIdle()
        release(waiting, ActionOutcome.Done("Asked for Wing It!"))
        assertTrue(!says("Asked for Wing It!"))
    }

    @Test
    fun aContributionFoundGoneOnceThePageWentAsksForTheListNoMore() {
        val reads = reads()
        val waiting = reads.held()
        show(reads, page(title, mapOf("item" to "wing-it")))
        press(Key.DirectionCenter)
        compose.runOnIdle { stack += "elsewhere" }
        compose.waitForIdle()
        release(waiting, ActionOutcome.Failed(refused = true, status = 404))
        assertEquals("what it came to settles nothing", 0, reads.listAskedAgain)
    }

    @Test
    fun theQuestionConfirmsWithTheDangerButtonWhereTheAddonMarksTheActionSoElseTheEmphasizedOne() {
        val later = WING_IT.actions[1].copy(confirm = "Ask for Wing It! later?")
        answers += ContentRead.Answered(ContributionContent.OneThing(WING_IT.copy(actions = listOf(REQUEST, later, WING_IT.actions[2]))))
        val reads = reads()
        show(reads, page(title, mapOf("item" to "wing-it")))
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        assertTrue(menuNamed("remove"))
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "remove"))
            .captureRoboImage("src/test/screenshots/addons_question_danger.png", roborazziOptions = options)
        pressBack()
        press(Key.DirectionLeft)
        press(Key.DirectionCenter)
        assertTrue(menuNamed("later"))
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "later"))
            .captureRoboImage("src/test/screenshots/addons_question_emphasized.png", roborazziOptions = options)
    }

    @Test
    fun aReadAgainThatTakesAwayTheButtonFocusedGivesTheFocusToThePagesFirst() {
        val reads = reads()
        show(reads, page(title, mapOf("item" to "wing-it")))
        // Taken, the page read again has "request" alone, a status in the
        // place of "later" and "remove".
        answers += ContentRead.Answered(ContributionContent.OneThing(WING_IT.copy(actions = WING_IT.actions.take(1))))
        press(Key.DirectionRight)
        assertFocusOn("later", "later")
        press(Key.DirectionCenter)
        assertEquals(listOf("title later"), reads.acted.toList())
        assertTrue(!shows("later"))
        assertFocusOn("the page's first", "request")
    }

    // ─── a list's row ───────────────────────────────────────────────────────

    @Test
    fun aHeldOkOnARowOpensItsActionsAndAPickSendsItWithTheFocusBackOnTheRow() {
        val reads = reads()
        show(reads, page(asked))
        assertFocusOn("the list's first row", "Wing It!")
        holdOk()
        assertTrue("the row's actions, named for it", menuNamed("actions for Wing It!"))
        assertFocusOn("the first action", "approve")
        assertTrue("a held OK picks nothing", reads.acted.isEmpty())
        compose.onRoot().captureRoboImage("src/test/screenshots/addons_row_actions_focused.png", roborazziOptions = options)
        press(Key.DirectionDown)
        assertFocusOn("DOWN", "decline")
        press(Key.DirectionCenter)
        assertEquals(listOf("requests decline"), reads.acted.toList())
        assertTrue(!menuNamed("actions for Wing It!"))
        assertFocusOn("back on the row", "Wing It!")
    }

    @Test
    fun aRowsActionThatFailedShowsTheBannerAtTheHeadOfTheList() {
        val reads = reads()
        reads.acting = { ActionOutcome.Failed(refused = true, status = 409) }
        show(reads, page(asked))
        holdOk()
        press(Key.DirectionCenter)
        assertEquals(listOf("requests approve"), reads.acted.toList())
        assertTrue(says("That didn't work: requests refused it."))
        val banner = compose.onNodeWithText("That didn't work: requests refused it.", substring = true, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val row = compose.onNodeWithText("Wing It!", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("the banner $banner over the list's first row $row", banner.bottom <= row.top)
        assertFocusOn("back on the row", "Wing It!")
    }

    @Test
    fun aShortOkOnARowThatLeadsNowhereOpensItsActions() {
        val reads = reads()
        show(reads, page(asked))
        repeat(3) { press(Key.DirectionDown) }
        assertFocusOn("the last row, which leads nowhere", "Hero")
        press(Key.DirectionCenter)
        assertTrue("its actions, as on a held OK", menuNamed("actions for Hero"))
        assertFocusOn("the first action", "ask again")
        assertTrue(reads.acted.isEmpty())
        press(Key.DirectionCenter)
        assertEquals(listOf("requests ask-again"), reads.acted.toList())
        assertFocusOn("back on the row", "Hero")
        // A row that leads somewhere still opens it on a short OK.
        repeat(3) { press(Key.DirectionUp) }
        assertFocusOn("the first row", "Wing It!")
        press(Key.DirectionCenter)
        assertEquals("its title opened, no actions", Leads.Title("wing-it"), stack.last())
    }

    @Test
    fun backClosesARowsActionsWithTheFocusBackOnTheRow() {
        val reads = reads()
        show(reads, page(asked))
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        assertFocusOn("the last row", "Hero")
        holdOk()
        assertTrue(menuNamed("actions for Hero"))
        pressBack()
        assertTrue(!menuNamed("actions for Hero"))
        assertTrue(reads.acted.isEmpty())
        assertEquals("the page stays", 1, stack.size)
        assertFocusOn("back on the row", "Hero")
    }

    @Test
    fun aRowWhoseActionIsSentOpensNoActionsUntilItCame() {
        val reads = reads()
        val waiting = reads.held()
        show(reads, page(asked))
        holdOk()
        press(Key.DirectionCenter)
        assertEquals(listOf("requests approve"), reads.acted.toList())
        holdOk()
        assertTrue("its actions rest", !menuNamed("actions for Wing It!"))
        assertFocusOn("the row keeps the focus", "Wing It!")
        release(waiting, ActionOutcome.Done(""))
        holdOk()
        assertTrue(menuNamed("actions for Wing It!"))
    }

    @Test
    fun aRowsActionWithAQuestionAsksFirstAndTheFocusComesBackToTheRow() {
        val ask = ITEMS[3].copy(actions = listOf(ContentAction("ask-again", "ask again", emptyMap(), danger = false, confirm = "Ask for Hero again?")))
        answers += ContentRead.Answered(ContributionContent.ListOf(ITEMS.take(3) + ask, ""))
        val reads = reads()
        show(reads, page(asked))
        repeat(3) { press(Key.DirectionDown) }
        holdOk()
        press(Key.DirectionCenter)
        assertTrue("the question", menuNamed("ask again"))
        assertFocusOn("the question", "cancel")
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        assertEquals(listOf("requests ask-again"), reads.acted.toList())
        assertFocusOn("back on the row", "Hero")
    }

    @Test
    fun aReadAgainThatTakesAwayTheLastRowFocusedGivesTheFocusToTheListsFirst() {
        val reads = reads()
        show(reads, page(asked))
        repeat(3) { press(Key.DirectionDown) }
        assertFocusOn("the last row", "Hero")
        answers += ContentRead.Answered(ContributionContent.ListOf(ITEMS.take(3), ""))
        holdOk()
        press(Key.DirectionCenter)
        assertEquals(listOf("requests ask-again"), reads.acted.toList())
        assertTrue(!shows("Hero"))
        assertFocusOn("the list's first", "Wing It!")
    }
}

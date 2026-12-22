package cloud.nalet.chino.tv.ui.addons

import androidx.compose.foundation.focusable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.SlotButton
import cloud.nalet.chino.tv.data.SlotKind
import cloud.nalet.chino.tv.data.addons.ContentOpen
import cloud.nalet.chino.tv.data.addons.ContentRead
import cloud.nalet.chino.tv.data.addons.ContributionContent
import cloud.nalet.chino.tv.data.addons.HandClock
import cloud.nalet.chino.tv.data.addons.Leads
import cloud.nalet.chino.tv.data.addons.Slot
import cloud.nalet.chino.tv.data.addons.Template
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.ui.search.SearchContent
import cloud.nalet.chino.tv.ui.search.SearchUiState
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import com.dropbox.differ.SimpleImageComparator
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 19.C16, 19.5.1: an addon's group in search on a TV (figure 19.3). It is
 * asked with the library's words a quarter of a second after the last key,
 * from the second character on; it stands under the library's titles, or
 * under "no results" before an addon's buttons; the focus moves down into
 * it and the results scroll with it; it is left out with its heading where
 * it holds nothing, failed or wasn't answered within 3 seconds; a screen
 * reader hears it after the library's search; OK on a card opens a library
 * title's page, and back gives the focus to the card again.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class SearchGroupsScreenTest {
    @get:Rule val compose = createComposeRule()

    private val group = contribution(Template.Cards, Slot.SearchGroup, "not-in-library", "not in the library")
    private val heading = "requests · not in the library"
    private val clock = HandClock()

    // What the screen shows, as the screen's state has it.
    private var query by mutableStateOf("ee")
    private var state by mutableStateOf<SearchUiState>(SearchUiState.Searching)
    private var doneFor by mutableStateOf<String?>(null)
    private var slot by mutableStateOf<List<SlotButton>>(emptyList())

    /** What a card opened, on top of the screen; null for the screen. */
    private var opened by mutableStateOf<String?>(null)

    /** The navigation keeps the screen drawn a while after a card opened
     *  something, as its transition runs: what was opened goes over it only
     *  once the test says so. */
    private var lingers = false
    private val go = RecordedGo { leads -> if (!lingers) opened = (leads as Leads.Title).id }

    private fun library(vararg titles: String) = SearchUiState.Results(
        items = titles.mapIndexed { i, t -> Item(id = "i$i", title = t, year = 2010 + i) },
        people = emptyList(),
        baseUrl = "https://server.test/api",
        streamToken = "t",
    )

    private val cards = ContentRead.Answered(ContributionContent.Cards(TRENDING))

    private fun show(reads: ListedReads) {
        compose.setContent {
            val context = LocalContext.current
            val pictures = remember(context) { paintedPictures(context) }
            @Suppress("DEPRECATION")
            CompositionLocalProvider(
                LocalAddonPictures provides pictures,
                // The library's posters fail at once, every time.
                coil.compose.LocalImageLoader provides pictures,
                LocalAddonReads provides reads,
                LocalAddonGo provides go,
            ) {
                ChinoTvTheme {
                    RemoteInput()
                    // The screen as the navigation keeps it: its saved state
                    // kept while what a card opened is on top.
                    val holder = rememberSaveableStateHolder()
                    ShellScreen {
                    if (opened == null) {
                        holder.SaveableStateProvider("search") {
                            SearchContent(
                                query = query,
                                state = state,
                                emptySlot = slot,
                                slotActionStates = emptyMap(),
                                onQueryChange = {},
                                onSlotAction = {},
                                onItemSelected = { opened = it },
                                onZapNav = {},
                                libraryDoneFor = doneFor,
                                groupTimers = clock,
                            )
                        }
                    } else {
                        Text("what the card opened", modifier = Modifier.focusable())
                    }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    /** The clock [ms] on, on the screen's thread. */
    private fun advance(ms: Long) {
        compose.runOnIdle { clock.advance(ms) }
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    /** What the item focused says: "the field", or its texts and its
     *  description. */
    private fun focused(): String {
        val node = compose.onNode(isFocused(), useUnmergedTree = true).fetchSemanticsNode()
        if (node.config.contains(SemanticsProperties.EditableText)) return "the field"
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

    private fun headings() = compose.onAllNodesWithText(heading).fetchSemanticsNodes().size

    /** What the polite live region says; "" for nothing. */
    private fun said(): String = compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        .fetchSemanticsNode().config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString()

    @Test
    fun theGroupStandsUnderTheLibrarysTitlesAndTheFocusMovesDownIntoIt() {
        state = library("Tears of Steel", "Coffee Run", "Pioneer One")
        show(ListedReads(listOf(group)) { _, _ -> cards })
        advance(250)
        val headingTop = compose.onNodeWithText(heading).fetchSemanticsNode().boundsInRoot.top
        val titlesBottom = compose.onAllNodesWithText("Pioneer One", useUnmergedTree = true).fetchSemanticsNodes().maxOf { it.boundsInRoot.bottom }
        assertTrue("the group (top $headingTop) is not under the titles (bottom $titlesBottom)", headingTop >= titlesBottom)
        compose.onNode(hasSetTextAction()).assertExists()
        assertEquals("the field", focused())
        press(Key.DirectionDown)
        assertFocusOn("DOWN from the field", "Tears of Steel")
        press(Key.DirectionDown)
        assertFocusOn("DOWN from the library's titles", "Monkaa")
        // The results scrolled with the focus: the card is on the screen.
        val card = compose.onNode(isFocused()).fetchSemanticsNode().boundsInRoot
        assertTrue("the card focused (bottom ${card.bottom}) is below the screen", card.bottom <= compose.onRoot().fetchSemanticsNode().boundsInRoot.bottom)
        press(Key.DirectionRight)
        assertFocusOn("RIGHT along the group", "Sintel")
        compose.onRoot().captureRoboImage("src/test/screenshots/addons_search_group_focused.png", roborazziOptions = options)
        // UP goes back to the library's titles.
        press(Key.DirectionUp)
        val now = focused()
        assertTrue("UP from the group: the focus is on \"$now\", not a title", listOf("Tears of Steel", "Coffee Run", "Pioneer One").any { now.contains(it) })
    }

    @Test
    fun theLibrarysResultsComingWhileACardOfTheGroupHasTheFocusLeaveItOnThatCard() {
        // The group answered first, under "Searching…".
        show(ListedReads(listOf(group)) { _, _ -> cards })
        advance(250)
        compose.onNodeWithText(heading).assertExists()
        press(Key.DirectionDown)
        assertFocusOn("DOWN from the field", "Monkaa")
        press(Key.DirectionRight)
        assertFocusOn("RIGHT along the group", "Sintel")
        // The library answers: the message goes, and the group stands after
        // its titles.
        compose.runOnIdle { state = library("Tears of Steel", "Coffee Run", "Pioneer One") }
        compose.waitForIdle()
        assertFocusOn("the library's results came", "Sintel")
        val card = compose.onNode(isFocused()).fetchSemanticsNode().boundsInRoot
        val titlesBottom = compose.onAllNodesWithText("Pioneer One", useUnmergedTree = true).fetchSemanticsNodes().maxOf { it.boundsInRoot.bottom }
        assertTrue("the card focused (top ${card.top}) is not the group's after the titles (bottom $titlesBottom)", card.top >= titlesBottom)
    }

    @Test
    fun theLibrarysResultsComingWhileACardFarAlongTheGroupHasTheFocusScrollTheGroupToIt() {
        val many = (1..12).map { card("Card $it", "", null) }
        show(ListedReads(listOf(group)) { _, _ -> ContentRead.Answered(ContributionContent.Cards(many)) })
        advance(250)
        press(Key.DirectionDown)
        assertFocusOn("DOWN from the field", "Card 1")
        repeat(10) { press(Key.DirectionRight) }
        assertFocusOn("RIGHT along the group", "Card 11")
        compose.runOnIdle { state = library("Tears of Steel", "Coffee Run", "Pioneer One") }
        compose.waitForIdle()
        assertFocusOn("the library's results came", "Card 11")
    }

    @Test
    fun theLibrarysResultsForOtherWordsComingAsTheCardGoesGiveTheFocusToTheFirstResult() {
        show(ListedReads(listOf(group)) { _, _ -> cards })
        advance(250)
        press(Key.DirectionDown)
        assertFocusOn("DOWN from the field", "Monkaa")
        // Other words drop the group at once, the library answering for them.
        compose.runOnIdle {
            query = "eel"
            state = library("Tears of Steel", "Coffee Run")
        }
        compose.waitForIdle()
        assertFocusOn("the card gone", "Tears of Steel")
    }

    @Test
    fun theLibrarysResultsForOtherWordsComingAsTheCardGoesWithNoTitleGiveTheFocusToTheField() {
        show(ListedReads(listOf(group)) { _, _ -> cards })
        advance(250)
        press(Key.DirectionDown)
        assertFocusOn("DOWN from the field", "Monkaa")
        compose.runOnIdle {
            query = "eel"
            state = library()
        }
        compose.waitForIdle()
        assertEquals("the card gone, no result to take it", "the field", focused())
    }

    @Test
    fun theLibrarysResultsComingWhileTheFieldHasTheFocusLeaveItThere() {
        show(ListedReads(listOf(group)) { _, _ -> cards })
        advance(250)
        compose.onNodeWithText(heading).assertExists()
        assertEquals("the field", focused())
        // Into the group and back up: the field has it again.
        press(Key.DirectionDown)
        assertFocusOn("DOWN from the field", "Monkaa")
        press(Key.DirectionUp)
        assertEquals("the field", focused())
        compose.runOnIdle { state = library("Tears of Steel", "Coffee Run", "Pioneer One") }
        compose.waitForIdle()
        assertEquals("the field", focused())
    }

    @Test
    fun theGroupIsAskedAQuarterSecondAfterTheLastKeyFromTheSecondCharacter() {
        query = "e"
        val reads = ListedReads(listOf(group)) { _, _ -> cards }
        show(reads)
        advance(1_000)
        assertEquals("one character asks nothing", emptyList<String>(), reads.asked.toList())
        query = "ee"
        compose.waitForIdle()
        advance(249)
        assertEquals("nothing is asked before a quarter of a second", emptyList<String>(), reads.asked.toList())
        advance(1)
        assertEquals(listOf("not-in-library ee"), reads.asked.toList())
        assertEquals(1, headings())
        // Other words drop the group of the words before at once.
        query = "eel"
        compose.waitForIdle()
        assertEquals("the group of other words still shows", 0, headings())
        advance(250)
        assertEquals(listOf("not-in-library ee", "not-in-library eel"), reads.asked.toList())
        assertEquals(1, headings())
        // The words without the spaces around them, the first 200 characters.
        query = "  " + "x".repeat(240) + "  "
        compose.waitForIdle()
        advance(250)
        assertEquals("not-in-library " + "x".repeat(200), reads.asked.last())
    }

    @Test
    fun aGroupThatHoldsNothingFailedOrWasNotAnsweredWithinThreeSecondsIsLeftOutWithItsHeading() {
        val other = contribution(Template.Cards, Slot.SearchGroup, "elsewhere", "elsewhere")
        val reads = ListedReads(listOf(group, other)) { c, _ ->
            if (c.key == "not-in-library") ContentRead.Answered(ContributionContent.Cards(emptyList())) else null
        }
        state = library("Tears of Steel")
        show(reads)
        advance(250)
        assertEquals("a group with nothing in it", 0, headings())
        // Asked at a quarter of a second: its 3 seconds run from there.
        advance(2_999)
        assertEquals(0, compose.onAllNodesWithText("requests · elsewhere").fetchSemanticsNodes().size)
        advance(1)
        // Answered after its 3 seconds: left out all the same.
        compose.runOnIdle { reads.answer("elsewhere ee", cards) }
        compose.waitForIdle()
        assertEquals("a group not answered within 3 seconds", 0, compose.onAllNodesWithText("requests · elsewhere").fetchSemanticsNodes().size)
    }

    @Test
    fun aGroupThatFailedIsLeftOutWithItsHeading() {
        state = library("Tears of Steel")
        val failing = ListedReads(listOf(group)) { _, _ -> ContentRead.Failed(502) }
        show(failing)
        advance(250)
        assertEquals(listOf("not-in-library ee"), failing.asked.toList())
        assertEquals("a group that failed", 0, headings())
    }

    @Test
    fun aScreenReaderHearsTheGroupOnceTheLibrarysSearchIsDone() {
        state = SearchUiState.Searching
        show(ListedReads(listOf(group)) { _, _ -> cards })
        advance(250)
        assertEquals(1, headings())
        assertEquals("nothing is said while the library searches", "", said())
        state = library("Tears of Steel")
        doneFor = "ee"
        compose.waitForIdle()
        assertEquals("requests · not in the library, 6 results", said())
        // Other words: nothing said until the library is done with them.
        query = "eel"
        doneFor = null
        compose.waitForIdle()
        assertEquals("", said())
    }

    @Test
    fun whereTheLibraryFoundNothingTheGroupStandsUnderNoResultsBeforeTheButtons() {
        state = SearchUiState.NoMatches
        doneFor = "ee"
        slot = listOf(SlotButton("ask", SlotKind.Action, "ask for “ee”", "https://media.example.org/api/portal/apps/requests/ask"))
        show(ListedReads(listOf(group)) { _, _ -> cards })
        // Before the group is answered: the message alone, DOWN to the button.
        press(Key.DirectionDown)
        assertFocusOn("DOWN before the group shows", "ask for")
        advance(250)
        val message = compose.onNodeWithText("No results for “ee”").fetchSemanticsNode().boundsInRoot
        val group = compose.onNodeWithText(heading).fetchSemanticsNode().boundsInRoot
        val button = compose.onNodeWithText("ask for “ee”").fetchSemanticsNode().boundsInRoot
        assertTrue("the group (top ${group.top}) is not under the message (bottom ${message.bottom})", group.top >= message.bottom)
        assertTrue("the button (top ${button.top}) is not under the group (bottom ${group.bottom})", button.top >= group.bottom)
        assertEquals("requests · not in the library, 6 results", said())
    }

    @Test
    fun fromTheFieldDownGoesToTheGroupWhereTheLibraryFoundNothingThenToTheButtons() {
        state = SearchUiState.NoMatches
        doneFor = "ee"
        slot = listOf(SlotButton("ask", SlotKind.Action, "ask for “ee”", "https://media.example.org/api/portal/apps/requests/ask"))
        show(ListedReads(listOf(group)) { _, _ -> cards })
        advance(250)
        assertEquals("the field", focused())
        press(Key.DirectionDown)
        assertFocusOn("DOWN from the field", "Monkaa")
        compose.onRoot().captureRoboImage("src/test/screenshots/addons_search_group_no_results.png", roborazziOptions = options)
        press(Key.DirectionDown)
        assertFocusOn("DOWN from the group", "ask for")
    }

    @Test
    fun okOnACardOfALibraryTitleOpensItsPageAndOneOfAPageTheTvHasNotOpensNothing() {
        val toAPage = card("Glass Half", "", "teal", open = ContentOpen.Page("title", mapOf("title" to "glass-half")))
        val listed = listOf(group, contribution(Template.Detail, Slot.Detail, "title", "a title"))
        state = library("Tears of Steel")
        show(ListedReads(listed) { _, _ -> ContentRead.Answered(ContributionContent.Cards(listOf(toAPage, card("Sintel", "2010", "brown")))) })
        advance(250)
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        assertFocusOn("DOWN into the group", "Glass Half")
        press(Key.DirectionCenter)
        assertEquals("a card of a page the TV has not opened something", emptyList<Leads>(), go.went.toList())
        assertEquals(null, opened)
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        assertEquals(listOf<Leads>(Leads.Title("Sintel")), go.went.toList())
    }

    @Test
    fun backFromTheTitleACardOpenedGivesTheFocusBackToTheCardOnceTheGroupShowsAgain() {
        state = library("Tears of Steel", "Coffee Run", "Pioneer One")
        val reads = ListedReads(listOf(group)) { _, _ -> cards }
        show(reads)
        advance(250)
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        repeat(4) { press(Key.DirectionRight) }
        assertFocusOn("along the group", "The Daily Dweebs")
        press(Key.DirectionCenter)
        assertEquals("The Daily Dweebs", opened)
        // BACK: the screen again, its group asked anew.
        compose.runOnIdle { opened = null }
        compose.waitForIdle()
        val field = compose.onAllNodes(isFocused() and hasSetTextAction()).fetchSemanticsNodes()
        assertEquals("the field took the focus the card is to have back", 0, field.size)
        advance(250)
        assertEquals(2, reads.asked.size)
        assertFocusOn("BACK", "The Daily Dweebs")
    }

    @Test
    fun backToTheCardThatOpenedWhereTheScreenStayedDrawnAWhileAfterTheOpen() {
        lingers = true
        state = library("Tears of Steel", "Coffee Run", "Pioneer One")
        val reads = ListedReads(listOf(group)) { _, _ -> cards }
        show(reads)
        advance(250)
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        assertFocusOn("along the group", "Sintel")
        press(Key.DirectionCenter)
        assertEquals(listOf<Leads>(Leads.Title("Sintel")), go.went.toList())
        // The transition done, what the card opened is over the screen; BACK.
        compose.runOnIdle { opened = "Sintel" }
        compose.waitForIdle()
        compose.runOnIdle { opened = null }
        compose.waitForIdle()
        advance(250)
        assertFocusOn("BACK", "Sintel")
    }

    @Test
    fun `zaentrum 724 back with a slow group holds the focus on the first result until the card shows`() {
        state = library("Tears of Steel", "Coffee Run", "Pioneer One")
        var slow = false
        val reads = ListedReads(listOf(group)) { _, _ -> if (slow) null else cards }
        show(reads)
        advance(250)
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        repeat(4) { press(Key.DirectionRight) }
        assertFocusOn("along the group", "The Daily Dweebs")
        press(Key.DirectionCenter)
        assertEquals("The Daily Dweebs", opened)
        slow = true
        compose.runOnIdle { opened = null }
        compose.waitForIdle()
        assertFocusOn("BACK, at once", "Tears of Steel")
        advance(250)
        assertEquals("asked again", 2, reads.asked.size)
        assertFocusOn("while the group is asked", "Tears of Steel")
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertFocusOn("a second on", "Tears of Steel")
        compose.runOnIdle { reads.answer(synchronized(reads.held) { reads.held.keys.single() }, cards) }
        compose.waitForIdle()
        assertFocusOn("the group shown", "The Daily Dweebs")
    }

    @Test
    fun `zaentrum 724 back with a slow group leaves the focus where the person moves it meanwhile`() {
        state = library("Tears of Steel", "Coffee Run", "Pioneer One")
        var slow = false
        val reads = ListedReads(listOf(group)) { _, _ -> if (slow) null else cards }
        show(reads)
        advance(250)
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        repeat(4) { press(Key.DirectionRight) }
        press(Key.DirectionCenter)
        assertEquals("The Daily Dweebs", opened)
        slow = true
        compose.runOnIdle { opened = null }
        compose.waitForIdle()
        assertFocusOn("BACK, at once", "Tears of Steel")
        advance(250)
        // The person moves on while the group is asked.
        press(Key.DirectionRight)
        assertFocusOn("RIGHT", "Coffee Run")
        compose.runOnIdle { reads.answer(synchronized(reads.held) { reads.held.keys.single() }, cards) }
        compose.waitForIdle()
        compose.onNodeWithText(heading).assertExists()
        assertFocusOn("the group shown", "Coffee Run")
    }

    @Test
    fun `issue 59 Tab while a slow group is asked is the person's move, and its card leaves the focus there`() {
        state = library("Tears of Steel", "Coffee Run", "Pioneer One")
        var slow = false
        val reads = ListedReads(listOf(group)) { _, _ -> if (slow) null else cards }
        show(reads)
        advance(250)
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        repeat(4) { press(Key.DirectionRight) }
        press(Key.DirectionCenter)
        assertEquals("The Daily Dweebs", opened)
        slow = true
        compose.runOnIdle { opened = null }
        compose.waitForIdle()
        assertFocusOn("BACK, at once", "Tears of Steel")
        advance(250)
        press(Key.Tab)
        assertFocusOn("Tab", "Coffee Run")
        compose.runOnIdle { reads.answer(synchronized(reads.held) { reads.held.keys.single() }, cards) }
        compose.waitForIdle()
        compose.onNodeWithText(heading).assertExists()
        assertFocusOn("the group shown", "Coffee Run")
    }

    @Test
    fun `issue 59 the keyboard's search key moving the focus to the results is the person's move`() {
        // The library found nothing: BACK gives the focus to the field, and
        // the search key takes it to the first group's first card.
        state = SearchUiState.NoMatches
        doneFor = "ee"
        val other = contribution(Template.Cards, Slot.SearchGroup, "elsewhere", "elsewhere")
        val elsewhere = ContentRead.Answered(ContributionContent.Cards(listOf(card("Far Away", "", "teal"))))
        var slow = false
        val reads = ListedReads(listOf(group, other)) { c, _ ->
            if (c.key != "elsewhere") cards else if (slow) null else elsewhere
        }
        show(reads)
        advance(250)
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        assertFocusOn("into the second group", "Far Away")
        press(Key.DirectionCenter)
        assertEquals("Far Away", opened)
        slow = true
        compose.runOnIdle { opened = null }
        compose.waitForIdle()
        advance(250)
        assertEquals("the field", focused())
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.waitForIdle()
        assertFocusOn("the search key", "Monkaa")
        compose.runOnIdle { reads.answer("elsewhere ee", elsewhere) }
        compose.waitForIdle()
        compose.onNodeWithText("requests · elsewhere").assertExists()
        assertFocusOn("the second group shown", "Monkaa")
    }

    @Test
    fun `issue 59 the search key with nowhere to go moves nothing, and the card takes the focus back`() {
        state = SearchUiState.NoMatches
        doneFor = "ee"
        var slow = false
        val reads = ListedReads(listOf(group)) { _, _ -> if (slow) null else cards }
        show(reads)
        advance(250)
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals("Monkaa", opened)
        slow = true
        compose.runOnIdle { opened = null }
        compose.waitForIdle()
        advance(250)
        assertEquals("the field", focused())
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.waitForIdle()
        assertEquals("the field", focused())
        compose.runOnIdle { reads.answer(synchronized(reads.held) { reads.held.keys.single() }, cards) }
        compose.waitForIdle()
        assertFocusOn("the group shown", "Monkaa")
    }

    @Test
    fun backWhereTheGroupDoesNotShowAgainLeavesTheFocusOnTheFirstResult() {
        state = library("Tears of Steel")
        var answer: ContentRead = cards
        show(ListedReads(listOf(group)) { _, _ -> answer })
        advance(250)
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        assertFocusOn("into the group", "Monkaa")
        press(Key.DirectionCenter)
        assertEquals("Monkaa", opened)
        answer = ContentRead.Failed(502)
        compose.runOnIdle { opened = null }
        compose.waitForIdle()
        assertFocusOn("BACK, at once", "Tears of Steel")
        advance(250)
        assertEquals(0, headings())
        compose.mainClock.advanceTimeBy(4_000)
        compose.waitForIdle()
        assertFocusOn("the group never came", "Tears of Steel")
    }

    @Test
    fun backWhereTheGroupDoesNotShowAgainLeavesTheFocusWhereThePersonMovedItMeanwhile() {
        state = library("Tears of Steel", "Coffee Run", "Pioneer One")
        var answer: ContentRead = cards
        show(ListedReads(listOf(group)) { _, _ -> answer })
        advance(250)
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        assertFocusOn("into the group", "Monkaa")
        press(Key.DirectionCenter)
        assertEquals("Monkaa", opened)
        answer = ContentRead.Failed(502)
        compose.runOnIdle { opened = null }
        compose.waitForIdle()
        advance(250)
        assertEquals(0, headings())
        // The person moves the focus while the group is asked.
        press(Key.DirectionRight)
        val moved = focused()
        assertFocusOn("RIGHT", "Coffee Run")
        compose.mainClock.advanceTimeBy(4_000)
        compose.waitForIdle()
        assertEquals("the field took the focus from where the person moved it", moved, focused())
    }

    @Test
    fun backWhereThePersonMovesTheFocusBeforeTheGroupShowsAgainLeavesItThere() {
        state = library("Tears of Steel", "Coffee Run", "Pioneer One")
        val reads = ListedReads(listOf(group)) { _, _ -> cards }
        show(reads)
        advance(250)
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        assertFocusOn("along the group", "Sintel")
        press(Key.DirectionCenter)
        assertEquals("Sintel", opened)
        compose.runOnIdle { opened = null }
        compose.waitForIdle()
        // The person moves the focus before the group is asked again.
        press(Key.DirectionRight)
        val moved = focused()
        assertFocusOn("RIGHT", "Coffee Run")
        advance(250)
        assertEquals(2, reads.asked.size)
        assertEquals("the card took the focus from where the person moved it", moved, focused())
        compose.mainClock.advanceTimeBy(4_000)
        compose.waitForIdle()
        assertEquals("the focus was taken from where the person moved it", moved, focused())
    }

    @Test
    fun backToACardOfAGroupBelowManyTitlesScrollsToItsGroupAndGivesItTheFocus() {
        // More titles than the screen shows: the group is far down the grid,
        // and is not drawn until the grid comes to it.
        state = library(*Array(24) { "Title $it" })
        val reads = ListedReads(listOf(group)) { _, _ -> cards }
        show(reads)
        advance(250)
        press(Key.DirectionDown)
        assertFocusOn("DOWN from the field", "Title 0")
        repeat(12) { press(Key.DirectionDown) }
        assertFocusOn("DOWN to the group", "Monkaa")
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        assertEquals("Sintel", opened)
        compose.runOnIdle { opened = null }
        compose.waitForIdle()
        advance(250)
        assertFocusOn("BACK", "Sintel")
    }

    @Test
    fun backWhereTheCardIsNoLongerInItsGroupLeavesTheFocusOnTheFirstResult() {
        state = library("Tears of Steel")
        var answer: ContentRead = cards
        show(ListedReads(listOf(group)) { _, _ -> answer })
        advance(250)
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        repeat(4) { press(Key.DirectionRight) }
        assertFocusOn("along the group", "The Daily Dweebs")
        press(Key.DirectionCenter)
        assertEquals("The Daily Dweebs", opened)
        // Asked again on the way back, the group holds two cards.
        answer = ContentRead.Answered(ContributionContent.Cards(TRENDING.take(2)))
        compose.runOnIdle { opened = null }
        compose.waitForIdle()
        advance(250)
        assertEquals(1, headings())
        compose.mainClock.advanceTimeBy(4_000)
        compose.waitForIdle()
        assertFocusOn("the card is gone", "Tears of Steel")
    }

    @Test
    fun aGroupThatFailedLeavesDownFromTheFieldToTheButtons() {
        state = SearchUiState.NoMatches
        slot = listOf(SlotButton("ask", SlotKind.Action, "ask for “ee”", "https://media.example.org/api/portal/apps/requests/ask"))
        show(ListedReads(listOf(group)) { _, _ -> ContentRead.Failed(502) })
        advance(250)
        assertEquals(0, headings())
        assertEquals("the field", focused())
        press(Key.DirectionDown)
        assertFocusOn("DOWN from the field", "ask for")
    }

    @Test
    fun theGroupsLastRowKeepsDownWhereNothingStandsUnderIt() {
        state = SearchUiState.NoMatches
        show(ListedReads(listOf(group)) { _, _ -> cards })
        advance(250)
        press(Key.DirectionDown)
        assertFocusOn("DOWN from the field", "Monkaa")
        press(Key.DirectionDown)
        assertFocusOn("DOWN on the last row", "Monkaa")
    }

    @Test
    fun theGroupsLastRowKeepsDownOnACardShorterThanTheOnesBesideIt() {
        // The cards beside it have badges: taller, they reach further down.
        state = SearchUiState.NoMatches
        show(ListedReads(listOf(group)) { _, _ -> cards })
        advance(250)
        press(Key.DirectionDown)
        repeat(2) { press(Key.DirectionRight) }
        assertFocusOn("along the group", "Glass Half")
        press(Key.DirectionDown)
        assertFocusOn("DOWN on the last row", "Glass Half")
    }

    @Test
    fun theGroupsLastRowAfterTheLibrarysTitlesKeepsDownOnACardShorterThanTheOnesBesideIt() {
        state = library("Tears of Steel", "Coffee Run", "Pioneer One")
        show(ListedReads(listOf(group)) { _, _ -> cards })
        advance(250)
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        assertFocusOn("DOWN to the group", "Monkaa")
        repeat(2) { press(Key.DirectionRight) }
        assertFocusOn("along the group", "Glass Half")
        press(Key.DirectionDown)
        assertFocusOn("DOWN on the last row", "Glass Half")
    }

    private companion object {
        val options = RoborazziOptions(
            compareOptions = RoborazziOptions.CompareOptions(
                imageComparator = SimpleImageComparator(maxDistance = 0.02f),
                resultValidator = { it.pixelDifferences <= it.pixelCount * 0.005 },
            ),
        )
    }
}

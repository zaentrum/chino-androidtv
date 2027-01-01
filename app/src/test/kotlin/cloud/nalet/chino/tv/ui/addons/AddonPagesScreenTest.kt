package cloud.nalet.chino.tv.ui.addons

import androidx.compose.foundation.focusable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.addons.AddonRoute
import cloud.nalet.chino.tv.data.addons.COULDNT_LOAD_PAGE
import cloud.nalet.chino.tv.data.addons.CardRow
import cloud.nalet.chino.tv.data.addons.ContentOpen
import cloud.nalet.chino.tv.data.addons.ContentRead
import cloud.nalet.chino.tv.data.addons.Contribution
import cloud.nalet.chino.tv.data.addons.ContributionContent
import cloud.nalet.chino.tv.data.addons.ContributionsView
import cloud.nalet.chino.tv.data.addons.HandClock
import cloud.nalet.chino.tv.data.addons.Leads
import cloud.nalet.chino.tv.data.addons.ListItem
import cloud.nalet.chino.tv.data.addons.ListKnown
import cloud.nalet.chino.tv.data.addons.NOTHING_HERE_YET
import cloud.nalet.chino.tv.data.addons.Slot
import cloud.nalet.chino.tv.data.addons.Status
import cloud.nalet.chino.tv.data.addons.StatusState
import cloud.nalet.chino.tv.data.addons.TRY_AGAIN
import cloud.nalet.chino.tv.data.addons.Template
import cloud.nalet.chino.tv.ui.library.TvSideRail
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import com.composables.icons.lucide.Boxes
import com.composables.icons.lucide.Clapperboard
import com.composables.icons.lucide.Database
import com.composables.icons.lucide.Download
import com.composables.icons.lucide.FileText
import com.composables.icons.lucide.Gauge
import com.composables.icons.lucide.Globe
import com.composables.icons.lucide.Image
import com.composables.icons.lucide.LayoutGrid
import com.composables.icons.lucide.Library
import com.composables.icons.lucide.ListVideo
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Music
import com.composables.icons.lucide.Puzzle
import com.composables.icons.lucide.Radar
import com.composables.icons.lucide.Server
import com.composables.icons.lucide.Settings
import com.composables.icons.lucide.Tv
import com.composables.icons.lucide.Users
import com.composables.icons.lucide.Wrench
import com.dropbox.differ.SimpleImageComparator
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import kotlinx.serialization.json.JsonPrimitive
import cloud.nalet.chino.tv.data.addons.ContentAction
import cloud.nalet.chino.tv.data.addons.ActionOutcome
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 19.C16, 19.5.3 to 19.5.5: an addon's pages on a TV. **more** at the
 * rail's foot while the server offers a page, current while it or a page
 * shows (figure 19.18): the pages in the list's order, the focus on the
 * first, OK opening one and back coming to it. A page of rows (figure
 * 19.10), a list (figure 19.13) and a page for one thing (figure 19.16) in
 * the frame, the focus starting where the figures put it, a card or a row
 * opening a library title's page or a page of the same addon, and back
 * coming to it. A page waits for the list, couldn't load where it couldn't
 * be read, and goes back once - asking for the list again - where it's gone.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class AddonPagesScreenTest {
    @get:Rule val compose = createComposeRule()

    private val clock = HandClock()

    private val discover = Contribution("requests", "requests", "discover", Slot.Page, Template.Rows, "discover", "globe")
    private val asked = Contribution("requests", "requests", "requests", Slot.Page, Template.List, "requests", "list-video")
    private val title = Contribution("requests", "requests", "title", Slot.Detail, Template.Detail, "", "")
    private val all = listOf(discover, asked, title)

    // A row with more cards than the screen is wide runs on past its edge,
    // as figure 19.10 has it; a page for one thing's section too.
    private val more = listOf(card("Cosmos Laundromat", "2015", "red"), card("Agent 327", "2017", "brown"))
    private val rows = ContentRead.Answered(ContributionContent.Rows(listOf(ROWS[0].copy(items = ROWS[0].items + more), ROWS[1]), ""))
    private val list = ContentRead.Answered(ContributionContent.ListOf(ITEMS, ""))
    private val wingIt = ContentRead.Answered(
        ContributionContent.OneThing(WING_IT.copy(sections = WING_IT.sections.map { it.copy(items = it.items + more) })),
    )

    private fun answers(c: Contribution): ContentRead = when (c.key) {
        "discover" -> rows
        "requests" -> list
        else -> wingIt
    }

    /** Where the screen is, as the navigation's stack: "more", a page, or
     *  what a card opened. */
    private val stack = mutableStateListOf<Any>()
    private var backs = 0
    private var moreOpened = 0

    /** The navigation keeps the screen drawn a while after a card or a row
     *  opened something, as its transition runs: what was opened goes over
     *  it only once [overNow] says so. */
    private var lingers = false
    private val go = RecordedGo(pages = true) { leads -> if (!lingers) stack += leads }

    /** The navigation keeps a page drawn a while after it went back, as its
     *  transition runs: the page is told, and stays. */
    private var backLingers = false

    /** What was opened last goes over the screen, the transition done. */
    private fun overNow() {
        compose.runOnIdle { stack += go.went.last() }
        compose.waitForIdle()
    }

    private fun page(c: Contribution, values: Map<String, String> = emptyMap()) = Leads.Page(AddonRoute(c.addon, c.key, values))

    /** The screen's lifecycle, moved by hand: in front until a test says not. */
    private class Front : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private val front = Front()

    private fun inFront(state: Lifecycle.State) {
        compose.runOnIdle { front.registry.currentState = state }
        compose.waitForIdle()
    }

    private fun show(reads: ListedReads, start: Any) {
        compose.runOnUiThread { front.registry.currentState = Lifecycle.State.RESUMED }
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
                LocalAddonGo provides go,
                LocalAddonMore provides { moreOpened++ },
                LocalPageTimers provides clock,
                LocalLifecycleOwner provides front,
            ) {
                ChinoTvTheme {
                    RemoteInput()
                    // Each screen as the navigation keeps it: its saved state
                    // kept while what it opened is on top.
                    val holder = rememberSaveableStateHolder()
                    ShellScreen {
                        val at = stack.lastOrNull()
                        when {
                            at == "more" -> holder.SaveableStateProvider("more") {
                                MoreScreen(
                                    FrameNav(),
                                    activeAccount = null,
                                    onOpen = { c -> stack += page(c) },
                                    onGone = { backs++ },
                                )
                            }
                            at is Leads.Page -> holder.SaveableStateProvider("${stack.lastIndex} ${at.route}") {
                                AddonPageScreen(at.route, FrameNav(), activeAccount = null, onBack = { if (backLingers) backs++ else back() })
                            }
                            else -> Text("what the card opened", modifier = Modifier.focusable())
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    /** BACK: one step back, as the navigation goes. */
    private fun back() {
        backs++
        stack.removeAt(stack.lastIndex)
    }

    private fun pressBack() {
        compose.runOnIdle { back() }
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun advance(ms: Long) {
        compose.runOnIdle { clock.advance(ms) }
        compose.waitForIdle()
    }

    private fun setList(reads: ListedReads, list: List<Contribution>, known: ListKnown) {
        compose.runOnIdle { reads.listNow.value = ContributionsView(list, "2026-11-02T12:00:00Z", known) }
        compose.waitForIdle()
    }

    /** What the item focused says: its texts and its description. */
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

    /** Whether the rail's **more** is there and marked current. */
    private fun moreCurrent(): Boolean =
        compose.onNodeWithContentDescription(MORE).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected) == true

    @Test
    fun moreOffersThePagesInTheListsOrderStartsOnTheFirstAndBackComesToThePageItOpened() {
        show(ListedReads(all) { c, _ -> answers(c) }, "more")
        assertTrue(SemanticsProperties.Heading in compose.onNodeWithText(MORE).fetchSemanticsNode().config)
        val names = compose.onAllNodes(hasContentDescription(" · requests", substring = true)).fetchSemanticsNodes()
            .sortedBy { it.boundsInRoot.top }
            .map { it.config[SemanticsProperties.ContentDescription].single() }
        assertEquals("a page for one thing is not one of more's", listOf("discover · requests", "requests · requests"), names)
        assertTrue("more is current while it shows", moreCurrent())
        assertFocusOn("more", "discover · requests")
        compose.onRoot().captureRoboImage("src/test/screenshots/addons_more_focused.png", roborazziOptions = options)
        press(Key.DirectionDown)
        assertFocusOn("DOWN", "requests · requests")
        press(Key.DirectionDown)
        assertFocusOn("DOWN on the last page", "requests · requests")
        press(Key.DirectionCenter)
        assertEquals(page(asked), stack.last())
        pressBack()
        assertFocusOn("back from the page", "requests · requests")
    }

    @Test
    fun moreIsOnTheRailWhileTheServerOffersAPageAndOpensMore() {
        val reads = ListedReads(listOf(title))
        var active by mutableStateOf(false)
        var opens by mutableStateOf(true)
        val openMore: () -> Unit = { moreOpened++ }
        compose.setContent {
            CompositionLocalProvider(LocalAddonReads provides reads, LocalAddonMore provides (if (opens) openMore else null)) {
                ChinoTvTheme {
                    TvSideRail(activeType = null, onHome = {}, onMovies = {}, onSeries = {}, onSettings = {}, onZap = {}, onWatchlist = {}, moreActive = active)
                }
            }
        }
        compose.waitForIdle()
        assertEquals("no page offered: no more", 0, compose.onAllNodesWithContentDescription(MORE).fetchSemanticsNodes().size)
        setList(reads, listOf(title, discover), ListKnown.Answered)
        compose.onNodeWithContentDescription(MORE).assertExists()
        assertFalse("more is not current where neither it nor a page shows", moreCurrent())
        // Home is where you are, not more.
        assertEquals(true, compose.onNodeWithContentDescription("Home").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected))
        compose.onNodeWithContentDescription(MORE).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, moreOpened)
        // More, or one of the pages, shows: more is current, Home is not.
        active = true
        compose.waitForIdle()
        assertTrue(moreCurrent())
        assertEquals(false, compose.onNodeWithContentDescription("Home").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected))
        // More sits over settings, at the rail's foot.
        val moreAt = compose.onNodeWithContentDescription(MORE).fetchSemanticsNode().boundsInRoot
        val settingsAt = compose.onNodeWithContentDescription("Settings").fetchSemanticsNode().boundsInRoot
        val zapAt = compose.onNodeWithContentDescription("Zap").fetchSemanticsNode().boundsInRoot
        assertTrue("more (${moreAt.bottom}) over settings (${settingsAt.top})", moreAt.bottom <= settingsAt.top)
        assertTrue("more at the foot, not after Zap (${zapAt.bottom} to ${moreAt.top})", moreAt.top - zapAt.bottom > settingsAt.top - moreAt.bottom)
        // The server can't be reached: no contribution, so no more.
        setList(reads, emptyList(), ListKnown.Unreachable)
        assertEquals(0, compose.onAllNodesWithContentDescription(MORE).fetchSemanticsNodes().size)
        // Without a way to more, none.
        setList(reads, listOf(discover), ListKnown.Answered)
        compose.runOnIdle { opens = false }
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithContentDescription(MORE).fetchSemanticsNodes().size)
    }

    @Test
    fun moreGoesBackOnceTheListIsKnownWithoutAPage() {
        val reads = ListedReads(listOf(discover))
        show(reads, "more")
        // Still asked for: it stays.
        setList(reads, emptyList(), ListKnown.Waiting)
        assertEquals(0, backs)
        setList(reads, listOf(title), ListKnown.Answered)
        assertEquals(1, backs)
        setList(reads, emptyList(), ListKnown.Off)
        assertEquals("however often it is told", 1, backs)
    }

    @Test
    fun aPageOfRowsStartsOnTheFirstCardDownMovesToTheNextRowAndBackComesToTheCardThatOpened() {
        val reads = ListedReads(all) { c, _ -> answers(c) }
        show(reads, page(discover))
        assertEquals(listOf("discover "), reads.asked.toList())
        val heading = compose.onNodeWithText("requests · discover").fetchSemanticsNode()
        assertTrue(SemanticsProperties.Heading in heading.config)
        assertTrue("more is current while a page shows", moreCurrent())
        assertFocusOn("the page", "Monkaa")
        compose.onRoot().captureRoboImage("src/test/screenshots/addons_page_rows_focused.png", roborazziOptions = options)
        press(Key.DirectionRight)
        assertFocusOn("RIGHT", "Sintel")
        press(Key.DirectionDown)
        assertFocusOn("DOWN to the next row", "Spring")
        press(Key.DirectionDown)
        assertFocusOn("DOWN on the last row", "Spring")
        press(Key.DirectionCenter)
        assertEquals(listOf<Leads>(Leads.Title("Spring")), go.went.toList())
        pressBack()
        assertEquals(listOf("discover ", "discover "), reads.asked.toList())
        assertFocusOn("back from the title", "Spring")
    }

    @Test
    fun backToACardFarAlongItsRowScrollsTheRowToItAndGivesItTheFocus() {
        val reads = ListedReads(all) { c, _ -> answers(c) }
        show(reads, page(discover))
        repeat(7) { press(Key.DirectionRight) }
        assertFocusOn("RIGHT to the row's last card", "Agent 327")
        press(Key.DirectionCenter)
        assertEquals(listOf<Leads>(Leads.Title("Agent 327")), go.went.toList())
        pressBack()
        assertFocusOn("back from the title", "Agent 327")
    }

    @Test
    fun backToTheCardThatOpenedWhereThePageStayedDrawnAWhileAfterTheOpen() {
        lingers = true
        val reads = ListedReads(all) { c, _ -> answers(c) }
        show(reads, page(discover))
        press(Key.DirectionRight)
        press(Key.DirectionDown)
        assertFocusOn("DOWN to the next row", "Spring")
        press(Key.DirectionCenter)
        assertEquals(listOf<Leads>(Leads.Title("Spring")), go.went.toList())
        // The page still shows: the card keeps the focus, not given back yet.
        assertFocusOn("the transition runs", "Spring")
        overNow()
        pressBack()
        assertFocusOn("back from the title", "Spring")
    }

    @Test
    fun backToTheRowThatOpenedWhereTheListStayedDrawnAWhileAfterTheOpen() {
        lingers = true
        val reads = ListedReads(all) { c, _ -> answers(c) }
        show(reads, page(asked))
        press(Key.DirectionDown)
        assertFocusOn("DOWN", "Monkaa")
        press(Key.DirectionCenter)
        assertEquals(listOf<Leads>(Leads.Title("monkaa")), go.went.toList())
        overNow()
        pressBack()
        assertFocusOn("back from the title", "Monkaa")
    }

    @Test
    fun aCardThatNamesAPageForOneThingOfTheAddonOpensItWithItsValues() {
        val toPage = card("Glass Half", "2015", "teal", open = ContentOpen.Page("title", mapOf("id" to "7")))
        val elsewhere = card("Hero", "2018", "red", open = ContentOpen.Page("gone", mapOf("id" to "8")))
        val reads = ListedReads(all) { c, _ ->
            if (c.key == "discover") ContentRead.Answered(ContributionContent.Rows(listOf(CardRow("new", listOf(toPage, elsewhere))), "")) else wingIt
        }
        show(reads, page(discover))
        assertFocusOn("the page", "Glass Half")
        press(Key.DirectionCenter)
        assertEquals(page(title, mapOf("id" to "7")), go.went.single())
        // The page for one thing, asked with the values that opened it.
        assertEquals("title 7", reads.asked.last())
        assertFocusOn("the page for one thing", "request")
        pressBack()
        assertFocusOn("back", "Glass Half")
        // A card of a page the list doesn't name opens nothing.
        press(Key.DirectionRight)
        assertFocusOn("RIGHT", "Hero")
        press(Key.DirectionCenter)
        assertEquals(1, go.went.size)
    }

    @Test
    fun aListPageStartsOnItsFirstRowOkOpensAndBackComesToTheRow() {
        val reads = ListedReads(all) { c, _ -> answers(c) }
        show(reads, page(asked))
        compose.onNodeWithText("requests · requests").assertExists()
        assertFocusOn("the list", "Wing It!")
        compose.onRoot().captureRoboImage("src/test/screenshots/addons_page_list_focused.png", roborazziOptions = options)
        press(Key.DirectionDown)
        assertFocusOn("DOWN", "Monkaa")
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        assertFocusOn("DOWN to the last row", "Hero")
        press(Key.DirectionDown)
        assertFocusOn("DOWN on the last row", "Hero")
        press(Key.DirectionUp)
        press(Key.DirectionUp)
        assertFocusOn("UP", "Monkaa")
        press(Key.DirectionCenter)
        assertEquals(listOf<Leads>(Leads.Title("monkaa")), go.went.toList())
        pressBack()
        assertFocusOn("back from the title", "Monkaa")
    }

    @Test
    fun backToAPageWhoseRowThatOpenedIsGoneComesToThePagesFirst() {
        var items = ITEMS
        val reads = ListedReads(all) { c, _ ->
            if (c.key == "requests") ContentRead.Answered(ContributionContent.ListOf(items, "")) else answers(c)
        }
        show(reads, page(asked))
        repeat(2) { press(Key.DirectionDown) }
        assertFocusOn("DOWN to the third row", "Sintel")
        press(Key.DirectionCenter)
        assertEquals(listOf<Leads>(Leads.Title("sintel")), go.went.toList())
        // Asked again on the way back, the list no longer has the row.
        items = ITEMS.take(2)
        pressBack()
        assertFocusOn("back, the row gone", "Wing It!")
    }

    @Test
    fun aPageForOneThingStartsOnItsFirstActionAndHasNoHeadingOfItsOwn() {
        val reads = ListedReads(all) { c, _ -> answers(c) }
        show(reads, page(title, mapOf("id" to "7", "kind" to "movie")))
        assertEquals("asked with the values that opened it", listOf("title 7, movie"), reads.asked.toList())
        assertEquals("named by what it shows", 0, compose.onAllNodesWithText("requests · ", substring = true).fetchSemanticsNodes().size)
        assertTrue(moreCurrent())
        compose.onNode(hasText("request") and isFocused()).assertExists()
        compose.onRoot().captureRoboImage("src/test/screenshots/addons_page_detail_focused.png", roborazziOptions = options)
        press(Key.DirectionDown)
        val now = focused()
        assertTrue("DOWN to its section: the focus is on \"$now\"", WING_IT.sections.single().items.any { now.contains(it.title) })
    }

    @Test
    fun aPageForOneThingWithoutAnActionStartsOnItsFirstCard() {
        val reads = ListedReads(all) { _, _ -> ContentRead.Answered(ContributionContent.OneThing(WING_IT.copy(actions = emptyList()))) }
        show(reads, page(title, mapOf("id" to "7")))
        assertFocusOn("the page", "Hero")
    }

    @Test
    fun aPageWithNothingInItSaysSoAndTheFocusIsOnMore() {
        val reads = ListedReads(all) { _, _ -> ContentRead.Answered(ContributionContent.Rows(emptyList(), "Nobody has asked for a title yet.")) }
        show(reads, page(discover))
        compose.onNodeWithText(NOTHING_HERE_YET).assertExists()
        assertFocusOn("nothing to take it", MORE)
    }

    @Test
    fun backToAPageReadAgainGivesTheFocusToMoreUntilItIsDrawn() {
        var answer: ContentRead? = rows
        val reads = ListedReads(all) { c, _ -> if (c.key == "discover") answer else answers(c) }
        show(reads, page(discover))
        press(Key.DirectionRight)
        assertFocusOn("RIGHT", "Sintel")
        press(Key.DirectionCenter)
        // Read again on the way back, it hasn't answered yet.
        answer = null
        pressBack()
        assertFocusOn("while it is read again", MORE)
    }

    @Test
    fun aPageForOneThingWithNeitherAnActionNorACardGivesTheFocusToMore() {
        val reads = ListedReads(all) { _, _ -> ContentRead.Answered(ContributionContent.OneThing(WING_IT.copy(actions = emptyList(), sections = emptyList()))) }
        show(reads, page(title, mapOf("id" to "7")))
        compose.onNodeWithText("Wing It!").assertExists()
        assertFocusOn("nothing on the page to take it", MORE)
    }

    @Test
    fun anAddonWithOnlyAPageForOneThingGivesTheFocusToHomeWhileItLoadsAndWhereNothingTakesIt() {
        // The server offers no page for more: more isn't on the rail.
        var answer: ContentRead? = null
        val reads = ListedReads(listOf(title)) { _, _ -> answer }
        show(reads, page(title, mapOf("id" to "7")))
        assertEquals("no more on the rail", 0, compose.onAllNodesWithContentDescription(MORE).fetchSemanticsNodes().size)
        assertFocusOn("while it loads", "Home")
        advance(500)
        compose.onNodeWithContentDescription(LOADING_NAME).assertExists()
        assertFocusOn("with its blocks", "Home")
        // Read again, it is drawn with neither an action nor a card.
        answer = ContentRead.Answered(ContributionContent.OneThing(WING_IT.copy(actions = emptyList(), sections = emptyList())))
        compose.runOnIdle { stack.removeAt(stack.lastIndex) }
        compose.waitForIdle()
        compose.runOnIdle { stack += page(title, mapOf("id" to "7")) }
        compose.waitForIdle()
        compose.onNodeWithText("Wing It!").assertExists()
        assertFocusOn("nothing on the page to take it", "Home")
        // Home is not marked as where the TV is.
        assertEquals(false, compose.onNodeWithContentDescription("Home").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected))
    }

    @Test
    fun aPageWaitsForTheListThenShowsBlocksAndCouldntLoadWhereTheListCouldntBeRead() {
        val reads = ListedReads(emptyList(), ListKnown.Waiting) { c, _ -> answers(c) }
        show(reads, page(discover))
        advance(399)
        assertEquals("nothing for 0.4 seconds", 0, compose.onAllNodesWithContentDescription(LOADING_NAME).fetchSemanticsNodes().size)
        advance(1)
        compose.onNodeWithContentDescription(LOADING_NAME).assertExists()
        // No page known yet, so no more: Home has the focus meanwhile.
        assertFocusOn("while the list is asked for", "Home")
        setList(reads, emptyList(), ListKnown.Unreachable)
        compose.onNodeWithText(COULDNT_LOAD_PAGE).assertExists()
        compose.onNodeWithText("Can't reach the server.").assertExists()
        compose.onNode(hasText(TRY_AGAIN) and isFocused()).assertExists()
        press(Key.DirectionCenter)
        assertEquals("try again asks for the list again", 1, reads.listAskedAgain)
        setList(reads, emptyList(), ListKnown.Failed(429))
        compose.onNodeWithText("The server is busy.").assertExists()
        setList(reads, emptyList(), ListKnown.Failed(503))
        compose.onNodeWithText("The server ran into a problem.").assertExists()
        setList(reads, emptyList(), ListKnown.Failed(400))
        compose.onNodeWithText("The server didn't accept the request. Check for an app update.").assertExists()
        assertEquals(listOf<String>(), reads.asked.toList())
        // The list answers with the page: it is asked for and drawn.
        setList(reads, all, ListKnown.Answered)
        assertEquals(listOf("discover "), reads.asked.toList())
        assertFocusOn("the page", "Monkaa")
        assertEquals(0, backs)
    }

    @Test
    fun `zaentrum 724 more holds the focus on the rail while the list is asked for, then gives it to the first page`() {
        val reads = ListedReads(emptyList(), ListKnown.Waiting) { c, _ -> answers(c) }
        show(reads, "more")
        assertFocusOn("while the list is asked for", "Home")
        setList(reads, all, ListKnown.Answered)
        assertFocusOn("the list answered", "discover · requests")
    }

    @Test
    fun `zaentrum 724 more leaves the focus where the person moved it while the list was asked for`() {
        val reads = ListedReads(emptyList(), ListKnown.Waiting) { c, _ -> answers(c) }
        show(reads, "more")
        assertFocusOn("while the list is asked for", "Home")
        press(Key.DirectionDown)
        assertFocusOn("DOWN on the rail", "Movies")
        setList(reads, all, ListKnown.Answered)
        compose.onNodeWithContentDescription("discover · requests").assertExists()
        assertFocusOn("the list answered", "Movies")
    }

    @Test
    fun tryAgainForTheListLeavesTheFocusWhereThePersonMovedIt() {
        val reads = ListedReads(emptyList(), ListKnown.Waiting) { c, _ -> answers(c) }
        show(reads, page(discover))
        assertFocusOn("while the list is asked for", "Home")
        // The person moves on while it loads.
        press(Key.DirectionDown)
        assertFocusOn("DOWN on the rail", "Movies")
        setList(reads, emptyList(), ListKnown.Unreachable)
        compose.onNodeWithText(COULDNT_LOAD_PAGE).assertExists()
        assertFocusOn("the list couldn't be read", "Movies")
        compose.onNode(hasText(TRY_AGAIN) and isFocused()).assertDoesNotExist()
    }

    @Test
    fun tryAgainForThePageLeavesTheFocusWhereThePersonMovedIt() {
        val reads = ListedReads(all) { c, _ -> if (c.key == "discover") null else answers(c) }
        show(reads, page(discover))
        assertEquals(listOf("discover "), reads.asked.toList())
        assertFocusOn("while the page loads", MORE)
        // The person moves on while it loads, and the read fails.
        press(Key.DirectionUp)
        val moved = focused()
        assertFalse("UP on the rail: the focus is still on more", moved.contains(MORE))
        compose.runOnIdle { reads.answer("discover ", ContentRead.Failed(503)) }
        compose.waitForIdle()
        compose.onNodeWithText(COULDNT_LOAD_PAGE).assertExists()
        assertEquals("the page couldn't load: the focus stays where the person moved it", moved, focused())
        compose.onNode(hasText(TRY_AGAIN) and isFocused()).assertDoesNotExist()
    }

    @Test
    fun tryAgainForThePageTakesTheFocusWhereNobodyMovedIt() {
        val reads = ListedReads(all) { c, _ -> if (c.key == "discover") null else answers(c) }
        show(reads, page(discover))
        assertFocusOn("while the page loads", MORE)
        advance(500)
        compose.onNodeWithContentDescription(LOADING_NAME).assertExists()
        assertFocusOn("with its blocks", MORE)
        compose.runOnIdle { reads.answer("discover ", ContentRead.Failed(503)) }
        compose.waitForIdle()
        compose.onNodeWithText(COULDNT_LOAD_PAGE).assertExists()
        compose.onNode(hasText(TRY_AGAIN) and isFocused()).assertExists()
    }

    @Test
    fun aPageTheListNoLongerNamesGoesBackOnceAndTheListIsAskedAgain() {
        val reads = ListedReads(all) { c, _ -> answers(c) }
        show(reads, "more")
        press(Key.DirectionCenter)
        assertEquals(page(discover), stack.last())
        setList(reads, listOf(asked, title), ListKnown.Answered)
        assertEquals(1, backs)
        assertEquals(1, reads.listAskedAgain)
        assertEquals("more", stack.last())
        assertFocusOn("back on more, the page gone", "requests · requests")
    }

    @Test
    fun aPageWhoseReadAnswersItIsGoneGoesBackOnceAndTheListIsAskedAgain() {
        val reads = ListedReads(all) { c, _ -> if (c.key == "discover") ContentRead.Failed(404) else answers(c) }
        show(reads, "more")
        press(Key.DirectionCenter)
        assertEquals(1, backs)
        assertEquals(1, reads.listAskedAgain)
        assertEquals("more", stack.last())
    }

    @Test
    fun aPageGoneAgainWhileItIsStillDrawnGoesBackOnlyOnce() {
        // The navigation's transition keeps the page drawn after it went
        // back: the list, asked again, then answers without it too.
        backLingers = true
        val reads = ListedReads(all) { c, _ -> if (c.key == "discover") ContentRead.Failed(404) else answers(c) }
        show(reads, page(discover))
        assertEquals(1, backs)
        assertEquals(1, reads.listAskedAgain)
        setList(reads, listOf(asked, title), ListKnown.Answered)
        assertEquals("however often it is told", 1, backs)
        assertEquals(1, reads.listAskedAgain)
    }

    @Test
    fun aPageForOneThingWaitsForTheListWithTheBlocksOfOne() {
        val reads = ListedReads(emptyList(), ListKnown.Waiting) { c, _ -> answers(c) }
        show(reads, page(title, mapOf("id" to "7")))
        advance(400)
        compose.onNodeWithContentDescription(LOADING_NAME).assertExists()
        compose.onRoot().captureRoboImage("src/test/screenshots/addons_page_detail_waiting.png", roborazziOptions = options)
    }

    @Test
    fun aPagesRowsRunOnToTheScreensEdge() {
        show(ListedReads(all) { c, _ -> answers(c) }, page(discover))
        val edge = compose.onRoot().fetchSemanticsNode().boundsInRoot.right
        val rows = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange))
            .fetchSemanticsNodes().map { it.boundsInRoot }
            // The ones on the screen.
            .filter { it.height > 0f }
        assertTrue(rows.isNotEmpty())
        for (row in rows) assertEquals("a row ends ${edge - row.right} px short of the screen's edge", edge, row.right, 1f)
    }

    @Test
    fun downOnThePagesLastRowStaysOnACardShorterThanTheOneBesideIt() {
        // The card beside it has a badge: taller, it reaches further down.
        val last = CardRow("new releases", listOf(card("Spring", "", "purple"), card("Sintel", "2010", "brown", IN_LIBRARY)))
        val reads = ListedReads(all) { c, _ ->
            if (c.key == "discover") ContentRead.Answered(ContributionContent.Rows(listOf(ROWS[0], last), "")) else answers(c)
        }
        show(reads, page(discover))
        press(Key.DirectionDown)
        assertFocusOn("DOWN to the last row", "Spring")
        press(Key.DirectionDown)
        assertFocusOn("DOWN on the last row", "Spring")
    }

    @Test
    fun downOnAPageForOneThingsLastSectionStaysOnACardShorterThanTheOneBesideIt() {
        val section = CardRow("similar", listOf(card("Hero", "2018", "red"), card("Sintel", "2010", "brown", IN_LIBRARY)))
        val reads = ListedReads(all) { _, _ -> ContentRead.Answered(ContributionContent.OneThing(WING_IT.copy(actions = emptyList(), sections = listOf(section)))) }
        show(reads, page(title, mapOf("id" to "7")))
        assertFocusOn("the page", "Hero")
        press(Key.DirectionDown)
        assertFocusOn("DOWN on the last section", "Hero")
    }

    @Test
    fun backToACardOfThePagesFirstRowComesToThatCardNotToTheOneAtItsPlaceInTheNext() {
        val reads = ListedReads(all) { c, _ -> answers(c) }
        show(reads, page(discover))
        press(Key.DirectionRight)
        assertFocusOn("RIGHT", "Sintel")
        press(Key.DirectionCenter)
        assertEquals(listOf<Leads>(Leads.Title("Sintel")), go.went.toList())
        pressBack()
        assertFocusOn("back from the title", "Sintel")
    }

    @Test
    fun `zaentrum 724 back to a card of a page read slowly holds the rail until the card shows`() {
        var slow = false
        val reads = ListedReads(all) { c, _ -> if (slow) null else answers(c) }
        show(reads, page(discover))
        press(Key.DirectionRight)
        assertFocusOn("RIGHT", "Sintel")
        press(Key.DirectionCenter)
        slow = true
        pressBack()
        assertFocusOn("BACK, while the page is read again", MORE)
        compose.runOnIdle { reads.answer(synchronized(reads.held) { reads.held.keys.single() }, rows) }
        compose.waitForIdle()
        assertFocusOn("the page drawn", "Sintel")
    }

    @Test
    fun `zaentrum 724 back to a card of a page read slowly leaves the focus where the person moves it meanwhile`() {
        var slow = false
        val reads = ListedReads(all) { c, _ -> if (slow) null else answers(c) }
        show(reads, page(discover))
        press(Key.DirectionRight)
        assertFocusOn("RIGHT", "Sintel")
        press(Key.DirectionCenter)
        slow = true
        pressBack()
        assertFocusOn("BACK, while the page is read again", MORE)
        press(Key.DirectionUp)
        val moved = focused()
        assertFalse("UP on the rail: the focus is still on more", moved.contains(MORE))
        compose.runOnIdle { reads.answer(synchronized(reads.held) { reads.held.keys.single() }, rows) }
        compose.waitForIdle()
        assertEquals("the page drawn", moved, focused())
    }

    @Test
    fun backToACardOfAPageForOneThingsSectionComesToThatCard() {
        val reads = ListedReads(all) { c, _ -> answers(c) }
        show(reads, page(title, mapOf("id" to "7")))
        assertFocusOn("the page", "request")
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        val now = focused()
        val card = (WING_IT.sections.single().items + more).map { it.title }.first { now.startsWith(it) }
        press(Key.DirectionCenter)
        assertEquals(listOf<Leads>(Leads.Title(card)), go.went.toList())
        pressBack()
        assertFocusOn("back from the title", card)
    }

    @Test
    fun leftFromAPageGoesToMoreOnTheRailNotToTheItemNearest() {
        show(ListedReads(all) { c, _ -> answers(c) }, page(discover))
        assertFocusOn("the page", "Monkaa")
        press(Key.DirectionLeft)
        assertFocusOn("LEFT from the page", MORE)
    }

    @Test
    fun leftFromAPageOfAnAddonWithoutMoreGoesToTheRail() {
        // The server offers no page for more: no item on the rail is current.
        val reads = ListedReads(listOf(title)) { _, _ -> wingIt }
        show(reads, page(title, mapOf("id" to "7")))
        assertEquals(0, compose.onAllNodesWithContentDescription(MORE).fetchSemanticsNodes().size)
        assertFocusOn("the page", "request")
        press(Key.DirectionLeft)
        val now = focused()
        assertTrue("LEFT from the page: the focus is on \"$now\", not on the rail", now in listOf("Home", "Movies", "Series", "Watchlist", "Zap", "Settings"))
    }

    // ─── 19.C21: read again while something is on its way ───────────────────

    /** What the addon answers the list with now. */
    private var onTheirWay: List<ListItem> = ON_THEIR_WAY

    private fun progressReads() = ListedReads(all) { c, _ ->
        if (c.key == "requests") ContentRead.Answered(ContributionContent.ListOf(onTheirWay, "")) else answers(c)
    }

    private fun at(share: Double) = ON_THEIR_WAY.map { it.copy(progress = it.progress?.copy(share = it.progress.share?.let { share })) }

    private fun said(text: String) = compose.onAllNodesWithContentDescription(text, substring = true).fetchSemanticsNodes().size

    @Test
    fun `19_C21 a list on its way is read again every 5 seconds, keeps its row, and stops once nothing is`() {
        val reads = progressReads()
        show(reads, page(asked))
        press(Key.DirectionDown)
        assertFocusOn("DOWN", "Caminandes")
        advance(4_999)
        assertEquals(1, reads.asked.size)
        onTheirWay = at(80.0)
        advance(1)
        assertEquals(2, reads.asked.size)
        assertFocusOn("read again", "Caminandes")
        assertFocusOn("its new share", "80%")
        // The first row leaves: the focus stays on its row.
        onTheirWay = onTheirWay.drop(1)
        advance(5_000)
        assertEquals(0, said("Monkaa"))
        assertFocusOn("a row before it left", "Caminandes")
        // Its own row leaves: the row that took its place.
        onTheirWay = onTheirWay.drop(1)
        advance(5_000)
        assertFocusOn("its row left", "Sintel")
        // Nothing on its way any more.
        onTheirWay = onTheirWay.map { it.copy(progress = null, status = Status("ready", StatusState.Success)) }
        advance(5_000)
        val asked = reads.asked.size
        advance(600_000)
        assertEquals(asked, reads.asked.size)
        assertFocusOn("still", "Sintel")
    }

    @Test
    fun `19_C21 the last row gone, the focus is on the row before`() {
        val reads = progressReads()
        show(reads, page(asked))
        repeat(3) { press(Key.DirectionDown) }
        assertFocusOn("DOWN to the last", "Spring")
        onTheirWay = ON_THEIR_WAY.dropLast(1)
        advance(5_000)
        assertFocusOn("the last row left", "Sintel")
    }

    @Test
    fun `19_C21 rows that all wait are read every 30 seconds`() {
        onTheirWay = listOf(ON_THEIR_WAY[1])
        val reads = progressReads()
        show(reads, page(asked))
        advance(29_999)
        assertEquals(1, reads.asked.size)
        advance(1)
        assertEquals(2, reads.asked.size)
    }

    @Test
    fun `19_C21 nothing is read while the app is not in front, and at once when it is back`() {
        val reads = progressReads()
        show(reads, page(asked))
        inFront(Lifecycle.State.CREATED)
        advance(600_000)
        assertEquals(1, reads.asked.size)
        inFront(Lifecycle.State.RESUMED)
        assertEquals(2, reads.asked.size)
        advance(5_000)
        assertEquals(3, reads.asked.size)
    }

    @Test
    fun `19_C21 a rows menu stays open while the list is read again, and goes with its row`() {
        onTheirWay = listOf(ON_THEIR_WAY[0].copy(actions = ITEMS[0].actions), ON_THEIR_WAY[1])
        val reads = progressReads()
        show(reads, page(asked))
        compose.onNodeWithContentDescription("Monkaa", substring = true).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        assertFocusOn("the menu", "approve")
        press(Key.DirectionDown)
        onTheirWay = listOf(onTheirWay[0].copy(actions = ITEMS[0].actions.drop(1)), onTheirWay[1])
        advance(5_000)
        assertFocusOn("the menu, as it was opened", "decline")
        compose.onNodeWithText("approve").assertExists()
        onTheirWay = onTheirWay.drop(1)
        advance(5_000)
        compose.onNodeWithText("decline").assertDoesNotExist()
        assertFocusOn("the row in its place", "Caminandes")
    }

    private fun menuAction(key: String, label: String, danger: Boolean = false, item: String = "wing-it") =
        ContentAction(key, label, mapOf("item" to JsonPrimitive(item)), danger, "")

    /** Monkaa's menu open with [actions]; what was sent is in the list given back. */
    private fun openMenu(vararg actions: ContentAction): Pair<ListedReads, MutableList<ContentAction>> {
        onTheirWay = listOf(ON_THEIR_WAY[0].copy(actions = actions.toList()), ON_THEIR_WAY[1])
        val reads = progressReads()
        val sent = mutableListOf<ContentAction>()
        reads.acting = { sent += it; ActionOutcome.Done("") }
        show(reads, page(asked))
        compose.onNodeWithContentDescription("Monkaa", substring = true).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        return reads to sent
    }

    private fun readWith(vararg actions: ContentAction) {
        onTheirWay = listOf(onTheirWay[0].copy(actions = actions.toList()), onTheirWay[1])
        advance(5_000)
    }

    private fun cancel(item: String, key: String = "cancel", label: String = key) = menuAction(key, label, item = item)

    private fun episode(title: String, open: ContentOpen?, vararg actions: ContentAction, status: String = "on its way") =
        ListItem(title, "", "", "", Status(status, StatusState.Information), "", open, actions.toList(), progress = FETCHING)

    private fun hold(title: String) {
        compose.onNodeWithContentDescription(title, substring = true).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
    }

    private fun read(vararg rows: ListItem) {
        onTheirWay = rows.toList()
        advance(5_000)
    }

    @Test
    fun `19_C21 a menu never acts on another row that opens the same page`() {
        val page = ContentOpen.Item("show")
        onTheirWay = listOf(episode("Episode one", page, cancel("ep-1")), episode("Episode two", page, cancel("ep-2")))
        val reads = progressReads()
        show(reads, page(asked))
        hold("Episode one")
        assertFocusOn("the menu", "cancel")
        read(episode("Episode two", page, cancel("ep-2")))
        compose.onNodeWithText("cancel").assertDoesNotExist()
        assertFocusOn("the row that took its place", "Episode two")
        assertTrue(reads.acted.isEmpty())
    }

    @Test
    fun `19_C21 a row without an open stays itself when its actions change, its menu open and its failure told`() {
        val sintel = episode("Sintel", null, cancel("s"))
        onTheirWay = listOf(episode("Monkaa", null, cancel("m")), sintel, episode("Spring", null, cancel("p")))
        show(progressReads(), page(asked))
        press(Key.DirectionDown)
        hold("Sintel")
        read(
            episode("Sintel", null, cancel("s", "retry", "try again"), status = "failed").copy(progress = null),
            episode("Spring", null, cancel("p")),
        )
        assertFocusOn("the menu, still its row's, as opened", "cancel")
        val told = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion) and hasContentDescription("Sintel, failed")
        compose.onNode(told).assertExists()
    }

    @Test
    fun `19_C21 a row without an open keeps the focus when its actions change and a row above leaves`() {
        onTheirWay = listOf("Monkaa", "Sintel", "Spring").map { episode(it, null, cancel(it)) }
        show(progressReads(), page(asked))
        press(Key.DirectionDown)
        read(episode("Sintel", null, cancel("Sintel", "retry", "try again"), status = "failed"), onTheirWay[2])
        assertFocusOn("its own row", "Sintel")
    }

    private fun oneThing(vararg actions: ContentAction) =
        ContentRead.Answered(ContributionContent.OneThing(onItsWay(FETCHING).copy(actions = actions.toList())))

    @Test
    fun `19_C21 on a page for one thing the focus is never moved onto a destructive button that does not ask`() {
        var now = oneThing(menuAction("pause", "pause"))
        val reads = ListedReads(all) { _, _ -> now }
        show(reads, page(title, mapOf("id" to "7")))
        assertFocusOn("the page", "pause")
        now = oneThing(menuAction("remove", "remove", danger = true))
        advance(5_000)
        compose.onNodeWithText("remove").assertExists()
        press(Key.DirectionCenter)
        assertEquals(emptyList<String>(), reads.acted.toList())
    }

    /** The row of [title] is whole on the screen; where it stands. */
    private fun placeOf(title: String): Float {
        val node = compose.onNodeWithContentDescription(title, substring = true).fetchSemanticsNode()
        val top = node.positionInRoot.y
        val height = compose.onRoot().fetchSemanticsNode().size.height
        assertTrue("$title is at $top to ${top + node.size.height} of $height", top >= 0f && top + node.size.height <= height)
        return top
    }

    @Test
    fun `19_C21 rows coming above the focused one leave it in view, and nothing moves while it is`() {
        val rows = listOf("Monkaa", "Sintel").map { episode(it, ContentOpen.Item(it), cancel(it)) }
        onTheirWay = rows
        show(progressReads(), page(asked))
        press(Key.DirectionDown)
        val before = placeOf("Sintel")
        read(*rows.toTypedArray(), episode("Spring", ContentOpen.Item("spring")))
        assertEquals("a row below came", before, placeOf("Sintel"), 1f)
        val above = (1..6).map { episode("Episode $it", ContentOpen.Item("e$it")) }
        read(*above.toTypedArray(), *rows.toTypedArray())
        assertFocusOn("the same row", "Sintel")
        placeOf("Sintel")
    }

    /** Six rows, the last alone on its way, and the focus [down] rows below the first. */
    private fun sixRows(down: Int): List<ListItem> {
        val rows = (1..6).map { episode("Episode $it", ContentOpen.Item("e$it")).copy(progress = null) }
        onTheirWay = rows.dropLast(1) + rows.last().copy(progress = FETCHING)
        show(progressReads(), page(asked))
        repeat(down) { press(Key.DirectionDown) }
        assertFocusOn("DOWN", "Episode ${down + 1}")
        placeOf("Episode ${down + 1}")
        return rows
    }

    @Test
    fun `19_C21 rows growing above the focused one leave it in view`() {
        val rows = sixRows(down = 4)
        val grown = FETCHING.copy(failed = 1, lastReport = "2026-11-02T11:00:00Z")
        onTheirWay = rows.take(4).map { it.copy(note = "asked by Anna", progress = grown) } + onTheirWay.drop(4)
        advance(5_000)
        assertFocusOn("the same row", "Episode 5")
        placeOf("Episode 5")
    }

    @Test
    fun `19_C21 two rows coming above the focused one leave it in view`() {
        sixRows(down = 3)
        onTheirWay = listOf("New one", "New two").map { episode(it, ContentOpen.Item(it)) } + onTheirWay
        advance(5_000)
        assertFocusOn("the same row", "Episode 4")
        placeOf("Episode 4")
    }

    private fun asks(key: String, item: String = "wing-it") =
        ContentAction(key, key, mapOf("item" to JsonPrimitive(item)), true, "Really $key?")

    private fun questions() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNodes().size

    @Test
    fun `19_C21 the question of a page for one thing closes once a read offers its action no more`() {
        var now = oneThing(asks("remove"))
        val reads = ListedReads(all) { _, _ -> now }
        show(reads, page(title, mapOf("id" to "7")))
        press(Key.DirectionCenter)
        assertEquals("the question", 1, questions())
        // Still offered, beside another: the question stays.
        now = oneThing(menuAction("pause", "pause"), asks("remove"))
        advance(5_000)
        assertEquals(1, questions())
        // For other values: it is another action.
        now = oneThing(menuAction("pause", "pause"), asks("remove", "other"))
        advance(5_000)
        assertEquals("the question closed", 0, questions())
        assertFocusOn("a safe button", "pause")
        assertEquals(emptyList<String>(), reads.acted.toList())
    }

    @Test
    fun `19_C21 the question of a row that left closes, and nothing is sent`() {
        onTheirWay = listOf(episode("Monkaa", ContentOpen.Item("m"), asks("remove", "m")), episode("Sintel", ContentOpen.Item("s")))
        val reads = progressReads()
        show(reads, page(asked))
        hold("Monkaa")
        press(Key.DirectionCenter)
        assertEquals("the question", 1, questions())
        read(onTheirWay[1])
        assertEquals("the question closed", 0, questions())
        assertFocusOn("the row in its place", "Sintel")
        assertTrue(reads.acted.isEmpty())
    }

    @Test
    fun `19_C21 the same words told again are heard again`() {
        fun monkaa(status: String) = episode("Monkaa", ContentOpen.Item("m"), status = status)
        onTheirWay = listOf(monkaa("copying"))
        show(progressReads(), page(asked))
        val region = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion) and hasContentDescription("Monkaa, failed")
        read(monkaa("failed"))
        compose.onNode(region).assertExists()
        read(monkaa(""))
        read(monkaa("failed"))
        compose.onNode(region).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(SAID_AGAIN_AFTER_MS)
        compose.waitForIdle()
        compose.onNode(region).assertExists()
    }

    /** What was sent. */
    private fun ListedReads.sending(): MutableList<ContentAction> {
        val sent = mutableListOf<ContentAction>()
        acting = { sent += it; ActionOutcome.Done("") }
        return sent
    }

    @Test
    fun `19_C21 an open menu keeps what it held, and never sends the values of a row that took its title`() {
        val opened = cancel("ep-1")
        onTheirWay = listOf(episode("Monkaa", null, opened))
        val reads = progressReads()
        val sent = reads.sending()
        show(reads, page(asked))
        hold("Monkaa")
        read(episode("Monkaa", null, cancel("ep-2", "retry", "try again")))
        assertFocusOn("as it was opened", "cancel")
        press(Key.DirectionCenter)
        assertEquals(listOf(opened), sent)
    }

    @Test
    fun `19_C21 an action of an open menu that asks is not asked once the row offers it no more`() {
        onTheirWay = listOf(episode("Monkaa", null, asks("remove", "ep-1")))
        val reads = progressReads()
        val sent = reads.sending()
        show(reads, page(asked))
        hold("Monkaa")
        read(episode("Monkaa", null, asks("remove", "ep-2")))
        press(Key.DirectionCenter)
        assertEquals(0, questions())
        assertTrue(sent.isEmpty())
        assertFocusOn("back on the row", "Monkaa")
    }

    private fun leftFor(vararg rows: ListItem, then: () -> List<ListItem>) {
        onTheirWay = rows.toList()
        show(progressReads(), page(asked))
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        onTheirWay = then()
        pressBack()
    }

    private fun opening(title: String, vararg actions: ContentAction) = episode(title, ContentOpen.Item(title), *actions)

    @Test
    fun `19_C21 back to a row whose title changed meanwhile comes to that row`() {
        val rows = listOf("Monkaa", "Sintel", "Spring").map { opening(it) }
        leftFor(*rows.toTypedArray()) { listOf(opening("New"), rows[0], rows[1].copy(title = "Sintel, part two"), rows[2]) }
        assertFocusOn("the row left", "Sintel, part two")
    }

    @Test
    fun `19_C21 back to a row whose values changed meanwhile comes to that row`() {
        val rows = listOf("Monkaa", "Sintel", "Spring").map { opening(it, cancel(it)) }
        leftFor(*rows.toTypedArray()) { listOf(opening("New"), rows[0], opening("Sintel", cancel("other")), rows[2]) }
        assertFocusOn("the row left", "Sintel")
    }

    @Test
    fun `19_C21 back to a row that left meanwhile comes to the row in its place`() {
        val rows = listOf("Monkaa", "Sintel", "Spring").map { opening(it) }
        leftFor(*rows.toTypedArray()) { listOf(rows[0], rows[2]) }
        assertFocusOn("the row in its place", "Spring")
    }

    @Test
    fun `19_C21 cancel leaves no focus on a destructive button that no longer asks`() {
        var now = oneThing(asks("remove"))
        val reads = ListedReads(all) { _, _ -> now }
        val sent = reads.sending()
        show(reads, page(title, mapOf("id" to "7")))
        press(Key.DirectionCenter)
        assertEquals("the question", 1, questions())
        now = oneThing(menuAction("remove", "remove", danger = true))
        advance(5_000)
        assertFocusOn("still asked, on cancel", "cancel")
        press(Key.DirectionCenter)
        assertEquals(0, questions())
        press(Key.DirectionCenter)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `19_C21 a screen reader is told a changed status, never a number`() {
        val reads = progressReads()
        show(reads, page(asked))
        onTheirWay = at(80.0)
        advance(5_000)
        assertEquals(0, compose.onAllNodes(hasContentDescription("Monkaa, being prepared")).fetchSemanticsNodes().size)
        onTheirWay = onTheirWay.map {
            if (it.title == "Monkaa") it.copy(status = Status("being prepared", StatusState.Information), progress = null) else it
        }
        advance(5_000)
        val told = compose.onNode(hasContentDescription("Monkaa, being prepared")).fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, told.config[SemanticsProperties.LiveRegion])
    }

    @Test
    fun eachIconOfThePortalsPaletteIsItsOwnGlyphAndAnyOtherNameThePuzzle() {
        val palette = mapOf(
            "library" to Lucide.Library,
            "radar" to Lucide.Radar,
            "download" to Lucide.Download,
            "tv" to Lucide.Tv,
            "music" to Lucide.Music,
            "clapperboard" to Lucide.Clapperboard,
            "settings" to Lucide.Settings,
            "layout-grid" to Lucide.LayoutGrid,
            "server" to Lucide.Server,
            "boxes" to Lucide.Boxes,
            "globe" to Lucide.Globe,
            "wrench" to Lucide.Wrench,
            "file-text" to Lucide.FileText,
            "image" to Lucide.Image,
            "list-video" to Lucide.ListVideo,
            "users" to Lucide.Users,
            "gauge" to Lucide.Gauge,
            "database" to Lucide.Database,
        )
        for ((name, glyph) in palette) assertSame(name, glyph, pageIcon(name))
        assertEquals("each its own glyph", palette.size, palette.values.toSet().size)
        for (other in listOf("puzzle", "", "Globe", "rocket")) assertSame(other, Lucide.Puzzle, pageIcon(other))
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

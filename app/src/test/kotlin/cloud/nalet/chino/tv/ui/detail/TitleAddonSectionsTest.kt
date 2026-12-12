package cloud.nalet.chino.tv.ui.detail

import androidx.compose.foundation.focusable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.UserFlagsRepository
import cloud.nalet.chino.tv.data.addons.ContentRead
import cloud.nalet.chino.tv.data.addons.Contribution
import cloud.nalet.chino.tv.data.addons.ContributionContent
import cloud.nalet.chino.tv.data.addons.Fact
import cloud.nalet.chino.tv.data.addons.Leads
import cloud.nalet.chino.tv.data.addons.Slot
import cloud.nalet.chino.tv.data.addons.Template
import cloud.nalet.chino.tv.data.api.ChinoApi
import cloud.nalet.chino.tv.data.api.ContinueWatchingResponse
import cloud.nalet.chino.tv.data.api.Episode
import cloud.nalet.chino.tv.data.api.ProgressResponse
import cloud.nalet.chino.tv.data.api.Season
import cloud.nalet.chino.tv.data.api.SeriesEpisodes
import cloud.nalet.chino.tv.data.api.StreamTokenResponse
import cloud.nalet.chino.tv.data.auth.ActiveChoice
import cloud.nalet.chino.tv.data.auth.StreamTokenManager
import cloud.nalet.chino.tv.data.model.CastMember
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.ItemsPage
import cloud.nalet.chino.tv.data.telemetry.Telemetry
import cloud.nalet.chino.tv.ui.addons.FACTS
import cloud.nalet.chino.tv.ui.addons.ListedReads
import cloud.nalet.chino.tv.ui.addons.LocalAddonGo
import cloud.nalet.chino.tv.ui.addons.LocalAddonPictures
import cloud.nalet.chino.tv.ui.addons.LocalAddonReads
import cloud.nalet.chino.tv.ui.addons.RecordedGo
import cloud.nalet.chino.tv.ui.addons.RemoteInput
import cloud.nalet.chino.tv.ui.addons.TRENDING
import cloud.nalet.chino.tv.ui.addons.contribution
import cloud.nalet.chino.tv.ui.addons.paintedPictures
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import cloud.nalet.chino.tv.ui.theme.ShellScreen
import coil.compose.LocalImageLoader
import com.dropbox.differ.SimpleImageComparator
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 19.C16, 19.5.2: an addon's sections on a title's page on a TV (figure
 * 19.6). They stand after more like this; the focus moves down from more
 * like this into a section of cards, card by card; facts take no focus and
 * come into view with the row after them, or, after the last row, with the
 * rows before them; the last row is the page's, DOWN staying on it; an
 * episode's page asks them for its show; one that failed or holds nothing is
 * left out with its heading; back from what a card opened gives the focus to
 * the card again.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class TitleAddonSectionsTest {
    @get:Rule val compose = createComposeRule()

    private val cast = (1..6).map { CastMember(name = "Player $it", role = "actor", personId = "p$it") } +
        CastMember(name = "Ben Ash", role = "director", personId = "d1")
    private val movie = Item(id = "m1", title = "Quiet Orchard", kind = "movie", year = 2021, cast = cast)
    private val similar = listOf("Elephants Dream", "Caminandes", "Cosmos Laundromat", "Spring", "Sprite Fright", "Charge")
        .mapIndexed { i, t -> Item(id = "o$i", title = t, kind = "movie", year = 2006 + i * 3) }
    /** More like this as a test has it; null for [similar]. */
    private var similarNow: List<Item>? = null
    // A movie with its actors alone, and nothing like it.
    private val lone = Item(id = "m2", title = "Lone Pier", kind = "movie", cast = cast.filter { it.role == "actor" })
    private val series = Item(id = "s1", title = "Paper Station", kind = "series")
    private val episode = Item(id = "e3", title = "Part 3", kind = "episode", parentId = "s1", seasonNumber = 1, episodeNumber = 3)
    /** The show of an episode can't be read: its page is the episode's own. */
    private var showFails = false
    private val episodes = (1..4).map { n ->
        Episode(id = "e$n", title = "Part $n", seasonNumber = 1, episodeNumber = n, parentId = "s1", durationMs = 1_500_000L)
    }

    private val api = java.lang.reflect.Proxy.newProxyInstance(
        ChinoApi::class.java.classLoader, arrayOf(ChinoApi::class.java),
    ) { _, method, args ->
        when (method.name) {
            "getItem" -> when (args[0]) {
                "m1" -> movie
                "m2" -> lone
                "e3" -> episode
                else -> if (showFails) throw java.io.IOException("no answer") else series
            }
            "getProgress" -> ProgressResponse(positionSec = 0)
            "similar" -> ItemsPage(if (args[0] == "m1") similarNow ?: similar else emptyList())
            "seriesEpisodes" -> SeriesEpisodes(listOf(Season(1, episodes)))
            "continueWatching" -> ContinueWatchingResponse(emptyList())
            "mintStreamToken" -> StreamTokenResponse(token = "t")
            "hashCode" -> 0
            "equals" -> false
            "toString" -> "the server"
            else -> throw java.io.IOException("not asked here")
        }
    } as ChinoApi

    private val facts = contribution(Template.Facts, Slot.TitleSection, "this-title", "this title")
    private val row = contribution(Template.Cards, Slot.TitleSection, "similar", "similar, not in the library")

    private val factsRead = ContentRead.Answered(ContributionContent.Facts(FACTS))
    private val cardsRead = ContentRead.Answered(ContributionContent.Cards(TRENDING))

    /** What a card opened, on top of the page; null for the page. */
    private var opened by mutableStateOf<String?>(null)

    /** The navigation keeps the page drawn a while after a card opened
     *  something, as its transition runs: what was opened goes over it only
     *  once the test says so. */
    private var lingers = false
    private val go = RecordedGo { leads -> if (!lingers) opened = (leads as Leads.Title).id }

    private fun show(reads: ListedReads, id: String = "m1") {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = DetailViewModel(
            api = api,
            streamTokens = StreamTokenManager(api) { ActiveChoice("viewer", 0) },
            userFlags = UserFlagsRepository(api, activeChanges = { 0 }) { ActiveChoice("viewer", 0) },
            openedFor = { "viewer" },
            telemetry = Telemetry(ctx) { null },
            baseUrl = "https://media.test/api",
            itemId = id,
            playCaps = { throw IllegalStateException("no caps here") },
        )
        compose.setContent {
            val context = LocalContext.current
            val pictures = remember(context) { paintedPictures(context) }
            @Suppress("DEPRECATION")
            CompositionLocalProvider(
                LocalAddonPictures provides pictures,
                // The page's own pictures fail at once, every time.
                LocalImageLoader provides pictures,
                LocalAddonReads provides reads,
                LocalAddonGo provides go,
            ) {
                ChinoTvTheme {
                    RemoteInput()
                    val holder = rememberSaveableStateHolder()
                    ShellScreen {
                        if (opened == null) {
                            holder.SaveableStateProvider("title") {
                                DetailScreen(viewModel = vm, onPlay = { _, _ -> }, onSimilarSelected = { opened = it })
                            }
                        } else {
                            Text("what the card opened", modifier = Modifier.focusable())
                        }
                    }
                }
            }
        }
        compose.waitUntil(5_000) { vm.state.value is DetailUiState.Ready }
        settle()
    }

    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        settle()
    }

    private fun card(text: String) =
        compose.onNode(hasText(text, substring = true) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))

    private fun focusCard(text: String) {
        card(text).performSemanticsAction(SemanticsActions.RequestFocus)
        settle()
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

    private val screen: Rect get() = compose.onRoot().fetchSemanticsNode().boundsInRoot

    private fun bounds(text: String): Rect =
        unclipped(compose.onNodeWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNode())

    /** Where [node] is, whether the page shows it or not: a node scrolled
     *  out of the screen has no clipped bounds to tell by. */
    private fun unclipped(node: SemanticsNode): Rect = Rect(node.positionInRoot, node.size.toSize())

    private fun focusedBounds(): Rect = unclipped(compose.onNode(isFocused()).fetchSemanticsNode())

    private fun assertInView(what: String, r: Rect) =
        assertTrue("$what ($r) is not on the screen ($screen)", r.top >= screen.top && r.bottom <= screen.bottom)

    private fun answering(vararg listed: Contribution) = ListedReads(listed.toList()) { c, _ ->
        when (c.key) {
            "this-title", "after" -> factsRead
            else -> cardsRead
        }
    }

    @Test
    fun theSectionsStandAfterMoreLikeThisAndTheFocusMovesDownPastTheFactsIntoTheRow() {
        val reads = answering(facts, row)
        show(reads)
        assertEquals("asked once each, for the title", listOf("similar m1", "this-title m1"), reads.asked.sorted())
        val moreLikeThis = compose.onAllNodesWithText("Charge", useUnmergedTree = true).fetchSemanticsNodes().maxOf { it.boundsInRoot.bottom }
        assertTrue("the facts stand after more like this", bounds("requests · this title").top >= moreLikeThis)
        assertTrue("the row stands after the facts", bounds("requests · similar, not in the library").top >= bounds("Anna").bottom)
        focusCard("Elephants Dream")
        compose.onRoot().captureRoboImage("src/test/screenshots/addons_title_sections.png", roborazziOptions = options)
        press(Key.DirectionDown)
        assertFocusOn("DOWN from more like this", "Monkaa")
        // The facts came into view with the row after them.
        assertInView("the facts' heading", bounds("requests · this title"))
        assertInView("the card focused", focusedBounds())
        compose.onRoot().captureRoboImage("src/test/screenshots/addons_title_sections_row_focused.png", roborazziOptions = options)
        press(Key.DirectionRight)
        assertFocusOn("RIGHT along the row", "Sintel")
        // The page's last row: DOWN stays on it.
        press(Key.DirectionDown)
        assertFocusOn("DOWN on the last row", "Sintel")
        // Nor sideways from a card shorter than the ones beside it, which
        // have badges.
        press(Key.DirectionRight)
        assertFocusOn("RIGHT along the row", "Glass Half")
        press(Key.DirectionDown)
        assertFocusOn("DOWN on the last row", "Glass Half")
        press(Key.DirectionUp)
        val now = focused()
        assertTrue("UP from the row: the focus is on \"$now\", not more like this", similar.any { now.contains(it.title) })
    }

    @Test
    fun theFactsAfterTheLastRowComeIntoViewWithIt() {
        val after = contribution(Template.Facts, Slot.TitleSection, "after", "after the row")
        show(answering(row, after))
        assertTrue(bounds("requests · after the row").top >= bounds("requests · similar, not in the library").bottom)
        focusCard("Elephants Dream")
        press(Key.DirectionDown)
        assertFocusOn("DOWN from more like this", "Monkaa")
        assertInView("the facts after the row", bounds("Anna"))
    }

    @Test
    fun theFactsAfterTheLastRowComeIntoViewWithItWhereTheyReachFarBelowIt() {
        val after = contribution(Template.Facts, Slot.TitleSection, "after", "after the row")
        // Facts that reach far below the row, still short enough to show with it.
        val reads = ListedReads(listOf(row, after)) { c, _ ->
            if (c.key == "after") ContentRead.Answered(ContributionContent.Facts(manyFacts(8))) else cardsRead
        }
        show(reads)
        focusCard("Elephants Dream")
        press(Key.DirectionDown)
        assertFocusOn("DOWN from more like this", "Monkaa")
        assertInView("the card focused", focusedBounds())
        assertInView("the facts' heading", bounds("requests · after the row"))
        assertInView("the last fact", bounds("value number 8"))
    }

    @Test
    fun upIntoARowFromTheRowBelowBringsTheFactsBeforeItIntoViewWithIt() {
        val next = contribution(Template.Cards, Slot.TitleSection, "similar2", "more, not in the library")
        show(answering(facts, row, next))
        focusCard("Elephants Dream")
        press(Key.DirectionDown)
        assertFocusOn("DOWN into the first row", "Monkaa")
        assertInView("the facts before it", bounds("requests · this title"))
        press(Key.DirectionDown)
        assertInView("the next row's card", focusedBounds())
        assertTrue("the facts before the first row went off the top", bounds("requests · this title").bottom <= screen.top)
        press(Key.DirectionUp)
        assertFocusOn("UP into the first row", "Monkaa")
        assertInView("the card focused", focusedBounds())
        assertInView("the facts before it, with it", bounds("requests · this title"))
    }

    @Test
    fun factsTallerThanTheScreenWithTheRowAfterThemLeaveTheScrollToTheCardFocused() {
        val tall = contribution(Template.Facts, Slot.TitleSection, "tall", "a lot")
        val reads = ListedReads(listOf(tall, row)) { c, _ ->
            if (c.key == "tall") ContentRead.Answered(ContributionContent.Facts(manyFacts(60))) else cardsRead
        }
        show(reads)
        focusCard("Elephants Dream")
        press(Key.DirectionDown)
        assertFocusOn("DOWN from more like this", "Monkaa")
        assertTrue("the facts and the row are taller than the screen", focusedBounds().bottom - bounds("requests · a lot").top > screen.height)
        assertInView("the card focused", focusedBounds())
    }

    @Test
    fun factsAfterTheLastRowTallerThanTheScreenLeaveTheScrollToTheCardFocused() {
        val tall = contribution(Template.Facts, Slot.TitleSection, "tall", "a lot")
        val reads = ListedReads(listOf(row, tall)) { c, _ ->
            if (c.key == "tall") ContentRead.Answered(ContributionContent.Facts(manyFacts(60))) else cardsRead
        }
        show(reads)
        focusCard("Elephants Dream")
        press(Key.DirectionDown)
        assertFocusOn("DOWN from more like this", "Monkaa")
        assertTrue("the row and the facts after it are taller than the screen", bounds("value number 60").bottom - focusedBounds().top > screen.height)
        assertInView("the card focused", focusedBounds())
        // The row comes up only as far as it needs, as a row does on a TV:
        // more like this still shows above it.
        assertTrue("more like this went off the top", unclipped(card("Elephants Dream").fetchSemanticsNode()).bottom > screen.top)
    }

    private fun manyFacts(n: Int) = (1..n).map { Fact("fact $it", "value number $it", "") }

    @Test
    fun downOnMoreLikeThisThePagesLastRowStaysOnACardShorterThanTheOnesBesideIt() {
        // A title of no year and no rating: its card has no line under its
        // title.
        similarNow = similar.mapIndexed { i, it -> if (i == 1) it.copy(year = null) else it }
        show(answering())
        focusCard("Caminandes")
        press(Key.DirectionDown)
        assertFocusOn("DOWN on more like this, the last row", "Caminandes")
    }

    @Test
    fun withFactsAloneMoreLikeThisStaysThePagesLastRowAndTheFactsComeIntoViewWithIt() {
        show(answering(facts))
        focusCard("Elephants Dream")
        press(Key.DirectionDown)
        assertFocusOn("DOWN on more like this, the last row", "Elephants Dream")
        assertInView("the facts after more like this", bounds("Anna"))
    }

    @Test
    fun onATitleWithNothingLikeItDownFromTheStarringRowGoesToAnAddonsRow() {
        show(answering(row), id = "m2")
        focusCard("Player 2")
        press(Key.DirectionDown)
        assertFocusOn("DOWN from a starring card", "Monkaa")
    }

    @Test
    fun anEpisodesPageAsksTheSectionsForItsShow() {
        val reads = answering(facts)
        show(reads, id = "e3")
        assertEquals(listOf("this-title s1"), reads.asked.toList())
    }

    @Test
    fun anEpisodesPageWhoseShowCouldntBeReadAsksTheSectionsForItsShowAllTheSame() {
        showFails = true
        val reads = answering(facts)
        show(reads, id = "e3")
        assertEquals(listOf("this-title s1"), reads.asked.toList())
    }

    @Test
    fun aSectionThatFailedOrHoldsNothingIsLeftOutWithItsHeading() {
        val reads = ListedReads(listOf(facts, row)) { c, _ ->
            if (c.key == "similar") ContentRead.Answered(ContributionContent.Cards(emptyList())) else ContentRead.Failed(502)
        }
        show(reads)
        assertEquals(2, reads.asked.size)
        assertEquals(0, compose.onAllNodesWithText("requests", substring = true).fetchSemanticsNodes().size)
        // More like this is the page's last row again.
        focusCard("Elephants Dream")
        press(Key.DirectionDown)
        assertFocusOn("DOWN on more like this", "Elephants Dream")
    }

    @Test
    fun backFromWhatASectionsCardOpenedGivesTheFocusBackToTheCard() {
        val reads = answering(facts, row)
        show(reads)
        focusCard("Elephants Dream")
        press(Key.DirectionDown)
        repeat(4) { press(Key.DirectionRight) }
        assertFocusOn("along the row", "The Daily Dweebs")
        press(Key.DirectionCenter)
        assertEquals("The Daily Dweebs", opened)
        assertEquals(listOf<Leads>(Leads.Title("The Daily Dweebs")), go.went.toList())
        compose.runOnIdle { opened = null }
        settle()
        assertEquals("asked again as the page shows again", 4, reads.asked.size)
        assertFocusOn("BACK", "The Daily Dweebs")
        compose.onNode(isFocused()).assertExists()
        assertTrue(compose.onAllNodes(isFocused() and hasContentDescription("The Daily Dweebs", substring = true)).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun backToTheSectionsCardThatOpenedWhereThePageStayedDrawnAWhileAfterTheOpen() {
        lingers = true
        val reads = answering(facts, row)
        show(reads)
        focusCard("Elephants Dream")
        press(Key.DirectionDown)
        repeat(4) { press(Key.DirectionRight) }
        assertFocusOn("along the row", "The Daily Dweebs")
        press(Key.DirectionCenter)
        assertEquals(listOf<Leads>(Leads.Title("The Daily Dweebs")), go.went.toList())
        // The transition done, what the card opened is over the page; BACK.
        compose.runOnIdle { opened = "The Daily Dweebs" }
        settle()
        compose.runOnIdle { opened = null }
        settle()
        assertFocusOn("BACK", "The Daily Dweebs")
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

package cloud.nalet.chino.tv.ui.addons

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import cloud.nalet.chino.tv.data.addons.COULDNT_LOAD_PAGE
import cloud.nalet.chino.tv.data.addons.ContentOpen
import cloud.nalet.chino.tv.data.addons.ContentRead
import cloud.nalet.chino.tv.data.addons.ActionOutcome
import cloud.nalet.chino.tv.data.addons.ContentAction
import cloud.nalet.chino.tv.data.addons.Contribution
import cloud.nalet.chino.tv.data.addons.ContributionContent
import cloud.nalet.chino.tv.data.addons.ContributionsView
import cloud.nalet.chino.tv.data.addons.NOTHING_HERE_YET
import cloud.nalet.chino.tv.data.addons.NO_CONTRIBUTIONS
import cloud.nalet.chino.tv.data.addons.Place
import cloud.nalet.chino.tv.data.addons.Shown
import cloud.nalet.chino.tv.data.addons.Slot
import cloud.nalet.chino.tv.data.addons.Status
import cloud.nalet.chino.tv.data.addons.StatusState
import cloud.nalet.chino.tv.data.addons.TRY_AGAIN
import cloud.nalet.chino.tv.data.addons.Template
import cloud.nalet.chino.tv.data.api.ReadableRetryAfter
import cloud.nalet.chino.tv.ui.theme.ChinoSignalAmber
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import coil.request.CachePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.Authenticator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 19.C16: what the templates do with the remote and say to a screen reader
 * (19.5, 19.6, 19.12) - where the focus starts, what OK and a held OK do,
 * what takes no focus - and a contribution in its place: asked for while it
 * shows and for the account active, an answer for another account or after
 * the place went showing nowhere, try again asking again; and an addon's
 * pictures kept nowhere on the TV.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class AddonTemplatesTest {
    @get:Rule val compose = createComposeRule()

    private val opened = CopyOnWriteArrayList<ContentOpen>()

    private fun show(content: @Composable (FocusRequester) -> Unit): FocusRequester {
        val first = FocusRequester()
        compose.setContent {
            val context = LocalContext.current
            val pictures = remember(context) { paintedPictures(context) }
            CompositionLocalProvider(LocalAddonPictures provides pictures) {
                ChinoTvTheme {
                    RemoteInput()
                    content(first)
                }
            }
        }
        compose.waitForIdle()
        return first
    }

    private fun focus(first: FocusRequester) {
        compose.runOnIdle { first.requestFocus() }
        compose.waitForIdle()
    }

    @Test
    fun `19_C21 the progress of a page without a title is named by the addon`() {
        show { DetailTemplate("requests", onItsWay(FETCHING).copy(title = ""), ORIGIN, onOpen = {}, onAction = {}, first = it, now = NOW) }
        compose.onNode(hasContentDescription("requests, 62%, 1.4 of 2.2 GB")).assertExists()
    }

    @Test
    fun `19_C21 a row says how many more asked, its progress and each fact as a name and a value, once`() {
        val first = show { ListTemplate(ON_THEIR_WAY, ORIGIN, onOpen = {}, onHold = { _, _ -> }, first = it, now = NOW) }
        focus(first)
        compose.onNode(
            hasContentDescription("Monkaa, 2013, asked by Anna, more: 2, on its way, 3h, 62%, 1.4 of 2.2 GB"),
        ).assertIsFocused()
        compose.onNode(
            hasContentDescription("Caminandes, 2013, waiting, 1h, 67%, 2 of 3 episodes, waiting for a source, failed: 0, last report: 21m"),
        ).assertExists()
        compose.onNode(
            hasContentDescription("Spring, 2019, more: 0, on its way, 5m, 1.4 GB"),
        ).assertExists()
    }

    @Test
    fun `19_C21 only a share not known and on its way has the small loader, and the progress takes no focus`() {
        show { ListTemplate(ON_THEIR_WAY, ORIGIN, onOpen = {}, onHold = null, first = it, now = NOW) }
        assertEquals(1, compose.onAllNodesWithTag(PROGRESS_LOADER_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(ON_THEIR_WAY.size, compose.onAllNodes(isFocusable()).fetchSemanticsNodes().size)
    }

    @Test
    fun `19_C21 a page for one thing has the platforms progress control, named by its title, its value in words`() {
        show { DetailTemplate("requests", onItsWay(FETCHING.copy(failed = 1)), ORIGIN, onOpen = {}, onAction = {}, first = it, now = NOW) }
        val node = compose.onNode(hasContentDescription("Wing It!, 62%, 1.4 of 2.2 GB, failed: 1")).fetchSemanticsNode()
        assertEquals(0.62f, node.config[SemanticsProperties.ProgressBarRangeInfo].current, 0.001f)
        assertNull(node.config.getOrNull(SemanticsProperties.Focused))
    }

    @Test
    fun rowsStartTheFocusOnTheFirstCardOfTheFirstRowAndOkOpensACard() {
        val first = show { RowsTemplate(ROWS, ORIGIN, onOpen = { opened += it }, first = it) }
        focus(first)
        compose.onNode(hasContentDescription("Monkaa, 2013, asked for")).assertIsFocused()

        compose.onNode(hasContentDescription("Sintel, 2010, in library")).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf<ContentOpen>(ContentOpen.Item("Sintel")), opened)
        // A card that leads nowhere has nothing to press.
        assertNull(compose.onNode(hasContentDescription("Coffee Run, 2020")).fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick))
        // A row's title is a heading.
        val heading = compose.onNodeWithText("trending this week").fetchSemanticsNode()
        assertTrue(SemanticsProperties.Heading in heading.config)
    }

    @Test
    fun aCardsHeadingNamesTheAddonAndTheContribution() {
        val first = show { CardsTemplate("requests", "not in the library", TRENDING, ORIGIN, onOpen = { opened += it }, first = it) }
        compose.onNodeWithText("requests · not in the library").assertExists()
        focus(first)
        compose.onNode(hasContentDescription("Monkaa, 2013, asked for")).assertIsFocused()
        assertEquals("requests · discover", headingText("requests", "discover"))
    }

    @Test
    fun aListStartsOnItsFirstRowOkOpensAndAHeldOkOpensItsActions() {
        val held = CopyOnWriteArrayList<String>()
        val first = show { ListTemplate(ITEMS, ORIGIN, onOpen = { opened += it }, onHold = { item, _ -> held += item.title }, first = it, now = NOW) }
        focus(first)
        val wingIt = compose.onNode(hasContentDescription("Wing It!, 2023, asked by Anna, waiting for approval, 5m"))
        wingIt.assertIsFocused()

        wingIt.performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf<ContentOpen>(ContentOpen.Item("wing-it")), opened)

        assertEquals("actions for Wing It!", wingIt.fetchSemanticsNode().config[SemanticsActions.OnLongClick].label)
        wingIt.performSemanticsAction(SemanticsActions.OnLongClick)
        assertEquals(listOf("Wing It!"), held)

        // A row without actions has nothing to hold OK for.
        val monkaa = compose.onNode(hasContentDescription("Monkaa, 2013, on its way, 3h")).fetchSemanticsNode()
        assertNull(monkaa.config.getOrNull(SemanticsActions.OnLongClick))
        // Said with its state first where it warns; a day where it is older than a week.
        compose.onNode(hasContentDescription("Hero, 2018, warning: declined, 20 Oct")).assertExists()
        // A row with actions that leads nowhere opens its actions on a short
        // OK too: a button, and one that does something.
        val hero = compose.onNode(hasContentDescription("Hero, 2018, warning: declined, 20 Oct"))
        assertEquals(androidx.compose.ui.semantics.Role.Button, hero.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        hero.performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, opened.size)
        assertEquals(listOf("Wing It!", "Hero"), held)
    }

    @Test
    fun aPageForOneThingStartsOnItsFirstActionElseOnItsFirstCard() {
        val pressed = CopyOnWriteArrayList<String>()
        val first = show { DetailTemplate("requests", WING_IT, ORIGIN, onOpen = { opened += it }, onAction = { pressed += it.key }, first = it, now = NOW) }
        focus(first)
        compose.onNode(hasText("request") and isFocused()).assertExists()
        compose.onNodeWithText("remove").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("later").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("remove", "later"), pressed)
        compose.onNodeWithContentDescription("year: 2023, runtime: 4 min, genres: animation, comedy").assertExists()
        compose.onNodeWithText("2023 · 4 min · animation, comedy", useUnmergedTree = true).assertDoesNotExist()
        assertTrue(SemanticsProperties.Heading in compose.onNodeWithText("Wing It!").fetchSemanticsNode().config)
    }

    @Test
    fun withoutAnActionThePageStartsOnItsFirstSectionsFirstCard() {
        val first = show { DetailTemplate("requests", WING_IT.copy(actions = emptyList()), ORIGIN, onOpen = { opened += it }, onAction = {}, first = it, now = NOW) }
        focus(first)
        compose.onNode(hasContentDescription("Hero, 2018")).assertIsFocused()
    }

    @Test
    fun aCardWithoutALineStandsAsTallAsOneWithALine() {
        show { CardsTemplate("requests", "discover", listOf(card("Spring", "", "purple"), card("Charge", "2022", "teal")), ORIGIN, onOpen = {}, first = it) }
        val without = compose.onNode(hasContentDescription("Spring")).fetchSemanticsNode().boundsInRoot.height
        val with = compose.onNode(hasContentDescription("Charge, 2022")).fetchSemanticsNode().boundsInRoot.height
        assertEquals("the line's room is kept", with, without, 0.5f)
    }

    @Test
    fun aPageForOneThingsFactsAreDrawnInOneLineWithDotsBetweenThem() {
        assertEquals("2023 · 4 min · animation, comedy", factsLine(WING_IT.facts, NOW))
    }

    @Test
    fun aStatusIsDrawnInItsStatesColoursAWarningInAmber() {
        val neutral = stateColors(StatusState.Neutral)
        assertEquals(ChinoSignalAmber, stateColors(StatusState.Warning).third)
        for (state in listOf(StatusState.Information, StatusState.Success, StatusState.Warning, StatusState.Error)) {
            val (border, fill, text) = stateColors(state)
            assertTrue("$state's border is the neutral one", border != neutral.first)
            assertTrue("$state's fill is the neutral one", fill != neutral.second)
            assertTrue("$state's text is the neutral one", text != neutral.third)
        }
    }

    @Test
    fun factsTakeNoFocusAndAreSaidLabelThenValue() {
        show { FactsTemplate("requests", "about this request", FACTS, now = NOW) }
        compose.onAllNodes(isFocusable()).fetchSemanticsNodes().let { assertEquals(0, it.size) }
        compose.onNodeWithContentDescription("asked by: Anna").assertExists()
        compose.onNodeWithContentDescription("asked: 28 Oct").assertExists()
    }

    @Test
    fun aStatusSaysItsStateWhereItWarnsOrFails() {
        assertEquals("waiting", statusSaid(Status("waiting", StatusState.Neutral)))
        assertEquals("on its way", statusSaid(Status("on its way", StatusState.Information)))
        assertEquals("warning: declined", statusSaid(Status("declined", StatusState.Warning)))
        assertEquals("error: failed", statusSaid(Status("failed", StatusState.Error)))
    }

    @Test
    fun aPageThatCouldntLoadSaysWhyAndTryAgainHasTheFocus() {
        var retried = 0
        show { AddonFailed(status = null, addonTitle = "requests", onRetry = { retried++ }) }
        compose.onNodeWithText(COULDNT_LOAD_PAGE).assertExists()
        compose.onNodeWithText("Can't reach the server.").assertExists()
        compose.onNode(hasText(TRY_AGAIN) and isFocused()).assertExists()
        compose.onNodeWithText(TRY_AGAIN).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, retried)
    }

    @Test
    fun aPageTheAddonDidntAnswerSaysSo() {
        show { AddonFailed(status = 502, addonTitle = "requests", onRetry = {}) }
        compose.onNodeWithText("requests didn't answer.").assertExists()
        compose.onNode(hasText(TRY_AGAIN) and isFocused()).assertExists()
    }

    @Test
    fun eachStateOfAPlaceIsDrawnAsItShouldBe() {
        var shown by mutableStateOf<Shown>(Shown.Nothing)
        val c = contribution(Template.Rows)
        show { AddonShown(c, shown, onRetry = {}) }
        compose.onAllNodes(isFocusable()).fetchSemanticsNodes().let { assertEquals(0, it.size) }

        shown = Shown.Blocks
        compose.waitForIdle()
        val loading = compose.onNodeWithContentDescription(LOADING_NAME).fetchSemanticsNode()
        assertEquals("said once it shows", LiveRegionMode.Polite, loading.config[SemanticsProperties.LiveRegion])
        compose.onAllNodes(isFocusable()).fetchSemanticsNodes().let { assertEquals("the blocks take no focus", 0, it.size) }

        shown = Shown.Empty("Nobody has asked for a title yet.")
        compose.waitForIdle()
        compose.onNodeWithText(NOTHING_HERE_YET).assertExists()
        compose.onNodeWithText("Nobody has asked for a title yet.").assertExists()

        shown = Shown.Empty("")
        compose.waitForIdle()
        compose.onNodeWithText(NOTHING_HERE_YET).assertExists()

        shown = Shown.Drawn(ContributionContent.Rows(ROWS, ""))
        compose.waitForIdle()
        compose.onNodeWithText("trending this week").assertExists()

        shown = Shown.Failed(null)
        compose.waitForIdle()
        compose.onNodeWithText(COULDNT_LOAD_PAGE).assertExists()

        shown = Shown.Gone
        compose.waitForIdle()
        compose.onAllNodesWithText(COULDNT_LOAD_PAGE).fetchSemanticsNodes().let { assertEquals(0, it.size) }
    }

    @Test
    fun aCardThatLeadsNowhereTakesTheFocusAndOffersNothingToPress() {
        val first = show { RowsTemplate(ROWS, ORIGIN, onOpen = { opened += it }, first = it) }
        focus(first)
        val coffeeRun = compose.onNode(hasContentDescription("Coffee Run, 2020"))
        val config = coffeeRun.fetchSemanticsNode().config
        assertNull("a card that leads nowhere can be pressed", config.getOrNull(SemanticsActions.OnClick))
        assertNull("a card that leads nowhere is said as a button", config.getOrNull(SemanticsProperties.Role))
        // It still takes the focus, so the row is moved through card by card.
        coffeeRun.assert(isFocusable())
        coffeeRun.performSemanticsAction(SemanticsActions.RequestFocus)
        coffeeRun.assertIsFocused()
        // One that leads somewhere is pressed as before.
        compose.onNode(hasContentDescription("Charge, 2022")).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf<ContentOpen>(ContentOpen.Item("Charge")), opened)
    }

    @Test
    fun aRowWithNothingToOpenAndNoActionsToHoldTakesTheFocusAndOffersNothingToPress() {
        val list = show { ListTemplate(ITEMS, ORIGIN, onOpen = { opened += it }, onHold = null, first = it, now = NOW) }
        focus(list)
        val hero = compose.onNode(hasContentDescription("Hero, 2018, warning: declined, 20 Oct"))
        assertNull("a row that leads nowhere can be pressed", hero.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick))
        assertNull("a row that leads nowhere is said as a button", hero.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        hero.assert(isFocusable())
        // A row that opens something is still a button.
        val monkaa = compose.onNode(hasContentDescription("Monkaa, 2013, on its way, 3h")).fetchSemanticsNode().config
        assertEquals(androidx.compose.ui.semantics.Role.Button, monkaa.getOrNull(SemanticsProperties.Role))
    }

    @Test
    fun aRowOfAListThatOpensNothingOffersNothingToPressThoughItNamesWhereItLeads() {
        // The place the list is drawn in opens nothing, nor holds a row.
        val list = show { ListTemplate(ITEMS, ORIGIN, onOpen = null, onHold = null, first = it, now = NOW) }
        focus(list)
        val monkaa = compose.onNode(hasContentDescription("Monkaa, 2013, on its way, 3h"))
        assertNull("a row nothing opens can be pressed", monkaa.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick))
        assertNull("a row nothing opens is said as a button", monkaa.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        monkaa.assert(isFocusable())
    }

    @Test
    fun aListInItsPlaceOpensARowsActionsOnAHeldOk() {
        val held = CopyOnWriteArrayList<String>()
        show { AddonShown(contribution(Template.List), Shown.Drawn(ContributionContent.ListOf(ITEMS, "")), onRetry = {}, onHold = { item, _ -> held += item.title }) }
        compose.onNode(hasContentDescription("Wing It!, 2023", substring = true)).performSemanticsAction(SemanticsActions.OnLongClick)
        assertEquals(listOf("Wing It!"), held)
    }

    /** Reads the test answers by hand: each asked read waits for [answer]. */
    private class HandReads(account: String?) : AddonReads {
        var active by mutableStateOf(account)
        val asked = CopyOnWriteArrayList<String>()
        val stopped = CopyOnWriteArrayList<String>()
        val answers = HashMap<String, CompletableDeferred<ContentRead?>>()
        override val origin: String = ORIGIN
        override val view: StateFlow<ContributionsView> = MutableStateFlow(NO_CONTRIBUTIONS)
        override fun account(): String? = active
        override suspend fun read(account: String, c: Contribution, values: Map<String, String>): ContentRead? {
            asked += "$account ${values.values.joinToString()}"
            val answer = CompletableDeferred<ContentRead?>()
            synchronized(answers) { answers[account] = answer }
            try {
                return answer.await()
            } catch (e: CancellationException) {
                stopped += account
                throw e
            }
        }
        fun answer(account: String, read: ContentRead?) = synchronized(answers) { answers.getValue(account) }.complete(read)
        override suspend fun act(account: String, c: Contribution, action: ContentAction): ActionOutcome = ActionOutcome.Dropped
    }

    private val sintelCards = ContentRead.Answered(ContributionContent.Cards(TRENDING))

    @Test
    fun aGroupIsAskedForWhileItShowsAndNothingSettlesOnceItWent() {
        val reads = HandReads("a")
        var showing by mutableStateOf(true)
        show {
            CompositionLocalProvider(LocalAddonReads provides reads) {
                if (showing) AddonContent(contribution(Template.Cards, Slot.SearchGroup, "find", "find"), Place.Group, values = mapOf("words" to "el"))
            }
        }
        assertEquals(listOf("a el"), reads.asked)
        showing = false
        compose.waitForIdle()
        assertEquals("the read stops with its place", listOf("a"), reads.stopped)
        reads.answer("a", sintelCards)
        compose.waitForIdle()
        compose.onAllNodesWithText("requests · find").fetchSemanticsNodes().let { assertEquals(0, it.size) }
    }

    @Test
    fun anAnswerForAnotherAccountShowsNowhereAndTheActiveOneIsAskedAgain() {
        val reads = HandReads("a")
        show {
            CompositionLocalProvider(LocalAddonReads provides reads) {
                AddonContent(contribution(Template.Cards, Slot.SearchGroup, "find", "find"), Place.Group, values = mapOf("words" to "el"))
            }
        }
        reads.active = "b"
        compose.waitForIdle()
        assertEquals(listOf("a el", "b el"), reads.asked)
        assertEquals("the read for the account before stops", listOf("a"), reads.stopped)
        reads.answer("a", sintelCards)
        compose.waitForIdle()
        compose.onAllNodesWithText("requests · find").fetchSemanticsNodes().let { assertEquals(0, it.size) }
        reads.answer("b", sintelCards)
        compose.waitForIdle()
        compose.onNodeWithText("requests · find").assertExists()
    }

    @Test
    fun aPageThatCouldntLoadAsksAgainOnTryAgain() {
        val reads = HandReads("a")
        show {
            CompositionLocalProvider(LocalAddonReads provides reads) {
                AddonContent(contribution(Template.Cards), Place.Page)
            }
        }
        reads.answer("a", ContentRead.Failed(null))
        compose.waitForIdle()
        compose.onNode(hasText(TRY_AGAIN) and isFocused()).assertExists()
        compose.onNodeWithText(TRY_AGAIN).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(2, reads.asked.size)
        reads.answer("a", sintelCards)
        compose.waitForIdle()
        compose.onNodeWithText("requests · discover").assertExists()
    }

    @Test
    fun nobodyActiveAsksNothing() {
        val reads = HandReads(null)
        show {
            CompositionLocalProvider(LocalAddonReads provides reads) {
                AddonContent(contribution(Template.Cards), Place.Page)
            }
        }
        assertTrue(reads.asked.isEmpty())
    }

    @Test
    fun anAddonsPicturesAreKeptNowhereOnTheTvAndGoWithoutABearer() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val loader = AddonPictures.loader(context)
        assertNull("no disk cache", loader.diskCache)
        assertEquals(CachePolicy.DISABLED, loader.defaults.diskCachePolicy)
        assertEquals(CachePolicy.DISABLED, AddonPictures.request(context, ORIGIN + picture("green")).diskCachePolicy)
        val client = addonPictureClient()
        assertNull("no HTTP cache", client.cache)
        assertFalse("no redirect followed", client.followRedirects)
        assertFalse(client.followSslRedirects)
        // No bearer: nothing adds one to a request or answers a 401. The one
        // interceptor reads a response's Retry-After.
        assertTrue("nothing signs it", client.interceptors.isEmpty())
        assertEquals("only the reader of Retry-After", listOf(ReadableRetryAfter), client.networkInterceptors)
        assertSame("no 401 is answered", Authenticator.NONE, client.authenticator)
    }
}

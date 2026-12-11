package cloud.nalet.chino.tv.ui.addons

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import cloud.nalet.chino.tv.data.addons.ContentOpen
import cloud.nalet.chino.tv.data.addons.ContributionContent
import cloud.nalet.chino.tv.data.addons.Leads
import cloud.nalet.chino.tv.data.addons.Shown
import cloud.nalet.chino.tv.data.addons.Slot
import cloud.nalet.chino.tv.data.addons.Template
import cloud.nalet.chino.tv.ui.theme.ChinoTvTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 19.C16, 19.5.3 and 19.5.4: where an open the TV doesn't go to leads - a
 * page of the addon on a TV without its pages. It leads nowhere, OK on it
 * goes nowhere, and it is taken off its card before the card is drawn: each
 * on its own, so that neither holds the other up.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class AddonOpensTest {
    @get:Rule val compose = createComposeRule()

    private val page = contribution(Template.Detail, Slot.Detail, "title", "a title")
    private val toAPage = ContentOpen.Page("title", mapOf("title" to "glass-half"))
    private val toATitle = ContentOpen.Item("demo-sintel")

    @Test
    fun aPageTheTvDoesNotGoToLeadsNowhereAndOkOnItGoesNowhere() {
        val go = RecordedGo()
        var opens: AddonOpens? = null
        compose.setContent {
            CompositionLocalProvider(LocalAddonReads provides ListedReads(listOf(page)), LocalAddonGo provides go) {
                opens = rememberAddonOpens("requests")
            }
        }
        compose.runOnIdle {
            val o = opens!!
            assertFalse("a page the TV doesn't go to leads somewhere", o.leads(toAPage))
            assertTrue("a library title leads nowhere", o.leads(toATitle))
            o.onOpen(toAPage)
            assertEquals("OK on a page the TV doesn't go to went somewhere", emptyList<Leads>(), go.went.toList())
            o.onOpen(toATitle)
            assertEquals(listOf<Leads>(Leads.Title("demo-sintel")), go.went.toList())
        }
    }

    @Test
    fun anOpenThatLeadsNowhereIsTakenOffItsCardSoItHasNothingToPress() {
        val opened = CopyOnWriteArrayList<ContentOpen>()
        // Opens that would open anything: only the content's own say keeps it.
        val opens = AddonOpens(onOpen = { opened += it }, leads = { it !is ContentOpen.Page })
        val cards = ContributionContent.Cards(listOf(card("Glass Half", "", null, open = toAPage), card("Sintel", "2010", null, open = toATitle)))
        compose.setContent {
            CompositionLocalProvider(LocalAddonReads provides ListedReads(emptyList())) {
                ChinoTvTheme {
                    RemoteInput()
                    AddonShown(contribution(Template.Cards, Slot.SearchGroup, "titles", "titles"), Shown.Drawn(cards), onRetry = {}, opens = opens)
                }
            }
        }
        val glassHalf = compose.onNode(hasContentDescription("Glass Half")).fetchSemanticsNode()
        assertNull("a card whose open leads nowhere can be pressed", glassHalf.config.getOrNull(SemanticsActions.OnClick))
        compose.onNode(hasContentDescription("Sintel, 2010")).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf<ContentOpen>(toATitle), opened.toList())
    }
}

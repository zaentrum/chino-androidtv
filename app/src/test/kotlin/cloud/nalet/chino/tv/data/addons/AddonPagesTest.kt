package cloud.nalet.chino.tv.data.addons

import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame

/** 19.C16: where an addon's content leads on a TV (19.5.3, 19.5.4) - a card
 *  or a row of a library title, or of a page for one thing the list names. */
class AddonPagesTest {
    private val list = contributionListOf(Json.parseToJsonElement(LIST))!!.contributions

    private fun page(addon: String, key: String, slot: Slot = Slot.Page) =
        Contribution(addon, "$addon addon", key, slot, if (slot == Slot.Detail) Template.Detail else Template.Rows, if (slot == Slot.Detail) "" else key, "puzzle")

    private val titleThree = ContentOpen.Page("title", mapOf("id" to "3", "kind" to "movie"))

    private fun card(title: String, open: ContentOpen?) = Card(title, "", "", null, open)

    @Test
    fun aCardLeadsToALibraryTitleOrToAPageForOneThingTheListNames() {
        assertEquals(Leads.Title("demo-sintel"), leadsTo(ContentOpen.Item("demo-sintel"), "sample", list))
        assertEquals(
            Leads.Page(AddonRoute("sample", "title", mapOf("id" to "3", "kind" to "movie"))),
            leadsTo(titleThree, "sample", list),
        )
        // A key the list doesn't name, one it names as a page of the
        // addon's own, and another addon's page for one thing lead nowhere.
        assertNull(leadsTo(ContentOpen.Page("gone", emptyMap()), "sample", list))
        assertNull(leadsTo(ContentOpen.Page("discover", emptyMap()), "sample", list))
        assertNull(leadsTo(titleThree, "other", list + page("else", "title", Slot.Detail)))
        assertEquals(
            Leads.Page(AddonRoute("else", "title", titleThree.with)),
            leadsTo(titleThree, "else", list + page("else", "title", Slot.Detail)),
        )
        // A library title leads to its page with no list at all.
        assertEquals(Leads.Title("m1"), leadsTo(ContentOpen.Item("m1"), "sample", emptyList()))
    }

    @Test
    fun anOpenThatLeadsNowhereIsTakenOffItsCardOrRow() {
        val nowhere = ContentOpen.Page("gone", emptyMap())
        val somewhere: (ContentOpen) -> Boolean = { leadsTo(it, "sample", list) != null }
        val cards = ContributionContent.Cards(listOf(card("a", titleThree), card("b", nowhere), card("c", null)))
        assertEquals(listOf(titleThree, null, null), (reachableOpens(cards, somewhere) as ContributionContent.Cards).items.map { it.open })

        val rows = ContributionContent.Rows(listOf(CardRow("new", listOf(card("a", nowhere), card("b", ContentOpen.Item("m1"))))), "nothing")
        val rowsKept = reachableOpens(rows, somewhere) as ContributionContent.Rows
        assertEquals(listOf(null, ContentOpen.Item("m1")), rowsKept.rows.single().items.map { it.open })
        assertEquals("new", rowsKept.rows.single().title)
        assertEquals("nothing", rowsKept.empty)

        val item = ListItem("a", "", "", "", null, "", nowhere, emptyList())
        val listed = ContributionContent.ListOf(listOf(item, item.copy(title = "b", open = titleThree)), "")
        assertEquals(listOf(null, titleThree), (reachableOpens(listed, somewhere) as ContributionContent.ListOf).items.map { it.open })

        val detail = Detail("x", "", emptyList(), "", null, emptyList(), listOf(CardRow("more", listOf(card("a", nowhere), card("b", titleThree)))))
        val one = reachableOpens(ContributionContent.OneThing(detail), somewhere) as ContributionContent.OneThing
        assertEquals(listOf(null, titleThree), one.detail.sections.single().items.map { it.open })

        val facts = ContributionContent.Facts(listOf(Fact("year", "2010", "")))
        assertSame(facts, reachableOpens(facts, somewhere))
    }
}

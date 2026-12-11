package cloud.nalet.chino.tv.data.addons

import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue

/** 19.C16: where an addon's content leads on a TV (19.5.3, 19.5.4) - a card
 *  or a row of a library title, or of a page for one thing the list names -
 *  a page looked up in the list, the pages behind more (19.5.5), and a
 *  page's values on the way to it. */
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

    @Test
    fun aPageIsLookedUpInTheListAndWaitsGoesOrFailsByWhatTheTvKnowsOfIt() {
        val discover = page("requests", "discover")
        val title = page("requests", "title", Slot.Detail)
        val group = page("requests", "find", Slot.SearchGroup)
        val known = listOf(discover, title, group)
        val values = mapOf("id" to "3")
        // A page of the addon's own is handed nothing; a page for one thing
        // the values that opened it.
        assertEquals(PageLookup.Page(discover, emptyMap()), pageLookup(known, AddonRoute("requests", "discover", values), ListKnown.Answered))
        assertEquals(PageLookup.Page(title, values), pageLookup(known, AddonRoute("requests", "title", values), ListKnown.Answered))
        // Named in a slot of no page: gone, whatever the TV knows.
        assertEquals(PageLookup.Gone, pageLookup(known, AddonRoute("requests", "find"), ListKnown.Waiting))
        // Another addon's contribution of that key is not it.
        assertEquals(PageLookup.Gone, pageLookup(known, AddonRoute("other", "discover"), ListKnown.Answered))
        // Not named: by what the TV knows of the list.
        val gone = AddonRoute("requests", "gone")
        assertEquals(PageLookup.Waiting, pageLookup(known, gone, ListKnown.Waiting))
        assertEquals(PageLookup.Gone, pageLookup(known, gone, ListKnown.Answered))
        assertEquals(PageLookup.Gone, pageLookup(emptyList(), gone, ListKnown.Off))
        assertEquals(PageLookup.Failed(null), pageLookup(emptyList(), gone, ListKnown.Unreachable))
        assertEquals(PageLookup.Failed(503), pageLookup(emptyList(), gone, ListKnown.Failed(503)))
        // Named, it shows however the TV came to know the list.
        assertEquals(PageLookup.Page(discover, emptyMap()), pageLookup(known, AddonRoute("requests", "discover"), ListKnown.Failed(502)))
    }

    @Test
    fun moreOffersThePagesInTheListsOrderFourAtTheMost() {
        val pages = (1..5).map { page("a$it", "p$it") }
        val mixed = listOf(page("x", "title", Slot.Detail), pages[0], page("x", "find", Slot.SearchGroup)) + pages.drop(1)
        assertEquals(pages.take(4), pagesInMore(mixed))
        assertEquals(emptyList<Contribution>(), pagesInMore(listOf(page("x", "title", Slot.Detail))))
        assertEquals("discover · requests addon", moreItemName(page("requests", "discover")))
    }

    @Test
    fun aPagesValuesTravelWithItsRouteAndComeBackAsTheyWere() {
        val values = mapOf("title" to "glass half & more = 1/2?", "kind" to "série", "empty" to "", "plus" to "a+b")
        val form = routeValues(values)
        // Sorted by name, each name and value form-encoded.
        assertEquals("empty=&kind=s%C3%A9rie&plus=a%2Bb&title=glass+half+%26+more+%3D+1%2F2%3F", form)
        assertEquals(values, valuesOfRoute(form))
        assertEquals("", routeValues(emptyMap()))
        assertEquals(emptyMap<String, String>(), valuesOfRoute(""))
        // A pair with no name, or that can't be read, is left out.
        assertEquals(mapOf("a" to "1"), valuesOfRoute("a=1&=2&b=%E0%A4%A"))
        assertTrue(valuesOfRoute("&&").isEmpty())
        // A name with no value is handed "".
        assertEquals(mapOf("a" to ""), valuesOfRoute("a"))
    }
}

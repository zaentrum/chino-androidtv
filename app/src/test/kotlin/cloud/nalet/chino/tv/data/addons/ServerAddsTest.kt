package cloud.nalet.chino.tv.data.addons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Settings' group **addons** (19.10, figure 19.21, 19.13), as chino-web's
 * lib/serverAdds.test.ts and the phone check it: each addon of the person's
 * list once, in the order the list first names them, with what it adds in
 * the app's own words; no group for a list that names nothing.
 */
class ServerAddsTest {
    private fun c(addon: String, name: String, key: String, slot: Slot) =
        Contribution(addon, name, key, slot, Template.Cards, key, "puzzle")

    @Test
    fun theGroupsWordsAreTheChapters() {
        assertEquals("addons", ADDONS)
        assertEquals("What the people who run this server added to the app.", ADDONS_SENTENCE)
        assertEquals(listOf("search", "a title's page", "pages"), Adds.entries.map { it.words })
    }

    @Test
    fun aPlaceIsNamedInTheAppsWords() {
        assertEquals(Adds.Search, addsOf(Slot.SearchGroup))
        assertEquals(Adds.TitlePage, addsOf(Slot.TitleSection))
        assertEquals(Adds.Pages, addsOf(Slot.Page))
        assertEquals(Adds.Pages, addsOf(Slot.Detail))
    }

    @Test
    fun eachAddonIsOneRowInTheOrderTheListFirstNamesIt() {
        val list = listOf(
            c("sample", "Sample addon", "discover", Slot.Page),
            c("requests", "Requests", "asked", Slot.TitleSection),
            c("sample", "Sample addon", "find", Slot.SearchGroup),
            c("sample", "Sample addon", "title", Slot.Detail),
            c("sample", "Sample addon", "more", Slot.TitleSection),
        )
        assertEquals(
            listOf(
                AddonAdds("sample", "Sample addon", listOf(Adds.Search, Adds.TitlePage, Adds.Pages)),
                AddonAdds("requests", "Requests", listOf(Adds.TitlePage)),
            ),
            addonsGroup(list),
        )
    }

    @Test
    fun twoAddonsOfOneNameAreTwoRows() {
        val list = listOf(
            c("one", "Requests", "find", Slot.SearchGroup),
            c("two", "Requests", "discover", Slot.Page),
        )
        assertEquals(
            listOf(AddonAdds("one", "Requests", listOf(Adds.Search)), AddonAdds("two", "Requests", listOf(Adds.Pages))),
            addonsGroup(list),
        )
    }

    @Test
    fun aRowIsNamedAsTheListFirstNamesItsAddon() {
        val list = listOf(
            c("sample", "Sample addon", "find", Slot.SearchGroup),
            c("sample", "Sample", "discover", Slot.Page),
        )
        assertEquals("Sample addon", addonsGroup(list)!!.single().name)
    }

    @Test
    fun aListThatNamesNothingHasNoGroup() {
        assertNull(addonsGroup(emptyList()))
    }

    @Test
    fun whatAnAddonAddsIsSaidInOneLine() {
        assertEquals("search · a title's page · pages", addsText(listOf(Adds.Search, Adds.TitlePage, Adds.Pages)))
        assertEquals("pages", addsText(listOf(Adds.Pages)))
        assertEquals("", addsText(emptyList()))
    }
}

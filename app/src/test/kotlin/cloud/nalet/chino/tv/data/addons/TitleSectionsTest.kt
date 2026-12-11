package cloud.nalet.chino.tv.data.addons

import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

/** 19.C16: an addon's sections on a title's page (19.5.2) - how many, the
 *  title they are asked for, and how they stand on a TV's page. */
class TitleSectionsTest {
    private val list = contributionListOf(Json.parseToJsonElement(LIST))!!.contributions

    private fun section(key: String) = Contribution("sample", "Sample addon", key, Slot.TitleSection, Template.Facts, key, "puzzle")

    @Test
    fun aTitlesPageShowsThreeSectionsInTheOrderOfTheList() {
        assertEquals(listOf("about", "more"), titleSectionsOf(list).map { it.key })
        val four = listOf(section("a"), list.first { it.key == "find" }, section("b"), section("c"), section("d"))
        assertEquals(listOf("a", "b", "c"), titleSectionsOf(four).map { it.key })
    }

    @Test
    fun aSectionIsAskedForAFilmOrASeriesAndForAnEpisodesShow() {
        assertEquals("demo-sintel", sectionTitleId("movie", null, "demo-sintel"))
        assertEquals("s1", sectionTitleId("series", null, "s1"))
        assertEquals("s1", sectionTitleId("episode", "s1", "e1"))
        assertNull(sectionTitleId("episode", null, "e1"))
        assertNull(sectionTitleId("episode", "", "e1"))
        assertNull(sectionTitleId("season", "s1", "x1"))
        assertNull(sectionTitleId(null, null, "x1"))
        assertNull(sectionTitleId("movie", null, ""))
    }

    @Test
    fun aSectionIsHandedTheTitleAlone() {
        val about = list.first { it.key == "about" }
        assertEquals(mapOf("title" to "demo-sintel"), sectionValues("demo-sintel"))
        assertEquals(
            "/api/portal/contributions/chino/sample/about?title=demo-sintel",
            contentPath(about, sectionValues("demo-sintel")),
        )
        assertEquals(
            "/api/portal/contributions/chino/sample/about?title=a%3Ab%2Fc",
            contentPath(about, sectionValues("a:b/c")),
        )
    }

    @Test
    fun factsGoWithTheRowAfterThemAndTheLastFactsWithThePagesLastRow() {
        // f: facts, r: a row of cards.
        val g = sectionGroups(listOf("f1", "r1", "f2", "f3", "r2", "f4")) { it.startsWith("r") }
        assertEquals(listOf(listOf("f1") to "r1", listOf("f2", "f3") to "r2"), g.rows)
        assertEquals(listOf("f4"), g.trailing)
        assertEquals(SectionGroups(emptyList(), listOf("f1", "f2")), sectionGroups(listOf("f1", "f2")) { it.startsWith("r") })
        assertEquals(SectionGroups(listOf(emptyList<String>() to "r1"), emptyList()), sectionGroups(listOf("r1")) { it.startsWith("r") })
        assertEquals(SectionGroups(emptyList<Pair<List<String>, String>>(), emptyList()), sectionGroups(emptyList<String>()) { true })
    }
}

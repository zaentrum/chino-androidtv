package cloud.nalet.chino.tv.data.addons

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/** 19.C16: the list of what the server's addons add, read as chino-web
 *  reads it (docs/chino, addons in the apps, 19.3 and 19.8). */
class ContributionListTest {
    private fun json(s: String): JsonElement = Json.parseToJsonElement(s)

    private fun entry(
        addon: String = "sample",
        key: String = "find",
        slot: String = "search.group",
        template: String = "cards",
        title: String? = "open titles",
        addonTitle: String? = "Sample addon",
        icon: String = "",
    ): String {
        val t = title?.let { "\"title\": ${JsonPrimitive(it)}," } ?: ""
        val a = addonTitle?.let { "\"addonTitle\": ${JsonPrimitive(it)}," } ?: ""
        return """{"addon": "$addon", "key": "$key", "slot": "$slot", "template": "$template", $t $a "icon": "$icon"}"""
    }

    private fun list(vararg entries: String, schema: String = "1") =
        json("""{"schema": $schema, "readAt": "2026-12-10T18:03:07Z", "contributions": [${entries.joinToString(",")}], "newer": []}""")

    @Test
    fun theSampleListIsReadWhole() {
        val list = contributionListOf(json(LIST))!!
        assertEquals(1, list.schema)
        assertEquals("2026-12-10T18:03:07Z", list.readAt)
        assertEquals(
            listOf("find", "about", "more", "discover", "kept", "title"),
            list.contributions.map { it.key },
        )
        val find = list.contributions.first()
        assertEquals(Contribution("sample", "Sample addon", "find", Slot.SearchGroup, Template.Cards, "open titles", "puzzle"), find)
        assertEquals("globe", list.contributions.first { it.key == "discover" }.icon)
        assertEquals("list-video", list.contributions.first { it.key == "kept" }.icon)
        // A page for one thing is named by what it shows.
        assertEquals("", list.contributions.last().title)
    }

    @Test
    fun aSchemaOtherThanOneUpToTheOneAskedIsNoList() {
        assertEquals(1, contributionListOf(list(entry(), schema = "1"))?.schema)
        assertEquals(1, contributionListOf(list(entry(), schema = "1.0"))?.schema)
        assertNull(contributionListOf(list(entry(), schema = "2")))
        assertNull(contributionListOf(list(entry(), schema = "0")))
        assertNull(contributionListOf(list(entry(), schema = "1.5")))
        assertNull(contributionListOf(list(entry(), schema = "\"1\"")))
        assertNull(contributionListOf(list(entry(), schema = "true")))
        assertNull(contributionListOf(json("""{"contributions": []}""")))
        assertNull(contributionListOf(json("""[]""")))
        assertNull(contributionListOf(null))
        // A newer app asks with a higher schema; a schema is a whole number.
        assertEquals(2, contributionListOf(list(entry(), schema = "2"), asked = 2)?.schema)
        assertNull(contributionListOf(list(entry(), schema = "1.5"), asked = 2))
    }

    @Test
    fun whatIsNoContributionTheAppKnowsIsLeftOutWhole() {
        val read = contributionListOf(
            list(
                entry(addon = "Sample"), // not an addon's key
                entry(addon = "-sample"),
                entry(key = "Find"), // not a contribution's key
                entry(key = "f".repeat(33)),
                entry(slot = "home.row"), // a slot the app doesn't know
                entry(template = "rows"), // a template the slot doesn't take
                entry(key = "section", slot = "title.section", template = "rows"),
                entry(key = "page", slot = "page", template = "cards"),
                entry(key = "detail", slot = "detail", template = "facts"),
                entry(title = null), // a group without a title
                entry(title = " \u200E "), // a title that says nothing
                entry(key = "kept", slot = "page", template = "list", title = "kept"),
                entry(key = "kept", slot = "page", template = "list", title = "kept again"), // named twice
                "\"not a contribution\"",
            ),
        )!!
        assertEquals(listOf("kept"), read.contributions.map { it.key })
        assertEquals("kept", read.contributions.single().title)
    }

    @Test
    fun ofEachSlotTheFirstOnesAsManyAsTheAppShows() {
        val groups = (1..3).map { entry(key = "g$it") }
        val sections = (1..4).map { entry(key = "s$it", slot = "title.section", template = "facts") }
        val pages = (1..5).map { entry(key = "p$it", slot = "page", template = "rows") }
        val details = (1..6).map { entry(key = "d$it", slot = "detail", template = "detail", title = null) }
        val read = contributionListOf(list(*(groups + sections + pages + details).toTypedArray()))!!
        assertEquals(listOf("g1", "g2"), inSlot(read.contributions, Slot.SearchGroup).map { it.key })
        assertEquals(listOf("s1", "s2", "s3"), inSlot(read.contributions, Slot.TitleSection).map { it.key })
        assertEquals(listOf("p1", "p2", "p3", "p4"), inSlot(read.contributions, Slot.Page).map { it.key })
        // A page for one thing has no such limit.
        assertEquals(6, inSlot(read.contributions, Slot.Detail).size)
    }

    @Test
    fun aPageForOneThingIsNamedByWhatItShowsNotByTheList() {
        val read = contributionListOf(list(entry(key = "title", slot = "detail", template = "detail", title = "a title")))!!
        assertEquals("", read.contributions.single().title)
    }

    @Test
    fun aTitleAndAnAddonsNameArePlainTextCutAtForty() {
        val long = "a".repeat(45)
        val read = contributionListOf(list(entry(title = long, addonTitle = "Sample\u202Eaddon"), entry(key = "two", title = "  Sintel  ")))!!
        val c = read.contributions.first()
        assertEquals(40, codePointCount(c.title))
        assertTrue(c.title.endsWith(CUT))
        assertEquals("Sample addon", c.addonTitle)
        assertEquals("Sintel", read.contributions[1].title)
    }

    @Test
    fun anAddonWithoutANameIsNamedByItsKey() {
        val read = contributionListOf(list(entry(addonTitle = null), entry(key = "two", addonTitle = "  ")))!!
        assertEquals(listOf("sample", "sample"), read.contributions.map { it.addonTitle })
    }

    @Test
    fun anIconOutsideThePortalsPaletteIsThePuzzle() {
        val read = contributionListOf(
            list(
                entry(key = "p1", slot = "page", template = "rows", icon = "globe"),
                entry(key = "p2", slot = "page", template = "rows", icon = "javascript:alert(1)"),
            ),
        )!!
        assertEquals(listOf("globe", "puzzle"), read.contributions.map { it.icon })
    }

    @Test
    fun theNewerOnesAreNamed() {
        val read = contributionListOf(
            json("""{"schema": 1, "contributions": [], "newer": [{"addon": "sample", "key": "next"}, {"addon": ""}, 3]}"""),
        )!!
        assertEquals(listOf(NewerContribution("sample", "next")), read.newer)
        assertEquals("", read.readAt)
    }

    @Test
    fun aContributionIsFoundInTheListAlone() {
        val read = contributionListOf(json(LIST))!!.contributions
        assertEquals("kept", findContribution(read, "sample", "kept")?.key)
        assertNull(findContribution(read, "other", "kept"))
        assertNull(findContribution(read, "sample", "gone"))
    }
}

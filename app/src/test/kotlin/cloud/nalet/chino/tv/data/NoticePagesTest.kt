package cloud.nalet.chino.tv.data

import cloud.nalet.chino.tv.data.addons.AddonRoute
import cloud.nalet.chino.tv.data.addons.ContentOpen
import cloud.nalet.chino.tv.data.addons.Contribution
import cloud.nalet.chino.tv.data.addons.Slot
import cloud.nalet.chino.tv.data.addons.Template
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 19.C16: a notice that opens a page of its addon's (19.5.6), as chino-web's
 * lib/notices.ts has it since 19.C13 and the phone since 19.C15: its open
 * read as a card's is, and the page opened only where the person's list
 * names it as a page for one thing; a notice about a title opens the title.
 */
class NoticePagesTest {
    private val list = listOf(
        Contribution("sample", "Sample addon", "find", Slot.SearchGroup, Template.Cards, "open titles", "puzzle"),
        Contribution("sample", "Sample addon", "discover", Slot.Page, Template.Rows, "discover", "globe"),
        Contribution("sample", "Sample addon", "title", Slot.Detail, Template.Detail, "", "puzzle"),
        Contribution("requests", "requests", "request", Slot.Detail, Template.Detail, "", "puzzle"),
    )

    /** A notice as portal-api posts it, with [open] as its JSON. */
    private fun notice(open: String?, addon: String = "sample", link: String = "", itemId: String = ""): Notice {
        val o = if (open == null) "" else ""","open":$open"""
        val raw = """{"notices":[{"id":"4c8c48d6-e0b4-479e-9d04-65fc79bbe604","addon":"$addon","addonTitle":"Sample addon",""" +
            """"addonIcon":"puzzle","title":"Sintel, an open film","body":"","link":"$link","itemId":"$itemId"$o,""" +
            """"createdAt":"2026-12-10T22:56:08.524668Z","readAt":null}],"unread":1,"available":true}"""
        return noticeListOf(Json.parseToJsonElement(raw)).notices.single()
    }

    private val sintel = """{"key":"title","with":{"id":"3","kind":"movie"}}"""

    @Test
    fun aNoticesOpenIsReadAsACardsIs() {
        assertEquals(ContentOpen.Page("title", mapOf("id" to "3", "kind" to "movie")), notice(sintel).open)
        assertEquals(ContentOpen.Page("title", emptyMap()), notice("""{"key":"title","with":{}}""").open)
        // None, or none of a shape the chapter allows.
        assertNull(notice(null).open)
        assertNull(notice("null").open)
        assertNull(notice(""""title"""").open)
        assertNull(notice("""{"key":"title"}""").open)
        assertNull(notice("""{"key":"Title!","with":{}}""").open)
        assertNull(notice("""{"key":"title","with":{"id":3}}""").open)
        assertNull(notice("""{"key":"title","with":{"id":"a\nb"}}""").open)
        // A library title is no page of the addon's.
        assertNull(notice("""{"item":"demo-sintel"}""").open)
    }

    @Test
    fun aNoticeOpensThePageForOneThingTheListNames() {
        assertEquals(AddonRoute("sample", "title", mapOf("id" to "3", "kind" to "movie")), noticePage(notice(sintel), list))
        assertEquals("open page", OPEN_PAGE)
    }

    @Test
    fun aPageTheListDoesntNameAsAPageForOneThingOpensNothing() {
        // The addon's own page, not one for one thing.
        assertNull(noticePage(notice("""{"key":"discover","with":{}}"""), list))
        // Another addon's page for one thing, by the same key.
        assertNull(noticePage(notice(sintel, addon = "other"), list))
        // A key the list doesn't name: switched off, or the addon removed.
        assertNull(noticePage(notice("""{"key":"gone","with":{}}"""), list))
        // While the list is still asked for, or couldn't be read.
        assertNull(noticePage(notice(sintel), emptyList()))
        // A notice that names no page, and one whose open is of no shape.
        assertNull(noticePage(notice(null), list))
        assertNull(noticePage(notice("""{"key":"title"}""", link = "/i/demo-sintel"), list))
    }

    @Test
    fun aNoticeAboutATitleOpensTheTitleNotThePage() {
        val both = notice(sintel, itemId = "demo-sintel")
        assertEquals("demo-sintel", noticeItemId(both))
        assertNull(noticePage(both, list))
    }
}

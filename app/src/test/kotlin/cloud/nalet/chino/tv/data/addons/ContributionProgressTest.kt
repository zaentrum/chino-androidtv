package cloud.nalet.chino.tv.data.addons

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

/**
 * 19.C21: a progress in what an addon adds - read defensively, written as the
 * value line in the person's language, said to a screen reader, and read
 * again while something is on its way.
 */
class ContributionProgressTest {
    private val en = Locale.US

    private fun read(json: String) = progressOf(Json.parseToJsonElement(json))

    private val fetching = read(
        """{"state":"active","share":62,"done":1400000000,"total":2200000000,"speed":12000000,"left":240}""",
    )!!

    @Test
    fun `19_C21 the value line is the share, the size, the speed, the time left and the addons text`() {
        assertEquals("62% · 1.4 of 2.2 GB · 12 MB/s · about 4 minutes left", valueLine(fetching, en))
        val show = read("""{"share":67,"done":1,"total":2,"episodes":{"done":2,"of":3},"text":"from a friend"}""")!!
        assertEquals("67% · 2 of 3 episodes · from a friend", valueLine(show, en))
        assertEquals("62\u00a0%", shareText(62.0, Locale.GERMANY))
        assertEquals("1,4 of 2,2 GB", sizeText(1.4e9, 2.2e9, Locale.GERMANY))
        assertEquals("1.0 of 1.6 GB", sizeText(1e9, 1.6e9, en))
        assertEquals("3 of 15 GB", sizeText(3e9, 15e9, en))
        assertEquals("512 kB", bytesText(512_000.0, en))
        assertEquals("less than a minute left", leftText(59.0, en))
        assertEquals("about 1 hour left", leftText(3_600.0, en))
        assertEquals("about 3 days left", leftText(3 * 86_400.0, en))
        assertEquals("99%", shareText(99.7, en))
        assertEquals("100%", shareText(100.0, en))
    }

    @Test
    fun `19_C21 small and round values are written as meant, and episodes of none are none`() {
        assertEquals("0 of 0 B", sizeText(0.0, 0.0, en))
        assertEquals("256 of 512 B", sizeText(256.0, 512.0, en))
        assertEquals("1 B/s", speedText(1.0, en))
        assertEquals("0.5 of 1.0 GB", sizeText(5e8, 999_999_999.0, en))
        assertEquals("1 GB", bytesText(999_600_000.0, en))
        assertEquals("999 MB", bytesText(999_400_000.0, en))
        assertEquals("1 MB/s", speedText(999_999.0, en))
        assertEquals("1 kB", bytesText(999.6, en))
        assertEquals("1.4 of 2.0 GB", sizeText(1.4e9, 2e9, en))
        assertEquals("1 of 2 GB", sizeText(1e9, 2e9, en))
        assertNull(read("""{"episodes":{"done":0,"of":0}}"""))
        assertEquals("1 of 2 B", valueLine(read("""{"done":1,"total":2,"episodes":{"done":0,"of":0}}""")!!, en))
    }

    @Test
    fun `19_C21 nothing moves while it waits or failed, so no speed and no time left`() {
        for (state in listOf("waiting", "failed")) {
            val p = read("""{"state":"$state","share":62,"speed":5,"left":240,"text":"waiting for a source"}""")!!
            assertEquals("62% · waiting for a source", valueLine(p, en))
        }
        assertEquals("62%", valueLine(read("""{"share":62,"speed":0,"left":240}""")!!, en))
    }

    @Test
    fun `19_C21 a value of the wrong kind or out of its range is left out, a count of 0 is kept`() {
        val p = read(
            """{"state":"odd","share":101,"done":5,"total":4,"speed":-1,"left":"9","episodes":{"done":1.5,"of":3},
               "failed":0,"lastReport":"2026-02-30T10:00:00Z","text":"here"}""",
        )!!
        assertEquals(Progress(ProgressState.Active, null, null, null, null, null, null, "here", 0, ""), p)
        assertNull(read("""{"failed":2,"lastReport":"2026-11-02T10:00:00Z"}"""))
        assertNull(read("{}"))
        assertNull(progressOf(null))
        assertNull(read("""{"share":1,"failed":10000}""")!!.failed)
        assertNull(read("""{"share":1,"failed":"2"}""")!!.failed)
        assertEquals(0, wholeCount(Json.parseToJsonElement("0")))
    }

    @Test
    fun `19_C21 a rows more and both progresses are read with the content`() {
        val list = contentOf(
            Json.parseToJsonElement(
                """{"addon":"requests","key":"requests","template":"list","items":[
                   {"title":"Sintel","more":0,"progress":{"state":"waiting","share":10}},
                   {"title":"Monkaa","more":"3","progress":{"state":"active"}}]}""",
            ),
            Contribution("requests", "requests", "requests", Slot.Page, Template.List, "requests", ""),
        ) as ContributionContent.ListOf
        assertEquals(listOf(0, null), list.items.map { it.more })
        assertEquals(listOf(ProgressState.Waiting, null), list.items.map { it.progress?.state })
        val page = contentOf(
            Json.parseToJsonElement("""{"addon":"requests","key":"title","template":"detail","progress":{"share":10}}""") as JsonObject,
            Contribution("requests", "requests", "title", Slot.Detail, Template.Detail, "", ""),
        ) as ContributionContent.OneThing
        assertEquals(10.0, page.detail.progress!!.share!!, 0.0)
    }

    @Test
    fun `19_C21 a screen reader hears the share, the amount, the text and each fact as a name and a value`() {
        val p = fetching.copy(text = "from a friend", failed = 0, lastReport = "2026-11-02T11:00:00Z")
        assertEquals("62%, 1.4 of 2.2 GB, from a friend, failed: 0, last report: 1h", spokenValue(p, { "1h" }, en))
        assertEquals(ProgressFact("more", "0"), moreFact(0, en))
        assertNull(moreFact(null, en))
    }

    private fun thing(key: String, status: String?, state: ProgressState?) = ProgressThing(
        key,
        key,
        status?.let { Status(it, StatusState.Neutral) },
        state?.let { Progress(it, 50.0, null, null, null, null, null, "", null, "") },
    )

    @Test
    fun `19_C21 read again every 5 seconds while one moves, every 30 while all wait, else never`() {
        assertEquals(5_000L, readAgainIn(listOf(thing("a", null, ProgressState.Waiting), thing("b", null, ProgressState.Active))))
        assertEquals(30_000L, readAgainIn(listOf(thing("a", null, ProgressState.Waiting), thing("b", null, ProgressState.Failed))))
        assertNull(readAgainIn(listOf(thing("a", null, ProgressState.Failed), thing("b", "ready", null))))
    }

    @Test
    fun `19_C21 told are a changed status and the end of a progress, never a number`() {
        val before = listOf(thing("a", "on its way", ProgressState.Active), thing("b", "on its way", ProgressState.Active))
        assertEquals(emptyList<String>(), toldOnRead(before, before.map { it.copy(progress = it.progress!!.copy(share = 70.0)) }))
        assertEquals(
            listOf("a, being prepared", "b, on its way"),
            toldOnRead(before, listOf(thing("a", "being prepared", ProgressState.Active), thing("b", "on its way", null))),
        )
        assertEquals(listOf("a, 50%"), toldOnRead(listOf(thing("a", null, ProgressState.Active)), listOf(thing("a", null, ProgressState.Failed))))
    }

    private fun followed(title: String, open: ContentOpen?, vararg values: String) = ListItem(
        title, "", "", "", null, "", open,
        values.map { ContentAction("cancel", "cancel", mapOf("item" to JsonPrimitive(it)), false, "") },
    )

    private val shared = ContentOpen.Item("one-page")

    @Test
    fun `19_C21 a row is known by where it leads and the values its actions carry, its title only without both`() {
        val one = followRows(null, listOf(followed("A", shared, "ep-1"), followed("A", shared, "ep-2")))
        val left = followRows(one, listOf(followed("B", shared, "ep-2")))
        assertEquals(listOf(one.keys[1]), left.keys)
        assertEquals(listOf(0), left.closes)
        // Other actions with the same values: the same row.
        val renamed = followed("A", null, "ep-1").let { row -> row.copy(actions = row.actions.map { it.copy(key = "again") }) }
        val two = followRows(null, listOf(followed("A", null, "ep-1")))
        assertEquals(two.keys, followRows(two, listOf(renamed)).keys)
        // Neither: by its title; another title in its place is another row.
        val three = followRows(null, listOf(followed("A", null), followed("B", null)))
        assertEquals(listOf(three.keys[1]), followRows(three, listOf(followed("B", null))).keys)
        assertFalse(followRows(three, listOf(followed("C", null))).keys.single() in three.keys)
    }

    @Test
    fun `19_C21 rows known by the same - one leaving closes the menus of the others`() {
        val a = followRows(null, listOf(followed("A", shared), followed("B", shared)))
        val gone = followRows(a, listOf(followed("B", shared)))
        assertEquals(listOf(a.keys[1]), gone.keys)
        assertEquals(listOf(1), gone.closes)
        val same = followRows(null, listOf(followed("A", shared), followed("A", shared)))
        assertEquals(2, same.keys.toSet().size)
        assertEquals(same.keys, followRows(same, same.items).keys)
        assertFalse(followRows(same, listOf(followed("A", shared))).keys.single() in same.keys)
    }

    private fun item(title: String, open: ContentOpen?, state: ProgressState? = null) =
        ListItem(title, "", "", "", null, "", open, emptyList(), progress = thing(title, null, state).progress)

    private fun list(state: ProgressState?, share: Double = 50.0): ContentRead {
        val it = item("Sintel", null, state)
        return ContentRead.Answered(ContributionContent.ListOf(listOf(it.copy(progress = it.progress?.copy(share = share))), ""))
    }

    /** A page's place on a clock moved by hand, each read answered by hand. */
    private class Page(scope: CoroutineScope) {
        val clock = HandClock()
        val answers = mutableListOf<CompletableDeferred<ContentRead>>()
        val place = ContentPlace(scope, clock, Place.Page, { "viewer" }) {
            CompletableDeferred<ContentRead>().also { answers += it }.await()
        }
        val reads get() = answers.size

        fun answer(read: ContentRead) {
            answers.last().complete(read)
        }
    }

    private fun page(run: (Page) -> Unit) = runTest {
        val scope = CoroutineScope(Job() + UnconfinedTestDispatcher(testScheduler))
        run(Page(scope).also { it.place.open(); it.place.seen(true) })
        scope.cancel()
    }

    @Test
    fun `19_C21 a page reads again one read at a time, and no more once none is on its way`() = page { p ->
        p.answer(list(ProgressState.Active))
        p.clock.advance(4_999)
        assertEquals(1, p.reads)
        p.clock.advance(1)
        assertEquals(2, p.reads)
        // The next is timed from the end of the one before.
        p.clock.advance(60_000)
        assertEquals(2, p.reads)
        p.answer(list(ProgressState.Waiting))
        p.clock.advance(29_999)
        assertEquals(2, p.reads)
        p.clock.advance(1)
        assertEquals(3, p.reads)
        p.answer(list(null))
        p.clock.advance(600_000)
        assertEquals(3, p.reads)
    }

    @Test
    fun `19_C21 a read that failed keeps what shows and is tried again`() = page { p ->
        p.answer(list(ProgressState.Active))
        val shown = p.place.shown.value
        p.clock.advance(5_000)
        p.answer(ContentRead.Failed(503))
        assertEquals(shown, p.place.shown.value)
        p.clock.advance(5_000)
        assertEquals(3, p.reads)
    }

    @Test
    fun `19_C21 hidden it reads nothing, and back in front at once`() = page { p ->
        p.answer(list(ProgressState.Active))
        p.place.seen(false)
        p.clock.advance(600_000)
        assertEquals(1, p.reads)
        p.place.seen(true)
        assertEquals(2, p.reads)
        // Hidden while a read is under way: its answer arms nothing.
        p.place.seen(false)
        p.answer(list(ProgressState.Active, 60.0))
        p.clock.advance(600_000)
        assertEquals(2, p.reads)
    }

    @Test
    fun `19_C21 the place gone reads no more`() = page { p ->
        p.answer(list(ProgressState.Active))
        p.place.close()
        p.clock.advance(600_000)
        assertEquals(1, p.reads)
        assertEquals(0, p.clock.armed)
    }
}

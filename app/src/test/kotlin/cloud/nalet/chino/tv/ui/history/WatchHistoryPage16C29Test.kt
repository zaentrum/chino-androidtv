package cloud.nalet.chino.tv.ui.history

import android.os.Looper
import cloud.nalet.chino.tv.data.api.ViewingMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch

/**
 * The watch history on a page of its own (change 16.C29): years with their
 * totals, months with their counts, the opening rule, a month loaded only
 * once it is expanded, the viewer's zone in both requests, the day of the
 * viewer's zone, and the choice that matches nothing or a month that
 * couldn't load.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
class WatchHistoryPage16C29Test {
    private val server = FakeHistoryServer()

    private fun months(vararg pairs: Pair<String, Int>) = pairs.map { MonthState(it.first, it.second) }

    @Test
    fun `16C29 a year's total is the sum of its months and its heading says it`() {
        val years = yearsOf(months("2026-11" to 12, "2026-10" to 30, "2026-01" to 100, "2025-12" to 4))
        assertEquals(listOf("2026", "2025"), years.map { it.year })
        assertEquals(listOf(142, 4), years.map { it.total })
        assertEquals("2026 (142)", yearHeading(years[0]))
        assertEquals(listOf("2026-11", "2026-10", "2026-01"), years[0].months.map { it.month })
        assertEquals("November 2026", monthHeading("2026-11"))
    }

    @Test
    fun `16C29 it opens with the current year and its current month, the rest collapsed`() {
        val ms = months("2026-11" to 3, "2026-10" to 2, "2025-12" to 4)
        assertEquals(Opening(setOf("2026"), setOf("2026-11")), openingOf(ms, "2026-11"))
        // A current month in the middle of the history opens that one, not the newest.
        assertEquals(Opening(setOf("2026"), setOf("2026-10")), openingOf(ms, "2026-10"))
    }

    @Test
    fun `16C29 with nothing in the current month it opens with the newest year and its newest month`() {
        val ms = months("2026-03" to 3, "2026-01" to 2, "2025-12" to 4)
        assertEquals(Opening(setOf("2026"), setOf("2026-03")), openingOf(ms, "2026-11"))
        assertEquals(Opening(emptySet(), emptySet()), openingOf(emptyList(), "2026-11"))
    }

    @Test
    fun `16C29 the page opens with the current month read and nothing else`() {
        val vm = server.viewModel()
        val s = await(vm) { it.loaded().isNotEmpty() }
        assertEquals(listOf("2026-11"), s.loaded())
        assertEquals(setOf("2026"), s.openYears)
        assertEquals(setOf("2026-11"), s.openMonths)
        assertEquals(listOf(3, 2, 1, 4), s.months.map { it.count })
        assertEquals(
            listOf("months all Europe/Zurich", "viewings all 2026-11 Europe/Zurich 60 0"),
            server.asked.toList(),
        )
    }

    @Test
    fun `16C29 OK on a heading expands and collapses it, and a month is read only when it is expanded`() {
        val vm = server.viewModel()
        await(vm) { it.loaded().isNotEmpty() }
        // A year opened or closed asks nothing.
        vm.toggleYear("2025")
        var s = vm.state.value as HistoryUiState.Ready
        assertEquals(setOf("2026", "2025"), s.openYears)
        vm.toggleYear("2025")
        assertEquals(setOf("2026"), (vm.state.value as HistoryUiState.Ready).openYears)
        assertEquals(2, server.asked.size)
        // A month opened is read, once.
        vm.toggleMonth("2026-10")
        s = await(vm) { it.loaded().size == 2 }
        assertEquals(setOf("2026-11", "2026-10"), s.openMonths)
        assertEquals(listOf("m2", "e1"), s.months.first { it.month == "2026-10" }.items.map { it.id })
        // Closed, it keeps its rows; opened again, it asks nothing.
        vm.toggleMonth("2026-10")
        assertEquals(setOf("2026-11"), (vm.state.value as HistoryUiState.Ready).openMonths)
        vm.toggleMonth("2026-10")
        // Opening a month already read decides at once; nothing was sent.
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, server.asked.count { it.startsWith("viewings all 2026-10") })
        // A month never opened was never asked.
        assertEquals(0, server.asked.count { it.contains("2026-03") || it.contains("2025-12") })
    }

    @Test
    fun `16C29 the device's zone goes with both requests`() {
        val vm = server.viewModel(zone = "Pacific/Auckland")
        await(vm) { it.loaded().isNotEmpty() }
        assertTrue(server.asked.all { it.contains("Pacific/Auckland") })
        assertEquals(2, server.asked.size)
    }

    @Test
    fun `16C29 the day shown is the day of the viewer's zone, never of UTC`() {
        // 30 minutes after midnight on the 2nd at +01:00 is still the 1st in UTC.
        assertEquals(2, dayOfViewing("2026-11-02T00:30:00+01:00"))
        // 23:30 on the 30th at -08:00 is the 1st of the next month in UTC.
        assertEquals(30, dayOfViewing("2026-11-30T23:30:00-08:00"))
        assertEquals(9, dayOfViewing("2026-03-09T10:00:00+01:00"))
        assertNull(dayOfViewing(null))
        assertNull(dayOfViewing("soon"))
    }

    @Test
    fun `16C29 a month is read in pages as its rows are reached`() {
        val many = (1..130).map { server.row("m$it", "movie", "2026-11-%02dT10:00:00+01:00".format(1 + it % 28)) }
        server.rows["all 2026-11"] = many
        server.months["all"] = listOf(ViewingMonth("2026-11", 130))
        val vm = server.viewModel()
        var s = await(vm) { it.loaded().isNotEmpty() }
        assertEquals(60, s.months[0].items.size)
        assertTrue(s.months[0].more)
        vm.loadMore("2026-11")
        s = await(vm) { it.months[0].items.size == 120 }
        vm.loadMore("2026-11")
        s = await(vm) { it.months[0].items.size == 130 }
        assertTrue(!s.months[0].more)
        assertEquals(listOf(0, 60, 120), server.asked.filter { it.startsWith("viewings") }.map { it.split(' ').last().toInt() })
        val before = server.asked.size
        vm.loadMore("2026-11")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("nothing is asked once the month is in", before, server.asked.size)
        // The page loads ahead of the last row, not at the first.
        assertTrue(!nearEnd(0, 60))
        assertTrue(nearEnd(55, 60))
    }

    @Test
    fun `16C29 a title watched twice is two rows`() {
        val vm = server.viewModel()
        val s = await(vm) { it.loaded().isNotEmpty() }
        assertEquals(listOf("m3", "e2", "m3"), s.months[0].items.map { it.id })
    }

    @Test
    fun `16C29 the choice asks the months again with its counts, and the opening rule applies again`() {
        val vm = server.viewModel()
        await(vm) { it.loaded().isNotEmpty() }
        vm.setKind(HistoryKind.Movies)
        val s = await(vm) { it.kind == HistoryKind.Movies && it.loaded().isNotEmpty() }
        assertEquals(listOf("2026-11", "2025-12"), s.months.map { it.month })
        assertEquals(listOf(1, 1), s.months.map { it.count })
        assertEquals(listOf(1, 1), yearsOf(s.months).map { it.total })
        assertTrue("months movies Europe/Zurich" in server.asked)
        assertTrue("viewings movies 2026-11 Europe/Zurich 60 0" in server.asked)
    }

    @Test
    fun `16C29 a choice that matches nothing keeps the choice and has no months`() {
        val vm = server.viewModel()
        await(vm) { it.loaded().isNotEmpty() }
        vm.setKind(HistoryKind.Shows)
        val s = await(vm) { it.kind == HistoryKind.Shows && !it.reading }
        assertTrue(s.months.isEmpty())
        assertNull(s.monthsFailure)
    }

    @Test
    fun `16C29 only the last choice is drawn when an answer comes late`() {
        val vm = server.viewModel()
        await(vm) { it.loaded().isNotEmpty() }
        val hold = CountDownLatch(1)
        server.movieHold = hold
        vm.setKind(HistoryKind.Movies)
        vm.setKind(HistoryKind.All)
        hold.countDown()
        await(vm) { it.kind == HistoryKind.All && it.loaded().isNotEmpty() }
        // If the held request of the movies was sent, its answer came back by now;
        // either way it must not be drawn.
        server.movieAnswered.await(2, java.util.concurrent.TimeUnit.SECONDS)
        repeat(100) { shadowOf(Looper.getMainLooper()).idle(); Thread.yield() }
        val last = vm.state.value as HistoryUiState.Ready
        assertEquals(HistoryKind.All, last.kind)
        assertEquals(listOf(3, 2, 1, 4), last.months.map { it.count })
    }

    @Test
    fun `16C29 a month that couldn't load keeps the months and is retried for that month only`() {
        server.failMonth = "2026-11"
        val vm = server.viewModel()
        var s = await(vm) { m -> m.months.any { it.failure != null } }
        assertEquals(listOf(3, 2, 1, 4), s.months.map { it.count })
        assertNotNull(s.months[0].failure)
        assertTrue(!s.months[0].loaded)
        // Another month opens and reads on its own.
        vm.toggleMonth("2026-10")
        s = await(vm) { it.months[1].loaded }
        assertNotNull(s.months[0].failure)
        val before = server.asked.count { it.startsWith("viewings") }
        vm.retryMonth("2026-11")
        s = await(vm) { it.months[0].loaded }
        assertNull(s.months[0].failure)
        assertEquals(listOf("m3", "e2", "m3"), s.months[0].items.map { it.id })
        assertEquals("only that month was asked again", before + 1, server.asked.count { it.startsWith("viewings") })
    }

    @Test
    fun `16C29 a show whose title couldn't be read is asked for again with the next page that needs it`() {
        server.itemFailures = 1
        val vm = server.viewModel()
        var s = await(vm) { it.loaded().isNotEmpty() }
        // November's episode asked for its show, and that failed.
        await(vm) { server.itemFailures <= 0 }
        assertTrue(s.seriesTitles.isEmpty())
        vm.toggleMonth("2026-10")
        s = await(vm) { it.seriesTitles["show"] == "Show" }
        assertEquals("Show", s.seriesTitles["show"])
    }

    @Test
    fun `16C29 a month read in full by one page asks for no page after it`() {
        val sixty = (1..60).map { server.row("m$it", "movie", "2026-11-%02dT10:00:00+01:00".format(1 + it % 28)) }
        server.rows["all 2026-11"] = sixty
        server.months["all"] = listOf(ViewingMonth("2026-11", 60))
        val vm = server.viewModel()
        val s = await(vm) { it.loaded().isNotEmpty() }
        assertTrue(!s.months[0].more)
        vm.loadMore("2026-11")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, server.asked.count { it.startsWith("viewings") })
    }
}

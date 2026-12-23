package cloud.nalet.chino.tv.ui.history

import cloud.nalet.chino.tv.data.api.LoadFailure
import cloud.nalet.chino.tv.data.model.Item

/** The choice above the watch history (change 16.C29): what chino-api is asked
 *  for as `kind` ([query]), and the chip's name. */
enum class HistoryKind(val query: String, val label: String) {
    All("all", "all"),
    Movies("movies", "movies"),
    Shows("shows", "shows"),
}

/** How the history is listed (change 16.C32): each viewing by its date, as
 *  the page opens, or each title once by how often it was watched. */
enum class HistoryView(val label: String) {
    ByDate("by date"),
    MostWatched("most watched"),
}

/** The period "most watched" counts in, in the viewer's zone. */
enum class HistoryPeriod(val query: String, val label: String) {
    ThisYear("this_year", "this year"),
    LastYear("last_year", "last year"),
    AllTime("all_time", "all time"),
}

/** The view above the history and, under "most watched", the list of the
 *  chosen period and choice as far as it is read. */
data class Ranking(
    /** The server ranks a history: the two views are offered. */
    val offered: Boolean = false,
    val view: HistoryView = HistoryView.ByDate,
    val period: HistoryPeriod = HistoryPeriod.AllTime,
    /** The titles, in chino-api's order. */
    val items: List<Item> = emptyList(),
    /** Where the next page starts. */
    val read: Int = 0,
    /** The first page is in. */
    val loaded: Boolean = false,
    /** A page is being read. */
    val loading: Boolean = false,
    /** A page of more may follow. */
    val more: Boolean = true,
    /** Why the last page couldn't be read; the titles read stay. */
    val failure: LoadFailure? = null,
)

/** One month of the history: its count under the choice, and the viewings read
 *  of it so far. */
data class MonthState(
    /** "2026-11". */
    val month: String,
    val count: Int,
    /** The viewings read, newest first, a title once for each viewing. */
    val items: List<Item> = emptyList(),
    /** The first page is in. */
    val loaded: Boolean = false,
    /** A page is being read. */
    val loading: Boolean = false,
    /** A page of more may follow. */
    val more: Boolean = true,
    /** Why the last page couldn't be read; the rows read stay. */
    val failure: LoadFailure? = null,
)

/** A year of the history: its months, newest first, and their sum. */
data class YearGroup(val year: String, val months: List<MonthState>) {
    val total: Int get() = months.sumOf { it.count }
}

private val MonthNames = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
)

private fun parts(month: String): Pair<Int, Int>? {
    val year = month.substringBefore('-', "").toIntOrNull() ?: return null
    val m = month.substringAfter('-', "").toIntOrNull() ?: return null
    return if (m in 1..12) year to m else null
}

/** "2026-11" -> "2026". */
fun yearOf(month: String): String = month.substringBefore('-')

/** "2026-11" -> "November 2026"; a month it can't read stays as it came. */
fun monthHeading(month: String): String {
    val (year, m) = parts(month) ?: return month
    return "${MonthNames[m - 1]} $year"
}

/** A year's heading with its total: "2026 (142)". */
fun yearHeading(group: YearGroup): String = "${group.year} (${group.total})"

/** The months, newest first, as years, newest first; a year's total is the sum
 *  of its months. */
fun yearsOf(months: List<MonthState>): List<YearGroup> =
    months.groupBy { yearOf(it.month) }.map { (year, ms) -> YearGroup(year, ms) }

/** What is open when the page opens: the years and the months. */
data class Opening(val years: Set<String>, val months: Set<String>)

/** The page opens with the current year and its current month expanded and
 *  the rest collapsed; with nothing in the current month, the newest year and
 *  its newest month. [months] come newest first. */
fun openingOf(months: List<MonthState>, currentMonth: String): Opening {
    if (months.isEmpty()) return Opening(emptySet(), emptySet())
    val shown = months.firstOrNull { it.month == currentMonth }?.month ?: months.first().month
    return Opening(setOf(yearOf(shown)), setOf(shown))
}

/** The day of the month of a viewing, from the `watched_at` chino-api writes in
 *  the offset of the zone the app sent ("2026-11-02T00:30:00+01:00" -> 2):
 *  the day of that zone, never of UTC. Null for what isn't a date. */
fun dayOfViewing(watchedAt: String?): Int? {
    if (watchedAt == null || watchedAt.length < 10) return null
    val day = watchedAt.substring(8, 10).toIntOrNull() ?: return null
    return day.takeIf { it in 1..31 }
}

/** Focus this many rows from the last row read of a month asks for its next page. */
internal const val LOAD_AHEAD = 5

/** Whether the row at [index] of [total] read is near enough to the end that
 *  the month's next page should be read. */
internal fun nearEnd(index: Int, total: Int): Boolean = index >= total - LOAD_AHEAD

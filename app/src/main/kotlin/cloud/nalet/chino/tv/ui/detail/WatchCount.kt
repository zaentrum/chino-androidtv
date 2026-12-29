package cloud.nalet.chino.tv.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import java.util.Locale

/** "watched once", "watched 3 times"; for a show's full run-throughs
 *  ([runThrough]) "watched through once", "watched through 2 times". Null
 *  for none: the page then says nothing (6.C27). */
internal fun watchCountWords(count: Int, runThrough: Boolean = false): String? {
    if (count <= 0) return null
    val watched = if (runThrough) "watched through" else "watched"
    return if (count == 1) "$watched once" else "$watched $count times"
}

/** "all accounts: 1 time", "all accounts: 5 times"; a show's viewings per
 *  episode ([perEpisode]) always with one decimal, "all accounts: 1.0 times".
 *  Null where the server sends no number: the page then says nothing (6.C29).
 *  A 0 it sends is said. */
internal fun allAccountsWords(number: Double?, perEpisode: Boolean = false): String? {
    if (number == null) return null
    val said = if (perEpisode) String.format(Locale.ROOT, "%.1f", number) else number.toInt().toString()
    return "all accounts: $said ${if (said == "1") "time" else "times"}"
}

private val DAY_MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

/** The server's "2026-11-05" as "5 nov 2026". The day is the server's, in
 *  the zone asked for: no date arithmetic here. Null for anything else. */
internal fun viewingDay(day: String): String? {
    val (year, month, date) = day.split('-').takeIf { it.size == 3 } ?: return null
    val name = month.toIntOrNull()?.let { DAY_MONTHS.getOrNull(it - 1) } ?: return null
    val number = date.toIntOrNull() ?: return null
    return "$number $name $year"
}

/** How often, under that how often all accounts did ([allAccounts], 6.C29)
 *  and then every day as the server lists them, newest first: side by side,
 *  wrapping, so many viewings stay a few lines. For a count of none, the line
 *  of all accounts alone; without that too, nothing. Text only: the remote's
 *  focus passes it by. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WatchCount(
    count: Int,
    days: List<String>,
    wordsColor: Color,
    daysColor: Color,
    style: TextStyle,
    runThrough: Boolean = false,
    allAccounts: String? = null,
) {
    val words = watchCountWords(count, runThrough)
    if (words == null && allAccounts == null) return
    Column {
        words?.let { Text(text = it, color = wordsColor, style = style) }
        allAccounts?.let { Text(text = it, color = wordsColor, style = style) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            days.mapNotNull(::viewingDay).forEach { Text(text = it, color = daysColor, style = style) }
        }
    }
}

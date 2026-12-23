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

/** "watched once", "watched 3 times"; for a show's full run-throughs
 *  ([runThrough]) "watched through once", "watched through 2 times". Null
 *  for none: the page then says nothing (6.C27). */
internal fun watchCountWords(count: Int, runThrough: Boolean = false): String? {
    if (count <= 0) return null
    val watched = if (runThrough) "watched through" else "watched"
    return if (count == 1) "$watched once" else "$watched $count times"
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

/** How often, and under that every day as the server lists them, newest
 *  first: side by side, wrapping, so many viewings stay a few lines. Nothing
 *  for a count of none. Text only: the remote's focus passes it by. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WatchCount(
    count: Int,
    days: List<String>,
    wordsColor: Color,
    daysColor: Color,
    style: TextStyle,
    runThrough: Boolean = false,
) {
    val words = watchCountWords(count, runThrough) ?: return
    Column {
        Text(text = words, color = wordsColor, style = style)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            days.mapNotNull(::viewingDay).forEach { Text(text = it, color = daysColor, style = style) }
        }
    }
}

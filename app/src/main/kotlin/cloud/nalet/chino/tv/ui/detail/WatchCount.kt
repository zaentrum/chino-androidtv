package cloud.nalet.chino.tv.ui.detail

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.ChinoQuietButton
import cloud.nalet.chino.tv.ui.theme.ChinoSurface
import cloud.nalet.chino.tv.ui.theme.FocusKind
import cloud.nalet.chino.tv.ui.theme.focusStyle
import cloud.nalet.chino.tv.ui.theme.rememberItemFocus
import java.util.Locale
import kotlinx.coroutines.launch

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

/** How many viewing days a page or a row shows before it counts the rest
 *  (6.C30). */
private const val SHOWN_DAYS = 3

/** The open box's height at most: a few days, the next one cut, so it shows
 *  that there is more. */
private val DAYS_BOX_HEIGHT = 120.dp

/** How often, under that how often all accounts did ([allAccounts], 6.C29)
 *  and then the days as the server lists them, newest first: side by side,
 *  wrapping. Of more than [SHOWN_DAYS], the newest and "and 12 more" (6.C30).
 *  For a count of none, the line of all accounts alone; without that too,
 *  nothing.
 *
 *  Text only, the remote's focus passing it by, unless [opens]: on a title's
 *  page "and 12 more" is a button that opens every day in a box in the same
 *  place, "show less" under it. */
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
    opens: Boolean = false,
) {
    val words = watchCountWords(count, runThrough)
    if (words == null && allAccounts == null) return
    val said = days.mapNotNull(::viewingDay)
    val rest = said.size - SHOWN_DAYS
    var open by rememberSaveable { mutableStateOf(false) }
    // A press moves the focus on to what took the pressed button's place;
    // a page coming back with the box open moves nothing.
    var pressed by remember { mutableStateOf(false) }
    val box = remember { FocusRequester() }
    val more = remember { FocusRequester() }
    LaunchedEffect(open) {
        if (!pressed) return@LaunchedEffect
        pressed = false
        withFrameNanos {}
        (if (open) box else more).requestFocus()
    }
    Column {
        words?.let { Text(text = it, color = wordsColor, style = style) }
        allAccounts?.let { Text(text = it, color = wordsColor, style = style) }
        if (opens && open && rest > 0) {
            // Room around the box and the button for their ring and growth.
            Column(
                modifier = Modifier.padding(top = ChinoFocus.Room),
                verticalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap),
            ) {
                DaysBox(said, daysColor, style, Modifier.focusRequester(box))
                ChinoQuietButton(onClick = { pressed = true; open = false }) { Text("show less") }
            }
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                said.take(SHOWN_DAYS).forEach {
                    Text(text = it, color = daysColor, style = style, modifier = Modifier.align(Alignment.CenterVertically))
                }
                if (rest > 0) {
                    val label = "and $rest more"
                    if (opens) {
                        ChinoQuietButton(
                            onClick = { pressed = true; open = true },
                            modifier = Modifier.align(Alignment.CenterVertically).focusRequester(more),
                        ) { Text(label) }
                    } else {
                        Text(text = label, color = daysColor, style = style)
                    }
                }
            }
        }
    }
}

/** Every day, one a line, in a box of limited height. It takes the focus as
 *  one item: up and down scroll it, and past its first or last line they move
 *  the focus on. */
@Composable
private fun DaysBox(days: List<String>, color: Color, style: TextStyle, modifier: Modifier = Modifier) {
    val focus = rememberItemFocus()
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { 40.dp.toPx() }
    Column(
        modifier = modifier
            .width(200.dp)
            .heightIn(max = DAYS_BOX_HEIGHT)
            .focusStyle(focus, FocusKind.Row, surface = ChinoSurface)
            .onPreviewKeyEvent { e ->
                val by = when (e.key) {
                    Key.DirectionDown -> step.takeIf { scroll.canScrollForward }
                    Key.DirectionUp -> (-step).takeIf { scroll.canScrollBackward }
                    else -> null
                }
                if (by != null && e.type == KeyEventType.KeyDown) scope.launch { scroll.animateScrollBy(by) }
                by != null
            }
            .focusable()
            .testTag("viewing days")
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        days.forEach { Text(text = it, color = ChinoFocus.text(color, focus.focused), style = style) }
    }
}

package cloud.nalet.chino.tv.ui.detail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.RectangleShape
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.nalet.chino.tv.ui.theme.AsksSomething
import cloud.nalet.chino.tv.ui.theme.ChinoBg
import cloud.nalet.chino.tv.ui.theme.ChinoBorder
import cloud.nalet.chino.tv.ui.theme.ChinoButton
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.ChinoSignalAmber
import cloud.nalet.chino.tv.ui.theme.ChinoSurface
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.FocusKind
import cloud.nalet.chino.tv.ui.theme.focusStyle
import cloud.nalet.chino.tv.ui.theme.rememberItemFocus
import cloud.nalet.chino.tv.ui.theme.scrim
import kotlinx.coroutines.launch
import java.util.GregorianCalendar

/**
 * A calendar day without a time or a zone, for the day a title was watched
 * (change 16.C30). By hand: java.time is not there below API 26.
 */
data class Day(val year: Int, val month: Int, val day: Int) : Comparable<Day> {
    override fun compareTo(other: Day): Int =
        compareValuesBy(this, other, Day::year, Day::month, Day::day)

    /** `YYYY-MM-DD`, as chino-api takes it. */
    override fun toString(): String = String.format(java.util.Locale.ROOT, "%04d-%02d-%02d", year, month, day)

    companion object {
        /** The earliest day the control goes back to. */
        const val FIRST_YEAR = 1900

        fun daysIn(year: Int, month: Int): Int = when (month) {
            2 -> if (GregorianCalendar().isLeapYear(year)) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }
    }
}

/** The three parts of a [Day] the control steps. */
enum class DayPart { Day, Month, Year }

/**
 * [from] one step of [part] up ([delta] +1, later) or down (-1, earlier),
 * the day kept inside its month and never later than [today]. A part
 * stops at the end of its range rather than wrapping, so the control
 * can't be walked past today by accident.
 */
fun stepDay(from: Day, part: DayPart, delta: Int, today: Day): Day {
    val stepped = when (part) {
        DayPart.Day -> from.copy(day = (from.day + delta).coerceIn(1, Day.daysIn(from.year, from.month)))
        DayPart.Month -> {
            val m = (from.month + delta).coerceIn(1, 12)
            from.copy(month = m, day = from.day.coerceAtMost(Day.daysIn(from.year, m)))
        }
        DayPart.Year -> {
            val y = (from.year + delta).coerceIn(Day.FIRST_YEAR, today.year)
            from.copy(year = y, day = from.day.coerceAtMost(Day.daysIn(y, from.month)))
        }
    }
    return if (stepped > today) today else stepped
}

/** How a mark with a day went. */
enum class MarkOutcome {
    Done,

    /** The server refused a day later than today (400, watched_on_in_future). */
    InFuture,

    /** Not marked: no answer, or another refusal. */
    Failed,
}

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/**
 * "When did you watch it?": **Today** (focused first; it marks as it always
 * did, [onToday]) or **choose a day** (the day control, then **mark as
 * watched**), and **cancel**; BACK cancels. The remote works the control:
 * Left and Right move between day, month and year, Up and Down step the
 * part, a day later than [today] can't be reached, and where the server
 * still refuses one ([MarkOutcome.InFuture]) the dialog says so and stays.
 */
@Composable
fun MarkDayDialog(
    today: Day,
    onToday: () -> Unit,
    onDay: suspend (Day) -> MarkOutcome,
    onDismiss: () -> Unit,
    /** The button that takes the chosen day: **mark as watched**, or **change day**
     *  for a viewing of the watch history (16.C31). */
    confirmLabel: String = "mark as watched",
) {
    AsksSomething()
    BackHandler(onBack = onDismiss)
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf(false) }
    var day by remember { mutableStateOf(today) }
    var refused by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    val dayCell = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    LaunchedEffect(choosing) { if (choosing) runCatching { dayCell.requestFocus() } }
    Box(modifier = Modifier.fillMaxSize().scrim(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .width(460.dp)
                .background(ChinoSurface)
                .border(1.dp, ChinoBorder, RectangleShape)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(text = "When did you watch it?", style = MaterialTheme.typography.titleLarge, color = ChinoFg)
            Row(horizontalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap)) {
                ChinoButton(onClick = onToday, modifier = Modifier.focusRequester(first)) { Text("Today") }
                ChinoButton(onClick = { choosing = true }) { Text("choose a day") }
                if (!choosing) ChinoButton(onClick = onDismiss) { Text("cancel") }
            }
            if (choosing) {
                Row(horizontalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap), verticalAlignment = Alignment.CenterVertically) {
                    DayPartCell(
                        shown = day.day.toString(), name = "day",
                        onStep = { d -> day = stepDay(day, DayPart.Day, d, today); refused = false },
                        modifier = Modifier.focusRequester(dayCell),
                    )
                    DayPartCell(
                        shown = MONTHS[day.month - 1], name = "month",
                        onStep = { d -> day = stepDay(day, DayPart.Month, d, today); refused = false },
                    )
                    DayPartCell(
                        shown = day.year.toString(), name = "year",
                        onStep = { d -> day = stepDay(day, DayPart.Year, d, today); refused = false },
                    )
                }
                if (refused) Text(text = "A day can't be later than today.", color = ChinoSignalAmber, fontSize = 15.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap)) {
                    ChinoButton(
                        onClick = {
                            if (busy) return@ChinoButton
                            busy = true
                            scope.launch {
                                when (onDay(day)) {
                                    MarkOutcome.InFuture -> refused = true
                                    else -> Unit
                                }
                                busy = false
                            }
                        },
                    ) { Text(confirmLabel) }
                    ChinoButton(onClick = onDismiss) { Text("cancel") }
                }
            }
        }
    }
}

/** One part of the day control: focusable, Up and Down step it. */
@Composable
private fun DayPartCell(shown: String, name: String, onStep: (Int) -> Unit, modifier: Modifier = Modifier) {
    val focus = rememberItemFocus()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("▲", color = ChinoText, fontSize = 12.sp)
        Box(
            modifier = modifier
                .width(84.dp)
                .focusStyle(focus, FocusKind.Row, surface = ChinoBg)
                .border(1.dp, ChinoBorder, RectangleShape)
                .semantics { contentDescription = name }
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (e.key) {
                        Key.DirectionUp -> { onStep(1); true }
                        Key.DirectionDown -> { onStep(-1); true }
                        else -> false
                    }
                }
                .focusable()
                .padding(vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(shown, color = ChinoFg, fontSize = 18.sp)
        }
        Text("▼", color = ChinoText, fontSize = 12.sp)
    }
}

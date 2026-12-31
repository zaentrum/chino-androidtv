package cloud.nalet.chino.tv.ui.history

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import cloud.nalet.chino.tv.ui.theme.AsksSomething
import cloud.nalet.chino.tv.ui.theme.ReturnFocus
import cloud.nalet.chino.tv.ui.theme.focusFirstOf
import cloud.nalet.chino.tv.ui.theme.rememberReturnFocus
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.api.LoadFailure
import cloud.nalet.chino.tv.data.auth.Account
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.episodeCode
import cloud.nalet.chino.tv.ui.addons.EmptyState
import cloud.nalet.chino.tv.ui.browse.timesWatchedLabel
import cloud.nalet.chino.tv.ui.detail.viewingDay
import cloud.nalet.chino.tv.ui.library.FilterChip
import cloud.nalet.chino.tv.ui.library.TvSideRail
import cloud.nalet.chino.tv.ui.library.TvTopBar
import cloud.nalet.chino.tv.ui.theme.ChinoAccent
import cloud.nalet.chino.tv.ui.theme.ChinoBg
import cloud.nalet.chino.tv.ui.theme.ChinoBorder
import cloud.nalet.chino.tv.ui.theme.ChinoButton
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.asPress
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoPage
import cloud.nalet.chino.tv.ui.theme.ChinoSurface
import cloud.nalet.chino.tv.ui.theme.ChinoDangerButton
import cloud.nalet.chino.tv.ui.theme.ChinoSignalAmber
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.scrim
import cloud.nalet.chino.tv.ui.detail.MarkDayDialog
import cloud.nalet.chino.tv.ui.detail.MarkOutcome
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import cloud.nalet.chino.tv.ui.theme.FocusKind
import cloud.nalet.chino.tv.ui.theme.LoadError
import cloud.nalet.chino.tv.ui.theme.Shell
import cloud.nalet.chino.tv.ui.theme.causeSentence
import cloud.nalet.chino.tv.ui.theme.focusStyle
import cloud.nalet.chino.tv.ui.theme.rememberItemFocus
import coil.compose.AsyncImage

/** The words of the history (sections 16.8 and 16.9 of the specification). */
internal const val HISTORY_TITLE = "watch history"
internal const val HISTORY_EMPTY = "nothing watched yet"
internal const val HISTORY_EMPTY_LINE = "A movie or an episode shows here once you finish it, or mark it as watched."
internal const val HISTORY_FAILED = "couldn't load your watch history"
internal const val HISTORY_NO_MATCH = "nothing matches this choice"
internal const val MONTH_FAILED = "couldn't load this month"
internal const val TRY_AGAIN = "try again"
internal const val CHANGE_DAY = "change day"
internal const val DELETE = "delete"
internal const val DELETE_QUESTION = "Delete this viewing?"
internal const val DELETE_LINE = "It is taken off your watch history."

/**
 * The watch history on a page of its own (change 16.C29), opened from settings'
 * account group: a heading for each year with its total, inside it a heading
 * for each month with its count, under the choice of all, movies or shows. OK
 * on a heading opens or closes it and the focus stays on it; a month's
 * viewings load in pages once it is open. OK on a viewing opens the title.
 * Where the server ranks a history (16.C32), a choice above switches to "most
 * watched": each title once, for a period.
 */
@Composable
fun HistoryScreen(
    viewModel: HistoryViewModel,
    onItemSelected: (String) -> Unit,
    onHomeNav: () -> Unit = {},
    onMoviesNav: () -> Unit = {},
    onSeriesNav: () -> Unit = {},
    onSearch: () -> Unit = {},
    onSettings: () -> Unit = {},
    onWatchlist: () -> Unit = {},
    onZapNav: () -> Unit,
    onAccountClick: () -> Unit = {},
    noticesBell: cloud.nalet.chino.tv.ui.notices.NoticesBell? = null,
    activeAccount: Account? = null,
) {
    val state by viewModel.state.collectAsState()
    val ranking by viewModel.ranking.collectAsState()
    val scope = rememberCoroutineScope()
    // The month headings' focus targets: a retry that succeeds takes its item
    // away, and so does a viewing that moves or goes: the focus goes to its
    // heading first.
    val headings = remember { HashMap<String, FocusRequester>() }
    // The row action that opened a question, and the button to give the focus
    // back to when the question closes without a change.
    var asking by remember { mutableStateOf<RowAsk?>(null) }
    ChinoPage {
        Row(modifier = Modifier.fillMaxSize()) {
            TvSideRail(
                activeType = null,
                settingsActive = true,
                onHome = onHomeNav,
                onMovies = onMoviesNav,
                onSeries = onSeriesNav,
                onWatchlist = onWatchlist,
                onZap = onZapNav,
                onSettings = onSettings,
            )
            Column(modifier = Modifier.fillMaxHeight().weight(1f)) {
                TvTopBar(
                    onSearch = onSearch,
                    noticesBell = noticesBell,
                    activeAccount = activeAccount,
                    onAccountClick = onAccountClick,
                )
                when (val s = state) {
                    HistoryUiState.Loading -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(Shell.Gutter),
                    ) {
                        item { Heading() }
                        item { GreyRows(5) }
                    }
                    is HistoryUiState.Error -> LoadError(
                        title = HISTORY_FAILED,
                        failure = s.failure,
                        onRetry = viewModel::load,
                    )
                    is HistoryUiState.Ready -> ReadyContent(
                        s, ranking, viewModel, onItemSelected, headings,
                        onAsk = { asking = it },
                    )
                }
            }
        }
        // 16.C31: the day question of 16.C30 for a viewing, or the delete's.
        asking?.let { ask ->
            val viewingId = ask.item.viewingId ?: return@let
            val done = {
                asking = null
                // The row moves or goes: its month's heading takes the focus.
                runCatching { headings[ask.month]?.requestFocus() }
                Unit
            }
            val back = { asking = null; runCatching { ask.returnTo.requestFocus() }; Unit }
            if (ask.delete) {
                ConfirmDeleteViewingDialog(
                    // The question closes at once; the focus waits for the answer:
                    // the row's button where it failed, the heading where the row went.
                    onConfirm = {
                        asking = null
                        scope.launch {
                            if (viewModel.delete(viewingId)) done() else runCatching { ask.returnTo.requestFocus() }
                        }
                    },
                    onDismiss = back,
                )
            } else {
                MarkDayDialog(
                    today = remember(ask) { viewModel.today() },
                    onToday = {
                        asking = null
                        scope.launch {
                            if (viewModel.changeDay(viewingId, viewModel.today()) == MarkOutcome.Done) done()
                            else runCatching { ask.returnTo.requestFocus() }
                        }
                    },
                    onDay = { day ->
                        viewModel.changeDay(viewingId, day).also {
                            if (it == MarkOutcome.Done) done() else if (it == MarkOutcome.Failed) back()
                        }
                    },
                    onDismiss = back,
                    confirmLabel = CHANGE_DAY,
                )
            }
        }
    }
}

/** A question opened from a viewing's row: its day, or its deletion. */
private class RowAsk(val item: Item, val month: String, val delete: Boolean, val returnTo: FocusRequester)

/**
 * The question before a viewing is deleted (the design system's confirm, as
 * the Watchlist's delete): "cancel" has the focus, the danger button is
 * **delete**. BACK cancels.
 */
@Composable
private fun ConfirmDeleteViewingDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AsksSomething()
    BackHandler(onBack = onDismiss)
    val cancel = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { cancel.requestFocus() } }
    Box(modifier = Modifier.fillMaxSize().scrim(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .width(460.dp)
                .background(ChinoSurface)
                .border(1.dp, ChinoBorder, RectangleShape)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(text = DELETE_QUESTION, style = MaterialTheme.typography.titleLarge, color = ChinoFg)
            Text(text = DELETE_LINE, color = ChinoText, fontSize = 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap)) {
                ChinoButton(onClick = onDismiss, modifier = Modifier.focusRequester(cancel)) { Text("cancel") }
                ChinoDangerButton(onClick = onConfirm) { Text(DELETE) }
            }
        }
    }
}

@Composable
private fun Heading() {
    Text(
        text = HISTORY_TITLE,
        style = MaterialTheme.typography.headlineMedium,
        color = ChinoFg,
        fontSize = 34.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(bottom = 16.dp),
    )
}

@Composable
private fun ReadyContent(
    state: HistoryUiState.Ready,
    ranking: Ranking,
    viewModel: HistoryViewModel,
    onItemSelected: (String) -> Unit,
    headings: MutableMap<String, FocusRequester>,
    onAsk: (RowAsk) -> Unit,
) {
    // Where the focus goes before "try again" takes itself away (16.C32).
    val mostChip = remember { FocusRequester() }
    val lastRanked = remember { FocusRequester() }
    val ranked = ranking.offered && ranking.view == HistoryView.MostWatched
    // A server without dated viewings: its list in place of the months. The
    // focus lands on the first row, or back on the one it left.
    val listed = state.listed
    val back = rememberReturnFocus()
    if (listed != null) LaunchedEffect(Unit) {
        val first = listed.firstOrNull() ?: return@LaunchedEffect
        if (!back.restore()) focusFirstOf(listOf(back.requester(first.id)), frames = 4)
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(Shell.Gutter),
    ) {
        item(key = "title") { Heading() }
        if (ranking.offered && listed == null) item(key = "views") {
            ChoiceRow {
                HistoryView.entries.forEach { view ->
                    FilterChip(
                        view.label,
                        active = ranking.view == view,
                        modifier = if (view == HistoryView.MostWatched) Modifier.focusRequester(mostChip) else Modifier,
                    ) { viewModel.setView(view) }
                }
            }
        }
        if (listed == null) item(key = "kinds") {
            // The choice above the years: its counts and rows follow it, and
            // it stays while they are read again.
            ChoiceRow {
                HistoryKind.entries.forEach { kind ->
                    FilterChip(kind.label, active = state.kind == kind) { viewModel.setKind(kind) }
                }
            }
        }
        if (ranked) item(key = "periods") {
            ChoiceRow {
                HistoryPeriod.entries.forEach { period ->
                    FilterChip(period.label, active = ranking.period == period) { viewModel.setPeriod(period) }
                }
            }
        }
        when {
            listed != null -> listedItems(listed, state, back, onItemSelected)
            ranked -> rankedItems(ranking, state, viewModel, onItemSelected, lastRanked, mostChip)
            state.monthsFailure != null -> item(key = "failed") {
                FailedLine(HISTORY_FAILED, state.monthsFailure, viewModel::retryMonths)
            }
            state.reading -> item(key = "reading") { GreyRows(5) }
            state.months.isEmpty() -> item(key = "empty") {
                if (state.kind == HistoryKind.All) {
                    NothingWatched()
                } else {
                    EmptyState(title = HISTORY_NO_MATCH)
                }
            }
            else -> state.years.forEach { year -> yearItems(year, state, viewModel, onItemSelected, headings, onAsk) }
        }
    }
}

/** The history of a server without dated viewings: the rows of the viewings,
 *  each with the date it was last watched. */
private fun LazyListScope.listedItems(
    items: List<Item>,
    state: HistoryUiState.Ready,
    back: ReturnFocus,
    onItemSelected: (String) -> Unit,
) {
    if (items.isEmpty()) item(key = "empty") { NothingWatched() }
    items(items, key = { "listed-${it.id}" }) { title ->
        ViewingRow(
            item = title,
            busy = false,
            failure = null,
            onChangeDay = {},
            onDelete = {},
            seriesTitle = title.parentId?.let { state.seriesTitles[it] },
            baseUrl = state.baseUrl,
            token = state.streamToken,
            onClick = {
                back.opens(title.id)
                onItemSelected(title.id)
            },
            // BACK from the rail or the top bar too: the list keeps its place,
            // and the focus is on the row it left, not on a first row that
            // is scrolled away.
            onFocused = { back.returnsTo(title.id) },
            listed = true,
            modifier = back.target(title.id),
        )
    }
}

@Composable
private fun NothingWatched() {
    EmptyState(title = HISTORY_EMPTY) {
        Text(HISTORY_EMPTY_LINE, color = ChinoMuted, fontSize = 14.sp)
    }
}

/** One row of chips above the history. */
@Composable
private fun ChoiceRow(chips: @Composable () -> Unit) {
    Row(
        modifier = Modifier.padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) { chips() }
}

/** "most watched" (16.C32): the titles, a page that couldn't load under what
 *  is there, grey rows until the first one, or that nothing matches. */
private fun LazyListScope.rankedItems(
    ranking: Ranking,
    state: HistoryUiState.Ready,
    viewModel: HistoryViewModel,
    onItemSelected: (String) -> Unit,
    lastRow: FocusRequester,
    chip: FocusRequester,
) {
    ranking.items.forEachIndexed { index, title ->
        item(key = "ranked-${title.id}") {
            RankedRow(
                item = title,
                baseUrl = state.baseUrl,
                token = state.streamToken,
                modifier = if (index == ranking.items.lastIndex) Modifier.focusRequester(lastRow) else Modifier,
                onClick = { onItemSelected(title.id) },
                onFocused = { if (nearEnd(index, ranking.items.size)) viewModel.loadMoreRanked() },
            )
        }
    }
    when {
        ranking.failure != null -> item(key = "ranked-failed") {
            FailedLine(HISTORY_FAILED, ranking.failure) {
                runCatching { (if (ranking.items.isEmpty()) chip else lastRow).requestFocus() }
                viewModel.retryRanked()
            }
        }
        !ranking.loaded -> item(key = "ranked-reading") { GreyRows(5) }
        ranking.items.isEmpty() -> item(key = "ranked-empty") { EmptyState(title = HISTORY_NO_MATCH) }
    }
}

/** One title of "most watched": its poster, its title with its year, how often
 *  it was watched in the period - a show's per episode, to one decimal - and
 *  the day of the last viewing in it, "last 5 nov 2026". OK opens the title. */
@Composable
private fun RankedRow(
    item: Item,
    baseUrl: String,
    token: String,
    modifier: Modifier,
    onClick: () -> Unit,
    onFocused: () -> Unit,
) {
    val focus = rememberItemFocus()
    val focused = focus.focused
    LaunchedEffect(focused) { if (focused) onFocused() }
    Row(
        modifier = Modifier
            .fillMaxWidth(0.85f)
            .padding(vertical = 4.dp)
            .focusStyle(focus, FocusKind.Row, surface = ChinoSurface)
            .semantics(mergeDescendants = true) {}
            .then(modifier)
            .focusable()
            .onOk(onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier.height(72.dp).aspectRatio(2f / 3f).clip(RectangleShape).background(ChinoBg),
        ) {
            AsyncImage(
                model = "$baseUrl/v1/items/${item.id}/poster?stream=$token",
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = item.title,
                    color = ChinoFg,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                item.year?.let {
                    Text(it.toString(), color = ChinoFocus.text(ChinoMuted, focused), fontSize = 14.sp)
                }
            }
            item.timesWatched?.let {
                Text(timesWatchedLabel(it, show = item.kind == "series"), color = ChinoFg, fontSize = 14.sp)
            }
            viewingDay(item.lastWatchedAt?.take(10).orEmpty())?.let {
                Text("last $it", color = ChinoFocus.text(ChinoMuted, focused), fontSize = 13.sp)
            }
        }
    }
}

private fun LazyListScope.yearItems(
    year: YearGroup,
    state: HistoryUiState.Ready,
    viewModel: HistoryViewModel,
    onItemSelected: (String) -> Unit,
    headings: MutableMap<String, FocusRequester>,
    onAsk: (RowAsk) -> Unit,
) {
    val yearOpen = year.year in state.openYears
    item(key = "year-${year.year}") {
        SectionHeading(
            text = yearHeading(year),
            count = null,
            open = yearOpen,
            level = 0,
            onToggle = { viewModel.toggleYear(year.year) },
        )
    }
    if (!yearOpen) return
    year.months.forEach { m ->
        val open = m.month in state.openMonths
        item(key = "month-${m.month}") {
            SectionHeading(
                text = monthHeading(m.month),
                count = m.count,
                open = open,
                level = 1,
                requester = headings.getOrPut(m.month) { FocusRequester() },
                onToggle = { viewModel.toggleMonth(m.month) },
            )
        }
        if (!open) return@forEach
        if (!m.loaded && m.failure == null) item(key = "grey-${m.month}") { GreyRows(2) }
        m.items.forEachIndexed { index, viewing ->
            // The day and the month lead the key: a title watched twice is two
            // rows, and months come and go as the choice changes.
            item(key = "viewing-${m.month}-${viewing.viewingId ?: "$index-${viewing.id}"}") {
                ViewingRow(
                    item = viewing,
                    busy = viewing.viewingId in state.busy,
                    failure = viewing.viewingId?.let { state.rowFailures[it] },
                    onChangeDay = { onAsk(RowAsk(viewing, m.month, delete = false, returnTo = it)) },
                    onDelete = { onAsk(RowAsk(viewing, m.month, delete = true, returnTo = it)) },
                    seriesTitle = viewing.parentId?.let { state.seriesTitles[it] },
                    baseUrl = state.baseUrl,
                    token = state.streamToken,
                    onClick = { onItemSelected(viewing.id) },
                    onFocused = { if (nearEnd(index, m.items.size)) viewModel.loadMore(m.month) },
                )
            }
        }
        if (m.failure != null) item(key = "retry-${m.month}") {
            FailedLine(MONTH_FAILED, m.failure) {
                runCatching { headings[m.month]?.requestFocus() }
                viewModel.retryMonth(m.month)
            }
        }
    }
}

/** A year's or a month's heading: it takes the focus, and OK opens or closes
 *  it; the item keeps its key across that, so the focus stays on it. */
@Composable
private fun SectionHeading(text: String, count: Int?, open: Boolean, level: Int,
    onToggle: () -> Unit,
    requester: FocusRequester = remember { FocusRequester() },
) {
    val focus = rememberItemFocus()
    val focused = focus.focused
    Row(
        modifier = Modifier
            .fillMaxWidth(0.85f)
            .padding(start = (level * 24).dp, top = if (level == 0) 12.dp else 4.dp, bottom = 4.dp)
            .focusStyle(focus, FocusKind.Row, surface = ChinoSurface)
            .semantics(mergeDescendants = true) {}
            .focusRequester(requester)
            .focusable()
            .onOk(onToggle)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = if (open) "▾" else "▸",
            color = ChinoFocus.text(ChinoMuted, focused),
            fontSize = 16.sp,
        )
        Text(
            text = text,
            color = ChinoFg,
            fontSize = if (level == 0) 20.sp else 18.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (count != null) {
            Text(text = count.toString(), color = ChinoFocus.text(ChinoMuted, focused), fontSize = 14.sp)
        }
    }
}

private fun Modifier.onOk(action: () -> Unit): Modifier = onKeyEvent { e ->
    // A held OK repeats: only its first press counts.
    if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0 &&
        (e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
            e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER)
    ) {
        action(); true
    } else false
}

/** One viewing: its day in a boxed square, the poster, then the title with its
 *  year; an episode its show, its code and its name. OK opens the title. A row
 *  of the list without months ([listed]) has its whole date at its end in
 *  place of the day. */
@Composable
private fun ViewingRow(
    item: Item,
    busy: Boolean,
    failure: String?,
    onChangeDay: (FocusRequester) -> Unit,
    onDelete: (FocusRequester) -> Unit,
    seriesTitle: String?,
    baseUrl: String,
    token: String,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    listed: Boolean = false,
    /** For the focusable row itself: where it is asked to take the focus. */
    modifier: Modifier = Modifier,
) {
    val isEpisode = item.kind == "episode"
    val focus = rememberItemFocus()
    val focused = focus.focused
    LaunchedEffect(focused) { if (focused) onFocused() }
    val changeDay = remember { FocusRequester() }
    val delete = remember { FocusRequester() }
    // Under a month's heading a row is set in; the list has no headings.
    val indent = if (listed) 0.dp else 48.dp
    Column(modifier = Modifier.fillMaxWidth(0.85f).padding(start = indent, top = 4.dp, bottom = 4.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(
        modifier = Modifier
            .weight(1f)
            .focusStyle(focus, FocusKind.Row, surface = ChinoSurface)
            .semantics(mergeDescendants = true) {}
            .then(modifier)
            .focusable()
            .onOk(onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (!listed) Box(
            modifier = Modifier
                .size(40.dp)
                .border(width = 1.dp, color = ChinoFocus.text(ChinoBorder, focused), shape = RectangleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = dayOfViewing(item.watchedAt)?.toString().orEmpty(),
                color = ChinoFg,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Box(
            modifier = Modifier
                .height(64.dp)
                .aspectRatio(if (isEpisode) 16f / 9f else 2f / 3f)
                .clip(RectangleShape)
                .background(ChinoBg),
        ) {
            AsyncImage(
                model = if (isEpisode) {
                    "$baseUrl/v1/items/${item.id}/backdrop?stream=$token"
                } else {
                    "$baseUrl/v1/items/${item.id}/poster?stream=$token"
                },
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (isEpisode) (seriesTitle ?: item.title) else item.title,
                    color = ChinoFg,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!isEpisode) {
                    item.year?.let {
                        Text(it.toString(), color = ChinoFocus.text(ChinoMuted, focused), fontSize = 14.sp)
                    }
                }
            }
            if (isEpisode) {
                val code = episodeCode(item.seasonNumber, item.episodeNumber, item.episodeEnd)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (code.isNotEmpty()) {
                        Text(text = code, color = ChinoAccent, fontSize = 13.sp)
                        Text(text = "·", color = ChinoFocus.text(ChinoMuted, focused), fontSize = 13.sp)
                    }
                    Text(
                        text = item.title,
                        color = ChinoFocus.text(ChinoMuted, focused),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (listed) viewingDay(item.watchedAt?.take(10).orEmpty())?.let {
            Text(text = it, color = ChinoFocus.text(ChinoMuted, focused), fontSize = 13.sp, maxLines = 1)
        }
    }
    // 16.C31: two actions the remote reaches with Right from the row.
    if (item.viewingId != null) {
        RowAction(CHANGE_DAY, busy, Modifier.focusRequester(changeDay)) { onChangeDay(changeDay) }
        RowAction(DELETE, busy, Modifier.focusRequester(delete)) { onDelete(delete) }
    }
    }
    if (failure != null) {
        Text(text = failure, color = ChinoSignalAmber, fontSize = 14.sp, modifier = Modifier.padding(start = 12.dp, top = 2.dp))
    }
    }
}

/** A viewing's action: a small button; while its change is being saved it is
 *  dimmed and a press does nothing. */
@Composable
private fun RowAction(label: String, busy: Boolean, modifier: Modifier, onClick: () -> Unit) {
    ChinoButton(
        onClick = { if (!busy) onClick() },
        modifier = modifier.alpha(if (busy) 0.5f else 1f),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    ) { Text(label, fontSize = 13.sp) }
}

/** What couldn't load, its reason and **try again**. One item whether the ask
 *  is running or not, so the button a press was on stays focused. */
@Composable
internal fun FailedLine(title: String, failure: LoadFailure, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.padding(start = 24.dp, top = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = title, color = ChinoFg, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        (causeSentence(failure) ?: failure.reason)?.let { Text(it, color = ChinoMuted, fontSize = 14.sp) }
        ChinoButton(onClick = { asPress(onRetry) }) { Text(TRY_AGAIN) }
    }
}

/** Grey rows in the shape of the history, while it loads. */
@Composable
private fun GreyRows(count: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        repeat(count) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.85f)
                    .height(64.dp)
                    .background(ChinoSurface),
            )
        }
    }
}

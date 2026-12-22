package cloud.nalet.chino.tv.ui.search

import cloud.nalet.chino.tv.ui.theme.CardPlace
import cloud.nalet.chino.tv.ui.theme.cardWords
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoPage
import cloud.nalet.chino.tv.ui.theme.ChinoAccent
import cloud.nalet.chino.tv.ui.theme.ChinoBg
import cloud.nalet.chino.tv.ui.theme.ChinoBorder
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoSurface
import cloud.nalet.chino.tv.ui.theme.PosterImage
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.ChinoCard
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.FocusKind
import cloud.nalet.chino.tv.ui.theme.focusStyle
import cloud.nalet.chino.tv.ui.theme.holdsFocus
import cloud.nalet.chino.tv.ui.theme.rememberHeldFocus
import cloud.nalet.chino.tv.ui.theme.rememberItemFocus
import cloud.nalet.chino.tv.ui.theme.shelfPadding
import cloud.nalet.chino.tv.ui.theme.shelfRoom
import cloud.nalet.chino.tv.ui.theme.Shell
import cloud.nalet.chino.tv.ui.theme.runToScreenEnd
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.focusable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed as lazyItemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.streamArtworkUrl
import cloud.nalet.chino.tv.ui.person.PersonPortrait
import cloud.nalet.chino.tv.ui.slots.SlotButtons
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Search
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import cloud.nalet.chino.tv.ui.theme.WatchedMark
import cloud.nalet.chino.tv.ui.theme.WatchlistMark
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import cloud.nalet.chino.tv.data.addons.Timers
import cloud.nalet.chino.tv.ui.addons.AddonSearchGroup
import cloud.nalet.chino.tv.ui.addons.SEARCH_POSTERS_IN_LINE
import cloud.nalet.chino.tv.ui.addons.SaidPolitely
import cloud.nalet.chino.tv.ui.addons.SearchGroupNow
import cloud.nalet.chino.tv.ui.addons.SearchPosterGap
import cloud.nalet.chino.tv.ui.addons.rememberSearchGroups
import cloud.nalet.chino.tv.ui.theme.ReturnFocus
import cloud.nalet.chino.tv.ui.theme.rememberReturnFocus

/** Frames a group's card is given to take the focus again in its group
 *  after the library's results. */
private const val KEPT_FRAMES = 4

/** Whether a card of a group under search's message had the focus when the
 *  screen was drawn last: read as the library's results are drawn. Not a
 *  state - a change of the focus redraws nothing. */
private class GroupsFocus {
    var had = false
}

/** The search field's placeholder on a TV, in the field and in the top
 *  bar (9.C15). */
internal const val SEARCH_PLACEHOLDER = "search movies, shows and people…"

@Composable
fun SearchScreen(
    viewModel: SearchViewModel,
    onItemSelected: (String) -> Unit,
    onPersonSelected: (String) -> Unit = {},
    onHomeNav: () -> Unit = {},
    onMoviesNav: () -> Unit = {},
    onSeriesNav: () -> Unit = {},
    onSettings: () -> Unit = {},
    onWatchlist: () -> Unit = {},
    onZapNav: () -> Unit,
    onAccountClick: () -> Unit = {},
    noticesBell: cloud.nalet.chino.tv.ui.notices.NoticesBell? = null,
    activeAccount: cloud.nalet.chino.tv.data.auth.Account? = null,
) {
    val q by viewModel.query.collectAsState()
    val state by viewModel.state.collectAsState()
    val watchlist by viewModel.watchlist.collectAsState()
    val emptySlot by viewModel.emptySlot.collectAsState()
    val slotActionStates by viewModel.slotActionStates.collectAsState()
    val searchedFor by viewModel.searchedFor.collectAsState()
    SearchContent(
        query = q,
        state = state,
        libraryDoneFor = searchedFor,
        watchlist = watchlist,
        emptySlot = emptySlot,
        slotActionStates = slotActionStates,
        onQueryChange = viewModel::onQueryChange,
        onSlotAction = viewModel::onSlotAction,
        onItemSelected = onItemSelected,
        onPersonSelected = onPersonSelected,
        onHomeNav = onHomeNav,
        onMoviesNav = onMoviesNav,
        onSeriesNav = onSeriesNav,
        onSettings = onSettings,
        onWatchlist = onWatchlist,
        onZapNav = onZapNav,
        onAccountClick = onAccountClick,
        noticesBell = noticesBell,
        activeAccount = activeAccount,
    )
}

/** The search screen as its [state] has it: the rail, the top bar with the
 *  live field, and what the search found. */
@Composable
internal fun SearchContent(
    query: String,
    state: SearchUiState,
    /** The Watchlist's ids: a card's bookmark. */
    watchlist: Set<String> = emptySet(),
    emptySlot: List<cloud.nalet.chino.tv.data.SlotButton>,
    slotActionStates: Map<String, cloud.nalet.chino.tv.ui.slots.SlotActionState>,
    onQueryChange: (String) -> Unit,
    onSlotAction: (cloud.nalet.chino.tv.data.SlotButton) -> Unit,
    onItemSelected: (String) -> Unit,
    onPersonSelected: (String) -> Unit = {},
    onHomeNav: () -> Unit = {},
    onMoviesNav: () -> Unit = {},
    onSeriesNav: () -> Unit = {},
    onSettings: () -> Unit = {},
    onWatchlist: () -> Unit = {},
    onZapNav: () -> Unit,
    onAccountClick: () -> Unit = {},
    noticesBell: cloud.nalet.chino.tv.ui.notices.NoticesBell? = null,
    activeAccount: cloud.nalet.chino.tv.data.auth.Account? = null,
    /** The words the library's search is done for: after it, a screen
     *  reader hears the addons' groups. */
    libraryDoneFor: String? = null,
    /** The addons' groups' clock: a test's; the screen's own else. */
    groupTimers: Timers? = null,
) {
    val q = query
    // The groups of the server's addons for the same words (docs/chino,
    // addons in the apps, 19.5.1): after the library's results, or under its
    // message where it has none to show; never holding them back.
    val groups = rememberSearchGroups(q, libraryDone = libraryDoneFor == q, timers = groupTimers)
    // BACK from what a group's card opened: the first result has the focus
    // at once - the field where nothing was found - so that something has
    // it at every moment (zaentrum/zaentrum#724); the card takes it back once
    // its group shows again, unless the person has moved it meanwhile. A
    // group that doesn't come leaves it where it is.
    val back = rememberReturnFocus()
    val held = rememberHeldFocus()
    back.keptBy(held)
    val returning = remember { back.pending }
    val fieldFocus = remember { FocusRequester() }
    // DOWN from the search field goes to the first row of what was found:
    // the first title, else the first of the cast & crew, who show after the
    // titles and at the top only where no title matched; with no match, the
    // first card of an addon's group, else the first of the addons' buttons
    // under the message, if any; else nowhere. Only LEFT leaves the field for
    // the rail (SearchInput). A requester on the first card or chip.
    val firstResultFocus = remember { FocusRequester() }
    val firstGroupFocus = remember { FocusRequester() }
    val firstSlotFocus = remember { FocusRequester() }
    // Where the library's results come while a card of a group under the
    // message has the focus, the message and the card go, and the focus
    // with them: the same card takes it again in its group after the
    // results, where it is still there; else the first result. Whether the
    // groups had it is read as the results are drawn, before the card goes.
    val groupsFocus = remember { GroupsFocus() }
    val showsResults = state is SearchUiState.Results
    val carried = remember(showsResults) { if (showsResults && groupsFocus.had) back.lastFocused else null }
    LaunchedEffect(carried) {
        val key = carried ?: return@LaunchedEffect
        // Its group's line scrolls to it and gives it the focus itself.
        back.returnsTo(key)
        held.carry()
        repeat(KEPT_FRAMES) { withFrameNanos { } }
        if (back.pending && !back.restore() && !held.put(firstResultFocus)) held.put(fieldFocus)
    }
    LaunchedEffect(Unit) {
        if (returning && !held.give(firstResultFocus)) held.give(fieldFocus)
    }
    // Integrated into the app shell — rail + top bar — with the LIVE search
    // field hosted IN the top bar (web parity: the search input lives in the
    // header), instead of a standalone full-screen page.
    ChinoPage {
        // Where the person moves the focus while the screen comes back, the
        // return is forgotten: the grid's scroll to the group and the card
        // leave it there.
        Row(modifier = Modifier.fillMaxSize().holdsFocus(held)) {
            cloud.nalet.chino.tv.ui.library.TvSideRail(
                activeType = "search", // non-matching → no rail item highlighted
                onHome = onHomeNav,
                onMovies = onMoviesNav,
                onSeries = onSeriesNav,
                onWatchlist = onWatchlist,
                onZap = onZapNav,
                onSettings = onSettings,
            )
            Column(modifier = Modifier.fillMaxHeight().weight(1f)) {
                cloud.nalet.chino.tv.ui.library.TvTopBar(
                    noticesBell = noticesBell,
                    activeAccount = activeAccount,
                    onAccountClick = onAccountClick,
                    searchSlot = {
                        SearchInput(
                            query = q,
                            onChange = onQueryChange,
                            downTarget = when {
                                state is SearchUiState.Results && (state.people.isNotEmpty() || state.items.isNotEmpty()) ->
                                    firstResultFocus
                                state !is SearchUiState.Results && groups.groups.isNotEmpty() -> firstGroupFocus
                                state == SearchUiState.NoMatches && emptySlot.isNotEmpty() -> firstSlotFocus
                                else -> null
                            },
                            focusRequester = fieldFocus,
                            focusFirst = !returning,
                            onSearchKey = held::moveByPerson,
                        )
                    },
                )
                // A gutter from the rail's line and the top bar's; the results
                // run on to the screen's right and bottom edges, their end
                // and bottom gutter inside them (ResultsGrid), the messages
                // keep it on every side (SearchMessage).
                Box(modifier = Modifier.fillMaxSize().padding(start = Shell.Gutter, top = Shell.Gutter)) {
                    // The search.empty slot: what addons offer instead, as
                    // native buttons, under "no results" and after the
                    // addons' groups. An empty slot (a server with no addon)
                    // shows nothing.
                    val slotButtons: @Composable () -> Unit = {
                        if (state == SearchUiState.NoMatches && emptySlot.isNotEmpty()) {
                            SlotButtons(
                                buttons = emptySlot,
                                actionStates = slotActionStates,
                                onAction = onSlotAction,
                                firstFocus = firstSlotFocus,
                                modifier = Modifier.padding(top = 16.dp),
                            )
                        }
                    }
                    val message: Triple<String, String?, Boolean>? = when (val s = state) {
                        SearchUiState.Empty -> Triple("Search the library", "Type a movie or show title to look it up.", false)
                        SearchUiState.Searching -> Triple("Searching for “$q”…", null, false)
                        SearchUiState.NoMatches -> Triple("No results for “$q”", null, false)
                        is SearchUiState.Error -> Triple("Search failed", s.message, true)
                        is SearchUiState.Results -> null
                    }
                    when {
                        state is SearchUiState.Results -> ResultsGrid(
                            s = state,
                            watchlist = watchlist,
                            query = q,
                            onItemSelected = onItemSelected,
                            onPersonSelected = onPersonSelected,
                            firstCardFocus = firstResultFocus,
                            groups = groups.groups,
                            back = back,
                        )
                        message != null && groups.groups.isNotEmpty() -> GroupsUnderMessage(
                            headline = message.first,
                            hint = message.second,
                            isError = message.third,
                            groups = groups.groups,
                            back = back,
                            firstGroupFocus = firstGroupFocus,
                            onFocus = { groupsFocus.had = it },
                            buttonsBelow = state == SearchUiState.NoMatches && emptySlot.isNotEmpty(),
                            below = slotButtons,
                        )
                        message != null -> SearchMessage(
                            headline = message.first,
                            hint = message.second,
                            isError = message.third,
                            below = slotButtons,
                        )
                    }
                    // Said after the library's results, as the groups are
                    // answered.
                    SaidPolitely(groups.said)
                }
            }
        }
    }
}

@Composable
private fun SearchInput(
    query: String,
    onChange: (String) -> Unit,
    downTarget: FocusRequester? = null,
    focusRequester: FocusRequester = remember { FocusRequester() },
    /** The field takes the focus as the screen opens - not where it comes
     *  back to a card that opened something. */
    focusFirst: Boolean = true,
    /** The keyboard's search key: the person sends the focus on to
     *  [downTarget]. */
    onSearchKey: (FocusRequester?) -> Unit,
) {
    // BasicTextField + a styled wrapper Box gives us full control of the
    // focus border (Compose for TV's TextField is still alpha and doesn't
    // size cleanly on a 1920x1080 surface). Raw hex matches the sibling
    // LibraryScreen chrome; leading Lucide.Search mirrors mobile/web.
    LaunchedEffect(Unit) { if (focusFirst) runCatching { focusRequester.requestFocus() } }
    // The field takes the focus style as a row does: its frame follows the
    // text field's focus.
    val focus = rememberItemFocus()
    val focusManager = LocalFocusManager.current
    // The text and where the cursor is: LEFT and RIGHT move the cursor, and
    // leave the field only from its start and its end.
    var field by remember { mutableStateOf(TextFieldValue(query, TextRange(query.length))) }
    if (field.text != query) field = TextFieldValue(query, TextRange(query.length))
    // Sized to match the top-bar search field (42dp, square, 16sp) so the
    // live input reads as the header search, like web.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .focusStyle(focus, FocusKind.Row, surface = ChinoSurface)
            .border(1.dp, ChinoBorder, RectangleShape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Lucide.Search,
            contentDescription = null,
            tint = ChinoText,
            modifier = Modifier.size(18.dp),
        )
        Box(modifier = Modifier.weight(1f)) {
            BasicTextField(
                value = field,
                onValueChange = {
                    field = it
                    if (it.text != query) onChange(it.text)
                },
                singleLine = true,
                textStyle = TextStyle(color = ChinoFg, fontSize = 16.sp),
                cursorBrush = SolidColor(ChinoAccent),
                // The IME's "search" key jumps straight to the first result
                // (closes the keyboard). On a remote the soft keyboard captures
                // DPAD-down, so this is the reliable "done typing → browse" path;
                // DOWN from the field (keyboard closed) also lands there.
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearchKey(downTarget) }),
                modifier = Modifier
                    .fillMaxWidth()
                    // The remote's keys before the text field takes them - it
                    // would move its cursor with every one: DOWN to the first
                    // row of what was found, or nowhere; UP nowhere; LEFT from
                    // the field's start to the rail, the only way there; RIGHT
                    // from its end on to the bell and the account.
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val atStart = field.selection.collapsed && field.selection.start == 0
                        val atEnd = field.selection.collapsed && field.selection.end == field.text.length
                        when (e.key) {
                            Key.DirectionDown -> {
                                runCatching { downTarget?.requestFocus() }
                                true
                            }
                            Key.DirectionUp -> true
                            Key.DirectionLeft -> atStart && focusManager.moveFocus(FocusDirection.Left).let { true }
                            Key.DirectionRight -> atEnd && focusManager.moveFocus(FocusDirection.Right).let { true }
                            else -> false
                        }
                    }
                    .focusRequester(focusRequester),
            )
            if (query.isEmpty()) {
                Text(
                    text = SEARCH_PLACEHOLDER,
                    color = ChinoFocus.text(ChinoMuted, focus.focused),
                    fontSize = 16.sp,
                )
            }
        }
    }
}

@Composable
private fun ResultsGrid(
    s: SearchUiState.Results,
    /** The Watchlist's ids: a card's bookmark. */
    watchlist: Set<String>,
    query: String,
    onItemSelected: (String) -> Unit,
    onPersonSelected: (String) -> Unit,
    firstCardFocus: FocusRequester? = null,
    /** The addons' groups that show, after the library's results. */
    groups: List<SearchGroupNow> = emptyList(),
    /** Where the focus comes back to: a group's card that opened a title. */
    back: ReturnFocus? = null,
) {
    val count = s.items.size
    // The titles first, then the cast & crew (9.C16): DOWN from the search
    // field lands on the first title card. Where only people match, they
    // stand at the top, and DOWN lands on the first person chip. The grid
    // hosts the people row as a full-span item, so the whole results view
    // scrolls as one and stays in a single DPAD focus flow: DOWN from the last
    // row of titles to the row of people, UP from it back to the titles. The
    // addons' groups follow, each a full-span item, the focus moving down
    // into them and the results scrolling with it (figure 19.3).
    val hasPeople = s.people.isNotEmpty()
    val peopleFirst = count == 0
    val grid = rememberLazyGridState()
    // Back from what a group's card opened: the grid scrolled to the group,
    // which gives the focus back to its card once it is drawn.
    val returnTo = back?.openedBy?.let { key -> groups.indexOfFirst { key.startsWith("${it.returnKey}/") } } ?: -1
    if (returnTo >= 0) {
        LaunchedEffect(returnTo) {
            val before = (if (hasPeople) 1 else 0) + 1 + (if (count == 0) 1 else 0) + count
            grid.scrollToItem(before + returnTo)
        }
    }
    LazyVerticalGrid(
        state = grid,
        columns = GridCells.Fixed(SEARCH_POSTERS_IN_LINE),
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(SearchPosterGap),
        verticalArrangement = Arrangement.spacedBy(24.dp),
        contentPadding = PaddingValues(end = Shell.Gutter, bottom = Shell.Gutter),
    ) {
        val peopleRow: LazyGridScope.() -> Unit = {
            item(span = { GridItemSpan(maxLineSpan) }) {
                PeopleSection(
                    people = s.people,
                    baseUrl = s.baseUrl,
                    streamToken = s.streamToken,
                    onPersonSelected = onPersonSelected,
                    firstChipFocus = firstCardFocus.takeIf { peopleFirst },
                    // A little further from what stands next to it than
                    // the rows of titles are apart.
                    modifier = Modifier.padding(if (peopleFirst) PaddingValues(bottom = 8.dp) else PaddingValues(top = 8.dp)),
                )
            }
        }
        if (hasPeople && peopleFirst) peopleRow()
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                text = if (count == 1) "1 result for “$query”" else "$count results for “$query”",
                color = ChinoFg,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        if (count == 0) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = "No matching titles.",
                    color = ChinoMuted,
                    fontSize = 16.sp,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
        itemsIndexed(s.items, key = { _, it -> it.id }) { idx, item ->
            SearchCard(
                item = item,
                posterUrl = "${s.baseUrl}/v1/items/${item.id}/poster?stream=${s.streamToken}",
                onClick = { onItemSelected(item.id) },
                saved = item.id in watchlist,
                // The first title card takes the DOWN-from-input focus.
                focusRequester = firstCardFocus.takeIf { idx == 0 },
            )
        }
        if (hasPeople && !peopleFirst) peopleRow()
        groups.forEachIndexed { i, group ->
            item(key = "addon-group ${group.key}", span = { GridItemSpan(maxLineSpan) }) {
                AddonSearchGroup(
                    group,
                    modifier = Modifier.padding(top = 8.dp),
                    back = back,
                    lastRow = i == groups.lastIndex,
                    runOn = Shell.Gutter,
                )
            }
        }
    }
}

/**
 * The library's message - searching, nothing found, failed - with the
 * addons' groups that show under it, top to bottom: the groups before an
 * addon's buttons ([below]). DOWN from the search field lands on the first
 * group's first card ([firstGroupFocus]).
 */
@Composable
private fun GroupsUnderMessage(
    headline: String,
    hint: String?,
    isError: Boolean,
    groups: List<SearchGroupNow>,
    back: ReturnFocus,
    firstGroupFocus: FocusRequester,
    /** Whether a card of the groups has the focus, as it changes. */
    onFocus: (Boolean) -> Unit,
    /** An addon's buttons stand under the groups: the last group is not the
     *  screen's last row. */
    buttonsBelow: Boolean,
    below: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(end = Shell.Gutter, bottom = Shell.Gutter),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = headline,
            color = if (isError) MaterialTheme.colorScheme.error else ChinoFg,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
        )
        hint?.let { Text(text = it, color = ChinoMuted, fontSize = 16.sp) }
        groups.forEachIndexed { i, group ->
            AddonSearchGroup(
                group,
                modifier = Modifier.padding(top = 16.dp).onFocusChanged { onFocus(it.hasFocus) },
                back = back,
                first = firstGroupFocus.takeIf { i == 0 },
                lastRow = i == groups.lastIndex && !buttonsBelow,
                runOn = Shell.Gutter,
            )
        }
        below()
    }
}

/** Search "Cast & crew" people row — server-ranked matching people below the
 *  title grid, or above the count where no title matched. Each entry is a
 *  focusable chip: the person's portrait (their initials without one), the
 *  name, and "· N titles". OK opens the Person surface. Fixed-width cards in
 *  a LazyRow so DPAD focus stays sane. */
@Composable
private fun PeopleSection(
    people: List<cloud.nalet.chino.tv.data.api.Person>,
    baseUrl: String,
    streamToken: String,
    onPersonSelected: (String) -> Unit,
    firstChipFocus: FocusRequester? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "cast & crew",
            style = MaterialTheme.typography.titleLarge,
            color = ChinoFg,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
        )
        // Person chips: 12 dp between a focused one's grown ring and the next;
        // the row runs on to the screen's right edge, its last chip resting
        // a gutter in.
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap),
            contentPadding = shelfPadding(end = 32.dp + Shell.Gutter, top = 2.dp, bottom = 2.dp),
            modifier = Modifier.runToScreenEnd(Shell.Gutter).shelfRoom().fillMaxWidth(),
        ) {
            lazyItemsIndexed(
                people,
                key = { _, p -> p.id },
            ) { idx, person ->
                PersonChip(
                    person = person,
                    // The portrait route loads with the stream token, as posters do.
                    portraitUrl = person.profileUrl
                        ?.takeIf { person.hasProfile }
                        ?.let { streamArtworkUrl(baseUrl, it, streamToken) },
                    onClick = { onPersonSelected(person.id) },
                    focusRequester = firstChipFocus.takeIf { idx == 0 },
                )
            }
        }
    }
}

/** One focusable person chip: portrait (or initials) + name + "· N titles". */
@Composable
private fun PersonChip(
    person: cloud.nalet.chino.tv.data.api.Person,
    portraitUrl: String?,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
) {
    val focus = rememberItemFocus()
    Row(
        modifier = Modifier
            .width(220.dp)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            // A plain chip: surface-2, its name fg-2, fg on focus.
            .focusStyle(focus, FocusKind.Control, surface = ChinoFocus.PlainContainer)
            .focusable()
            .onKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown &&
                    (e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                        e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER)
                ) {
                    onClick(); true
                } else false
            }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PersonPortrait(
            name = person.name,
            url = portraitUrl,
            initialsSize = 16.sp,
            modifier = Modifier.size(48.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = person.name,
                color = ChinoFocus.title(ChinoText, focus.focused),
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "· ${if (person.credits == 1) "1 title" else "${person.credits} titles"}",
                color = ChinoFocus.text(ChinoMuted, focus.focused),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A library title's card in search; internal for the test that holds an
 *  addon's group's cards as high as it, their words level with its (19.C20). */
@Composable
internal fun SearchCard(item: Item, posterUrl: String, onClick: () -> Unit, saved: Boolean = false, focusRequester: FocusRequester? = null) {
    val focus = rememberItemFocus()
    ChinoCard(
        onClick = onClick,
        modifier = if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier,
        focus = focus,
    ) {
        Column(modifier = Modifier.background(ChinoSurface)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .background(ChinoBg),
            ) {
                PosterImage(
                    model = posterUrl,
                    title = item.title,
                    contentDescription = item.title,
                    modifier = Modifier.fillMaxSize(),
                )
                // The Watchlist's bookmark top-left and the watched check
                // top-right, the same marks as Browse's cards.
                if (saved) WatchlistMark(Modifier.align(Alignment.TopStart).padding(6.dp))
                if (item.watchedAt != null) WatchedMark(Modifier.align(Alignment.TopEnd).padding(6.dp))
            }
            // Search's words, which an addon's group beside the titles shares
            // (CardWords).
            val words = cardWords(CardPlace.Search)
            Column(
                modifier = Modifier.fillMaxWidth().padding(words.padding),
                verticalArrangement = Arrangement.spacedBy(words.gap),
            ) {
                Text(
                    text = item.title,
                    color = ChinoFocus.title(ChinoText, focus.focused),
                    style = words.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val ratingText = item.rating?.let { String.format("%.1f", it) }
                if (item.year != null || ratingText != null) {
                    val meta = ChinoFocus.text(ChinoMuted, focus.focused)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        item.year?.let { Text(it.toString(), color = meta, style = words.line) }
                        ratingText?.let {
                            if (item.year != null) Text("•", color = meta, style = words.line)
                            Text(it, color = ChinoAccent, style = words.line)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchMessage(
    headline: String,
    hint: String? = null,
    isError: Boolean = false,
    below: @Composable () -> Unit = {},
) {
    // Centred in the results' place, a gutter inside it on every side.
    Box(modifier = Modifier.fillMaxSize().padding(end = Shell.Gutter, bottom = Shell.Gutter), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = headline,
                color = if (isError) MaterialTheme.colorScheme.error else ChinoFg,
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
            )
            hint?.let {
                Text(text = it, color = ChinoMuted, fontSize = 16.sp)
            }
            below()
        }
    }
}

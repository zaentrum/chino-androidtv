package cloud.nalet.chino.tv.ui.detail

import android.net.Uri
import cloud.nalet.chino.tv.data.streamArtworkUrl
import cloud.nalet.chino.tv.ui.person.PersonPortrait
import cloud.nalet.chino.tv.ui.theme.CardPlace
import cloud.nalet.chino.tv.ui.theme.cardWords
import cloud.nalet.chino.tv.ui.theme.ChinoFg
import cloud.nalet.chino.tv.ui.theme.ChinoPage
import cloud.nalet.chino.tv.ui.theme.scrim
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import cloud.nalet.chino.tv.data.api.Episode
import cloud.nalet.chino.tv.data.api.EpisodeViewings
import cloud.nalet.chino.tv.data.api.Season
import cloud.nalet.chino.tv.data.api.TitleViewings
import cloud.nalet.chino.tv.data.model.CastMember
import cloud.nalet.chino.tv.data.model.Item
import cloud.nalet.chino.tv.data.model.episodeCode
import cloud.nalet.chino.tv.data.model.fileEntries
import cloud.nalet.chino.tv.data.devices.PagePress
import cloud.nalet.chino.tv.data.devices.VOLUME_KEYS
import cloud.nalet.chino.tv.ui.player.PreparingSpinner
import cloud.nalet.chino.tv.ui.player.languageOrLabel
import cloud.nalet.chino.tv.ui.player.saysForced
import cloud.nalet.chino.tv.ui.theme.AsksSomething
import cloud.nalet.chino.tv.ui.theme.ChinoAccent
import cloud.nalet.chino.tv.ui.theme.ChinoBg
import cloud.nalet.chino.tv.ui.theme.ChinoBorder
import cloud.nalet.chino.tv.ui.theme.ChinoBorderHi
import cloud.nalet.chino.tv.ui.theme.ChinoButton
import cloud.nalet.chino.tv.ui.theme.ChinoCard
import cloud.nalet.chino.tv.ui.theme.ChinoError
import cloud.nalet.chino.tv.ui.theme.ChinoFocus
import cloud.nalet.chino.tv.ui.theme.ChinoMuted
import cloud.nalet.chino.tv.ui.theme.ChinoSurface
import cloud.nalet.chino.tv.ui.theme.ChinoText
import cloud.nalet.chino.tv.ui.theme.FocusKind
import cloud.nalet.chino.tv.ui.theme.ItemFocus
import cloud.nalet.chino.tv.ui.theme.PosterImage
import cloud.nalet.chino.tv.ui.theme.ReadingOrder
import cloud.nalet.chino.tv.ui.theme.focusStyle
import cloud.nalet.chino.tv.ui.theme.holdsFocus
import cloud.nalet.chino.tv.ui.theme.rememberHeldFocus
import cloud.nalet.chino.tv.ui.theme.inWrappingRow
import cloud.nalet.chino.tv.ui.theme.rememberItemFocus
import cloud.nalet.chino.tv.ui.theme.ReturnFocus
import cloud.nalet.chino.tv.ui.theme.rememberReturnFocus
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import cloud.nalet.chino.tv.ui.theme.shelfPadding
import cloud.nalet.chino.tv.ui.theme.shelfRoom
import cloud.nalet.chino.tv.ui.theme.LoadError
import cloud.nalet.chino.tv.ui.theme.WatchedMark
import cloud.nalet.chino.tv.ui.theme.WatchlistMark
import cloud.nalet.chino.tv.ui.theme.ScrollsClearOfEdges
import cloud.nalet.chino.tv.ui.theme.LocalFocusAlong
import cloud.nalet.chino.tv.ui.theme.PageTop
import cloud.nalet.chino.tv.ui.theme.pageTop
import cloud.nalet.chino.tv.ui.theme.runToScreenEnd
import cloud.nalet.chino.tv.ui.theme.ChinoSurfaceHi
import cloud.nalet.chino.tv.ui.theme.Shell
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import cloud.nalet.chino.tv.data.addons.sectionTitleId
import cloud.nalet.chino.tv.ui.addons.SECTION_RETURN
import cloud.nalet.chino.tv.ui.addons.TitleSections
import cloud.nalet.chino.tv.ui.addons.TrailingFacts
import cloud.nalet.chino.tv.ui.addons.factsComeAlong
import cloud.nalet.chino.tv.ui.addons.rememberTitleSections
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import cloud.nalet.chino.tv.ui.trailer.TrailerChoice
import cloud.nalet.chino.tv.ui.trailer.launchTrailerLink
import cloud.nalet.chino.tv.ui.trailer.trailerChoice
import coil.compose.AsyncImage
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.Clapperboard
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Play
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.Star
import com.composables.icons.lucide.Youtube
import kotlinx.coroutines.launch

@Composable
fun DetailScreen(
    viewModel: DetailViewModel,
    /** Plays itemId from resumeSec, the second Resume names, or from the
     *  start where it is 0. */
    onPlay: (itemId: String, resumeSec: Int) -> Unit,
    onPlayEpisode: (String) -> Unit = { id -> onPlay(id, 0) },
    /** Plays the extra extraId of the title itemId: its trailer from this server. */
    onPlayTrailer: (itemId: String, extraId: String) -> Unit = { _, _ -> },
    onSimilarSelected: (String) -> Unit = {},
    onPersonSelected: (String) -> Unit = {},
    /** Where the title is gone: back to where it was opened from. */
    onBack: () -> Unit = {},
    /** The device the person chose: play, resume and start over, of the title
     *  or an episode, are its where it can take them. */
    devices: PageDevices = PageDevices(),
) {
    val state by viewModel.state.collectAsState()
    // The Watchlist alone: what the bookmark of add to list shows and toggles.
    val watchlist by viewModel.watchlist.collectAsState()
    // The episode rows' callbacks, made once: a change of the Watchlist or of
    // one episode redraws that episode's row, not every row of the season.
    // Marking asks for a day (16.C30); taking a mark off stays one action.
    // A server without dated viewings keeps no day, and marking a marked
    // title again would write over its date: there, and while that is not
    // known, a press marks at once and "mark again" is not offered.
    val datedViewings by viewModel.datedViewings.collectAsState()
    // Non-null while the question is open: the episode row's file's ids, or
    // an empty list for the title.
    var markDayFor by remember { mutableStateOf<List<String>?>(null) }
    // The question was opened by "mark again": Today then logs a viewing
    // and leaves the mark on (16.C30).
    var markingAgain by remember { mutableStateOf(false) }
    val onToggleEpisodeWatched = remember(viewModel) {
        { ids: List<String>, watched: Boolean ->
            markingAgain = false
            if (watched && viewModel.datedViewings.value) markDayFor = ids
            else viewModel.toggleEpisodeWatched(ids, watched)
        }
    }
    val onMarkEpisodeAgain = remember(viewModel) { { ids: List<String> -> markingAgain = true; markDayFor = ids } }
    val onToggleEpisodeWatchlist = remember(viewModel) { { id: String -> viewModel.toggleEpisodeWatchlist(id) } }
    val lists by viewModel.lists.collectAsState()
    val memberships by viewModel.memberships.collectAsState()
    val likes by viewModel.likes.collectAsState()
    val viewings by viewModel.viewings.collectAsState()
    // Refresh the per-episode resume map whenever this screen comes back to
    // the foreground — covers "user played an episode and pressed BACK"
    // (LocalLifecycleOwner here is the NavBackStackEntry, which returns to
    // RESUMED on pop) and app background→foreground. Same nav-entry-scoped
    // idiom as LibraryScreen: the skip-the-redundant-first-resume decision
    // lives in the VIEWMODEL (onScreenResumed), because this destination
    // leaves composition while the Player sits on top, so this
    // DisposableEffect is recreated on every return — a composition-local
    // flag would swallow the catch-up ON_RESUME delivered on observer
    // re-registration (the very event that means "user came back").
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                viewModel.onScreenResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // Non-null while the add-to-list picker overlays the page; the value is
    // the item id the panel edits — the rendered SERIES/MOVIE (displayItemId)
    // when opened from the action-row caret, or one EPISODE id when opened
    // from an episode row's "+" affordance. BACK closes it.
    var listPickerTarget by remember { mutableStateOf<String?>(null) }
    // Nothing is started late once another screen is on its way.
    val onScreen = { lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) }
    // The play target is worked out on load (a series' episode included), so
    // Play navigates at once; launchSingleTop on the route absorbs a doubled
    // DPAD_CENTER. Resume goes on at the second its label names, as chino-web's
    // Resume does: the player looks up nothing.
    val play: (Boolean) -> Unit = { resume ->
        val id = viewModel.playTarget()
        val at = if (resume) viewModel.resumeSecond() else 0
        val ready = state as? DetailUiState.Ready
        val series = ready?.seriesPlay?.takeIf { ready.item.kind == "series" }
        // Start over is the button beside a resume.
        val over = !resume && ready != null && (series?.resumes ?: (ready.resumeSec > 30))
        val press = PagePress(
            button = if (over) PAGE_START_OVER else PAGE_PLAY,
            itemId = id,
            title = ready?.item?.title,
            over = over,
            positionSec = at.takeIf { it > 0 },
            code = series?.code,
        )
        if (!devices.start(press) { if (onScreen()) onPlay(id, at) }) onPlay(id, at)
    }
    val playEpisode: (String) -> Unit = { id ->
        val ready = state as? DetailUiState.Ready
        val episode = ready?.seasons?.flatMap { it.episodes }?.firstOrNull { it.id == id }
        val press = PagePress(
            button = PAGE_EPISODE,
            itemId = id,
            title = ready?.item?.title,
            over = false,
            positionSec = ready?.episodeResume?.get(id)?.positionSec,
            code = episode?.let { episodeCode(it.seasonNumber ?: 0, it.episodeNumber).takeIf(String::isNotEmpty) },
        )
        if (!devices.start(press) { if (onScreen()) onPlayEpisode(id) }) onPlayEpisode(id)
    }
    // A press that waits for the server's list ends with the page, too.
    val stopWaiting by rememberUpdatedState(devices.stopWaiting)
    DisposableEffect(Unit) { onDispose { stopWaiting() } }
    // Any other press ends it; back has its own handler below.
    val anyPress = Modifier.onPreviewKeyEvent { e ->
        val key = e.nativeKeyEvent
        if (devices.awaitingList && e.type == KeyEventType.KeyDown && key.repeatCount == 0 &&
            key.keyCode != android.view.KeyEvent.KEYCODE_BACK && key.keyCode !in VOLUME_KEYS
        ) {
            stopWaiting()
        }
        false
    }
    ChinoPage(anyPress) {
        when (val s = state) {
            DetailUiState.Loading -> Centered("Loading…")
            // The screen's way on: try again, focused first; back where the
            // title is gone or not the viewer's to see, which no try mends.
            is DetailUiState.Error -> LoadError(
                title = "couldn't load this title",
                failure = s.failure,
                onRetry = viewModel::load,
                what = "this title",
                onBack = onBack,
            )
            is DetailUiState.Ready -> DetailContent(
                s = s,
                viewings = viewings,
                inWatchlist = viewModel.displayItemId in watchlist,
                watchlist = watchlist,
                liked = viewModel.displayItemId in likes,
                onPlay = play,
                onToggleWatchlist = { viewModel.toggleWatchlist(it) },
                onOpenListPicker = { listPickerTarget = viewModel.displayItemId },
                onToggleLike = { viewModel.toggleLike(it) },
                onToggleWatched = {
                    markingAgain = false
                    if (s.item.watchedAt == null && datedViewings) markDayFor = emptyList() else viewModel.toggleWatched()
                },
                onMarkAgain = { markingAgain = true; markDayFor = emptyList() }.takeIf { datedViewings },
                onToggleEpisodeWatched = onToggleEpisodeWatched,
                onMarkEpisodeAgain = onMarkEpisodeAgain.takeIf { datedViewings },
                onAddEpisodeToList = { episodeId -> listPickerTarget = episodeId },
                onToggleEpisodeWatchlist = onToggleEpisodeWatchlist,
                onTrailerLaunch = { viewModel.reportTrailerLaunch() },
                // The rendered title's: the series' for an episode entry.
                onPlayTrailer = { extraId -> onPlayTrailer(s.item.id, extraId) },
                onPlayEpisode = playEpisode,
                onSimilarSelected = onSimilarSelected,
                onPersonSelected = onPersonSelected,
                // This page's own press, not another's.
                devices = devices.copy(
                    waiting = devices.waiting?.takeIf { press ->
                        press.itemId == viewModel.playTarget() || s.seasons.any { season -> season.episodes.any { it.id == press.itemId } }
                    },
                ),
            )
        }
        // "When did you watch it?": Today marks as it always did.
        val asking = markDayFor
        if (asking != null && state is DetailUiState.Ready) {
            val ids = asking.takeIf { it.isNotEmpty() }
            MarkDayDialog(
                today = remember(asking) { viewModel.today() },
                onToday = {
                    markDayFor = null
                    if (markingAgain) viewModel.markAgainToday(ids)
                    else if (ids == null) viewModel.toggleWatched() else viewModel.toggleEpisodeWatched(ids, true)
                },
                onDay = { day ->
                    viewModel.markWatchedOn(ids, day).also { if (it != MarkOutcome.InFuture) markDayFor = null }
                },
                onDismiss = { markDayFor = null },
            )
        }
        // Add-to-list picker — floats over the page (player MenuPopover idiom).
        // BACK closes it; toggling a row calls PUT/DELETE items optimistically.
        // Targets pickerTarget: the series/movie OR a single episode.
        val pickerTarget = listPickerTarget
        if (pickerTarget != null && state is DetailUiState.Ready) {
            AddToListPanel(
                lists = lists,
                memberItemId = pickerTarget,
                memberships = memberships,
                onToggle = { listId, present -> viewModel.setItemInList(listId, present, pickerTarget) },
                onCreate = { name -> scope.launch { viewModel.createListAndAdd(name, pickerTarget) } },
                onDismiss = { listPickerTarget = null },
            )
        }
        BackHandler(enabled = devices.awaitingList) { stopWaiting() }
    }
}

@Composable
private fun DetailContent(
    s: DetailUiState.Ready,
    /** How often it was watched, and its episodes (6.C27). */
    viewings: TitleViewings?,
    inWatchlist: Boolean,
    /** The ids in the Watchlist: the episode rows' and the cards' bookmarks. */
    watchlist: Set<String>,
    liked: Boolean,
    onPlay: (resume: Boolean) -> Unit,
    onToggleWatchlist: (Boolean) -> Unit,
    onOpenListPicker: () -> Unit,
    onToggleLike: (Boolean) -> Unit,
    onToggleWatched: () -> Unit,
    onMarkAgain: (() -> Unit)?,
    onToggleEpisodeWatched: (List<String>, Boolean) -> Unit,
    onMarkEpisodeAgain: ((List<String>) -> Unit)?,
    onAddEpisodeToList: (String) -> Unit,
    onToggleEpisodeWatchlist: (String) -> Unit,
    onTrailerLaunch: () -> Unit,
    onPlayTrailer: (extraId: String) -> Unit,
    onPlayEpisode: (String) -> Unit,
    onSimilarSelected: (String) -> Unit,
    onPersonSelected: (String) -> Unit,
    devices: PageDevices = PageDevices(),
) {
    val backdropUrl = "${s.baseUrl}/v1/items/${s.item.id}/backdrop?stream=${s.streamToken}"
    // A series plays the episode the viewer is in (resume S02E03) or the next
    // one (play S02E04) - opened on one of its episodes, that one, by its
    // code all the same; a movie resumes its own saved position.
    val seriesPlay = s.seriesPlay?.takeIf { s.item.kind == "series" }
    val canResume = seriesPlay?.resumes ?: (s.resumeSec > 30)
    val primaryLabel = when {
        seriesPlay != null ->
            listOfNotNull(if (seriesPlay.resumes) "resume" else "play", seriesPlay.code).joinToString(" ")
        canResume -> "resume ${formatHM(s.resumeSec)}"
        else -> "play"
    }
    // Where the content column starts on the page, from the page's top: the
    // still shows above it, where nothing sits on it; from there down the
    // page is the solid canvas, under everything the column holds - the
    // focus gaps around its controls included - and it follows the column as
    // it scrolls.
    var pageTop by remember { mutableFloatStateOf(0f) }
    var contentTop by remember { mutableFloatStateOf(Float.NaN) }
    // BACK from what a card opened - a person's page, another title's -
    // gives the focus back to that card, its row and the page scrolled as
    // they were (both saved with the page). Coming back so, the episode an
    // episode entry lands on leaves the focus where it was.
    val back = rememberReturnFocus()
    val held = rememberHeldFocus()
    back.keptBy(held)
    val returning = remember { back.pending }
    // A section's card gives the focus back itself, once its section is
    // answered again and shows (TitleSections); meanwhile Play has it, so
    // that something has it at every moment (zaentrum/zaentrum#724), and
    // where the person moves it the card leaves it there.
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (back.openedBy?.startsWith("$SECTION_RETURN/") == true) held.give(playFocus) else back.restore()
    }
    // The sections of the server's addons (docs/chino, addons in the apps,
    // 19.5.2): asked once the page's own parts show - the page is Ready with
    // them - for the title, or an episode's show; after more like this, or
    // last on the page.
    val sections = rememberTitleSections(sectionTitleId(s.item.kind, s.item.parentId, s.item.id))
    val sectionsHaveRow = sections.any { it.isRow }
    val trailingFacts = remember { TrailingFacts() }
    // How tall a part of the page may be and still come into view whole: the
    // screen, less the gutter kept clear of its bottom edge.
    var pageHeight by remember { mutableIntStateOf(0) }
    val room = with(LocalDensity.current) { pageHeight.toDp() } - Shell.Gutter
    // DOWN from a starring card goes to the row below the credits' own, the
    // first of what follows them: the episodes, else more like this, else an
    // addon's row of cards.
    val afterCredits = remember { FocusRequester() }
    val followsCredits = s.seasons.isNotEmpty() || s.similar.isNotEmpty() || sectionsHaveRow
    // The page's top - the title, its year and meta, the poster's top -
    // comes back into view with the focus on its first row, play and the
    // others: back UP from the credits or the episodes, and UP there.
    val head = remember { PageTop() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ChinoBg)
            .holdsFocus(held)
            .onGloballyPositioned {
                pageTop = it.boundsInWindow().top
                pageHeight = it.size.height
            },
    ) {
        // The still from the screen's top edge, out to its left and right
        // edges, as chino-web's backdrop; what sits on it keeps the shell's
        // gutter.
        Box(modifier = Modifier.fillMaxWidth().height(560.dp)) {
            AsyncImage(
                model = backdropUrl,
                contentDescription = s.item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        // The still starts at the page's top; until the
                        // column is placed, the canvas from under the still's
                        // middle.
                        val solidFrom = if (contentTop.isNaN()) size.height * 0.45f
                        else contentTop.coerceIn(0f, size.height)
                        val fade = STILL_FADE.toPx().coerceAtMost(solidFrom)
                        if (fade > 0f) {
                            drawRect(
                                brush = Brush.verticalGradient(
                                    listOf(ChinoBg.copy(alpha = 0f), ChinoBg),
                                    startY = solidFrom - fade,
                                    endY = solidFrom,
                                ),
                                topLeft = Offset(0f, solidFrom - fade),
                                size = Size(size.width, fade),
                            )
                        }
                        drawRect(ChinoBg, topLeft = Offset(0f, solidFrom), size = Size(size.width, size.height - solidFrom))
                    },
            )
        }
        // Content overlays the bottom half of the backdrop so the title + CTAs
        // sit on top of the gradient. For series, the page is taller (episodes
        // strip below the fold) so we let it scroll instead of fixing to the
        // viewport - out to the screen's right and bottom edges, its rows
        // running to the right edge; a focused item is brought into view a
        // gutter clear of the bottom edge.
        ScrollsClearOfEdges(trailing = Shell.Gutter) {
        val scroll = rememberScrollState()
        val inSight = rememberFocusedInSight(scroll, viewings)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(inSight)
                .verticalScroll(scroll)
                .pageTop(head)
                // Where the shell's content starts, though the page has no
                // rail and no top bar: the poster and the title where Home's
                // hero starts, the rows where its shelves do; a gutter from
                // the screen's right edge.
                .padding(
                    start = Shell.ContentStart,
                    end = Shell.Gutter,
                    top = Shell.ContentTop,
                    bottom = 48.dp,
                ),
            verticalArrangement = Arrangement.Bottom,
        ) {
            // Poster (left) + content (right), overlapping the backdrop —
            // matches chino-web/tablet's detail layout.
            Row(
                modifier = Modifier
                    .fillMaxWidth(0.82f)
                    .onGloballyPositioned { contentTop = it.boundsInWindow().top - pageTop },
                horizontalArrangement = Arrangement.spacedBy(32.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                PosterImage(
                    model = "${s.baseUrl}/v1/items/${s.item.id}/poster?stream=${s.streamToken}",
                    title = s.item.title,
                    contentDescription = null,
                    modifier = Modifier
                        .width(200.dp)
                        .aspectRatio(2f / 3f)
                        .clip(RectangleShape)
                        .background(ChinoSurface),
                )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = s.item.title,
                    style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.Bold,
                    color = ChinoFg,
                )
                s.item.tagline?.takeIf { it.isNotBlank() }?.let { tagline ->
                    Text(
                        text = tagline,
                        color = ChinoMuted,
                        fontStyle = FontStyle.Italic,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                MetaRow(s.item.year, s.item.durationMs, s.item.rating, s.item.kind)
                if (s.item.genres.isNotEmpty()) {
                    GenreChips(s.item.genres)
                }
                // Action row sits ABOVE the overview — web order is
                // title → meta → genres → actions → overview → cast.
                androidx.compose.runtime.CompositionLocalProvider(LocalFocusAlong provides head) {
                DetailActions(
                    item = s.item,
                    primaryLabel = primaryLabel,
                    canResume = canResume,
                    inWatchlist = inWatchlist,
                    liked = liked,
                    onPlay = onPlay,
                    onToggleWatchlist = onToggleWatchlist,
                    onOpenListPicker = onOpenListPicker,
                    onToggleLike = onToggleLike,
                    onToggleWatched = onToggleWatched,
                    onMarkAgain = onMarkAgain,
                    onTrailerLaunch = onTrailerLaunch,
                    onPlayTrailer = onPlayTrailer,
                    playFocus = playFocus,
                    back = back,
                    waiting = devices.waiting,
                )
                devices.line?.let { DeviceLine(it) }
                }
                // How often this account watched it; for a show, its
                // full run-throughs.
                viewings?.let {
                    // "and 12 more" is a stop at the page's head, as its
                    // first row is.
                    androidx.compose.runtime.CompositionLocalProvider(LocalFocusAlong provides head) {
                    WatchCount(
                        count = it.count,
                        days = it.days,
                        wordsColor = ChinoText,
                        daysColor = ChinoMuted,
                        style = MaterialTheme.typography.bodyMedium,
                        runThrough = s.item.kind == "series",
                        allAccounts = allAccountsWords(it.allAccounts, perEpisode = s.item.kind == "series"),
                        opens = true,
                    )
                    }
                }
                // Four lines at most, ending in "…" where it is cut: never
                // stopped mid-sentence as if that were its end.
                s.item.overview?.let { o ->
                    Text(
                        text = o,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = OVERVIEW_LINES,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FooterGrid(s.item)
            }
            }
            // Credits — "Starring" (the actors in billing order, with their
            // characters), then the crew role by role (Created by, Director,
            // Writers, Music, …), as chino-web's detail page lists them. Every
            // name is a DPAD focus target so the credits are remote-navigable;
            // hidden when chino-api hasn't populated cast for the item.
            // The facts of an addon's sections after its last row of cards -
            // or after the page's own rows - come into view with the rows
            // before them.
            Column(Modifier.factsComeAlong(trailingFacts, room)) {
            CreditsSection(
                cast = s.item.cast,
                baseUrl = s.baseUrl,
                streamToken = s.streamToken,
                onPersonSelected = onPersonSelected,
                back = back,
                below = afterCredits.takeIf { followsCredits },
            )
            // Episodes block — only rendered for series with at least one
            // season. Sits below the action row inside the scrollable column
            // so the user can DPAD_DOWN past the buttons into the list.
            Column(if (followsCredits) Modifier.focusRequester(afterCredits).focusGroup() else Modifier) {
            if (s.seasons.isNotEmpty()) {
                EpisodesBlock(
                    seasons = s.seasons,
                    baseUrl = s.baseUrl,
                    streamToken = s.streamToken,
                    focusEpisodeId = s.focusEpisodeId,
                    // Back from a card's page the focus goes back to the card.
                    landOnEpisode = !returning,
                    episodeResume = s.episodeResume,
                    episodeViewings = viewings?.episodes.orEmpty(),
                    episodesAllAccounts = viewings?.episodesAllAccounts.orEmpty(),
                    onPlayEpisode = onPlayEpisode,
                    waitingFor = devices.waiting?.takeIf { it.button == PAGE_EPISODE }?.itemId,
                    onToggleEpisodeWatched = onToggleEpisodeWatched,
                    onMarkEpisodeAgain = onMarkEpisodeAgain,
                    onAddEpisodeToList = onAddEpisodeToList,
                    watchlist = watchlist,
                    onToggleEpisodeWatchlist = onToggleEpisodeWatchlist,
                )
            }
            // "More like this" — katalog recommendations. Focusable poster
            // shelf below the episodes; selecting one pushes a new Detail.
            if (s.similar.isNotEmpty()) {
                MoreLikeThisSection(
                    items = s.similar,
                    baseUrl = s.baseUrl,
                    streamToken = s.streamToken,
                    watchlist = watchlist,
                    onSelect = onSimilarSelected,
                    back = back,
                    // The page's last row, where no addon's row follows it.
                    lastRow = !sectionsHaveRow,
                )
            }
            // An addon's sections: the focus moves down into a section of
            // cards, as into more like this; facts take no focus.
            RowToScreenEdge {
                TitleSections(
                    sections = sections,
                    trailing = trailingFacts,
                    room = room,
                    back = back,
                    end = 32.dp,
                    runOn = RowRun,
                )
            }
            }
            }
        }
        }
    }
}

/** Keeps what has the focus on the screen when [changed] changes the page's
 *  height above it - viewings arriving late, or one more after playing
 *  (6.C27): the scroll follows, a gutter clear of the bottom edge. Goes on
 *  the page's column, before its scroll. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun rememberFocusedInSight(scroll: ScrollState, changed: Any?): Modifier {
    var page by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var focused by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val gutter = with(LocalDensity.current) { Shell.Gutter.toPx() }
    LaunchedEffect(changed) {
        if (changed == null) return@LaunchedEffect
        // Once the new lines are laid out.
        repeat(2) { withFrameNanos {} }
        val view = page?.takeIf { it.isAttached } ?: return@LaunchedEffect
        val target = focused?.takeIf { it.isAttached } ?: return@LaunchedEffect
        val at = view.localBoundingBoxOf(target, clipBounds = false)
        val below = at.bottom - (view.size.height - gutter)
        val by = if (below > 0f) minOf(below, at.top) else minOf(at.top, 0f)
        if (by != 0f) scroll.animateScrollBy(by)
    }
    return remember {
        Modifier
            .onGloballyPositioned { page = it }
            .onFocusedBoundsChanged { focused = it }
    }
}

/** How far the title page's rows run past its column's end to the screen's
 *  edge: the column's gutter there. */
private val RowRun = Shell.Gutter

/** A row of the title page brings a focused card or chip into view clear of
 *  the screen's edge by the gutter - its room for the ring past the edge
 *  ([shelfRoom]) and the gutter within it. */
@Composable
private fun RowToScreenEdge(content: @Composable () -> Unit) =
    ScrollsClearOfEdges(trailing = Shell.Gutter + ChinoFocus.Room, content = content)

/** Detail action row, the order and states every app has (docs/chino, title
 *  actions): Play (or Resume) · Start over · Trailer, then add to list - the
 *  Watchlist's bookmark with its "⌄" - · watched · liked (TitleActions.kt).
 *  Their names say the state. Where the column is too narrow for all of them
 *  ("resume 1:40:05", start over and trailer) the row wraps, a control as a
 *  whole - never one cut or squeezed to nothing - the next line a control
 *  gap below; RIGHT and LEFT follow the row's order across the wrap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DetailActions(
    item: Item,
    /** "play", "resume 12:34", "resume S02E03", "play S02E04": chrome,
     *  lowercase, the episode's code keeping its capitals. */
    primaryLabel: String,
    /** The primary resumes a saved position — "Start over" is offered too. */
    canResume: Boolean,
    /** In the Watchlist: what the bookmark shows and its press toggles. */
    inWatchlist: Boolean,
    liked: Boolean,
    onPlay: (resume: Boolean) -> Unit,
    onToggleWatchlist: (Boolean) -> Unit,
    onOpenListPicker: () -> Unit,
    onToggleLike: (Boolean) -> Unit,
    onToggleWatched: () -> Unit,
    /** Null where "mark again" is not offered. */
    onMarkAgain: (() -> Unit)? = {},
    onTrailerLaunch: () -> Unit,
    onPlayTrailer: (extraId: String) -> Unit,
    /** Play's requester: where the page gives it the focus. */
    playFocus: FocusRequester? = null,
    /** The page's return focus: these controls are among its items. */
    back: ReturnFocus? = null,
    /** The press that waits for the chosen device: the loader in its button. */
    waiting: PagePress? = null,
) {
    val watched = item.watchedAt != null
    val trailer = trailerChoice(item)
    val markAgain = onMarkAgain.takeIf { watched }
    val order = remember(canResume, trailer != null, playFocus, watched, markAgain != null, back) {
        ReadingOrder(
            buildList {
                add("play")
                if (canResume) add("start over")
                if (trailer != null) add("trailer")
                addAll(listOf("watchlist", "lists", "watched"))
                if (markAgain != null) add("mark again")
                add("liked")
            },
            requester = { key -> if (key == "play" && playFocus != null) playFocus else FocusRequester() },
            tracked = { key -> back?.target("action/$key") ?: Modifier },
        )
    }
    FlowRow(
        // Room for a focused control's ring and growth: 12 dp between a
        // grown ring and the next control - beside it, or on the next line
        // where the row wraps - and between a ring and the description
        // under it. Every control has the row's one height.
        modifier = Modifier.padding(top = 16.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap),
        verticalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap),
    ) {
        // Without a position to resume (a series' next episode included) the
        // player starts at 0:00 rather than at a finished episode's last
        // saved second.
        // One height for the whole row, the title actions' (TitleActions.kt),
        // and one plain surface for what is off and what is not filled.
        PlayButton(
            label = primaryLabel,
            onClick = { onPlay(canResume) },
            modifier = Modifier.inWrappingRow(order, "play").height(TitleActionLook.Size),
            waiting = waiting?.button == PAGE_PLAY,
        )
        // "Start over" — secondary CTA shown only when there's a saved position
        // (so the primary reads "Resume"; for a series, the episode it
        // resumes). Plays from the beginning via onPlay(false); the player
        // distinguishes resume vs fromStart. Sits second in the D-pad order
        // (Resume first, Start over next).
        if (canResume) {
            ChinoButton(
                onClick = { onPlay(false) },
                modifier = Modifier.inWrappingRow(order, "start over").height(TitleActionLook.Size),
                container = TitleActionLook.OffFill,
                content = TitleActionLook.OffContent,
            ) {
                if (waiting?.button == PAGE_START_OVER) {
                    PreparingSpinner(diameter = 20.dp, thickness = 3.dp)
                } else {
                    Icon(Lucide.Play, contentDescription = null, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(text = "start over")
            }
        }
        // Trailer — labeled secondary CTA next to Play (web shows it too): a
        // trailer this server plays opens in the player, else the
        // title's link opens in the YouTube app as before (trailerChoice).
        trailer?.let { choice ->
            val context = androidx.compose.ui.platform.LocalContext.current
            ChinoButton(
                modifier = Modifier.inWrappingRow(order, "trailer").height(TitleActionLook.Size),
                container = TitleActionLook.OffFill,
                content = TitleActionLook.OffContent,
                onClick = {
                    when (choice) {
                        is TrailerChoice.Local -> onPlayTrailer(choice.extra.id)
                        is TrailerChoice.Link -> {
                            onTrailerLaunch()
                            launchTrailerLink(context, choice.trailer)
                        }
                    }
                },
            ) {
                Icon(
                    if (choice is TrailerChoice.Local) Lucide.Clapperboard else Lucide.Youtube,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(text = "trailer")
            }
        }
        // Add to list: the bookmark toggles the Watchlist alone - never
        // another list, which the "⌄" picker is for - then watched and liked.
        AddToListControl(
            inWatchlist = inWatchlist,
            onToggleWatchlist = { onToggleWatchlist(!inWatchlist) },
            onChooseLists = onOpenListPicker,
            watchlistModifier = Modifier.inWrappingRow(order, "watchlist"),
            listsModifier = Modifier.inWrappingRow(order, "lists"),
        )
        WatchedToggle(watched = watched, onToggle = onToggleWatched, modifier = Modifier.inWrappingRow(order, "watched"))
        // Marked: another viewing can be logged by hand (16.C30).
        if (markAgain != null) MarkAgainButton(onClick = markAgain, modifier = Modifier.inWrappingRow(order, "mark again"))
        LikedToggle(liked = liked, onToggle = { onToggleLike(!liked) }, modifier = Modifier.inWrappingRow(order, "liked"))
    }
}

/** The detail's emphasized action, Play or Resume: a filled button, its fill
 *  kept on focus, its label in the page's colour. */
@Composable
internal fun PlayButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focus: ItemFocus = rememberItemFocus(),
    waiting: Boolean = false,
) {
    ChinoButton(
        onClick = onClick,
        modifier = modifier,
        container = MaterialTheme.colorScheme.primary,
        content = MaterialTheme.colorScheme.onPrimary,
        filled = true,
        focus = focus,
    ) {
        if (waiting) {
            PreparingSpinner(diameter = 20.dp, thickness = 3.dp, color = MaterialTheme.colorScheme.onPrimary)
        } else {
            Icon(Lucide.Play, contentDescription = null, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(8.dp))
        Text(text = label, fontWeight = FontWeight.SemiBold)
    }
}

/* ─────────────────────────  add-to-list picker  ─────────────────────────
 * A floating, DPAD-navigable panel listing the user's watchlists, each with a
 * check when the current item is a member; CENTER toggles membership (PUT /
 * DELETE items). A top "+ New list" row swaps into an inline TextField (the
 * on-screen IME) to name + create a list, then adds the item to it. Reuses the
 * player MenuPopover visual idiom (#161B22 card, blue focus tint, first-row
 * auto-focus); a dim scrim sits behind it and BACK closes the panel. */
@Composable
private fun AddToListPanel(
    lists: List<cloud.nalet.chino.tv.data.api.Watchlist>,
    memberItemId: String,
    memberships: Map<String, Set<String>>,
    onToggle: (listId: String, present: Boolean) -> Unit,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    // creating=true swaps the "+ New list" row for the inline name field.
    var creating by remember { mutableStateOf(false) }
    val firstRowFocus = remember { FocusRequester() }
    LaunchedEffect(creating) { if (!creating) runCatching { firstRowFocus.requestFocus() } }
    val memberLists = memberships[memberItemId].orEmpty()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .scrim(),
        contentAlignment = Alignment.Center,
    ) {
        // Its rows set in from its sides, so a focused row's growth stays
        // inside it, as in every menu (ChoiceMenu).
        Column(
            modifier = Modifier
                .width(360.dp)
                .heightIn(max = 520.dp)
                .background(ChinoSurface)
                .border(1.dp, ChinoBorder, RectangleShape)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 6.dp),
        ) {
            Text(
                text = "add to list",
                style = MaterialTheme.typography.titleSmall,
                color = ChinoMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
            // "+ New list" affordance — first focus target so the keyboard path
            // is reachable immediately; when active it becomes an inline field.
            if (creating) {
                NewListField(
                    onSubmit = { name ->
                        if (name.isNotBlank()) onCreate(name)
                        onDismiss()
                    },
                    onCancel = { creating = false },
                )
            } else {
                AddToListRow(
                    label = "New list…",
                    checked = false,
                    leadingPlus = true,
                    focusRequester = firstRowFocus,
                    onClick = { creating = true },
                )
            }
            lists.forEach { list ->
                AddToListRow(
                    label = list.name,
                    secondary = "${list.itemCount} item${if (list.itemCount == 1) "" else "s"}",
                    checked = list.id in memberLists,
                    onClick = { onToggle(list.id, list.id !in memberLists) },
                )
            }
        }
    }
}

@Composable
private fun AddToListRow(
    label: String,
    checked: Boolean,
    secondary: String? = null,
    leadingPlus: Boolean = false,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val focus = rememberItemFocus()
    Row(
        modifier = Modifier
            // Set in from the panel's sides by more than a focused row grows
            // (1 % each side), its text where the header's is.
            .padding(horizontal = 6.dp)
            .fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusStyle(focus, FocusKind.Row, surface = Color.Transparent)
            .focusable()
            .onKeyEvent { e ->
                val ok = e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                    e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER
                // A held OK repeats its key-down: one change of the list per
                // press, never a stream of them.
                if (ok && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) {
                    onClick(); true
                } else ok
            }
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (leadingPlus) {
            Icon(Lucide.Plus, contentDescription = null, tint = ChinoAccent, modifier = Modifier.size(18.dp))
        } else {
            ListCheckbox(checked = checked)
        }
        Column(modifier = Modifier.weight(1f)) {
            // A row rests in fg-2 and turns fg on focus.
            Text(
                text = label,
                color = ChinoFocus.title(ChinoText, focus.focused),
                fontSize = 15.sp,
                fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (secondary != null) {
                Text(text = secondary, color = ChinoFocus.text(ChinoMuted, focus.focused), fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ListCheckbox(checked: Boolean) {
    Box(
        modifier = Modifier
            .size(18.dp)
            .clip(RectangleShape)
            // Blue, as a menu's pick is: green is watched.
            .background(if (checked) ChinoAccent else Color.Transparent)
            .border(
                1.dp,
                if (checked) ChinoAccent else Color.White.copy(alpha = 0.3f),
                RectangleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) Icon(Lucide.Check, contentDescription = null, tint = ChinoBg, modifier = Modifier.size(13.dp))
    }
}

/** Inline new-list name field shown in place of the "+ New list" row. The
 *  on-screen IME handles D-pad text entry; the IME "Done" key submits, BACK
 *  cancels back to the row list. Mirrors the SearchScreen / ServerSetup input. */
@Composable
private fun NewListField(
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
) {
    AsksSomething()
    BackHandler(onBack = onCancel)
    var value by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    // The field takes the focus style as a row does: its frame follows the
    // text field's focus.
    val focus = rememberItemFocus()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .height(44.dp)
            .focusStyle(focus, FocusKind.Row, surface = ChinoBg)
            .border(1.dp, ChinoBorder, RectangleShape)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.weight(1f)) {
            BasicTextField(
                value = value,
                onValueChange = { if (it.length <= 60) value = it },
                singleLine = true,
                textStyle = TextStyle(color = ChinoFg, fontSize = 15.sp),
                cursorBrush = SolidColor(ChinoAccent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onSubmit(value.trim()) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
            )
            if (value.isEmpty()) {
                Text(text = "List name…", color = ChinoFocus.text(ChinoMuted, focus.focused), fontSize = 15.sp)
            }
        }
    }
}

@Composable
private fun EpisodesBlock(
    seasons: List<Season>,
    baseUrl: String,
    streamToken: String,
    focusEpisodeId: String?,
    episodeResume: Map<String, EpisodeResume>,
    episodeViewings: Map<String, EpisodeViewings>,
    episodesAllAccounts: Map<String, Int>,
    onPlayEpisode: (String) -> Unit,
    onToggleEpisodeWatched: (List<String>, Boolean) -> Unit,
    onMarkEpisodeAgain: ((List<String>) -> Unit)?,
    onAddEpisodeToList: (String) -> Unit,
    watchlist: Set<String>,
    onToggleEpisodeWatchlist: (String) -> Unit,
    /** The focus lands on [focusEpisodeId]'s row - not where the page comes
     *  back from what a card opened, the focus going back to that card. */
    landOnEpisode: Boolean = true,
    /** The episode being started on the chosen device. */
    waitingFor: String? = null,
) {
    // Vertical accordion matching chino-web's EpisodesList: an "Episodes"
    // heading, then one collapsible season card per season expanding into a
    // stacked list of full-width episode rows (16:9 thumb + label + title +
    // runtime + 2-line synopsis, separated by 1dp dividers).
    //
    // When we arrived from an episode entry (focusEpisodeId set), find the
    // season containing that episode so it — not season 0 — starts expanded and
    // its row can grab DPAD focus below.
    val focusSeasonIndex = focusEpisodeId?.let { id ->
        seasons.indexOfFirst { season -> season.episodes.any { it.id == id } }
    }?.takeIf { it >= 0 }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 40.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "episodes",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = ChinoFg,
        )
        seasons.forEachIndexed { index, season ->
            SeasonSection(
                season = season,
                baseUrl = baseUrl,
                streamToken = streamToken,
                // Expand the target season on an episode entry, else season 0.
                initiallyExpanded = if (focusSeasonIndex != null) index == focusSeasonIndex else index == 0,
                focusEpisodeId = focusEpisodeId?.takeIf { index == focusSeasonIndex },
                landOnEpisode = landOnEpisode,
                episodeResume = episodeResume,
                episodeViewings = episodeViewings,
                episodesAllAccounts = episodesAllAccounts,
                onPlayEpisode = onPlayEpisode,
                onToggleEpisodeWatched = onToggleEpisodeWatched,
                onMarkEpisodeAgain = onMarkEpisodeAgain,
                onAddEpisodeToList = onAddEpisodeToList,
                watchlist = watchlist,
                onToggleEpisodeWatchlist = onToggleEpisodeWatchlist,
                waitingFor = waitingFor,
            )
        }
    }
}

@Composable
private fun SeasonSection(
    season: Season,
    baseUrl: String,
    streamToken: String,
    initiallyExpanded: Boolean,
    focusEpisodeId: String?,
    landOnEpisode: Boolean = true,
    episodeResume: Map<String, EpisodeResume>,
    episodeViewings: Map<String, EpisodeViewings>,
    episodesAllAccounts: Map<String, Int>,
    onPlayEpisode: (String) -> Unit,
    onToggleEpisodeWatched: (List<String>, Boolean) -> Unit,
    onMarkEpisodeAgain: ((List<String>) -> Unit)?,
    onAddEpisodeToList: (String) -> Unit,
    watchlist: Set<String>,
    onToggleEpisodeWatchlist: (String) -> Unit,
    waitingFor: String? = null,
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    val headerFocus = rememberItemFocus()
    // On an episode entry, land DPAD focus on the targeted row once the season
    // is expanded (the parent already expanded it via initiallyExpanded).
    val targetRowFocus = remember(focusEpisodeId) { FocusRequester() }
    LaunchedEffect(focusEpisodeId, expanded) {
        if (focusEpisodeId != null && expanded && landOnEpisode) {
            // Over the next few frames, until its row is laid out.
            cloud.nalet.chino.tv.ui.theme.focusFirstOf(listOf(targetRowFocus), frames = 4)
        }
    }
    // Not clipped: a focused row grows past the season's edge.
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ChinoSurface),
    ) {
        // Season header — one focus target; CENTER toggles expand/collapse.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .focusStyle(headerFocus, FocusKind.Row, surface = Color.Transparent)
                .clickable { expanded = !expanded }
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Season ${season.season}",
                color = ChinoFg,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(end = 16.dp),
            )
            Text(
                text = "${season.episodes.size} episodes",
                color = ChinoFocus.text(ChinoMuted, headerFocus.focused),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = if (expanded) Lucide.ChevronDown else Lucide.ChevronRight,
                contentDescription = if (expanded) "Collapse" else "Expand",
                tint = ChinoFocus.text(ChinoMuted, headerFocus.focused),
                modifier = Modifier.size(20.dp),
            )
        }
        if (expanded) {
            // One entry per file: a file that holds several episodes is one
            // thing to play, a box around them (EpisodeRow's held).
            val entries = remember(season.episodes) { fileEntries(season.episodes) }
            entries.forEachIndexed { i, entry ->
                val ep = entry.episode
                if (i > 0) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(ChinoBorderHi),
                    )
                }
                val isTarget = focusEpisodeId != null && focusEpisodeId in entry.ids
                EpisodeRow(
                    episode = ep,
                    held = entry.held,
                    lastEpisodeNumber = entry.last,
                    backdropUrl = "$baseUrl/v1/items/${ep.id}/backdrop?stream=$streamToken",
                    // Resume is the file's: chino-api keeps one position for it.
                    resume = entry.ids.firstNotNullOfOrNull { episodeResume[it] },
                    // The file's too: its episodes are marked together.
                    viewings = entry.ids.firstNotNullOfOrNull { episodeViewings[it]?.takeIf { v -> v.count > 0 } },
                    // The highest of the file's, so never under the own count.
                    allAccounts = entry.ids.mapNotNull { episodesAllAccounts[it] }.maxOrNull(),
                    selected = isTarget,
                    focusRequester = targetRowFocus.takeIf { isTarget },
                    waiting = waitingFor != null && waitingFor in entry.ids,
                    onClick = { onPlayEpisode(ep.id) },
                    // Watched is the file's: any of its episodes marked means
                    // the file is, and a press marks or un-marks them all.
                    onToggleWatched = { onToggleEpisodeWatched(entry.ids, entry.held.none { it.watchedAt != null }) },
                    onMarkAgain = onMarkEpisodeAgain?.let { markAgain -> { markAgain(entry.ids) } },
                    onAddToList = { onAddEpisodeToList(ep.id) },
                    inWatchlist = ep.id in watchlist,
                    onToggleWatchlist = { onToggleEpisodeWatchlist(ep.id) },
                )
            }
        }
    }
}

/**
 * One entry of a season: the episode that plays - its own focus target, a
 * row in the focus style - and beside it, in the row's actions line and at
 * the title page's size, each a focus target of its own: its watched toggle
 * and its add to list, the Watchlist's bookmark with its "⌄" (RIGHT from the
 * row reaches them). Nothing is drawn over the still.
 */
@Composable
internal fun EpisodeRow(
    episode: Episode,
    /** The episodes the row's file holds: [episode], the holder, first. More
     *  than one makes the row a box around them - the file is the truth, the
     *  one thing that plays, named for them (S03E18–21) and as long as the
     *  file is; the episodes in it are listed by number and title, and none
     *  of them plays on its own. */
    held: List<Episode> = listOf(episode),
    /** The last episode number the file holds (the range's end). */
    lastEpisodeNumber: Int? = null,
    backdropUrl: String,
    // Non-null when the continue-watching feed says this episode is mid-watch:
    // draws the thin accent progress bar on the thumbnail + the "Resume ·
    // Xm left" hint. Click behaviour is unchanged — the player already
    // fetches the saved position and auto-resumes.
    resume: EpisodeResume?,
    /** How often it was watched, and when (6.C27); null for never. */
    viewings: EpisodeViewings? = null,
    /** How often all accounts watched it (6.C29); null for never. */
    allAccounts: Int? = null,
    onClick: () -> Unit,
    onToggleWatched: () -> Unit,
    /** Another viewing of a marked episode (16.C30); null where it is not
     *  offered. */
    onMarkAgain: (() -> Unit)? = {},
    /** The "⌄" of its add to list: the list picker, for this episode. */
    onAddToList: () -> Unit,
    /** The episode is in the Watchlist: its bookmark's state. */
    inWatchlist: Boolean = false,
    onToggleWatchlist: () -> Unit = {},
    // Set when this row is the episode the detail was navigated to (episode
    // entry): where you came from - a tint and a bar along its left edge in
    // the accent mark it, never the focus ring. focusRequester lands DPAD
    // focus here on entry.
    selected: Boolean = false,
    focusRequester: FocusRequester? = null,
    focus: ItemFocus = rememberItemFocus(),
    /** It is being started on the chosen device: the loader on its still. */
    waiting: Boolean = false,
) {
    val focused = focus.focused
    val several = held.size > 1
    // Watched is the file's: chino-api marks every episode it holds together.
    val watched = held.any { it.watchedAt != null }
    // The entry's length is the file's: for a file of several, its measured
    // length where chino-api says it, else what its episodes' runtimes come to.
    val fileDurationMs: Long = if (several) {
        episode.fileDurationMs ?: held.sumOf { it.durationMs ?: 0L }
    } else {
        episode.durationMs ?: 0L
    }
    // Effective duration for the resume bar + remaining label: the CW row's
    // durationSec when known, else the episode's catalogue runtime
    // (canonical durationSec<=0 fallback). 0 when both are unknown — the
    // fill + remaining label then stay hidden.
    val resumeDurSec = if (resume != null && resume.durationSec > 0) resume.durationSec
        else (fileDurationMs / 1000L).toInt()
    val rowBg = when {
        selected -> ChinoAccent.copy(alpha = 0.18f)
        several -> ChinoBg.copy(alpha = 0.6f)
        else -> Color.Transparent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // A file of several episodes: a box, with room around it so its
            // border reads as a box and not as a row's divider.
            .then(if (several) Modifier.padding(8.dp) else Modifier)
            .background(rowBg)
            .then(if (several) Modifier.border(1.dp, ChinoAccent.copy(alpha = 0.5f), RectangleShape) else Modifier)
            .padding(end = if (several) 8.dp else 16.dp),
        // Room for the row's growth beside the toggles, and for theirs.
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The episode that plays: one focus target. The toggles beside it are
        // its siblings, not its children, so RIGHT reaches them.
        Row(
            modifier = Modifier
                .weight(1f)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .focusStyle(focus, FocusKind.Row, surface = Color.Transparent, cameFrom = selected)
                .clickable(onClick = onClick)
                .padding(start = if (several) 8.dp else 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(160.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RectangleShape)
                    .background(ChinoBg),
            ) {
                AsyncImage(
                    model = backdropUrl,
                    contentDescription = episode.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (waiting) Box(Modifier.align(Alignment.Center)) { PreparingSpinner(diameter = 32.dp) }
                // In-progress marker: accent bar along the thumbnail's bottom edge
                // over a full-width track. Canonical cross-client spec: height
                // 4dp, ChinoBorder track, ChinoAccent fill, fraction coerced 0..1.
                if (resume != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(4.dp)
                            .background(ChinoBorder),
                    )
                    if (resumeDurSec > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth(
                                    (resume.positionSec.toFloat() / resumeDurSec).coerceIn(0f, 1f),
                                )
                                .height(4.dp)
                                .background(ChinoAccent),
                        )
                    }
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val label = episode.episodeNumber?.let { ep ->
                        episodeCode(episode.seasonNumber ?: 0, ep, lastEpisodeNumber.takeIf { several })
                    }
                    if (label != null) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        // A box says what it is where a row has its title: its
                        // episodes are listed under this line.
                        text = if (several) "${held.size} episodes · one file" else episode.title,
                        style = if (several) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                        fontWeight = if (several) FontWeight.Normal else FontWeight.Medium,
                        color = if (several) ChinoFocus.text(ChinoMuted, focused) else ChinoFg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    ((fileDurationMs + 30_000L) / 60_000L).toInt().takeIf { it > 0 }?.let {
                        Text(text = "${it}m", color = ChinoFocus.text(ChinoMuted, focused), style = MaterialTheme.typography.bodySmall)
                    }
                    if (resume != null) {
                        // Canonical remaining label: CEIL((dur - pos) / 60),
                        // floored at 1m. resumeDurSec already folds in the
                        // catalogue-runtime fallback; when even that's unknown
                        // there is no remaining to compute — plain "Resume".
                        val remainingMin = if (resumeDurSec > 0) {
                            ((resumeDurSec - resume.positionSec + 59) / 60).coerceAtLeast(1)
                        } else null
                        Text(
                            text = remainingMin?.let { "Resume · ${it}m left" } ?: "Resume",
                            color = ChinoAccent,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                // Under the length.
                WatchCount(
                    count = viewings?.count ?: 0,
                    days = viewings?.days.orEmpty(),
                    wordsColor = ChinoFocus.text(ChinoMuted, focused),
                    daysColor = ChinoFocus.text(ChinoMuted, focused),
                    style = MaterialTheme.typography.bodySmall,
                    allAccounts = allAccountsWords(allAccounts?.toDouble()),
                )
                if (several) {
                    // The episodes the file holds, each by number and title:
                    // text, not controls - the box is what plays.
                    held.forEach { e ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = e.episodeNumber?.toString().orEmpty(),
                                color = ChinoFocus.text(ChinoMuted, focused),
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.End,
                                modifier = Modifier.width(24.dp).alignByBaseline(),
                            )
                            Text(
                                text = e.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = if (watched) ChinoFocus.text(ChinoMuted, focused) else ChinoFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).alignByBaseline(),
                            )
                        }
                    }
                }
                // A box lists its episodes; one episode's overview is not the file's.
                episode.overview?.takeIf { it.isNotBlank() && !several }?.let {
                    Text(
                        text = it,
                        color = ChinoText,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        // The row's actions line: watched, then add to list - the same
        // controls as the title page's, at its size.
        WatchedToggle(watched = watched, onToggle = onToggleWatched)
        if (watched && onMarkAgain != null) MarkAgainButton(onClick = onMarkAgain)
        AddToListControl(inWatchlist = inWatchlist, onToggleWatchlist = onToggleWatchlist, onChooseLists = onAddToList)
    }
}

@Composable
private fun MetaRow(year: Int?, durationMs: Long?, rating: Double?, kind: String?) {
    // year • runtime • ★rating • TYPE pill — matches mobile/web DetailPage.
    val runtimeMin = durationMs?.let { (it / 60_000L).toInt() } ?: 0
    val runtimeText = when {
        runtimeMin <= 0 -> null
        runtimeMin >= 60 -> "${runtimeMin / 60}h ${runtimeMin % 60}m"
        else -> "${runtimeMin}m"
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        year?.let {
            Text(text = it.toString(), color = ChinoText, fontSize = 14.sp)
        }
        runtimeText?.let {
            if (year != null) Bullet()
            Text(text = it, color = ChinoText, fontSize = 14.sp)
        }
        rating?.let { r ->
            if (year != null || runtimeText != null) Bullet()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Lucide.Star,
                    contentDescription = null,
                    tint = ChinoAccent,
                    modifier = Modifier.size(16.dp),
                )
                Text(text = String.format("%.1f", r), color = ChinoText, fontSize = 14.sp)
            }
        }
        kind?.takeIf { it.isNotBlank() }?.let { k ->
            // A badge: opaque, on surface-2, its word lowercase in the mono
            // face ("movie").
            Box(
                modifier = Modifier
                    .background(ChinoSurfaceHi)
                    .border(1.dp, ChinoBorder, RectangleShape)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = k.lowercase(),
                    style = MaterialTheme.typography.titleSmall,
                    color = ChinoText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun Bullet() {
    Text("•", color = ChinoMuted)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GenreChips(genres: List<String>) {
    // Display-only pills (NOT focusable — must not steal DPAD focus from the
    // action row). #21262D fill + 1dp #30363D border, matching mobile.
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        genres.forEach { genre ->
            // On surface-2, as every plain chip rests; the focused surface
            // is focus's alone.
            Box(
                modifier = Modifier
                    .background(ChinoSurfaceHi)
                    .border(BorderStroke(1.dp, ChinoBorder), RectangleShape)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text(text = genre, color = ChinoText, fontSize = 12.sp)
            }
        }
    }
}

/** English alphabetical order, accents after their letters ("Māori"). */
private val ALPHABETICAL: java.text.Collator = java.text.Collator.getInstance(java.util.Locale.ENGLISH)

/** A title's subtitle languages as its page lists them: by name ("German",
 *  "No dialogue"), each once, a track in no language by its label, in
 *  alphabetical order of the names shown - never by their codes, where
 *  "deu" would put German before English and "zho" Chinese last; null for
 *  none. */
internal fun subtitleNames(subtitles: List<cloud.nalet.chino.tv.data.model.Subtitle>): String? =
    subtitleNameList(subtitles).joinToString(", ").takeIf { it.isNotBlank() }

/** [subtitleNames], one name each. The foreign-language parts - as chino-api
 *  or the label says - are in no list. */
internal fun subtitleNameList(subtitles: List<cloud.nalet.chino.tv.data.model.Subtitle>): List<String> =
    subtitles
        .filterNot { it.forced || saysForced(it.label) }
        .mapNotNull { languageOrLabel(it.lang, it.label) }
        .distinct()
        .sortedWith(ALPHABETICAL)

/** The overview's lines at most: past them it ends in "…". */
internal const val OVERVIEW_LINES = 4

/** The subtitle languages' lines at most: past them the list says how many
 *  more there are ([namesThatFit]). */
internal const val SUBTITLE_LINES = 3

/**
 * [names] as a list that [fits]: all of them, "Chinese, English, German",
 * else as many as fit with the count of the rest after them, "Arabic,
 * Chinese, English, +12 more" - never a name cut, nor one left out without
 * a word. With room for none, the count alone, "+15 more".
 */
internal fun namesThatFit(names: List<String>, fits: (String) -> Boolean): String {
    val all = names.joinToString(", ")
    if (names.size <= 1 || fits(all)) return all
    for (shown in names.size - 1 downTo 1) {
        val text = names.take(shown).joinToString(", ") + ", +${names.size - shown} more"
        if (fits(text)) return text
    }
    return "+${names.size} more"
}

@Composable
private fun FooterGrid(item: Item) {
    val names = subtitleNameList(item.subtitles)
    // What the server found in the file - its intro, its credits - is the
    // server's, for the player's skips, not something to read here.
    if (names.isEmpty()) return
    Row(modifier = Modifier.padding(top = 16.dp)) {
        FooterList("subtitles", names)
    }
}

/** A footer's [header] over its [names]: they wrap, [SUBTITLE_LINES] lines
 *  at most, the rest counted ([namesThatFit]) - no language hidden behind
 *  a "…". */
@Composable
private fun FooterList(header: String, names: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        // A label: chrome, in the mono face, lowercase; what it names in
        // the body face.
        Text(text = header, color = ChinoMuted, fontSize = 14.sp, fontFamily = cloud.nalet.chino.tv.ui.theme.ChinoMonoFamily)
        androidx.compose.foundation.layout.BoxWithConstraints {
            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
            val style = androidx.tv.material3.LocalTextStyle.current.merge(androidx.compose.ui.text.TextStyle(fontSize = 14.sp))
            val width = constraints.maxWidth
            val text = remember(names, width, style) {
                namesThatFit(names) { candidate ->
                    !measurer.measure(
                        text = candidate,
                        style = style,
                        maxLines = SUBTITLE_LINES,
                        constraints = androidx.compose.ui.unit.Constraints(maxWidth = width),
                    ).hasVisualOverflow
                }
            }
            Text(
                text = text,
                color = ChinoText,
                fontSize = 14.sp,
                maxLines = SUBTITLE_LINES,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MoreLikeThisSection(
    items: List<Item>,
    baseUrl: String,
    streamToken: String,
    /** The ids in the Watchlist: the cards' bookmarks. */
    watchlist: Set<String>,
    onSelect: (String) -> Unit,
    /** Where the focus comes back to: the card that opened a title. */
    back: ReturnFocus? = null,
    /** The page's last row: DOWN stays on it. */
    lastRow: Boolean = true,
) {
    Column(
        modifier = Modifier.padding(top = 40.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "more like this",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = ChinoFg,
        )
        RowToScreenEdge {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(ChinoFocus.Room),
            contentPadding = shelfPadding(end = 32.dp + RowRun, top = 12.dp, bottom = 12.dp),
            modifier = Modifier.runToScreenEnd(RowRun).shelfRoom().fillMaxWidth(),
        ) {
            items(items, key = { it.id }) { entry ->
                val key = "similar/${entry.id}"
                SimilarCard(
                    item = entry,
                    posterUrl = "$baseUrl/v1/items/${entry.id}/poster?stream=$streamToken",
                    saved = entry.id in watchlist,
                    onClick = { back?.opens(key); onSelect(entry.id) },
                    modifier = back?.target(key) ?: Modifier,
                    lastRow = lastRow,
                )
            }
        }
        }
    }
}

/** A card of "More like this", with a card's status marks (docs/chino,
 *  title actions): the Watchlist's bookmark top-left where [saved], the
 *  watched check top-right. Internal for the test that holds an addon's
 *  section's cards as high as it, their words level with its (19.C20). */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun SimilarCard(
    item: Item,
    posterUrl: String,
    saved: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    lastRow: Boolean = true,
) {
    val focus = rememberItemFocus()
    ChinoCard(
        onClick = onClick,
        // The page's last row: DOWN stays on it, never sideways onto a
        // taller card beside it. Where an addon's row follows, DOWN goes
        // into it.
        modifier = modifier.then(if (lastRow) Modifier.focusProperties { down = FocusRequester.Cancel } else Modifier).width(180.dp),
        focus = focus,
    ) {
        Column(modifier = Modifier.background(ChinoSurface)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(270.dp)
                    .background(ChinoBg),
            ) {
                PosterImage(
                    model = posterUrl,
                    title = item.title,
                    contentDescription = item.title,
                    modifier = Modifier.fillMaxSize(),
                )
                if (saved) WatchlistMark(Modifier.align(Alignment.TopStart).padding(6.dp))
                if (item.watchedAt != null) WatchedMark(Modifier.align(Alignment.TopEnd).padding(6.dp))
            }
            // More like this's words, which an addon's section after it
            // shares (CardWords).
            val words = cardWords(CardPlace.MoreLikeThis)
            Column(modifier = Modifier.padding(words.padding), verticalArrangement = Arrangement.spacedBy(words.gap)) {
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

/**
 * The title's credits, as chino-web's detail page lists them (groupCredits):
 * "Starring" — the actors in billing order, each card with the character
 * beneath the name — then the crew, one line per role ("Created by",
 * "Director", "Writers", "Music", …), the label beside a row of names. On a
 * 10-ft TV every name is its own DPAD focus target: DOWN walks from the
 * Starring row through the crew lines, LEFT/RIGHT along one. A credit with a
 * person id opens the Person / Filmography surface on OK; one without stays
 * display-only but still holds focus, so a row stays browsable with the
 * remote. The cast carries no portrait flag (only a person does), so a card
 * with a person id asks for that person's portrait and keeps the initials
 * where the server has none.
 */
@Composable
private fun CreditsSection(
    cast: List<CastMember>,
    /** The API base and the stream token the portraits load with. */
    baseUrl: String,
    streamToken: String,
    onPersonSelected: (String) -> Unit,
    /** Where the focus comes back to: the card or the name that opened a
     *  person's page. */
    back: ReturnFocus? = null,
    /** What follows the credits on the page, where DOWN from the starring
     *  row goes when there is no crew below it; null for nothing. */
    below: FocusRequester? = null,
) {
    val credits = remember(cast) { groupCredits(cast) }
    if (credits.actors.isEmpty() && credits.crew.isEmpty()) return
    // DOWN from a starring card goes to the row below - the first crew line,
    // else what follows the credits - never sideways onto a taller card
    // beside it, which a geometric search would pick.
    val firstCrew = remember { FocusRequester() }
    val starringDown = if (credits.crew.isNotEmpty()) firstCrew else below ?: FocusRequester.Cancel
    Column(
        modifier = Modifier.padding(top = 40.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (credits.actors.isNotEmpty()) {
            Text(
                text = "starring",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = ChinoFg,
            )
            RowToScreenEdge {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(ChinoFocus.Room),
                contentPadding = shelfPadding(end = 32.dp + RowRun, top = 4.dp, bottom = 4.dp),
                modifier = Modifier.runToScreenEnd(RowRun).shelfRoom().fillMaxWidth(),
            ) {
                // groupCredits lists a person once per role, so role + person
                // id (else name) keys a card uniquely; a name alone does not
                // (two actors can share one, and a duplicate key crashes the row).
                items(credits.actors, key = ::creditKey) { actor ->
                    val key = "cast/${creditKey(actor)}"
                    ActorCard(
                        actor = actor,
                        portraitUrl = actor.personId?.let { id ->
                            streamArtworkUrl(baseUrl, "/api/v1/people/${Uri.encode(id)}/profile", streamToken)
                        },
                        onClick = actor.personId?.let { id -> { back?.opens(key); onPersonSelected(id) } },
                        modifier = (back?.target(key) ?: Modifier)
                            .focusProperties { down = starringDown },
                    )
                }
            }
            }
        }
        if (credits.crew.isNotEmpty()) {
            Column(
                modifier = Modifier.padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                credits.crew.forEachIndexed { i, group ->
                    CrewLine(group, onPersonSelected, back, focusRequester = firstCrew.takeIf { i == 0 })
                }
            }
        }
    }
}

/** An actor: the photo, or the initials where there is none, the name, and the
 *  character beneath it ("Old Thom / Narrator" when the catalog credits two). */
@Composable
private fun ActorCard(
    actor: CastMember,
    portraitUrl: String?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    // A card: a person, their portrait for its artwork.
    val focus = rememberItemFocus()
    Column(
        modifier = modifier
            .width(128.dp)
            .focusStyle(focus, FocusKind.Card)
            .creditTarget(onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        PersonPortrait(
            name = actor.name,
            url = portraitUrl,
            initialsSize = 22.sp,
            modifier = Modifier.size(72.dp),
        )
        Text(
            text = actor.name,
            color = ChinoFg,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        actor.character?.takeIf { it.isNotBlank() }?.let { character ->
            Text(
                text = character,
                color = ChinoFocus.text(ChinoMuted, focus.focused),
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

/** One crew role: its label ("Writers") beside a scrollable row of names.
 *  [focusRequester] on the row: it gives the focus to its first name. */
@Composable
private fun CrewLine(
    group: CreditGroup,
    onPersonSelected: (String) -> Unit,
    back: ReturnFocus? = null,
    focusRequester: FocusRequester? = null,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // The role's heading, as "starring" above the actors: chrome, in the
        // mono face, lowercase ("director", "writers", "music").
        Text(
            text = crewHeading(group),
            color = ChinoMuted,
            fontSize = 14.sp,
            fontFamily = cloud.nalet.chino.tv.ui.theme.ChinoMonoFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(160.dp),
        )
        // Chips far enough apart for a focused one's growth and ring.
        RowToScreenEdge {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(ChinoFocus.ControlGap),
            contentPadding = shelfPadding(end = 32.dp + RowRun, top = 2.dp, bottom = 2.dp),
            modifier = Modifier
                .weight(1f)
                .then(focusRequester?.let { Modifier.focusRequester(it).focusGroup() } ?: Modifier)
                .runToScreenEnd(RowRun)
                .shelfRoom(),
        ) {
            items(group.people, key = ::creditKey) { person ->
                val key = "crew/${creditKey(person)}"
                CrewName(
                    name = person.name,
                    onClick = person.personId?.let { id -> { back?.opens(key); onPersonSelected(id) } },
                    modifier = back?.target(key) ?: Modifier,
                )
            }
        }
        }
    }
}

/** A crew name: a chip. */
@Composable
private fun CrewName(name: String, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val focus = rememberItemFocus()
    Box(
        modifier = modifier
            // A plain chip: surface-2.
            .focusStyle(focus, FocusKind.Control, surface = ChinoSurfaceHi)
            .border(1.dp, ChinoBorder, RectangleShape)
            .creditTarget(onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = name,
            color = ChinoFocus.title(ChinoText, focus.focused),
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A credit's single focus target: clickable (OK fires once, on key-up) when
 *  it opens a person, else merely focusable, so a name without a person id
 *  holds focus without reacting to OK. */
private fun Modifier.creditTarget(onClick: (() -> Unit)?): Modifier =
    if (onClick != null) clickable(onClick = onClick) else focusable()

@Composable
private fun Centered(text: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(64.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatHM(sec: Int): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** How far above the content column the still fades into the canvas. */
private val STILL_FADE = 160.dp
